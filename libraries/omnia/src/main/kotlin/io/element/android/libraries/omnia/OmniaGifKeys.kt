/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import android.content.Context
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import io.element.android.libraries.di.annotations.ApplicationContext

/**
 * Omnia: the KLIPY app key the GIF picker uses. The key built into the build wins; otherwise the key the user saved in
 * Settings (kept encrypted on this phone), as on the desktop app.
 */
interface OmniaGifKeys {
    /** Whether the build has a KLIPY key built in. */
    val hasBuiltInKey: Boolean

    /** The key the user saved (cleaned), or null. Setting a blank key removes it. */
    var savedKey: String?

    /** The key GIF search uses, or null when there is none. */
    fun resolved(): String?
}

/** [OmniaGifKeys] in memory, for tests and previews. */
class InMemoryOmniaGifKeys(
    private val builtIn: String = "",
    saved: String? = null,
) : OmniaGifKeys {
    override val hasBuiltInKey: Boolean get() = OmniaGifs.cleanKey(builtIn).isNotEmpty()

    override var savedKey: String? = saved?.let(OmniaGifs::cleanKey)?.ifEmpty { null }
        set(value) {
            field = value?.let(OmniaGifs::cleanKey)?.ifEmpty { null }
        }

    override fun resolved(): String? = OmniaGifs.resolveKey(builtIn, savedKey).ifEmpty { null }
}

/**
 * The phone's one [OmniaGifKeys]: Settings and the GIF picker share it, so a key saved in Settings is what the picker
 * uses next. Encrypted with an Android Keystore key, like the Gemini key.
 */
class OmniaGifKeyStore private constructor(context: Context) : OmniaGifKeys {
    private val secret = OmniaSecretPreference(
        prefs = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).asOmniaStringPrefs(),
        encryptedKey = KEY_ENCRYPTED,
        legacyKey = null,
        cipher = OmniaAesGcmSecretCipher { omniaKeystoreAesKey(KEY_ALIAS) },
    )

    override val hasBuiltInKey: Boolean get() = OmniaGifs.appKey() != null

    override var savedKey: String?
        get() = secret.get()?.let(OmniaGifs::cleanKey)?.ifEmpty { null }
        set(value) {
            secret.set(value?.let(OmniaGifs::cleanKey)?.ifEmpty { null })
        }

    override fun resolved(): String? = OmniaGifs.resolvedKey(savedKey)

    companion object {
        private const val PREFERENCES = "omnia_gifs"
        private const val KEY_ENCRYPTED = "klipy_key_encrypted"
        private const val KEY_ALIAS = "omnia_gifs_klipy_key_v1"

        @Volatile
        private var instance: OmniaGifKeyStore? = null

        fun of(context: Context): OmniaGifKeyStore = instance ?: synchronized(this) {
            instance ?: OmniaGifKeyStore(context.applicationContext).also { instance = it }
        }
    }
}

@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class DefaultOmniaGifKeys(
    @ApplicationContext context: Context,
) : OmniaGifKeys by OmniaGifKeyStore.of(context)
