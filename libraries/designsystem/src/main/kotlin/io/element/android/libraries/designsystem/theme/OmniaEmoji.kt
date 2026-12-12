/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.designsystem.theme

import android.content.Context
import androidx.emoji2.text.DefaultEmojiCompatConfig
import androidx.emoji2.text.EmojiCompat
import timber.log.Timber

/**
 * Omnia: draws every emoji (messages, reactions, the emoji picker) in Gboard's design: Google's Noto Color Emoji, the
 * downloadable EmojiCompat font from Play services, which Gboard uses too. Upstream's EmojiCompat setup (androidx
 * startup, removed in the app's manifest) only fills in emojis the phone's font lacks; this replaces them all. Compose
 * text goes through EmojiCompat on its own. Without Play services the phone's own emojis stay.
 */
object OmniaEmoji {
    fun init(context: Context) {
        val config = DefaultEmojiCompatConfig.create(context)
        if (config == null) {
            Timber.w("No emoji font provider, keeping the phone's emojis")
            return
        }
        EmojiCompat.init(
            config
                .setReplaceAll(true)
                .registerInitCallback(object : EmojiCompat.InitCallback() {
                    override fun onFailed(throwable: Throwable?) {
                        Timber.w(throwable, "Could not load the emoji font")
                    }
                })
        )
    }
}
