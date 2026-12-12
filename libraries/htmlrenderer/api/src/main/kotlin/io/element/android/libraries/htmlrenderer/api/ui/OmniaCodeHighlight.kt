/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.htmlrenderer.api.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import io.element.android.libraries.designsystem.theme.OmniaCodeRole

/**
 * Omnia: a small highlighter for code blocks in messages, coloured by the VS Code theme's `tokenColors` (resolved per
 * [OmniaCodeRole] by `OmniaVsCodeThemes`). It has no grammars: it knows comments, strings, numbers, keywords, constants,
 * types, function calls and operators of common languages (by the block's `language-…`), and a mix of them otherwise.
 * Shiki (which reads VS Code themes itself) is JavaScript, so it would need a web view per message.
 */
object OmniaCodeHighlight {
    /** Longer blocks are left plain, so a pasted log can't slow the chat. */
    const val MAX_LENGTH = 20_000

    private class Language(
        val lineComments: List<String>,
        val blockComments: List<Pair<String, String>>,
        val keywords: Set<String>,
        val quotes: String = "\"'",
        val tripleQuotes: Boolean = false,
        val capitalisedTypes: Boolean = true,
    )

    private val C_LIKE_KEYWORDS = setOf(
        "abstract", "as", "async", "await", "break", "case", "catch", "class", "const", "continue", "data", "default",
        "defer", "delete", "do", "else", "enum", "export", "extends", "extern", "final", "finally", "fn", "for", "fun",
        "func", "function", "go", "goto", "if", "impl", "implements", "import", "in", "inline", "interface", "internal",
        "is", "let", "loop", "match", "mod", "module", "mut", "namespace", "new", "object", "open", "override", "package",
        "private", "protected", "pub", "public", "return", "sealed", "static", "struct", "super", "switch", "this",
        "throw", "throws", "trait", "try", "type", "typeof", "union", "unsafe", "use", "val", "var", "void", "when",
        "where", "while", "with", "yield", "suspend", "lateinit", "companion", "operator", "crate", "self", "dyn", "ref",
        "virtual", "using", "typedef", "sizeof", "template", "typename", "readonly", "declare", "keyof", "instanceof",
        "of", "from", "get", "set", "guard", "protocol", "extension", "init", "deinit", "chan", "select", "range", "map",
        "int", "long", "short", "char", "float", "double", "bool", "boolean", "byte", "string", "unsigned", "signed",
        "auto", "register", "volatile", "elif", "lambda", "def", "pass", "raise", "except", "global", "nonlocal", "not",
        "and", "or", "del", "assert",
    )
    private val PYTHON_KEYWORDS = setOf(
        "and", "as", "assert", "async", "await", "break", "class", "continue", "def", "del", "elif", "else", "except",
        "finally", "for", "from", "global", "if", "import", "in", "is", "lambda", "match", "case", "nonlocal", "not",
        "or", "pass", "raise", "return", "try", "while", "with", "yield", "self",
    )
    private val SHELL_KEYWORDS = setOf(
        "if", "then", "else", "elif", "fi", "for", "while", "until", "do", "done", "case", "esac", "in", "function",
        "return", "local", "export", "readonly", "declare", "set", "unset", "shift", "exit", "source", "alias", "echo",
        "cd", "sudo", "trap", "eval", "exec",
    )
    private val SQL_KEYWORDS = setOf(
        "select", "from", "where", "and", "or", "not", "insert", "into", "values", "update", "set", "delete", "create",
        "table", "drop", "alter", "add", "index", "on", "join", "left", "right", "inner", "outer", "group", "by",
        "order", "having", "limit", "offset", "as", "distinct", "union", "all", "is", "in", "like", "between", "case",
        "when", "then", "else", "end", "primary", "key", "foreign", "references", "default", "with", "returning",
        "local", "function", "if", "elseif", "do", "for", "while", "repeat", "until", "return", "break", "let", "where",
    )
    private val YAML_KEYWORDS = emptySet<String>()

    private val CONSTANTS = setOf("true", "false", "null", "nil", "none", "undefined", "nan", "yes", "no", "on", "off")

    private val C_LIKE = Language(listOf("//"), listOf("/*" to "*/"), C_LIKE_KEYWORDS, quotes = "\"'`")
    private val PYTHON = Language(listOf("#"), emptyList(), PYTHON_KEYWORDS, tripleQuotes = true)
    private val SHELL = Language(listOf("#"), emptyList(), SHELL_KEYWORDS, capitalisedTypes = false)
    private val HASH_DATA = Language(listOf("#"), emptyList(), YAML_KEYWORDS, capitalisedTypes = false)
    private val SQL = Language(listOf("--"), listOf("/*" to "*/"), SQL_KEYWORDS, capitalisedTypes = false)
    private val MARKUP = Language(emptyList(), listOf("<!--" to "-->"), emptySet(), quotes = "\"", capitalisedTypes = false)
    private val CSS = Language(emptyList(), listOf("/*" to "*/"), setOf("important", "media", "import", "keyframes"), capitalisedTypes = false)
    private val UNKNOWN = Language(listOf("//", "#"), listOf("/*" to "*/", "<!--" to "-->"), C_LIKE_KEYWORDS, quotes = "\"'`", tripleQuotes = true)

    private fun languageOf(name: String?): Language = when (name) {
        "kotlin", "kt", "kts", "java", "js", "javascript", "jsx", "mjs", "ts", "typescript", "tsx", "c", "h", "cpp", "c++",
        "cc", "hpp", "cs", "csharp", "go", "golang", "rust", "rs", "swift", "dart", "scala", "groovy", "gradle", "php",
        "json", "jsonc", "json5", "zig", "objc", "objective-c", "proto", "protobuf" -> C_LIKE
        "python", "py", "python3", "starlark", "bzl" -> PYTHON
        "sh", "bash", "shell", "zsh", "fish", "console", "shellsession", "ps1", "powershell", "dockerfile", "docker",
        "make", "makefile" -> SHELL
        "yaml", "yml", "toml", "ini", "conf", "cfg", "properties", "nix", "r", "ruby", "rb", "perl", "pl", "elixir", "ex" -> HASH_DATA
        "sql", "postgres", "postgresql", "mysql", "sqlite", "lua", "haskell", "hs" -> SQL
        "html", "xml", "svg", "vue", "svelte", "markdown", "md" -> MARKUP
        "css", "scss", "sass", "less" -> CSS
        else -> UNKNOWN
    }

    /** [code] coloured by [colors] (a role it lacks keeps the text's colour). */
    fun highlight(code: String, language: String?, colors: Map<OmniaCodeRole, Color>): AnnotatedString {
        if (code.length > MAX_LENGTH) return AnnotatedString(code)
        val lang = languageOf(language)
        return buildAnnotatedString {
            fun emit(text: String, role: OmniaCodeRole?) {
                val color = role?.let(colors::get)
                if (color == null) append(text) else withStyle(SpanStyle(color = color)) { append(text) }
            }
            var i = 0
            var lineStart = true
            while (i < code.length) {
                val c = code[i]
                // Comments. In an unknown language, `#` only starts a comment at the start of a line (C's #include).
                val line = lang.lineComments.firstOrNull { code.startsWith(it, i) && (it != "#" || lang !== UNKNOWN || lineStart) }
                if (line != null) {
                    val end = code.indexOf('\n', i).let { if (it < 0) code.length else it }
                    emit(code.substring(i, end), OmniaCodeRole.Comment)
                    i = end
                    continue
                }
                val block = lang.blockComments.firstOrNull { code.startsWith(it.first, i) }
                if (block != null) {
                    val end = code.indexOf(block.second, i + block.first.length).let { if (it < 0) code.length else it + block.second.length }
                    emit(code.substring(i, end), OmniaCodeRole.Comment)
                    i = end
                    continue
                }
                // Strings, with backslash escapes; one-line unless triple-quoted or a template (`).
                if (c in lang.quotes) {
                    val triple = lang.tripleQuotes && code.startsWith("$c$c$c", i)
                    val end = if (triple) {
                        code.indexOf("$c$c$c", i + 3).let { if (it < 0) code.length else it + 3 }
                    } else {
                        stringEnd(code, i, c, multiline = c == '`')
                    }
                    emit(code.substring(i, end), OmniaCodeRole.Text)
                    i = end
                    lineStart = false
                    continue
                }
                if (c.isDigit() && (i == 0 || !code[i - 1].isLetterOrDigit() && code[i - 1] != '_')) {
                    var end = i + 1
                    while (end < code.length && (code[end].isLetterOrDigit() || code[end] == '_' || code[end] == '.' &&
                            code.getOrNull(end + 1)?.isDigit() == true)) end++
                    emit(code.substring(i, end), OmniaCodeRole.Number)
                    i = end
                    lineStart = false
                    continue
                }
                if (c.isLetter() || c == '_' || c == '$' || c == '@') {
                    var end = i + 1
                    while (end < code.length && (code[end].isLetterOrDigit() || code[end] == '_' || code[end] == '$')) end++
                    val word = code.substring(i, end)
                    val lower = word.lowercase()
                    val next = code.substring(end).trimStart(' ').firstOrNull()
                    val role = when {
                        word.startsWith("@") -> OmniaCodeRole.Keyword
                        (if (lang === SQL) lower else word) in lang.keywords -> OmniaCodeRole.Keyword
                        lower in CONSTANTS && (lang !== HASH_DATA || lower in setOf("true", "false", "null", "nil")) -> OmniaCodeRole.Constant
                        next == '(' && lang !== MARKUP -> OmniaCodeRole.Function
                        lang.capitalisedTypes && word.first().isUpperCase() && word.any { it.isLowerCase() } -> OmniaCodeRole.Type
                        else -> null
                    }
                    emit(word, role)
                    i = end
                    lineStart = false
                    continue
                }
                if (c in "+-*/%=<>!&|^~?:") {
                    var end = i + 1
                    while (end < code.length && code[end] in "+-*/%=<>!&|^~?:" && !code.startsWith("//", end) && !code.startsWith("/*", end)) end++
                    emit(code.substring(i, end), OmniaCodeRole.Operator)
                    i = end
                    lineStart = false
                    continue
                }
                append(c)
                if (c == '\n') lineStart = true else if (!c.isWhitespace()) lineStart = false
                i++
            }
        }
    }

    private fun stringEnd(code: String, start: Int, quote: Char, multiline: Boolean): Int {
        var j = start + 1
        while (j < code.length) {
            when (code[j]) {
                '\\' -> j += 2
                quote -> return j + 1
                '\n' -> if (multiline) j++ else return j
                else -> j++
            }
        }
        return code.length
    }
}
