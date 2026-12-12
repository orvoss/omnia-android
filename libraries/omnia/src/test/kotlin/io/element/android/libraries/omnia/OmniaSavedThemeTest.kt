/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.designsystem.theme.OmniaAppearanceSettings
import io.element.android.libraries.designsystem.theme.OmniaVsCodeColors
import org.junit.Test

class OmniaSavedThemeTest {
    private val picked = OmniaAppearanceSettings(
        accent = Color(0xFF22C55E),
        myBubble = Color(0xFF0EA5E9),
        otherBubble = Color(0xFF3A3A3C),
        darkBackground = Color(0xFF101826),
        lightBackground = Color(0xFFF5F3FF),
    )

    /** A one-mode light theme, to check that it takes the light background. */
    private val lightOneMode = OmniaVsCodeColors(
        name = "Paper",
        isDark = false,
        colors = mapOf(
            "editor.background" to Color(0xFFFFFFFF),
            "editor.foreground" to Color(0xFF222222),
            "button.background" to Color(0xFF3366CC),
        ),
        tokens = mapOf("keyword" to Color(0xFF0000AA)),
    )

    /**
     * What the screen shows, in the order omnia applies it: your bubble and others' as `ColorAliases` picks them (picked
     * colour, then the accent for yours, then the theme's), the canvas and accent from [omniaSemanticColorsFor].
     */
    private data class Shown(val myBubble: Int, val otherBubble: Int, val canvas: Int, val accent: Int)

    private fun shown(settings: OmniaAppearanceSettings, isDark: Boolean): Shown {
        val all = omniaSemanticColorsFor(settings)
        val colors = if (isDark) all.dark else all.light
        val theme = settings.theme?.forMode(isDark = !colors.isLight)
        val my = settings.myBubble ?: settings.accent ?: theme?.roles?.myBubble ?: OmniaSavedTheme.defaultMyBubble(!colors.isLight)
        val other = settings.otherBubble ?: theme?.roles?.otherBubble ?: OmniaSavedTheme.defaultOtherBubble(!colors.isLight)
        return Shown(my.toArgb(), other.toArgb(), colors.bgCanvasDefault.toArgb(), colors.bgAccentRest.toArgb())
    }

    /** Saved, then read back as another device would from the synced list. */
    private fun savedAndSynced(settings: OmniaAppearanceSettings, name: String): OmniaVsCodeColors {
        val saved = OmniaSavedTheme.of(settings, name)
        return OmniaSyncedThemes.parse(OmniaSyncedThemes.serialize(listOf(saved))).single()
    }

    private fun assertLooksTheSame(before: OmniaAppearanceSettings) {
        val saved = savedAndSynced(before, "Mine")
        assertThat(saved.name).isEqualTo("Mine")
        val after = OmniaSavedTheme.selecting(before, saved)
        assertThat(after.accent).isNull()
        assertThat(after.myBubble).isNull()
        assertThat(after.otherBubble).isNull()
        assertThat(after.darkBackground).isNull()
        assertThat(after.lightBackground).isNull()
        // A one-mode theme forces its mode; the others follow the app's.
        val modes = before.theme?.takeIf { !it.hasBothModes }?.let { listOf(it.isDark) } ?: listOf(false, true)
        for (isDark in modes) {
            assertThat(shown(after, isDark)).isEqualTo(shown(before, isDark))
        }
        before.theme?.let { base ->
            assertThat(saved.tokens).isEqualTo(base.tokens)
            assertThat(saved.isDark).isEqualTo(base.isDark)
            assertThat(saved.hasBothModes).isEqualTo(base.hasBothModes)
        }
    }

    @Test
    fun `a one-mode theme saved with the colours picked looks the same`() {
        assertLooksTheSame(picked.copy(theme = OmniaBuiltInThemes.draculaPyCharm))
        assertLooksTheSame(picked.copy(theme = lightOneMode))
        // A one-mode theme takes the background of its own mode.
        assertThat(savedAndSynced(picked.copy(theme = OmniaBuiltInThemes.draculaPyCharm), "x").colors["editor.background"])
            .isEqualTo(Color(0xFF101826))
        assertThat(savedAndSynced(picked.copy(theme = lightOneMode), "x").colors["editor.background"]).isEqualTo(Color(0xFFF5F3FF))
    }

    @Test
    fun `a theme with both halves saved with the colours picked looks the same`() {
        assertLooksTheSame(picked.copy(theme = OmniaBuiltInThemes.t3Code))
        val saved = savedAndSynced(picked.copy(theme = OmniaBuiltInThemes.t3Code), "x")
        assertThat(saved.colors["editor.background"]).isEqualTo(Color(0xFFF5F3FF))
        assertThat(saved.dark!!.colors["editor.background"]).isEqualTo(Color(0xFF101826))
    }

    @Test
    fun `omnia's own colours saved with the colours picked look the same`() {
        assertLooksTheSame(picked)
        val saved = savedAndSynced(picked, "x")
        assertThat(saved.hasBothModes).isTrue()
        assertThat(saved.isDark).isFalse()
        assertThat(saved.colors[OmniaVsCodeColors.OTHER_BUBBLE_KEY]).isEqualTo(Color(0xFF3A3A3C))
        assertThat(saved.colors["button.foreground"]).isEqualTo(Color.White)
        assertThat(saved.dark!!.colors["badge.background"]).isEqualTo(Color(0xFF22C55E))
    }

    @Test
    fun `some colours picked, or none, look the same too`() {
        assertLooksTheSame(OmniaAppearanceSettings(accent = Color(0xFF22C55E)))
        assertLooksTheSame(OmniaAppearanceSettings(darkBackground = Color(0xFF101826)))
        assertLooksTheSame(OmniaAppearanceSettings(theme = OmniaBuiltInThemes.t3Code, otherBubble = Color(0xFFEEEEEE)))
        assertLooksTheSame(OmniaAppearanceSettings(theme = OmniaBuiltInThemes.draculaPyCharm))
        assertLooksTheSame(OmniaAppearanceSettings(theme = lightOneMode, accent = Color(0xFFF59E0B)))
    }

    @Test
    fun `translucent colours keep their alpha, backgrounds are made opaque`() {
        val saved = OmniaSavedTheme.of(
            OmniaAppearanceSettings(theme = lightOneMode, myBubble = Color(0x800EA5E9), lightBackground = Color(0x80F5F3FF)),
            "x",
        )
        val json = saved.toJson()
        assertThat(json).contains("\"omnia.myBubble\":\"#0EA5E980\"")
        assertThat(json).contains("\"editor.background\":\"#F5F3FF\"")
    }

    @Test
    fun `needs something to save and a name that isn't a built-in theme's`() {
        assertThat(OmniaSavedTheme.hasThemeToSave(OmniaAppearanceSettings())).isFalse()
        assertThat(OmniaSavedTheme.hasThemeToSave(OmniaAppearanceSettings(showMessageTimes = true))).isFalse()
        assertThat(OmniaSavedTheme.hasThemeToSave(OmniaAppearanceSettings(accent = Color(0xFF22C55E)))).isTrue()
        assertThat(OmniaSavedTheme.hasThemeToSave(OmniaAppearanceSettings(theme = lightOneMode))).isTrue()
        assertThat(OmniaSavedTheme.nameProblem(" ")).isEqualTo(OmniaSavedThemeNameProblem.Blank)
        assertThat(OmniaSavedTheme.nameProblem("Ocean")).isEqualTo(OmniaSavedThemeNameProblem.BuiltIn)
        assertThat(OmniaSavedTheme.nameProblem(" Material You ")).isEqualTo(OmniaSavedThemeNameProblem.BuiltIn)
        assertThat(OmniaSavedTheme.nameProblem("Omnia")).isEqualTo(OmniaSavedThemeNameProblem.BuiltIn)
        assertThat(OmniaSavedTheme.nameProblem(" Ocean at night ")).isNull()
    }

    @Test
    fun `the name offered`() {
        val name = { settings: OmniaAppearanceSettings -> OmniaSavedTheme.defaultName(settings, "My colours") { "$it (my colours)" } }
        assertThat(name(OmniaAppearanceSettings())).isEqualTo("My colours")
        assertThat(name(OmniaAppearanceSettings(theme = OmniaBuiltInThemes.draculaPyCharm))).isEqualTo("Dracula PyCharm (my colours)")
    }

    @Test
    fun `saving replaces a listed theme of the same name`() {
        val listed = listOf(lightOneMode.copy(name = "Mine"), lightOneMode.copy(name = "Other"))
        val saved = OmniaSavedTheme.of(picked, "Mine")
        val result = OmniaSyncedThemes.withImported(listed, listOf(saved))!!
        assertThat(result.map { it.name }).containsExactly("Mine", "Other").inOrder()
        assertThat(result.first().hasBothModes).isTrue()
    }
}
