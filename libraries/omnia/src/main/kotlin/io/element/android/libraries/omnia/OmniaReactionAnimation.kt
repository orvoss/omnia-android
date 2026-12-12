/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Which animation plays over a message when it gets a reaction. [Classic] is omnia's own (per-emoji effects drawn in
 * code); [Google] plays Google's animated Noto Emoji for the emoji where there is one (Classic where there isn't).
 * The bubble's movement is omnia's in both. Kept on this phone (SharedPreferences `omnia`), not synced.
 */
enum class OmniaReactionAnimation { Classic, Google }

object OmniaReactionAnimationSettings {
    private const val PREFERENCES = "omnia"
    private const val KEY = "reaction_animation"

    private val _style = MutableStateFlow(OmniaReactionAnimation.Classic)
    val style: StateFlow<OmniaReactionAnimation> = _style.asStateFlow()

    @Volatile private var loaded = false

    /** Reads the saved choice, once per process. */
    fun load(context: Context) {
        if (loaded) return
        synchronized(this) {
            if (loaded) return
            val saved = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).getString(KEY, null)
            _style.value = OmniaReactionAnimation.entries.firstOrNull { it.name == saved } ?: OmniaReactionAnimation.Classic
            loaded = true
        }
    }

    fun set(context: Context, style: OmniaReactionAnimation) {
        load(context)
        _style.value = style
        context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).edit().putString(KEY, style.name).apply()
    }
}
