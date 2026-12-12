/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.designsystem.theme

import android.content.Context
import android.os.Build
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.ui.graphics.Color

/**
 * Omnia: T3 Code's "Material You" theme, the phone's wallpaper colours (Android 12+), light and dark, put on the VS Code
 * keys omnia reads. It's kept and synced like any theme, but each device builds it again from its own wallpaper
 * ([resolve], from [OmniaAppearance]).
 */
object OmniaMaterialYou {
    const val NAME = "Material You"

    fun isAvailable(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

    /** The theme from this phone's wallpaper, or null before Android 12. */
    fun theme(context: Context): OmniaVsCodeColors? {
        if (!isAvailable()) return null
        val light = dynamicLightColorScheme(context)
        val dark = dynamicDarkColorScheme(context)
        return OmniaVsCodeColors(
            name = NAME,
            isDark = false,
            colors = light.toVsCodeColors(),
            dark = OmniaVsCodeColors(name = NAME, isDark = true, colors = dark.toVsCodeColors()),
        )
    }

    /** [theme] rebuilt from this phone's wallpaper when it's Material You (synced from another device, or saved before a wallpaper change). */
    fun resolve(context: Context, theme: OmniaVsCodeColors?): OmniaVsCodeColors? =
        if (theme?.name == NAME) theme(context) ?: theme else theme

    private fun ColorScheme.toVsCodeColors(): Map<String, Color> = mapOf(
        "editor.background" to surface,
        "activityBar.background" to surfaceContainer,
        "panel.background" to surfaceContainer,
        "sideBar.background" to surfaceContainerLow,
        "editorWidget.background" to surfaceContainerHigh,
        "menu.background" to surfaceContainer,
        "input.background" to surfaceContainerHighest,
        "textCodeBlock.background" to surfaceContainerHigh,
        "terminal.background" to surfaceContainerHigh,
        "editor.foreground" to onSurface,
        "sideBar.foreground" to onSurface,
        "terminal.foreground" to onSurface,
        "descriptionForeground" to onSurfaceVariant,
        "input.placeholderForeground" to onSurfaceVariant,
        "textLink.foreground" to primary,
        "editorGroup.border" to outlineVariant,
        "panel.border" to outlineVariant,
        "sideBar.border" to outlineVariant,
        "input.border" to outline,
        "button.background" to primary,
        "button.foreground" to onPrimary,
        "badge.background" to primary,
        "badge.foreground" to onPrimary,
        "activityBarBadge.background" to primary,
        "activityBarBadge.foreground" to onPrimary,
        "progressBar.background" to primary,
        "list.activeSelectionBackground" to secondaryContainer,
        "list.inactiveSelectionBackground" to surfaceContainerHigh,
        "list.hoverBackground" to surfaceContainerHigh,
        "editor.selectionBackground" to primaryContainer,
        "terminal.selectionBackground" to primaryContainer,
        "scrollbarSlider.background" to outlineVariant,
        "editorCursor.foreground" to primary,
        "terminalCursor.foreground" to primary,
        "editorError.foreground" to error,
        "editor.findMatchBackground" to tertiaryContainer,
        "editor.findMatchForeground" to onTertiaryContainer,
        "editor.findMatchHighlightBackground" to secondaryContainer,
        "editor.findMatchHighlightForeground" to onSecondaryContainer,
    )
}
