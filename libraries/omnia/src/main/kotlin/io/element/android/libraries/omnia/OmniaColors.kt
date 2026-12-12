/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import io.element.android.compound.annotations.CoreColorToken
import io.element.android.compound.colors.SemanticColorsLightDark
import io.element.android.compound.tokens.generated.SemanticColors
import io.element.android.compound.tokens.generated.compoundColorsDark
import io.element.android.compound.tokens.generated.compoundColorsLight
import io.element.android.compound.tokens.generated.internal.DarkColorTokens
import io.element.android.compound.tokens.generated.internal.LightColorTokens
import io.element.android.libraries.designsystem.theme.OmniaAppearance
import io.element.android.libraries.designsystem.theme.OmniaAppearanceSettings
import io.element.android.libraries.designsystem.theme.OmniaThemeRoles
import io.element.android.libraries.designsystem.theme.OmniaVsCodeColors
import kotlinx.coroutines.flow.Flow

/**
 * Omnia's colours: Element's, with Element's green accent replaced by the purple of Omnia's icon, like Beeper's
 * single accent colour, and violet-tinted near-black surfaces in dark mode. Success colours (e.g. verified) stay green.
 */
/** Omnia's dark surfaces, darkest first, all of one violet-grey hue. */
private object OmniaDark {
    val canvas = Color(0xFF0B0B10)
    val lowest = Color(0xFF111117)
    val disabled = Color(0xFF16161D)
    val surface = Color(0xFF1B1B23)
    val raised = Color(0xFF24242D)
    val border = Color(0xFF2F2F39)
    val borderStrong = Color(0xFF3A3A45)
}

@OptIn(CoreColorToken::class)
val omniaSemanticColors = SemanticColorsLightDark(
    light = compoundColorsLight.copy(
        bgAccentHovered = LightColorTokens.colorPurple1000,
        bgAccentPressed = LightColorTokens.colorPurple1100,
        bgAccentRest = LightColorTokens.colorPurple900,
        bgAccentSelected = LightColorTokens.colorAlphaPurple300,
        bgAccentSubtle = LightColorTokens.colorPurple200,
        bgBadgeAccent = LightColorTokens.colorPurple400,
        borderAccentPrimary = LightColorTokens.colorPurple900,
        borderAccentSubtle = LightColorTokens.colorPurple700,
        gradientActionStop1 = LightColorTokens.colorPurple500,
        gradientActionStop2 = LightColorTokens.colorPurple700,
        gradientActionStop3 = LightColorTokens.colorPurple900,
        gradientActionStop4 = LightColorTokens.colorPurple1100,
        gradientSubtleStop1 = LightColorTokens.colorAlphaPurple500,
        gradientSubtleStop2 = LightColorTokens.colorAlphaPurple400,
        gradientSubtleStop3 = LightColorTokens.colorAlphaPurple300,
        gradientSubtleStop4 = LightColorTokens.colorAlphaPurple200,
        gradientSubtleStop5 = LightColorTokens.colorAlphaPurple100,
        iconAccentPrimary = LightColorTokens.colorPurple900,
        iconAccentTertiary = LightColorTokens.colorPurple800,
        textActionAccent = LightColorTokens.colorPurple900,
        textBadgeAccent = LightColorTokens.colorPurple1100,
    ),
    dark = compoundColorsDark.copy(
        // A near-black with a slight violet tint, and surfaces of the same hue, so the greys match the accent (pure
        // black with Element's blue-grey surfaces looked flat).
        bgCanvasDefault = OmniaDark.canvas,
        bgCanvasDefaultLevel1 = OmniaDark.surface,
        bgCanvasDisabled = OmniaDark.disabled,
        bgSubtlePrimary = OmniaDark.raised,
        bgSubtleSecondary = OmniaDark.surface,
        bgSubtleSecondaryLevel0 = OmniaDark.canvas,
        bgSubtleTertiary = OmniaDark.lowest,
        bgActionSecondaryRest = OmniaDark.canvas,
        bgActionTertiaryRest = OmniaDark.canvas,
        bgActionTertiaryHovered = OmniaDark.surface,
        bgActionTertiarySelected = OmniaDark.raised,
        borderDisabled = OmniaDark.border,
        borderInteractiveSecondary = OmniaDark.borderStrong,
        bgAccentHovered = DarkColorTokens.colorPurple1000,
        bgAccentPressed = DarkColorTokens.colorPurple1100,
        bgAccentRest = DarkColorTokens.colorPurple900,
        bgAccentSelected = DarkColorTokens.colorAlphaPurple300,
        bgAccentSubtle = DarkColorTokens.colorPurple200,
        bgBadgeAccent = DarkColorTokens.colorPurple400,
        borderAccentPrimary = DarkColorTokens.colorPurple900,
        borderAccentSubtle = DarkColorTokens.colorPurple700,
        gradientActionStop1 = DarkColorTokens.colorPurple1100,
        gradientActionStop2 = DarkColorTokens.colorPurple900,
        gradientActionStop3 = DarkColorTokens.colorPurple700,
        gradientActionStop4 = DarkColorTokens.colorPurple500,
        gradientSubtleStop1 = DarkColorTokens.colorAlphaPurple500,
        gradientSubtleStop2 = DarkColorTokens.colorAlphaPurple400,
        gradientSubtleStop3 = DarkColorTokens.colorAlphaPurple300,
        gradientSubtleStop4 = DarkColorTokens.colorAlphaPurple200,
        gradientSubtleStop5 = DarkColorTokens.colorAlphaPurple100,
        iconAccentPrimary = DarkColorTokens.colorPurple900,
        iconAccentTertiary = DarkColorTokens.colorPurple800,
        textActionAccent = DarkColorTokens.colorPurple900,
        textBadgeAccent = DarkColorTokens.colorPurple1100,
    ),
)

/**
 * Omnia's colours with what the owner picked in Settings ([OmniaAppearance]): the accent's shades are made from the one
 * colour, and the backgrounds replace the canvas.
 */
fun omniaSemanticColorsFor(settings: OmniaAppearanceSettings): SemanticColorsLightDark {
    val accent = settings.accent
    settings.theme?.let { theme ->
        fun colorsOf(half: OmniaVsCodeColors): SemanticColors {
            var colors = omniaSemanticColorsFromTheme(half)
            if (accent != null) colors = colors.withAccent(accent, isLight = colors.isLight)
            (if (half.isDark) settings.darkBackground else settings.lightBackground)?.let { colors = colors.copy(bgCanvasDefault = it) }
            return colors
        }
        // A theme with both halves follows the app's mode; one with one mode forces it (`omniaForcedTheme`), so both slots get it.
        theme.dark?.let { dark -> return SemanticColorsLightDark(light = colorsOf(theme), dark = colorsOf(dark)) }
        val colors = colorsOf(theme)
        return SemanticColorsLightDark(light = colors, dark = colors)
    }
    var light = omniaSemanticColors.light
    var dark = omniaSemanticColors.dark
    if (accent != null) {
        light = light.withAccent(accent, isLight = true)
        dark = dark.withAccent(accent, isLight = false)
    }
    settings.lightBackground?.let { light = light.copy(bgCanvasDefault = it) }
    settings.darkBackground?.let { dark = dark.copy(bgCanvasDefault = it) }
    return SemanticColorsLightDark(light = light, dark = dark)
}

/** [omniaSemanticColorsFor] the current settings, again whenever they change. */
fun omniaSemanticColorsFlow(): Flow<SemanticColorsLightDark> = snapshotFlow { omniaSemanticColorsFor(OmniaAppearance.current) }

/**
 * A VS Code colour theme as omnia's tokens (the keys it reads and their fallbacks are in [OmniaThemeRoles]): its
 * editor background is the canvas, side bar and widgets the raised surfaces, the editor's text the text, borders the
 * separators, buttons the primary actions, its colourful accent omnia's accent, and the error and warning colours the
 * critical and warning tokens. Success, info and the decorative (avatar) colours stay omnia's.
 */
fun omniaSemanticColorsFromTheme(theme: OmniaVsCodeColors): SemanticColors {
    val r = theme.roles
    val isLight = !theme.isDark
    val base = (if (isLight) omniaSemanticColors.light else omniaSemanticColors.dark).withAccent(r.accent, isLight)
    fun mix(a: Color, b: Color, amount: Float) = lerp(a, b, amount)
    val textTertiary = mix(r.text, r.canvas, 0.45f)
    val disabled = mix(r.text, r.canvas, 0.6f)
    return base.copy(
        bgCanvasDefault = r.canvas,
        bgCanvasDefaultLevel1 = r.sidebar,
        bgCanvasDisabled = mix(r.canvas, r.text, 0.04f),
        bgSubtlePrimary = r.widget,
        bgSubtleSecondary = r.input,
        bgSubtleSecondaryLevel0 = r.sidebar,
        bgSubtleTertiary = r.panel.takeIf { it != r.canvas } ?: mix(r.canvas, r.text, 0.08f),
        bgActionPrimaryRest = r.button,
        bgActionPrimaryHovered = mix(r.button, r.onButton, 0.1f),
        bgActionPrimaryPressed = mix(r.button, r.onButton, 0.2f),
        bgActionPrimaryDisabled = disabled,
        bgActionSecondaryRest = r.canvas,
        bgActionSecondaryHovered = r.hover,
        bgActionSecondaryPressed = r.selection,
        bgActionTertiaryRest = r.canvas,
        bgActionTertiaryHovered = r.hover,
        bgActionTertiarySelected = r.selection,
        bgAccentSelected = r.selection,
        bgBadgeAccent = r.badge,
        bgBadgeDefault = r.widget,
        bgCriticalPrimary = r.error,
        bgCriticalHovered = mix(r.error, r.canvas, 0.15f),
        bgCriticalSubtle = mix(r.error, r.canvas, 0.85f),
        bgCriticalSubtleHovered = mix(r.error, r.canvas, 0.75f),
        borderCriticalPrimary = r.error,
        borderCriticalHovered = mix(r.error, r.canvas, 0.15f),
        borderCriticalSubtle = mix(r.error, r.canvas, 0.6f),
        borderDisabled = mix(r.border, r.canvas, 0.5f),
        borderFocused = r.cursor,
        borderInteractivePrimary = r.inputBorder,
        borderInteractiveSecondary = r.border,
        borderInteractiveHovered = mix(r.inputBorder, r.text, 0.3f),
        separatorPrimary = r.border,
        separatorSecondary = mix(r.border, r.canvas, 0.4f),
        textPrimary = r.text,
        textSecondary = r.textSecondary,
        textDisabled = r.placeholder,
        textActionPrimary = r.text,
        textActionAccent = r.link,
        textLinkExternal = r.link,
        textOnSolidPrimary = r.onButton,
        textCriticalPrimary = r.error,
        textWarningPrimary = r.warning,
        iconPrimary = r.text,
        iconPrimaryAlpha = r.text.copy(alpha = 0.9f),
        iconSecondary = r.textSecondary,
        iconSecondaryAlpha = r.textSecondary.copy(alpha = 0.9f),
        iconTertiary = textTertiary,
        iconTertiaryAlpha = textTertiary.copy(alpha = 0.9f),
        iconQuaternary = r.placeholder,
        iconQuaternaryAlpha = r.placeholder.copy(alpha = 0.9f),
        iconDisabled = disabled,
        iconOnSolidPrimary = r.onButton,
        iconCriticalPrimary = r.error,
        iconWarningPrimary = r.warning,
        isLight = isLight,
    )
}

/** These colours with [accent] and its shades as the accent (also a themed chat's, `OmniaChatThemed`). */
fun SemanticColors.withAccent(accent: Color, isLight: Boolean): SemanticColors {
    // Towards the background for subtle shades, away from it for pressed ones.
    val canvas = if (isLight) Color.White else Color.Black
    val strong = if (isLight) Color.Black else Color.White
    fun towardsCanvas(amount: Float) = lerp(accent, canvas, amount)
    fun stronger(amount: Float) = lerp(accent, strong, amount)
    return copy(
        bgAccentHovered = stronger(0.1f),
        bgAccentPressed = stronger(0.2f),
        bgAccentRest = accent,
        bgAccentSelected = accent.copy(alpha = 0.25f),
        bgAccentSubtle = towardsCanvas(0.85f),
        bgBadgeAccent = towardsCanvas(0.6f),
        borderAccentPrimary = accent,
        borderAccentSubtle = towardsCanvas(0.4f),
        gradientActionStop1 = towardsCanvas(0.4f),
        gradientActionStop2 = towardsCanvas(0.2f),
        gradientActionStop3 = accent,
        gradientActionStop4 = stronger(0.2f),
        gradientSubtleStop1 = accent.copy(alpha = 0.5f),
        gradientSubtleStop2 = accent.copy(alpha = 0.4f),
        gradientSubtleStop3 = accent.copy(alpha = 0.3f),
        gradientSubtleStop4 = accent.copy(alpha = 0.2f),
        gradientSubtleStop5 = accent.copy(alpha = 0.1f),
        iconAccentPrimary = accent,
        iconAccentTertiary = towardsCanvas(0.2f),
        textActionAccent = accent,
        textBadgeAccent = stronger(0.3f),
    )
}

/**
 * The colours to use inside a message bubble of colour [bubble] (your own are purple by default, see
 * `messageFromMeBackground`): white text and icons on a dark bubble, black on a light one.
 */
fun SemanticColors.onOmniaBubbleColors(bubble: Color): SemanticColors {
    val content = if (bubble.luminance() > 0.5f) Color.Black else Color.White
    val secondary = content.copy(alpha = 0.75f)
    val subtle = content.copy(alpha = 0.18f)
    return copy(
        textPrimary = content,
        textSecondary = secondary,
        textLinkExternal = content,
        textActionPrimary = content,
        textActionAccent = content,
        iconPrimary = content,
        iconSecondary = secondary,
        iconTertiary = secondary,
        iconQuaternary = secondary,
        iconAccentPrimary = content,
        iconAccentTertiary = content,
        bgSubtlePrimary = subtle,
        bgSubtleSecondary = subtle,
        bgCanvasDefault = Color.Black.copy(alpha = 0.18f),
        borderInteractivePrimary = secondary,
        borderInteractiveSecondary = subtle,
    )
}

/** Whether text in the theme's colours would be hard to read on [bubble] (a light bubble in dark mode, or the reverse). */
fun SemanticColors.needsOmniaBubbleContrast(bubble: Color): Boolean = (bubble.luminance() > 0.5f) != isLight
