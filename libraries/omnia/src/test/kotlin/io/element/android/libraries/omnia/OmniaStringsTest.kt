/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/** omnia's user-visible strings follow its branding and capitalisation rules (see CLAUDE.md, "Omnia UI capitalisation"). */
class OmniaStringsTest {
    private val strings: Map<String, String> by lazy { parseStrings(stringsFile()) }

    @Test
    fun `omnia is always written in lowercase`() {
        val offenders = strings.filterValues { "Omnia" in it }
        assertThat(offenders).isEmpty()
    }

    @Test
    fun `the report ad action isn't shouted`() {
        val offenders = strings.filterValues { "Report as AD" in it }
        assertThat(offenders).isEmpty()
    }

    @Test
    fun `settings titles, section headers and toggle labels are in Title Case`() {
        val keys = listOf(
            "omnia_notif_sound_vibration",
            "omnia_network_sound",
            "omnia_appearance_custom",
            "omnia_ad_blocking_marked",
            "omnia_reported_ads_title",
            "omnia_section_low_priority",
            "omnia_chat_info_leave",
            "omnia_call_relay_channel",
            "omnia_clipboard_relay_title",
            "omnia_link_previews_title",
            "omnia_gif_key_title",
            "omnia_chat_theme_custom_color",
            "omnia_chat_theme_photo_dim",
        )
        val missing = keys.filterNot { it in strings }
        assertThat(missing).isEmpty()
        val notTitleCase = keys.filterNot { isTitleCase(strings.getValue(it)) }.associateWith { strings.getValue(it) }
        assertThat(notTitleCase).isEmpty()
    }

    @Test
    fun `the Title Case check tells Title Case from sentence case`() {
        assertThat(isTitleCase("Sound and Vibration")).isTrue()
        assertThat(isTitleCase("Hide Posts Marked as Ads")).isTrue()
        assertThat(isTitleCase("Colour (Hex)")).isTrue()
        assertThat(isTitleCase("The Chat to Leave")).isTrue()
        assertThat(isTitleCase("Sound And Vibration")).isFalse()
        assertThat(isTitleCase("Sound and vibration")).isFalse()
        assertThat(isTitleCase("to Leave")).isFalse()
        assertThat(isTitleCase("Chat to")).isFalse()
    }

    private companion object {
        /** Lower case in a Title Case title, unless first or last. */
        val MINOR_WORDS = setOf("a", "an", "and", "as", "at", "but", "by", "for", "from", "in", "of", "on", "or", "over", "the", "to", "with")

        /** Whether [text] is in Title Case: each word starts with a capital, except minor words in the middle. */
        fun isTitleCase(text: String): Boolean {
            val words = text.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
            if (words.isEmpty()) return false
            return words.withIndex().all { (index, word) ->
                // A leading bracket or quote doesn't count: "(Hex)".
                val first = word.firstOrNull { it.isLetterOrDigit() } ?: return@all true
                val isMinor = word.lowercase().trim { !it.isLetterOrDigit() } in MINOR_WORDS
                if (isMinor && index != 0 && index != words.lastIndex) first.isLowerCase() else !first.isLowerCase()
            }
        }

        /** The module's `strings.xml`, whether the tests run from the module's directory or the repository's root. */
        fun stringsFile(): File {
            val relative = "src/main/res/values/strings.xml"
            return listOf(File(relative), File("libraries/omnia/$relative"))
                .firstOrNull { it.isFile }
                ?: error("strings.xml not found from ${File(".").absoluteFile}")
        }

        /** Each `<string>`'s name and text. */
        fun parseStrings(file: File): Map<String, String> {
            val document = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
            val nodes = document.getElementsByTagName("string")
            return (0 until nodes.length).map { nodes.item(it) as Element }
                .associate { it.getAttribute("name") to it.textContent }
        }
    }
}
