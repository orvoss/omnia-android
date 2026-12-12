/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.security.GeneralSecurityException
import java.security.KeyStoreException
import java.util.Base64
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

class OmniaSecretPreferenceTest {
    private class MapPrefs : OmniaStringPrefs {
        val values = HashMap<String, String>()
        override fun getString(key: String): String? = values[key]
        override fun write(changes: Map<String, String?>) {
            changes.forEach { (key, value) -> if (value == null) values.remove(key) else values[key] = value }
        }
    }

    /** Fails every operation, as a broken Keystore would. */
    private class BrokenCipher : OmniaSecretCipher {
        override fun encrypt(plain: ByteArray, associatedData: ByteArray): ByteArray = throw KeyStoreException("no keystore")
        override fun decrypt(payload: ByteArray, associatedData: ByteArray): ByteArray = throw KeyStoreException("no keystore")
    }

    private val softwareKey: SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private val cipher = OmniaAesGcmSecretCipher { softwareKey }
    private val prefs = MapPrefs()

    private fun preference(with: OmniaSecretCipher = cipher) = OmniaSecretPreference(prefs, ENCRYPTED, LEGACY, with)

    @Test
    fun `a key round-trips encrypted, never in plaintext`() {
        preference().set(KEY)
        val stored = prefs.values[ENCRYPTED]!!
        assertThat(stored).startsWith(OmniaSecretPreference.VERSION_PREFIX)
        assertThat(stored).doesNotContain(KEY)
        assertThat(prefs.values).doesNotContainKey(LEGACY)
        // A fresh reader (the app restarted) decrypts it.
        assertThat(preference().get()).isEqualTo(KEY)
    }

    @Test
    fun `each save uses a fresh IV`() {
        preference().set(KEY)
        val first = prefs.values[ENCRYPTED]
        preference().set(KEY)
        assertThat(prefs.values[ENCRYPTED]).isNotEqualTo(first)
        val payload = Base64.getDecoder().decode(prefs.values[ENCRYPTED]!!.removePrefix(OmniaSecretPreference.VERSION_PREFIX))
        // 12-byte IV, the key, a 16-byte tag.
        assertThat(payload.size).isEqualTo(12 + KEY.length + 16)
    }

    @Test
    fun `a plaintext key is read, then moved over and scrubbed`() {
        prefs.values[LEGACY] = KEY
        assertThat(preference().get()).isEqualTo(KEY)
        assertThat(prefs.values).doesNotContainKey(LEGACY)
        assertThat(prefs.values[ENCRYPTED]).startsWith(OmniaSecretPreference.VERSION_PREFIX)
        assertThat(preference().get()).isEqualTo(KEY)
    }

    @Test
    fun `a leftover plaintext key next to an encrypted one is removed`() {
        preference().set(KEY)
        prefs.values[LEGACY] = "old-key"
        assertThat(preference().get()).isEqualTo(KEY)
        assertThat(prefs.values).doesNotContainKey(LEGACY)
    }

    @Test
    fun `clearing or a blank key removes both encrypted and plaintext`() {
        preference().set(KEY)
        prefs.values[LEGACY] = KEY
        preference().set(null)
        assertThat(prefs.values).isEmpty()
        assertThat(preference().get()).isNull()

        preference().set(KEY)
        prefs.values[LEGACY] = KEY
        val reader = preference()
        reader.set("   ")
        assertThat(prefs.values).isEmpty()
        assertThat(reader.get()).isNull()
    }

    @Test
    fun `nothing stored reads as null`() {
        assertThat(preference().get()).isNull()
        assertThat(prefs.values).isEmpty()
    }

    @Test
    fun `a tampered value is removed, not crashed on`() {
        preference().set(KEY)
        val payload = Base64.getDecoder().decode(prefs.values[ENCRYPTED]!!.removePrefix(OmniaSecretPreference.VERSION_PREFIX))
        payload[payload.size - 1] = (payload[payload.size - 1].toInt() xor 1).toByte()
        prefs.values[ENCRYPTED] = OmniaSecretPreference.VERSION_PREFIX + Base64.getEncoder().encodeToString(payload)
        assertThat(preference().get()).isNull()
        assertThat(prefs.values).doesNotContainKey(ENCRYPTED)
    }

    @Test
    fun `malformed values are removed`() {
        listOf("v1:not base64!!", "v1:", "v1:AAAA", "plain-text-key", "v9:" + Base64.getEncoder().encodeToString(ByteArray(40))).forEach {
            prefs.values[ENCRYPTED] = it
            assertThat(preference().get()).isNull()
            assertThat(prefs.values).doesNotContainKey(ENCRYPTED)
        }
    }

    @Test
    fun `a value encrypted with another key (Keystore key lost) is removed`() {
        preference().set(KEY)
        val otherKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        assertThat(preference(OmniaAesGcmSecretCipher { otherKey }).get()).isNull()
        assertThat(prefs.values).doesNotContainKey(ENCRYPTED)
    }

    @Test
    fun `a value saved under another name doesn't decrypt`() {
        preference().set(KEY)
        val moved = prefs.values.remove(ENCRYPTED)!!
        prefs.values["other"] = moved
        assertThat(OmniaSecretPreference(prefs, "other", null, cipher).get()).isNull()
    }

    @Test
    fun `a broken Keystore never writes plaintext`() {
        val broken = preference(BrokenCipher())
        broken.set(KEY)
        // Kept for this run only.
        assertThat(broken.get()).isEqualTo(KEY)
        assertThat(prefs.values).isEmpty()
        assertThat(preference(BrokenCipher()).get()).isNull()
    }

    @Test
    fun `a broken Keystore leaves a plaintext key where it was, and an encrypted one for later`() {
        prefs.values[LEGACY] = KEY
        assertThat(preference(BrokenCipher()).get()).isEqualTo(KEY)
        assertThat(prefs.values).containsExactly(LEGACY, KEY)

        prefs.values.clear()
        preference().set(KEY)
        val stored = prefs.values[ENCRYPTED]
        assertThat(preference(BrokenCipher()).get()).isNull()
        assertThat(prefs.values[ENCRYPTED]).isEqualTo(stored)
        assertThat(preference().get()).isEqualTo(KEY)
    }

    @Test
    fun `the cipher payload is IV then ciphertext and tag`() {
        val payload = cipher.encrypt("abc".toByteArray(), "ad".toByteArray())
        assertThat(cipher.decrypt(payload, "ad".toByteArray()).toString(Charsets.UTF_8)).isEqualTo("abc")
        val wrongData = runCatching { cipher.decrypt(payload, "other".toByteArray()) }.exceptionOrNull()
        assertThat(wrongData).isInstanceOf(OmniaSecretCorruptedException::class.java)
        assertThat(runCatching { cipher.decrypt(ByteArray(10), "ad".toByteArray()) }.exceptionOrNull())
            .isInstanceOf(GeneralSecurityException::class.java)
    }

    private companion object {
        const val ENCRYPTED = "gemini_key_encrypted"
        const val LEGACY = "gemini_key"
        const val KEY = "AIzaSyTestKey-0123456789abcdefghij"
    }
}
