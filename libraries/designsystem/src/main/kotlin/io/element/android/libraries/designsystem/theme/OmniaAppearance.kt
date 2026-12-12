/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.designsystem.theme

import android.content.Context
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import io.element.android.compound.theme.Theme
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Omnia: the colours and chat style the owner picked in Settings (null = omnia's default). Kept on this phone
 * (SharedPreferences `omnia_appearance`) and synced to the account's other devices by `OmniaAppearanceSync` (libraries/omnia). Lives in designsystem so its colour aliases (e.g. [messageFromMeBackground]) can
 * read it; the theme built from it is `omniaSemanticColorsFor` in libraries/omnia.
 */
data class OmniaAppearanceSettings(
    val accent: Color? = null,
    val myBubble: Color? = null,
    val otherBubble: Color? = null,
    val darkBackground: Color? = null,
    val lightBackground: Color? = null,
    val showMessageTimes: Boolean = false,
    /** A VS Code colour theme (Settings → Colours and chat style → Theme), or null for omnia's colours. */
    val theme: OmniaVsCodeColors? = null,
    /**
     * Light or dark, synced so every device shows the same: `"system"`, `"light"` or `"dark"` ([OmniaMode]), or null when no
     * device has picked one yet (each keeps its own). Applied to Element's setting by [ElementThemeApp].
     */
    val mode: String? = null,
)

/** Omnia: the synced light/dark choice ([OmniaAppearanceSettings.mode]). */
object OmniaMode {
    const val SYSTEM = "system"
    const val LIGHT = "light"
    const val DARK = "dark"

    /** Element's theme for a synced mode; null for an unknown one. Black (Element's, behind a flag) syncs as dark and stays black. */
    fun toTheme(mode: String?, current: Theme): Theme? = when (mode) {
        SYSTEM -> Theme.System
        LIGHT -> Theme.Light
        DARK -> if (current == Theme.Black) current else Theme.Dark
        else -> null
    }
}

object OmniaAppearance {
    private const val PREFS = "omnia_appearance"
    private const val KEY_ACCENT = "accent"
    private const val KEY_MY_BUBBLE = "my_bubble"
    private const val KEY_OTHER_BUBBLE = "other_bubble"
    private const val KEY_DARK_BACKGROUND = "dark_background"
    private const val KEY_LIGHT_BACKGROUND = "light_background"
    private const val KEY_SHOW_TIMES = "show_message_times"
    private const val KEY_THEME = "theme"
    private const val KEY_MODE = "mode"
    private const val KEY_CHANGED_AT = "changed_at"

    // Snapshot state, so composables that read it (through the colour aliases) update when it changes.
    private val state = mutableStateOf(OmniaAppearanceSettings())

    // Bumped on every local save so OmniaLiveSync can upload changes right away instead of waiting for the next poll.
    private val _localChangedAt = MutableStateFlow(0L)
    val localChangedAt: StateFlow<Long> = _localChangedAt

    @Volatile
    private var loaded = false

    val current: OmniaAppearanceSettings
        get() = state.value

    /** Reads the saved settings once; later calls do nothing. */
    fun load(context: Context) {
        if (loaded) return
        synchronized(this) {
            if (loaded) return
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            fun color(key: String) = if (prefs.contains(key)) Color(prefs.getInt(key, 0)) else null
            state.value = OmniaAppearanceSettings(
                accent = color(KEY_ACCENT),
                myBubble = color(KEY_MY_BUBBLE),
                otherBubble = color(KEY_OTHER_BUBBLE),
                darkBackground = color(KEY_DARK_BACKGROUND),
                lightBackground = color(KEY_LIGHT_BACKGROUND),
                showMessageTimes = prefs.getBoolean(KEY_SHOW_TIMES, false),
                // Material You is this phone's wallpaper colours, which may have changed since.
                theme = OmniaMaterialYou.resolve(context, prefs.getString(KEY_THEME, null)?.let(OmniaVsCodeColors::fromJson)),
                mode = prefs.getString(KEY_MODE, null),
            )
            loaded = true
        }
    }

    /** When the settings were last changed (here, or on another device and synced here); 0 if never. */
    fun changedAt(context: Context): Long = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong(KEY_CHANGED_AT, 0)

    fun save(
        context: Context,
        newSettings: OmniaAppearanceSettings,
        changedAt: Long = System.currentTimeMillis(),
        fromRemote: Boolean = false,
    ) {
        // Material You synced from another device: this phone's own wallpaper colours.
        val settings = newSettings.copy(theme = OmniaMaterialYou.resolve(context, newSettings.theme))
        val editor = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
        with(editor) {
            putLong(KEY_CHANGED_AT, changedAt)
            fun putColor(key: String, color: Color?) {
                if (color == null) remove(key) else putInt(key, color.toArgb())
            }
            putColor(KEY_ACCENT, settings.accent)
            putColor(KEY_MY_BUBBLE, settings.myBubble)
            putColor(KEY_OTHER_BUBBLE, settings.otherBubble)
            putColor(KEY_DARK_BACKGROUND, settings.darkBackground)
            putColor(KEY_LIGHT_BACKGROUND, settings.lightBackground)
            putBoolean(KEY_SHOW_TIMES, settings.showMessageTimes)
            if (settings.theme == null) remove(KEY_THEME) else putString(KEY_THEME, settings.theme.toJson())
            if (settings.mode == null) remove(KEY_MODE) else putString(KEY_MODE, settings.mode)
        }
        editor.apply()
        loaded = true
        state.value = settings
        if (!fromRemote) _localChangedAt.value = changedAt
    }
}
