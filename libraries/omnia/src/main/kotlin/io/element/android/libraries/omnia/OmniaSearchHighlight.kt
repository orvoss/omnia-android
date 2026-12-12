/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import java.text.Normalizer

/**
 * Omnia: where the words of a message search [query] appear in [body]: each word of the query matched at the start of
 * a word of the body, ignoring case and accents (like the phone's index and Synapse's full-text search, which match
 * whole words and their beginnings). Sorted, not overlapping.
 */
fun omniaSearchMatches(body: String, query: String): List<IntRange> {
    val words = query.split(Regex("\\s+")).map { it.trim('"', '\'', '*') }.filter { it.isNotEmpty() }.map(::fold)
    if (words.isEmpty() || body.isEmpty()) return emptyList()
    // Folding is done per character so the indexes stay the body's (a letter and its accent fold to one letter).
    val folded = StringBuilder()
    val origin = ArrayList<Int>(body.length)
    body.forEachIndexed { index, char ->
        val f = fold(char.toString())
        folded.append(f)
        repeat(f.length) { origin.add(index) }
    }
    val text = folded.toString()
    val ranges = mutableListOf<IntRange>()
    for (word in words) {
        var from = 0
        while (true) {
            val at = text.indexOf(word, from)
            if (at < 0) break
            val startsWord = at == 0 || !text[at - 1].isLetterOrDigit()
            if (startsWord) ranges += origin[at]..origin[at + word.length - 1]
            from = at + 1
        }
    }
    return ranges.sortedBy { it.first }.fold(mutableListOf()) { merged, range ->
        val last = merged.lastOrNull()
        if (last != null && range.first <= last.last + 1) {
            merged[merged.lastIndex] = last.first..maxOf(last.last, range.last)
        } else {
            merged += range
        }
        merged
    }
}

/**
 * [body] with the [query]'s matches in [color] (and optional [background]) and bold. When the first match is far into
 * a long message, the start is cut to "…" plus a little context, so the match shows within the result's two lines.
 */
fun omniaHighlightedSearchBody(
    body: String,
    query: String,
    color: Color,
    contextChars: Int = 40,
    background: Color = Color.Unspecified,
): AnnotatedString {
    val matches = omniaSearchMatches(body, query)
    val first = matches.firstOrNull()?.first ?: return AnnotatedString(body)
    // Start at a word boundary a little before the first match.
    val cut = if (first > contextChars * 2) {
        val from = first - contextChars
        body.indexOf(' ', from).takeIf { it in from until first }?.plus(1) ?: from
    } else {
        0
    }
    return buildAnnotatedString {
        if (cut > 0) append("…")
        val offset = length - cut
        append(body.substring(cut))
        matches.filter { it.last >= cut }.forEach { range ->
            addStyle(
                SpanStyle(color = color, background = background, fontWeight = FontWeight.SemiBold),
                maxOf(range.first, cut) + offset,
                range.last + 1 + offset,
            )
        }
    }
}

private fun fold(text: String): String =
    Normalizer.normalize(text, Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").lowercase()
