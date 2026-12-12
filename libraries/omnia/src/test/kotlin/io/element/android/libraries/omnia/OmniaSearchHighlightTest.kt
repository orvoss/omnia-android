/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import androidx.compose.ui.graphics.Color
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class OmniaSearchHighlightTest {
    @Test
    fun `words match at the start of words, ignoring case and accents`() {
        val body = "Café at 6? The cafeteria is closed, cafe."
        assertThat(omniaSearchMatches(body, "CAFE")).containsExactly(0..3, 15..18, 36..39).inOrder()
        // Not inside a word.
        assertThat(omniaSearchMatches("decafe", "cafe")).isEmpty()
    }

    @Test
    fun `several words each match and touching matches merge`() {
        assertThat(omniaSearchMatches("see you at six", "six you")).containsExactly(4..6, 11..13).inOrder()
        assertThat(omniaSearchMatches("abc", "a ab")).containsExactly(0..1)
        assertThat(omniaSearchMatches("anything", "  ")).isEmpty()
    }

    @Test
    fun `a match far into a long message is brought into view`() {
        val body = "word ".repeat(40) + "target here"
        val shown = omniaHighlightedSearchBody(body, "target", Color.Red)
        assertThat(shown.text).startsWith("…")
        assertThat(shown.text).endsWith("target here")
        val style = shown.spanStyles.single()
        assertThat(shown.text.substring(style.start, style.end)).isEqualTo("target")
        // A match near the start leaves the message as it is.
        assertThat(omniaHighlightedSearchBody("target here", "target", Color.Red).text).isEqualTo("target here")
        assertThat(omniaHighlightedSearchBody("nothing", "target", Color.Red).spanStyles).isEmpty()
    }

    @Test
    fun `plain text without a match, or without a query, is left unstyled`() {
        val none = omniaHighlightedSearchBody("hello world", "zzz", Color.Red)
        assertThat(none.text).isEqualTo("hello world")
        assertThat(none.spanStyles).isEmpty()
        val blank = omniaHighlightedSearchBody("hello world", "   ", Color.Red)
        assertThat(blank.text).isEqualTo("hello world")
        assertThat(blank.spanStyles).isEmpty()
        assertThat(omniaHighlightedSearchBody("", "hello", Color.Red).spanStyles).isEmpty()
    }

    @Test
    fun `highlighting ignores case and accents but keeps the original text`() {
        val shown = omniaHighlightedSearchBody("Meet at the CAFÉ, then the café again", "cafe", Color.Red)
        assertThat(shown.text).isEqualTo("Meet at the CAFÉ, then the café again")
        val matched = shown.spanStyles.map { shown.text.substring(it.start, it.end) }
        assertThat(matched).containsExactly("CAFÉ", "café").inOrder()
        // The query's accents and case don't matter either.
        val other = omniaHighlightedSearchBody("cafe au lait", "CAFÉ", Color.Red)
        assertThat(other.spanStyles.map { other.text.substring(it.start, it.end) }).containsExactly("cafe")
    }

    @Test
    fun `a long text is cut around the first match, with every later match still highlighted`() {
        val body = "filler ".repeat(30) + "needle in a haystack with another needle"
        val shown = omniaHighlightedSearchBody(body, "needle", Color.Red)
        assertThat(shown.text).startsWith("…")
        assertThat(shown.text).endsWith("another needle")
        // The text is cut to a little context before the first match, not left whole.
        assertThat(shown.text.length).isLessThan(body.length)
        assertThat(shown.text).contains("needle in a haystack")
        assertThat(shown.spanStyles.map { shown.text.substring(it.start, it.end) }).containsExactly("needle", "needle").inOrder()
    }

    @Test
    fun `a media caption is highlighted like a message body`() {
        val caption = "Sunset at the Beach house, bring beach towels"
        val shown = omniaHighlightedSearchBody(caption, "beach", Color.Black, background = Color.Yellow)
        assertThat(shown.text).isEqualTo(caption)
        val matched = shown.spanStyles.map { shown.text.substring(it.start, it.end) }
        assertThat(matched).containsExactly("Beach", "beach").inOrder()
        assertThat(shown.spanStyles.map { it.item.background }.distinct()).containsExactly(Color.Yellow)
        assertThat(shown.spanStyles.map { it.item.color }.distinct()).containsExactly(Color.Black)
    }

    @Test
    fun `a long media caption is cut around the match`() {
        val caption = "holiday photos from the trip ".repeat(8) + "and the beach on the last day"
        val shown = omniaHighlightedSearchBody(caption, "beach", Color.Red)
        assertThat(shown.text).startsWith("…")
        assertThat(shown.text).endsWith("and the beach on the last day")
        val style = shown.spanStyles.single()
        assertThat(shown.text.substring(style.start, style.end)).isEqualTo("beach")
    }

    @Test
    fun `theme find highlight background colour is applied to matched spans`() {
        val shown = omniaHighlightedSearchBody("hello world", "world", Color.Black, background = Color.Yellow)
        val span = shown.spanStyles.single()
        assertThat(shown.text.substring(span.start, span.end)).isEqualTo("world")
        assertThat(span.item.color).isEqualTo(Color.Black)
        assertThat(span.item.background).isEqualTo(Color.Yellow)
    }
}
