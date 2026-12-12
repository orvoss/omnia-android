/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Two takes on a few parts of the look, to choose between until one is kept (owner, 2026-11-13, after the UI hill
 * climb's first round). [Beeper] is omnia's Beeper look: a bubble with the latest message over an unread pinned chat,
 * the bottom bar's icon-only pill with a shadow, the message replied to as a dimmer bubble above the reply with a curved
 * line, thin dividers between chats. [Clean] is what the design jury suggested: pinned chats without the bubble, a flat
 * bottom bar whose selected list shows its name, the reply's quote inside its bubble (Element's), no dividers and
 * lighter names for read chats. Kept on this phone (SharedPreferences `omnia`), not synced.
 */
enum class OmniaLayoutStyle { Beeper, Clean }

object OmniaLayoutStyleSettings {
    private const val PREFERENCES = "omnia"
    private const val KEY = "layout_style"

    private val _style = MutableStateFlow(OmniaLayoutStyle.Clean)
    val style: StateFlow<OmniaLayoutStyle> = _style.asStateFlow()

    @Volatile private var loaded = false

    /** Reads the saved choice, once per process. */
    fun load(context: Context) {
        if (loaded) return
        synchronized(this) {
            if (loaded) return
            val saved = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).getString(KEY, null)
            _style.value = OmniaLayoutStyle.entries.firstOrNull { it.name == saved } ?: OmniaLayoutStyle.Clean
            loaded = true
        }
    }

    fun set(context: Context, style: OmniaLayoutStyle) {
        load(context)
        _style.value = style
        context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).edit().putString(KEY, style.name).apply()
    }
}

/** Whether the [OmniaLayoutStyle.Clean] layout is chosen; recomposes when it changes. */
@Composable
fun omniaCleanLayout(): Boolean {
    val style by OmniaLayoutStyleSettings.style.collectAsState()
    return style == OmniaLayoutStyle.Clean
}
