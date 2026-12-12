/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import io.element.android.compound.annotations.CoreColorToken
import io.element.android.compound.tokens.generated.internal.DarkColorTokens
import io.element.android.compound.tokens.generated.internal.LightColorTokens
import io.element.android.libraries.designsystem.theme.OmniaAppearanceSettings
import io.element.android.libraries.designsystem.theme.OmniaMaterialYou
import io.element.android.libraries.designsystem.theme.OmniaVsCodeColors

/** Why a name can't be a saved theme's ([OmniaSavedTheme.nameProblem]). */
enum class OmniaSavedThemeNameProblem { Blank, BuiltIn }

/**
 * Omnia: "Save as a new theme…" (Settings → Colours and chat style), like the desktop's (omnia-server's ACCOUNT_DATA.md,
 * `themes`): the selected theme, or omnia's own colours as a theme with a light and a dark half, with the colours picked
 * in Settings written into it, so that selecting it with no colours picked looks the same. It's added to the synced list
 * ([OmniaSyncedThemes]) like an import.
 *
 * Material You can be the base: the saved theme is a snapshot of this phone's wallpaper colours under the new name, so
 * it's no longer rebuilt from each device's wallpaper ([OmniaMaterialYou.resolve] only rebuilds the theme of that name).
 */
object OmniaSavedTheme {
    private const val MY_BUBBLE = OmniaVsCodeColors.MY_BUBBLE_KEY
    private const val OTHER_BUBBLE = OmniaVsCodeColors.OTHER_BUBBLE_KEY
    private val ACCENT_KEYS = listOf("button.background", "progressBar.background", "badge.background", "activityBarBadge.background")
    private val ON_ACCENT_KEYS = listOf("button.foreground", "badge.foreground", "activityBarBadge.foreground")

    /** Whether there's anything to save: a theme selected or a colour picked. */
    fun hasThemeToSave(settings: OmniaAppearanceSettings): Boolean = with(settings) {
        theme != null || accent != null || myBubble != null || otherBubble != null || darkBackground != null || lightBackground != null
    }

    /** Why [name] can't be a saved theme's name (blank, "omnia", or a theme that comes with omnia's), or null if it can. */
    fun nameProblem(name: String): OmniaSavedThemeNameProblem? {
        val trimmed = name.trim()
        return when {
            trimmed.isEmpty() -> OmniaSavedThemeNameProblem.Blank
            trimmed.equals("omnia", ignoreCase = true) -> OmniaSavedThemeNameProblem.BuiltIn
            OmniaBuiltInThemes.isBuiltIn(OmniaVsCodeColors(name = trimmed, isDark = false, colors = emptyMap())) -> OmniaSavedThemeNameProblem.BuiltIn
            else -> null
        }
    }

    /**
     * The theme to save as [name]: [OmniaAppearanceSettings.theme] (or omnia's own colours) with the picked colours in.
     * The accent goes on the button, progress bar and badges (their text black or white, whichever reads), each mode's
     * background on its half's `editor.background` (a one-mode theme takes the one for its own mode) and the bubbles on
     * omnia's own keys; `tokens` are kept.
     *
     * Unlike the desktop, the phone fills omnia's own colours that weren't picked when saving them (each mode's
     * background, the accent and both bubbles), as a theme without them would get Compound's defaults (a green accent,
     * a black canvas) here. A picked accent with no picked bubble also goes on `omnia.myBubble`, as your bubble showed
     * the accent (a theme's accent role could pick another of its colours if the accent is grey).
     */
    @OptIn(CoreColorToken::class)
    fun of(settings: OmniaAppearanceSettings, name: String): OmniaVsCodeColors {
        val isOwn = settings.theme == null
        val base = settings.theme ?: OmniaVsCodeColors(
            name = name,
            isDark = false,
            colors = emptyMap(),
            dark = OmniaVsCodeColors(name = name, isDark = true, colors = emptyMap()),
        )

        fun half(half: OmniaVsCodeColors): OmniaVsCodeColors {
            val colors = half.colors.toMutableMap()
            val isDark = half.isDark
            val accent = settings.accent ?: if (isOwn) (if (isDark) omniaSemanticColors.dark else omniaSemanticColors.light).bgAccentRest else null
            if (accent != null) {
                val on = if (accent.copy(alpha = 1f).luminance() > 0.5f) Color.Black else Color.White
                ACCENT_KEYS.forEach { colors[it] = accent }
                ON_ACCENT_KEYS.forEach { colors[it] = on }
            }
            val myBubble = settings.myBubble ?: settings.accent ?: if (isOwn) defaultMyBubble(isDark) else null
            myBubble?.let { colors[MY_BUBBLE] = it }
            val otherBubble = settings.otherBubble ?: if (isOwn) defaultOtherBubble(isDark) else null
            otherBubble?.let { colors[OTHER_BUBBLE] = it }
            val background = (if (isDark) settings.darkBackground else settings.lightBackground)
                ?: if (isOwn) (if (isDark) omniaSemanticColors.dark else omniaSemanticColors.light).bgCanvasDefault else null
            background?.let { colors["editor.background"] = it.copy(alpha = 1f) }
            return half.copy(name = name, colors = colors, dark = null)
        }
        return half(base).copy(dark = base.dark?.let(::half))
    }

    /** Your own bubble with nothing picked and no theme (`messageFromMeBackground`'s default, designsystem's ColorAliases). */
    @OptIn(CoreColorToken::class)
    fun defaultMyBubble(isDark: Boolean): Color = if (isDark) DarkColorTokens.colorPurple800 else LightColorTokens.colorPurple900

    /** Others' bubble with nothing picked and no theme (`messageFromOtherBackground`'s default). */
    @OptIn(CoreColorToken::class)
    fun defaultOtherBubble(isDark: Boolean): Color = if (isDark) Color(0xFF25252F) else LightColorTokens.colorGray300

    /** The name offered: "<theme> (my colours)", or "My colours" on omnia's own. */
    fun defaultName(settings: OmniaAppearanceSettings, myColours: String, themeWithMyColours: (String) -> String): String =
        settings.theme?.name?.trim()?.takeIf { it.isNotEmpty() }?.let(themeWithMyColours) ?: myColours

    /** The settings once [saved] is saved: it's selected and the picked colours are cleared, so nothing changes on screen. */
    fun selecting(settings: OmniaAppearanceSettings, saved: OmniaVsCodeColors): OmniaAppearanceSettings = settings.copy(
        theme = saved,
        accent = null,
        myBubble = null,
        otherBubble = null,
        darkBackground = null,
        lightBackground = null,
    )
}
