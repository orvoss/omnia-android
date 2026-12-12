/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.designsystem.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import io.element.android.compound.tokens.generated.compoundColorsDark
import io.element.android.compound.tokens.generated.compoundColorsLight
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/**
 * Omnia: a VS Code colour theme, reduced to the keys omnia reads ([KEYS]) and the colours of its code highlighter
 * ([tokens], by [OmniaCodeRole]). Made from a theme file by `OmniaVsCodeThemes` (libraries/omnia), kept in
 * [OmniaAppearanceSettings.theme] and synced in account data `appearance`'s `theme`. A theme has one mode ([isDark]),
 * which it forces on the app, unless it also has a [dark] half (T3 Code's own themes, Material You): then this is its
 * light half and the app's light/dark setting picks one ([forMode]). [roles] fills the keys a theme leaves out.
 */
@Immutable
data class OmniaVsCodeColors(
    val name: String,
    val isDark: Boolean,
    val colors: Map<String, Color>,
    val tokens: Map<String, Color> = emptyMap(),
    /** The dark half of a theme that has both modes (this one is then the light half), or null. */
    val dark: OmniaVsCodeColors? = null,
) {
    /** Whether the theme has a light and a dark half, so it follows the app's mode instead of forcing its own. */
    val hasBothModes: Boolean get() = dark != null

    /** The half for the dark ([isDark] true) or light mode; a one-mode theme is the same in both. */
    fun forMode(isDark: Boolean): OmniaVsCodeColors = if (isDark) dark ?: this else this

    /** The first of [keys] the theme has (it may be translucent). */
    fun color(vararg keys: String): Color? = keys.firstNotNullOfOrNull { colors[it] }

    /** omnia's colours worked out from the theme, with fallbacks for what it leaves out. */
    val roles: OmniaThemeRoles by lazy { OmniaThemeRoles.of(this) }

    fun toJson(): String = toJsonObject().toString()

    fun toJsonObject(): JsonObject = buildJsonObject {
        put("name", name)
        put("type", if (isDark) "dark" else "light")
        putJsonObject("colors") { colors.toSortedMap().forEach { (key, color) -> put(key, color.toVsCodeHex()) } }
        if (tokens.isNotEmpty()) putJsonObject("tokens") { tokens.toSortedMap().forEach { (key, color) -> put(key, color.toVsCodeHex()) } }
        dark?.let { put("dark", it.toJsonObject()) }
    }

    companion object {
        /**
         * Omnia's own keys in a theme's `colors` (omnia-server's ACCOUNT_DATA.md): the bubbles, which a theme saved from the
         * colours picked in Settings (on the desktop) keeps. Without them, your bubbles are the accent and other people's
         * the widget colour.
         */
        const val MY_BUBBLE_KEY = "omnia.myBubble"
        const val OTHER_BUBBLE_KEY = "omnia.otherBubble"

        /** The VS Code colour keys omnia reads (T3 Code's set). */
        val KEYS = listOf(
            "editor.background", "editorPane.background", "sideBar.background", "activityBar.background",
            "panel.background", "editorWidget.background", "menu.background", "quickInput.background",
            "dropdown.background", "input.background", "textCodeBlock.background", "terminal.background",
            "editor.foreground", "sideBar.foreground", "terminal.foreground", "input.placeholderForeground",
            "descriptionForeground", "textLink.foreground",
            "editorGroup.border", "sideBar.border", "panel.border", "input.border",
            "button.background", "button.foreground", "badge.background", "badge.foreground", "activityBarBadge.background",
            "activityBarBadge.foreground", "progressBar.background", "list.activeSelectionBackground",
            "list.inactiveSelectionBackground", "list.hoverBackground", "editor.selectionBackground",
            "terminal.selectionBackground", "scrollbarSlider.background", "editorCursor.foreground",
            "terminalCursor.foreground",
            "editorError.foreground", "editorWarning.foreground",
            "editor.findMatchBackground", "editor.findMatchForeground",
            "editor.findMatchHighlightBackground", "editor.findMatchHighlightForeground",
            MY_BUBBLE_KEY, OTHER_BUBBLE_KEY,
        )

        /** Reads [toJson]'s format (also the synced one); null if it isn't one. */
        fun fromJson(text: String): OmniaVsCodeColors? = runCatching { fromJsonObject(Json.parseToJsonElement(text).jsonObject) }.getOrNull()

        fun fromJsonObject(json: JsonObject): OmniaVsCodeColors? = runCatching {
            fun map(key: String): Map<String, Color> = (json[key] as? JsonObject).orEmpty().mapNotNull { (name, value) ->
                runCatching { value.jsonPrimitive.contentOrNull }.getOrNull()?.let(::parseVsCodeColor)?.let { name to it }
            }.toMap()
            val colors = map("colors")
            val type = runCatching { json["type"]?.jsonPrimitive?.contentOrNull }.getOrNull()
            OmniaVsCodeColors(
                name = runCatching { json["name"]?.jsonPrimitive?.contentOrNull }.getOrNull()?.takeIf { it.isNotBlank() } ?: return null,
                // A theme with both halves is its light half at the top.
                isDark = json["dark"] !is JsonObject &&
                    (isDarkType(type) ?: isDarkBackground(colors["editor.background"] ?: colors["editorPane.background"])),
                colors = colors,
                tokens = map("tokens"),
                dark = (json["dark"] as? JsonObject)?.let(::fromJsonObject)?.copy(isDark = true, dark = null),
            )
        }.getOrNull()

        /** VS Code's `type`: "dark"/"hc-black" are dark, "light"/"hc-light" light, anything else unknown. */
        fun isDarkType(type: String?): Boolean? = when (type?.lowercase()) {
            "dark", "hc-black", "vs-dark", "hc" -> true
            "light", "hc-light", "vs" -> false
            else -> null
        }

        /** Like T3 Code: a background darker than 0.18 relative luminance is a dark theme (no background: dark). */
        fun isDarkBackground(background: Color?): Boolean = background == null || background.compositeOver(Color.Black).luminance() < 0.18f

        /** `#rgb`, `#rgba`, `#rrggbb` or `#rrggbbaa` (VS Code's forms; alpha last) to a colour, or null. */
        fun parseVsCodeColor(text: String): Color? {
            val hex = text.trim().removePrefix("#")
            if (hex.any { it.digitToIntOrNull(16) == null }) return null
            val full = when (hex.length) {
                3, 4 -> hex.map { "$it$it" }.joinToString("")
                6, 8 -> hex
                else -> return null
            }
            val rgb = full.substring(0, 6).toLong(16)
            val alpha = if (full.length == 8) full.substring(6, 8).toLong(16) else 0xFF
            return Color(((alpha shl 24) or rgb).toInt())
        }

        fun Color.toVsCodeHex(): String {
            val argb = toArgb()
            val rgb = "#%06X".format(argb and 0xFFFFFF)
            val alpha = (argb ushr 24) and 0xFF
            return if (alpha == 0xFF) rgb else rgb + "%02X".format(alpha)
        }
    }
}

/** What the code highlighter colours, each from the theme's `tokenColors` (TextMate scopes in [scopes], best first). */
enum class OmniaCodeRole(val key: String, val scopes: List<String>) {
    Comment("comment", listOf("comment.line", "comment.block", "comment")),
    Text("string", listOf("string.quoted", "string")),
    Number("number", listOf("constant.numeric", "constant")),
    Constant("constant", listOf("constant.language", "constant")),
    Keyword("keyword", listOf("keyword.control", "keyword", "storage.type", "storage")),
    Type("type", listOf("entity.name.type", "support.type", "entity.name.class", "support.class", "storage.type")),
    Function("function", listOf("entity.name.function", "support.function", "meta.function-call")),
    Operator("operator", listOf("keyword.operator", "punctuation")),
    Plain("plain", emptyList()),
}

/**
 * omnia's colours from a VS Code theme. A key the theme leaves out is taken from a related one, then from Compound's
 * default for the theme's mode; text that would be hard to read on the background falls back to the default.
 */
@Immutable
data class OmniaThemeRoles(
    val canvas: Color,
    val sidebar: Color,
    val widget: Color,
    val input: Color,
    val panel: Color,
    val codeBackground: Color,
    val text: Color,
    val textSecondary: Color,
    val placeholder: Color,
    val link: Color,
    val border: Color,
    val inputBorder: Color,
    val accent: Color,
    val button: Color,
    val onButton: Color,
    val badge: Color,
    val selection: Color,
    val hover: Color,
    val textSelection: Color,
    val cursor: Color,
    val scrollbar: Color,
    val error: Color,
    val warning: Color,
    val findMatch: Color,
    val findMatchText: Color,
    val findHighlight: Color,
    val findHighlightText: Color,
    val myBubble: Color,
    val otherBubble: Color,
    val codeText: Map<OmniaCodeRole, Color>,
) {
    companion object {
        fun of(theme: OmniaVsCodeColors): OmniaThemeRoles {
            val base = if (theme.isDark) compoundColorsDark else compoundColorsLight
            fun opaque(under: Color, vararg keys: String) = theme.color(*keys)?.compositeOver(under)

            val canvas = opaque(base.bgCanvasDefault, "editor.background", "editorPane.background") ?: base.bgCanvasDefault
            val themeText = opaque(canvas, "editor.foreground", "sideBar.foreground", "terminal.foreground")
            val text = readable(themeText, canvas, base.textPrimary)
            val sidebar = opaque(canvas, "sideBar.background", "activityBar.background") ?: canvas
            val widget = opaque(canvas, "editorWidget.background", "menu.background", "quickInput.background", "dropdown.background")
                ?: lerp(canvas, text, 0.06f)
            val input = opaque(canvas, "input.background") ?: widget
            val panel = opaque(canvas, "panel.background") ?: sidebar
            val codeBackground = opaque(canvas, "textCodeBlock.background", "terminal.background") ?: input
            val textSecondary = readable(opaque(canvas, "descriptionForeground"), canvas, lerp(text, canvas, 0.3f))
            val placeholder = readable(opaque(input, "input.placeholderForeground"), input, lerp(text, input, 0.45f), minimum = 2f)
            val border = opaque(canvas, "editorGroup.border", "sideBar.border", "panel.border") ?: lerp(canvas, text, 0.14f)
            val inputBorder = opaque(canvas, "input.border", "editorGroup.border") ?: border
            val accent = accentOf(theme, canvas) ?: base.bgAccentRest
            val button = opaque(canvas, "button.background") ?: accent
            val onButton = readable(opaque(button, "button.foreground"), button, if (button.luminance() > 0.5f) Color.Black else Color.White)
            val badge = opaque(canvas, "activityBarBadge.background", "badge.background") ?: accent
            val selection = opaque(canvas, "list.activeSelectionBackground", "list.inactiveSelectionBackground")
                ?: accent.copy(alpha = 0.25f).compositeOver(canvas)
            val hover = opaque(canvas, "list.hoverBackground") ?: lerp(canvas, text, 0.06f)
            val textSelection = theme.color("editor.selectionBackground", "terminal.selectionBackground")
                ?.let { if (it.alpha > 0.6f) it.copy(alpha = 0.6f) else it } ?: accent.copy(alpha = 0.35f)
            val cursor = theme.color("editorCursor.foreground", "terminalCursor.foreground")?.copy(alpha = 1f) ?: accent
            val scrollbar = theme.color("scrollbarSlider.background") ?: text.copy(alpha = 0.3f)
            val error = readable(opaque(canvas, "editorError.foreground"), canvas, base.textCriticalPrimary)
            val warning = readable(opaque(canvas, "editorWarning.foreground"), canvas, base.textWarningPrimary)
            val findMatch = opaque(canvas, "editor.findMatchBackground") ?: accent.copy(alpha = 0.4f).compositeOver(canvas)
            val findHighlight = opaque(canvas, "editor.findMatchHighlightBackground") ?: accent.copy(alpha = 0.2f).compositeOver(canvas)
            val otherBubble = opaque(canvas, OmniaVsCodeColors.OTHER_BUBBLE_KEY)
                ?: widget.takeIf { contrast(it, canvas) >= 1.15f } ?: lerp(canvas, text, 0.12f)
            val codeText = OmniaCodeRole.entries.associateWith { role ->
                readable(theme.tokens[role.key]?.compositeOver(codeBackground), codeBackground, text, minimum = 2f)
            }
            return OmniaThemeRoles(
                canvas = canvas,
                sidebar = sidebar,
                widget = widget,
                input = input,
                panel = panel,
                codeBackground = codeBackground,
                text = text,
                textSecondary = textSecondary,
                placeholder = placeholder,
                link = readable(opaque(canvas, "textLink.foreground"), canvas, readable(accent, canvas, text)),
                border = border,
                inputBorder = inputBorder,
                accent = accent,
                button = button,
                onButton = onButton,
                badge = badge,
                selection = selection,
                hover = hover,
                textSelection = textSelection,
                cursor = cursor,
                scrollbar = scrollbar,
                error = error,
                warning = warning,
                findMatch = findMatch,
                findMatchText = readable(opaque(findMatch, "editor.findMatchForeground"), findMatch, text),
                findHighlight = findHighlight,
                findHighlightText = readable(opaque(findHighlight, "editor.findMatchHighlightForeground"), findHighlight, text),
                myBubble = opaque(canvas, OmniaVsCodeColors.MY_BUBBLE_KEY) ?: accent,
                otherBubble = otherBubble,
                codeText = codeText,
            )
        }

        /**
         * The accent: the first colourful one of the button, progress bar and badges (themes like Dracula give buttons a
         * grey, which would make links and badges grey), else the button's.
         */
        private fun accentOf(theme: OmniaVsCodeColors, canvas: Color): Color? {
            val candidates = listOf("button.background", "progressBar.background", "activityBarBadge.background", "badge.background", "textLink.foreground")
                .mapNotNull { theme.color(it)?.compositeOver(canvas) }
            return candidates.firstOrNull { it.saturation() >= 0.3f && contrast(it, canvas) >= 1.5f } ?: candidates.firstOrNull()
        }

        /** [color] if it reads well enough on [background], else whichever of it and [fallback] reads better. */
        fun readable(color: Color?, background: Color, fallback: Color, minimum: Float = 3f): Color {
            if (color == null) return fallback
            if (contrast(color, background) >= minimum) return color
            return if (contrast(fallback, background) > contrast(color, background)) fallback else color
        }

        /** WCAG contrast ratio, 1 to 21. */
        fun contrast(a: Color, b: Color): Float {
            val la = a.compositeOver(b).luminance()
            val lb = b.luminance()
            return (maxOf(la, lb) + 0.05f) / (minOf(la, lb) + 0.05f)
        }

        private fun Color.saturation(): Float {
            val max = maxOf(red, green, blue)
            val min = minOf(red, green, blue)
            return if (max == 0f) 0f else (max - min) / max
        }
    }
}
