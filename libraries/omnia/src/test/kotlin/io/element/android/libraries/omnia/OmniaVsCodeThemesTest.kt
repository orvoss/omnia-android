/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.designsystem.theme.OmniaAppearanceSettings
import io.element.android.libraries.designsystem.theme.OmniaThemeRoles
import io.element.android.libraries.designsystem.theme.OmniaVsCodeColors
import io.element.android.libraries.htmlrenderer.api.ui.OmniaCodeHighlight
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class OmniaVsCodeThemesTest {
    /** Dracula's real theme file (2.25.1, from Open VSX; MIT, see DRACULA-LICENSE.txt): it has no `type`. */
    private val draculaJson = javaClass.getResource("/omnia-themes/dracula.json")!!.readText()

    private fun hex(color: Color) = with(OmniaVsCodeColors) { color.toVsCodeHex() }

    @Test
    fun `Dracula gives the main surfaces and text its colours`() {
        val theme = OmniaVsCodeThemes.parse(draculaJson)!!
        assertThat(theme.name).isEqualTo("Dracula")
        // No "type": dark from the background's luminance.
        assertThat(theme.isDark).isTrue()

        val colors = omniaSemanticColorsFromTheme(theme)
        assertThat(colors.isLight).isFalse()
        assertThat(hex(colors.bgCanvasDefault)).isEqualTo("#282A36")
        assertThat(hex(colors.bgCanvasDefaultLevel1)).isEqualTo("#21222C")
        assertThat(hex(colors.bgSubtlePrimary)).isEqualTo("#21222C")
        assertThat(hex(colors.bgSubtleSecondary)).isEqualTo("#282A36")
        assertThat(hex(colors.textPrimary)).isEqualTo("#F8F8F2")
        assertThat(hex(colors.iconPrimary)).isEqualTo("#F8F8F2")
        assertThat(hex(colors.textDisabled)).isEqualTo("#6272A4")
        assertThat(hex(colors.separatorPrimary)).isEqualTo("#BD93F9")
        assertThat(hex(colors.borderInteractivePrimary)).isEqualTo("#191A21")
        assertThat(hex(colors.bgActionPrimaryRest)).isEqualTo("#44475A")
        assertThat(hex(colors.textOnSolidPrimary)).isEqualTo("#F8F8F2")
        // Dracula's button is grey, so the accent is its first colourful one: the progress bar's pink.
        assertThat(hex(colors.bgAccentRest)).isEqualTo("#FF79C6")
        assertThat(hex(colors.textCriticalPrimary)).isEqualTo("#FF5555")
        assertThat(hex(colors.textWarningPrimary)).isEqualTo("#8BE9FD")
        // Translucent keys are drawn over the background.
        assertThat(hex(theme.roles.hover)).isEqualTo(hex(Color(0x7544475A).compositeOver(Color(0xFF282A36))))
    }

    @Test
    fun `Dracula's token colours are resolved for the highlighter`() {
        val tokens = OmniaVsCodeThemes.parse(draculaJson)!!.tokens.mapValues { hex(it.value) }
        assertThat(tokens).containsAtLeast(
            "comment", "#6272A4",
            "string", "#F1FA8C",
            "number", "#BD93F9",
            "constant", "#BD93F9",
            "keyword", "#FF79C6",
            "type", "#8BE9FD",
            "function", "#50FA7B",
        )
    }

    @Test
    fun `a selected theme is used in both modes`() {
        val theme = OmniaVsCodeThemes.parse(draculaJson)!!
        val colors = omniaSemanticColorsFor(OmniaAppearanceSettings(theme = theme))
        assertThat(colors.light).isEqualTo(colors.dark)
        assertThat(hex(colors.light.bgCanvasDefault)).isEqualTo("#282A36")
    }

    @Test
    fun `JSONC with comments and trailing commas is read`() {
        val theme = OmniaVsCodeThemes.parse(
            """
            // pydracula
            {
              "name": "pydracula", /* a comment */
              "type": "dark",
              "colors": {
                "editor.background": "#1e1f29", // trailing comma next
                "editor.foreground": "#fff",
                "textLink.foreground": "#8be9fdcc",
              },
              "tokenColors": [{"scope": ["comment", "punctuation.definition.comment"], "settings": {"foreground": "#6272a4"}},],
            }
            """.trimIndent()
        )!!
        assertThat(theme.name).isEqualTo("pydracula")
        assertThat(hex(theme.colors.getValue("editor.background"))).isEqualTo("#1E1F29")
        assertThat(hex(theme.colors.getValue("editor.foreground"))).isEqualTo("#FFFFFF")
        assertThat(hex(theme.colors.getValue("textLink.foreground"))).isEqualTo("#8BE9FDCC")
        assertThat(hex(theme.tokens.getValue("comment"))).isEqualTo("#6272A4")
    }

    @Test
    fun `a string with comment-like text is kept`() {
        assertThat(OmniaVsCodeThemes.stripJsonc("""{"a": "http://x/*y*/", "b": [1, 2,]}"""))
            .isEqualTo("""{"a": "http://x/*y*/", "b": [1, 2]}""")
    }

    @Test
    fun `a partial theme stays readable`() {
        // Only a light background: everything else falls back, and the text is dark.
        val theme = OmniaVsCodeThemes.parse("""{"name": "Bare", "colors": {"editor.background": "#fafafa"}}""")!!
        assertThat(theme.isDark).isFalse()
        val colors = omniaSemanticColorsFromTheme(theme)
        assertThat(hex(colors.bgCanvasDefault)).isEqualTo("#FAFAFA")
        assertThat(OmniaThemeRoles.contrast(colors.textPrimary, colors.bgCanvasDefault)).isAtLeast(4.5f)
        assertThat(OmniaThemeRoles.contrast(colors.textSecondary, colors.bgCanvasDefault)).isAtLeast(3f)

        // Unreadable text (dark grey on black) is replaced by the default.
        val bad = OmniaVsCodeThemes.parse("""{"name": "Bad", "type": "dark", "colors": {"editor.background": "#000000", "editor.foreground": "#111111"}}""")!!
        assertThat(OmniaThemeRoles.contrast(omniaSemanticColorsFromTheme(bad).textPrimary, Color.Black)).isAtLeast(4.5f)
    }

    @Test
    fun `a vsix lists its themes from package json`() {
        val vsix = zip(
            "extension/package.json" to """{"contributes": {"themes": [
                {"label": "Dracula Theme", "uiTheme": "vs-dark", "path": "./theme/dracula.json"},
                {"label": "Child", "uiTheme": "vs", "path": "./theme/child.json"}
            ]}}""",
            "extension/theme/dracula.json" to draculaJson,
            // Includes its parent: the parent's colours, with its own on top.
            "extension/theme/child.json" to """{"include": "./dracula.json", "colors": {"editor.background": "#ffffff"}}""",
            "extension/icon.png" to "not json",
        )
        val themes = OmniaThemeLibrary.read(vsix, "dracula.vsix")
        assertThat(themes.map { it.name }).containsExactly("Dracula Theme", "Child").inOrder()
        assertThat(themes[0].isDark).isTrue()
        assertThat(hex(themes[1].colors.getValue("editor.background"))).isEqualTo("#FFFFFF")
        assertThat(hex(themes[1].colors.getValue("editor.foreground"))).isEqualTo("#F8F8F2")
        // Dracula's file says nothing of its type; the child's own (missing) type comes from uiTheme "vs".
        assertThat(themes[1].isDark).isFalse()
    }

    @Test
    fun `a file that isn't a theme gives nothing`() {
        assertThat(OmniaThemeLibrary.read("not json".toByteArray(), "x.json")).isEmpty()
        assertThat(OmniaThemeLibrary.read(zip("a.txt" to "x"), "x.vsix")).isEmpty()
    }

    @Test
    fun `Dracula PyCharm comes with omnia in its design sheet's colours`() {
        val theme = OmniaBuiltInThemes.draculaPyCharm
        assertThat(theme.isDark).isTrue()
        assertThat(theme.colors.keys - OmniaVsCodeColors.KEYS.toSet()).isEmpty()

        val colors = omniaSemanticColorsFromTheme(theme)
        assertThat(hex(colors.bgCanvasDefault)).isEqualTo("#21222C")
        assertThat(hex(colors.textPrimary)).isEqualTo("#F8F8F2")
        assertThat(hex(colors.textSecondary)).isEqualTo("#97A3CB")
        assertThat(hex(colors.bgActionPrimaryRest)).isEqualTo("#BD93F9")
        assertThat(hex(colors.textOnSolidPrimary)).isEqualTo("#191A21")
        assertThat(hex(colors.textCriticalPrimary)).isEqualTo("#FF5555")
        assertThat(hex(theme.roles.accent)).isEqualTo("#BD93F9")
        assertThat(hex(theme.roles.otherBubble)).isEqualTo("#343746")
        // It syncs like an imported one.
        assertThat(OmniaVsCodeColors.fromJson(theme.toJson())).isEqualTo(theme)
    }

    @Test
    fun `T3 Code's themes have a light and a dark half and follow the app's mode`() {
        val themes = listOf(
            OmniaBuiltInThemes.t3Code, OmniaBuiltInThemes.t3Chat, OmniaBuiltInThemes.grove,
            OmniaBuiltInThemes.ocean, OmniaBuiltInThemes.ember, OmniaBuiltInThemes.iris,
        )
        assertThat(themes.map { it.name }).containsExactly("T3 Code", "T3 Chat", "Grove", "Ocean", "Ember", "Iris").inOrder()
        themes.forEach { theme ->
            assertThat(theme.isDark).isFalse()
            assertThat(theme.dark!!.isDark).isTrue()
            assertThat(theme.forMode(isDark = true)).isEqualTo(theme.dark)
            assertThat(theme.forMode(isDark = false)).isEqualTo(theme)
            assertThat(theme.colors.keys - OmniaVsCodeColors.KEYS.toSet()).isEmpty()
            assertThat(OmniaBuiltInThemes.isBuiltIn(theme)).isTrue()
            // Text reads on both halves' backgrounds.
            assertThat(OmniaThemeRoles.contrast(theme.roles.text, theme.roles.canvas)).isAtLeast(7f)
            assertThat(OmniaThemeRoles.contrast(theme.dark!!.roles.text, theme.dark!!.roles.canvas)).isAtLeast(7f)
            // Both halves sync, and the pair still reads as a light theme with a dark half.
            assertThat(OmniaVsCodeColors.fromJson(theme.toJson())).isEqualTo(theme)
        }
        val t3 = omniaSemanticColorsFor(OmniaAppearanceSettings(theme = OmniaBuiltInThemes.t3Code))
        assertThat(hex(t3.light.bgCanvasDefault)).isEqualTo("#FCFCFC")
        assertThat(hex(t3.light.bgActionPrimaryRest)).isEqualTo("#1B4ED8")
        assertThat(hex(t3.dark.bgCanvasDefault)).isEqualTo("#0A0A0A")
        assertThat(hex(t3.dark.bgActionPrimaryRest)).isEqualTo("#346BF1")
        assertThat(t3.light.isLight).isTrue()
        assertThat(t3.dark.isLight).isFalse()
    }

    @Test
    fun `the selected theme syncs`() {
        val theme = OmniaVsCodeThemes.parse(draculaJson)!!
        val content = AccountDataOmniaAppearanceSync.serialize(OmniaAppearanceSettings(theme = theme), changedAt = 5)
        val (settings, changedAt) = AccountDataOmniaAppearanceSync.parse(content)!!
        assertThat(changedAt).isEqualTo(5)
        assertThat(settings.theme).isEqualTo(theme)
        // Without one, there is no theme key.
        assertThat(AccountDataOmniaAppearanceSync.serialize(OmniaAppearanceSettings(), 1)).doesNotContain("theme")
    }

    @Test
    fun `colours in VS Code's forms are parsed`() {
        assertThat(OmniaVsCodeColors.parseVsCodeColor("#abc")).isEqualTo(Color(0xFFAABBCC))
        assertThat(OmniaVsCodeColors.parseVsCodeColor("#abc8")).isEqualTo(Color(0x88AABBCC))
        assertThat(OmniaVsCodeColors.parseVsCodeColor("#44475A75")).isEqualTo(Color(0x7544475A))
        assertThat(OmniaVsCodeColors.parseVsCodeColor("red")).isNull()
    }

    @Test
    fun `code is highlighted with the theme's token colours`() {
        val roles = OmniaVsCodeThemes.parse(draculaJson)!!.roles
        val text = OmniaCodeHighlight.highlight("val x = \"hi\" // note\nfoo(42)", "kotlin", roles.codeText)
        fun colourOf(part: String) = text.spanStyles.first { text.text.substring(it.start, it.end) == part }.item.color
        assertThat(hex(colourOf("val"))).isEqualTo("#FF79C6")
        assertThat(hex(colourOf("\"hi\""))).isEqualTo("#F1FA8C")
        assertThat(hex(colourOf("// note"))).isEqualTo("#6272A4")
        assertThat(hex(colourOf("foo"))).isEqualTo("#50FA7B")
        assertThat(hex(colourOf("42"))).isEqualTo("#BD93F9")
        // Untouched text keeps the code block's colour.
        assertThat(text.spanStyles.none { text.text.substring(it.start, it.end) == "x" }).isTrue()
    }

    private fun zip(vararg files: Pair<String, String>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            files.forEach { (name, text) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(text.toByteArray())
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }
}
