/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import android.content.Context
import androidx.compose.ui.graphics.Color
import io.element.android.libraries.designsystem.theme.OmniaCodeRole
import io.element.android.libraries.designsystem.theme.OmniaVsCodeColors
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import timber.log.Timber
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.util.zip.ZipInputStream

/**
 * Omnia: reads VS Code colour themes (the format T3 Code uses): a theme's `.json` (JSONC: comments and trailing commas
 * are fine) or an extension's `.vsix` (a zip; `extension/package.json`'s `contributes.themes[].path` lists its themes).
 * The theme is reduced to [OmniaVsCodeColors]: the colour keys omnia reads, and its `tokenColors` resolved for the code
 * highlighter's roles.
 */
object OmniaVsCodeThemes {
    private val json = Json {
        isLenient = true
        ignoreUnknownKeys = true
    }

    /** The largest theme file or `.vsix` read. */
    const val MAX_BYTES = 20 * 1024 * 1024

    /**
     * Reads a theme file. [fallbackName] names a theme without a `name`; [uiTheme] is the extension's `uiTheme` (used
     * when the theme has no `type`); [include] reads a file the theme `include`s (by its path relative to the theme).
     */
    fun parse(
        text: String,
        fallbackName: String = "Theme",
        uiTheme: String? = null,
        include: (String) -> String? = { null },
    ): OmniaVsCodeColors? {
        val root = parseJsonc(text) as? JsonObject ?: return null
        val merged = withIncludes(root, include, depth = 0)
        val allColors = (merged["colors"] as? JsonObject).orEmpty().mapNotNull { (key, value) ->
            value.stringOrNull()?.let(OmniaVsCodeColors::parseVsCodeColor)?.let { key to it }
        }.toMap()
        val colors = allColors.filterKeys { it in OmniaVsCodeColors.KEYS }
        val name = (merged["displayName"] ?: merged["name"])?.stringOrNull()?.takeIf { it.isNotBlank() } ?: fallbackName
        val type = merged["type"]?.stringOrNull()
        val isDark = OmniaVsCodeColors.isDarkType(type)
            ?: OmniaVsCodeColors.isDarkType(uiTheme)
            ?: OmniaVsCodeColors.isDarkBackground(colors["editor.background"] ?: colors["editorPane.background"])
        // tokenColors may also be the path of a JSON file holding them (a .tmTheme can't be read).
        val tokenColors = merged["tokenColors"].let { element ->
            val path = element?.stringOrNull() ?: return@let element
            when (val file = include(path)?.let(::parseJsonc)) {
                is JsonArray -> file
                is JsonObject -> file["tokenColors"] ?: file["settings"]
                else -> null
            }
        }
        val rules = tokenRules(tokenColors)
        return OmniaVsCodeColors(name = name, isDark = isDark, colors = colors, tokens = tokenColors(rules))
    }

    /** The themes in a `.vsix`, by their label; empty if it has none (or isn't one). */
    fun readVsix(input: InputStream): List<OmniaVsCodeColors> {
        val files = mutableMapOf<String, String>()
        var total = 0L
        ZipInputStream(input).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                val path = entry.name.replace('\\', '/')
                // Only the JSON files: a theme, its includes, package.json (and package.nls.json for labels).
                if (entry.isDirectory || !path.endsWith(".json", ignoreCase = true)) continue
                val bytes = zip.readLimited(MAX_BYTES - total) ?: break
                total += bytes.size
                files[normalise(path)] = bytes.decodeToString()
            }
        }
        val manifest = files["extension/package.json"]?.let(::parseJsonc) as? JsonObject ?: return emptyList()
        val nls = files["extension/package.nls.json"]?.let(::parseJsonc) as? JsonObject
        val themes = ((manifest["contributes"] as? JsonObject)?.get("themes") as? JsonArray).orEmpty()
        return themes.mapNotNull { element ->
            val theme = element as? JsonObject ?: return@mapNotNull null
            val path = theme["path"]?.stringOrNull() ?: return@mapNotNull null
            val file = normalise("extension/$path")
            val text = files[file] ?: return@mapNotNull null
            val label = theme["label"]?.stringOrNull()?.let { label ->
                // "%key%" labels are in package.nls.json.
                if (label.startsWith("%") && label.endsWith("%")) nls?.get(label.trim('%'))?.stringOrNull() ?: label.trim('%') else label
            }
            val parsed = parse(
                text = text,
                fallbackName = label ?: file.substringAfterLast('/').removeSuffix(".json"),
                uiTheme = theme["uiTheme"]?.stringOrNull(),
                include = { relative -> files[normalise(file.substringBeforeLast('/') + "/" + relative)] },
            ) ?: return@mapNotNull null
            // The extension's label is what VS Code shows; the file's name is often a family name ("Dracula").
            if (label != null) parsed.copy(name = label) else parsed
        }
    }

    /** Parses JSON with comments and trailing commas (VS Code's JSONC); null if it still isn't JSON. */
    fun parseJsonc(text: String): JsonElement? = runCatching { json.parseToJsonElement(stripJsonc(text)) }
        .onFailure { Timber.w("Not a JSON theme file") }
        .getOrNull()

    /** [text] without `//` and `/* */` comments, and without commas before `}` or `]`, leaving strings alone. */
    fun stripJsonc(text: String): String {
        val out = StringBuilder(text.length)
        var i = 0
        var inString = false
        while (i < text.length) {
            val c = text[i]
            if (inString) {
                out.append(c)
                if (c == '\\' && i + 1 < text.length) {
                    out.append(text[i + 1])
                    i += 2
                    continue
                }
                if (c == '"') inString = false
                i++
                continue
            }
            when {
                c == '"' -> {
                    inString = true
                    out.append(c)
                    i++
                }
                c == '/' && text.getOrNull(i + 1) == '/' -> {
                    while (i < text.length && text[i] != '\n') i++
                }
                c == '/' && text.getOrNull(i + 1) == '*' -> {
                    val end = text.indexOf("*/", i + 2)
                    i = if (end < 0) text.length else end + 2
                }
                c == ',' -> {
                    // A trailing comma: the next thing that isn't space or a comment closes the object or array.
                    var j = i + 1
                    while (j < text.length) {
                        when {
                            text[j].isWhitespace() -> j++
                            text[j] == '/' && text.getOrNull(j + 1) == '/' -> while (j < text.length && text[j] != '\n') j++
                            text[j] == '/' && text.getOrNull(j + 1) == '*' -> {
                                val end = text.indexOf("*/", j + 2)
                                j = if (end < 0) text.length else end + 2
                            }
                            else -> break
                        }
                    }
                    if (text.getOrNull(j) != '}' && text.getOrNull(j) != ']') out.append(c)
                    i++
                }
                else -> {
                    out.append(c)
                    i++
                }
            }
        }
        return out.toString()
    }

    /** A TextMate rule of `tokenColors`: the scope selectors it applies to and its foreground. */
    data class TokenRule(val scopes: List<String>, val foreground: Color)

    fun tokenRules(element: JsonElement?): List<TokenRule> = (element as? JsonArray).orEmpty().mapNotNull { item ->
        val rule = item as? JsonObject ?: return@mapNotNull null
        val foreground = (rule["settings"] as? JsonObject)?.get("foreground")?.stringOrNull()
            ?.let(OmniaVsCodeColors::parseVsCodeColor) ?: return@mapNotNull null
        val scopes = when (val scope = rule["scope"]) {
            null -> listOf("")
            is JsonArray -> scope.mapNotNull { it.stringOrNull() }
            else -> scope.stringOrNull()?.split(',').orEmpty()
        }.map { it.trim() }
        TokenRule(scopes, foreground)
    }

    /**
     * The colour of each highlighter role: for each of its scopes (best first), the rule whose selector matches it most
     * specifically (`string` matches `string.quoted`; a later rule wins a tie, as in TextMate). Only single-scope
     * selectors count: a highlighter without a grammar has no parent scopes for `source.python string` to match.
     */
    fun tokenColors(rules: List<TokenRule>): Map<String, Color> {
        val result = mutableMapOf<String, Color>()
        rules.lastOrNull { "" in it.scopes }?.let { result[OmniaCodeRole.Plain.key] = it.foreground }
        for (role in OmniaCodeRole.entries) {
            for (scope in role.scopes) {
                var best: Color? = null
                var bestLength = -1
                for (rule in rules) {
                    for (selector in rule.scopes) {
                        if (selector.isEmpty() || ' ' in selector) continue
                        val matches = scope == selector || scope.startsWith("$selector.")
                        if (matches && selector.length >= bestLength) {
                            best = rule.foreground
                            bestLength = selector.length
                        }
                    }
                }
                if (best != null) {
                    result[role.key] = best
                    break
                }
            }
        }
        return result
    }

    private fun withIncludes(root: JsonObject, include: (String) -> String?, depth: Int): JsonObject {
        val path = root["include"]?.stringOrNull() ?: return root
        if (depth > 4) return root
        val parent = include(path)?.let(::parseJsonc) as? JsonObject ?: return root
        val base = withIncludes(parent, include, depth + 1)
        // The theme's colours over its parent's; its token rules after its parent's, so they win.
        val colors = JsonObject((base["colors"] as? JsonObject).orEmpty() + (root["colors"] as? JsonObject).orEmpty())
        val tokens = JsonArray((base["tokenColors"] as? JsonArray).orEmpty() + (root["tokenColors"] as? JsonArray).orEmpty())
        return JsonObject(base + root + mapOf("colors" to colors, "tokenColors" to tokens))
    }

    private fun normalise(path: String): String {
        val parts = ArrayDeque<String>()
        path.split('/').forEach { part ->
            when (part) {
                "", "." -> Unit
                ".." -> parts.removeLastOrNull()
                else -> parts.addLast(part)
            }
        }
        return parts.joinToString("/")
    }

    private fun InputStream.readLimited(limit: Long): ByteArray? {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        while (true) {
            val read = read(buffer)
            if (read < 0) break
            out.write(buffer, 0, read)
            if (out.size() > limit) return null
        }
        return out.toByteArray()
    }

    private fun JsonElement.stringOrNull(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
}

/**
 * Omnia: the VS Code themes imported on this phone (`filesDir/omnia_themes`, one [OmniaVsCodeColors] JSON file each).
 * The selected one is [io.element.android.libraries.designsystem.theme.OmniaAppearanceSettings.theme] and the list shown
 * is the synced one ([OmniaSyncedThemes]); this keeps each theme's full file on the phone, and its themes are moved to
 * the synced list once.
 */
class OmniaThemeLibrary(context: Context) {
    private val dir = File(context.filesDir, "omnia_themes")

    fun list(): List<OmniaVsCodeColors> = dir.listFiles { file -> file.extension == "json" }.orEmpty()
        .mapNotNull { file -> runCatching { OmniaVsCodeColors.fromJson(file.readText()) }.getOrNull() }
        .sortedBy { it.name.lowercase() }

    /** Saves [theme], replacing one with the same name. */
    fun add(theme: OmniaVsCodeColors) {
        dir.mkdirs()
        File(dir, fileName(theme.name)).writeText(theme.toJson())
    }

    fun remove(theme: OmniaVsCodeColors) {
        File(dir, fileName(theme.name)).delete()
    }

    /** Deletes the saved theme called [name] (trimmed), if any. */
    fun remove(name: String) {
        list().filter { it.name.trim() == name.trim() }.forEach(::remove)
    }

    private fun fileName(name: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(name.toByteArray())
        return digest.take(12).joinToString("") { "%02x".format(it) } + ".json"
    }

    companion object {
        /**
         * The themes in a file the user picked: a `.vsix` (a zip, whatever its name says) or a theme's JSON. Empty if
         * neither, or larger than [OmniaVsCodeThemes.MAX_BYTES].
         */
        fun read(bytes: ByteArray, fileName: String?): List<OmniaVsCodeColors> {
            if (bytes.size > OmniaVsCodeThemes.MAX_BYTES) return emptyList()
            val isZip = bytes.size > 4 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte()
            return if (isZip) {
                runCatching { OmniaVsCodeThemes.readVsix(bytes.inputStream()) }.getOrElse { emptyList() }
            } else {
                val fallback = fileName?.substringAfterLast('/')?.substringBeforeLast('.')?.takeIf { it.isNotBlank() } ?: "Theme"
                listOfNotNull(OmniaVsCodeThemes.parse(bytes.decodeToString(), fallbackName = fallback))
            }
        }
    }
}

private fun JsonObject?.orEmpty(): JsonObject = this ?: JsonObject(emptyMap())

private fun JsonArray?.orEmpty(): JsonArray = this ?: JsonArray(emptyList())
