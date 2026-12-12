/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.designsystem.theme

import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.theme.Theme

/**
 * Omnia: the mode the selected VS Code theme forces (it has only one), or null to follow the app's setting (no theme, or
 * one with a light and a dark half).
 */
fun omniaForcedTheme(): Theme? = when (OmniaAppearance.current.theme?.takeUnless { it.hasBothModes }?.isDark) {
    true -> Theme.Dark
    false -> Theme.Light
    null -> null
}

/** Omnia: the selected theme's colours for the mode on screen, or null with omnia's own colours. */
@Composable
fun omniaThemeRoles(): OmniaThemeRoles? = OmniaAppearance.current.theme?.forMode(isDark = !ElementTheme.isLightTheme)?.roles

/** Omnia: with a VS Code theme, text selection uses its `editor.selectionBackground` and the handles its cursor colour. */
@Composable
fun OmniaThemeSelectionColors(content: @Composable () -> Unit) {
    val roles = omniaThemeRoles()
    if (roles == null) {
        content()
    } else {
        CompositionLocalProvider(
            LocalTextSelectionColors provides TextSelectionColors(handleColor = roles.cursor, backgroundColor = roles.textSelection),
            content = content,
        )
    }
}
