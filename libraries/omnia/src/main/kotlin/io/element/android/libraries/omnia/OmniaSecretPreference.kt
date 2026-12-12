/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import timber.log.Timber
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.util.Base64
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Encrypts small secrets; [encrypt]'s payload is what [decrypt] takes back. */
interface OmniaSecretCipher {
    fun encrypt(plain: ByteArray, associatedData: ByteArray): ByteArray
    fun decrypt(payload: ByteArray, associatedData: ByteArray): ByteArray
}

/** The stored secret can't be decrypted by any key this phone has (tampered, truncated, or its key is gone). */
class OmniaSecretCorruptedException(message: String, cause: Throwable? = null) : GeneralSecurityException(message, cause)

/**
 * AES-256-GCM with a random 12-byte IV per encryption (the cipher picks it); the payload is `iv || ciphertext+tag`.
 * [key] gives the key: Android Keystore's on phones ([omniaKeystoreAesKey]), a software key in JVM tests.
 */
class OmniaAesGcmSecretCipher(private val key: () -> SecretKey) : OmniaSecretCipher {
    override fun encrypt(plain: ByteArray, associatedData: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val iv = cipher.iv ?: throw GeneralSecurityException("the cipher gave no IV")
        if (iv.size != IV_BYTES) throw GeneralSecurityException("unexpected IV length ${iv.size}")
        cipher.updateAAD(associatedData)
        return iv + cipher.doFinal(plain)
    }

    override fun decrypt(payload: ByteArray, associatedData: ByteArray): ByteArray {
        if (payload.size < IV_BYTES + TAG_BYTES) throw OmniaSecretCorruptedException("payload too short")
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(TAG_BYTES * 8, payload, 0, IV_BYTES))
        cipher.updateAAD(associatedData)
        return try {
            cipher.doFinal(payload, IV_BYTES, payload.size - IV_BYTES)
        } catch (e: AEADBadTagException) {
            throw OmniaSecretCorruptedException("authentication failed", e)
        }
    }

    private companion object {
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_BYTES = 12
        const val TAG_BYTES = 16
    }
}

/** The Android Keystore AES-256 key [alias] for GCM encryption, made on first use. It never leaves the Keystore. */
fun omniaKeystoreAesKey(alias: String): SecretKey {
    val keyStore = KeyStore.getInstance(ANDROID_KEY_STORE).apply { load(null) }
    (keyStore.getKey(alias, null) as? SecretKey)?.let { return it }
    val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEY_STORE)
    generator.init(
        KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)
            .build()
    )
    return generator.generateKey()
}

private const val ANDROID_KEY_STORE = "AndroidKeyStore"

/** The few string preferences [OmniaSecretPreference] needs, so it can be tested without Android. */
interface OmniaStringPrefs {
    fun getString(key: String): String?

    /** Writes every entry at once; a null value removes the key. */
    fun write(changes: Map<String, String?>)
}

fun SharedPreferences.asOmniaStringPrefs(): OmniaStringPrefs = object : OmniaStringPrefs {
    override fun getString(key: String): String? = this@asOmniaStringPrefs.getString(key, null)

    override fun write(changes: Map<String, String?>) {
        val editor = edit()
        changes.forEach { (key, value) -> if (value == null) editor.remove(key) else editor.putString(key, value) }
        editor.apply()
    }
}

/**
 * A secret string kept encrypted in [prefs] under [encryptedKey] (`v1:` + base64 of [cipher]'s payload, the key name as
 * associated data). A plaintext value an older version left under [legacyKey] is still read, then moved over: encrypted,
 * and the plaintext removed. Nothing is ever written in plaintext: when encryption fails the value is only kept in memory
 * until the app closes. A stored value that can't be decrypted (tampered, or its Keystore key is gone) is removed; other
 * Keystore errors leave it for the next read. The decrypted value is cached in memory.
 */
class OmniaSecretPreference(
    private val prefs: OmniaStringPrefs,
    private val encryptedKey: String,
    private val legacyKey: String?,
    private val cipher: OmniaSecretCipher,
) {
    private var loaded = false
    private var cached: String? = null

    @Synchronized
    fun get(): String? {
        if (loaded) return cached
        val stored = prefs.getString(encryptedKey)
        val legacy = legacyKey?.let(prefs::getString)?.takeIf { it.isNotBlank() }
        if (stored != null) {
            val value = try {
                decode(stored)
            } catch (e: OmniaSecretCorruptedException) {
                Timber.w("A stored secret couldn't be decrypted; removing it (${e.message})")
                prefs.write(mapOf(encryptedKey to null))
                null
            } catch (e: Exception) {
                // The Keystore may be briefly unavailable: keep the stored value and try again next time.
                Timber.w("Couldn't read a stored secret: ${e.javaClass.simpleName}")
                return legacy
            }
            if (value != null) {
                if (legacyKey != null && prefs.getString(legacyKey) != null) prefs.write(mapOf(legacyKey to null))
                return remember(value)
            }
        }
        if (legacy != null) {
            // Moved over from plaintext; if encryption fails it stays where it was (never re-written in plaintext).
            encode(legacy)?.let { prefs.write(mapOf(encryptedKey to it, legacyKey!! to null)) }
            return remember(legacy)
        }
        return remember(null)
    }

    /** Saves [value] encrypted, or removes it (both encrypted and plaintext) when it's null or blank. */
    @Synchronized
    fun set(value: String?) {
        val secret = value?.takeIf { it.isNotBlank() }
        val changes = LinkedHashMap<String, String?>()
        changes[encryptedKey] = secret?.let { encode(it) }
        if (legacyKey != null) changes[legacyKey] = null
        if (secret != null && changes[encryptedKey] == null) {
            Timber.w("Couldn't encrypt a secret; keeping it in memory only")
        }
        prefs.write(changes)
        remember(secret)
    }

    private fun remember(value: String?): String? {
        cached = value
        loaded = true
        return value
    }

    private fun encode(value: String): String? = try {
        VERSION_PREFIX + Base64.getEncoder().encodeToString(cipher.encrypt(value.toByteArray(Charsets.UTF_8), associatedData()))
    } catch (e: Exception) {
        Timber.w("Secret encryption failed: ${e.javaClass.simpleName}")
        null
    }

    private fun decode(stored: String): String {
        if (!stored.startsWith(VERSION_PREFIX)) throw OmniaSecretCorruptedException("unknown format")
        val payload = try {
            Base64.getDecoder().decode(stored.removePrefix(VERSION_PREFIX))
        } catch (e: IllegalArgumentException) {
            throw OmniaSecretCorruptedException("not base64", e)
        }
        return cipher.decrypt(payload, associatedData()).toString(Charsets.UTF_8)
    }

    private fun associatedData() = encryptedKey.toByteArray(Charsets.UTF_8)

    companion object {
        const val VERSION_PREFIX = "v1:"
    }
}
