/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.RoomId
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Test

class OmniaChatThemesTest {
    private val a = RoomId("!a:example.com")
    private val b = RoomId("!b:example.com")

    @Test
    fun `themes survive being stored`() {
        val themes = mapOf(
            a to OmniaChatTheme(color = 0xFF1A73E8.toInt()),
            b to OmniaChatTheme(color = 0xFF123456.toInt(), wallpaper = "mxc://example.com/abc"),
        )
        val stored = OmniaChatThemes.serialize(themes)
        assertThat(stored).contains("\"color\":\"#1A73E8\"")
        assertThat(OmniaChatThemes.parse(stored)).isEqualTo(themes)
    }

    @Test
    fun `bad stored data is ignored`() {
        assertThat(OmniaChatThemes.parse("not json")).isEmpty()
        assertThat(OmniaChatThemes.parse("""{"rooms":3}""")).isEmpty()
        val content = """{"rooms":{"not a room":{"color":"#112233"},"${a.value}":{"color":"#112233","wallpaper":"https://x/y"},""" +
            """"${b.value}":{"color":"blue"},"!c:x.y":"no"}}"""
        assertThat(OmniaChatThemes.parse(content)).containsExactly(a, OmniaChatTheme(color = 0xFF112233.toInt()))
    }

    private fun photoTheme(dimJson: String): OmniaChatTheme? =
        OmniaChatThemes.parse("""{"rooms":{"${a.value}":{"color":"#112233","wallpaper":"mxc://example.com/abc"$dimJson}}}""")[a]

    @Test
    fun `a photo's dim survives being stored`() {
        val themes = mapOf(a to OmniaChatTheme(color = 0xFF112233.toInt(), wallpaper = "mxc://example.com/abc", dim = 0.3f))
        val stored = OmniaChatThemes.serialize(themes)
        assertThat(stored).contains("\"dim\":0.3")
        assertThat(OmniaChatThemes.parse(stored)).isEqualTo(themes)
    }

    @Test
    fun `a dim is written in whole percents`() {
        val themes = mapOf(a to OmniaChatTheme(color = 0xFF112233.toInt(), wallpaper = "mxc://example.com/abc", dim = 0.333333f))
        assertThat(OmniaChatThemes.serialize(themes)).contains("\"dim\":0.33")
    }

    @Test
    fun `a dim above the most is clamped to the most`() {
        assertThat(photoTheme(""","dim":0.7""")?.dim).isEqualTo(0.6f)
        val stored = OmniaChatThemes.serialize(
            mapOf(a to OmniaChatTheme(color = 0xFF112233.toInt(), wallpaper = "mxc://example.com/abc", dim = 0.7f))
        )
        assertThat(stored).contains("\"dim\":0.6")
        assertThat(OmniaChatThemes.parse(stored)[a]?.dim).isEqualTo(0.6f)
    }

    @Test
    fun `a negative, zero, missing or non-numeric dim reads as 0`() {
        assertThat(photoTheme(""","dim":-0.2""")?.dim).isEqualTo(0f)
        assertThat(photoTheme(""","dim":0""")?.dim).isEqualTo(0f)
        assertThat(photoTheme("")?.dim).isEqualTo(0f)
        assertThat(photoTheme(""","dim":"0.3"""")?.dim).isEqualTo(0f)
        assertThat(photoTheme(""","dim":null""")?.dim).isEqualTo(0f)
        assertThat(photoTheme(""","dim":true""")?.dim).isEqualTo(0f)
        assertThat(photoTheme(""","dim":{"x":1}""")?.dim).isEqualTo(0f)
        // The theme itself is still read.
        assertThat(photoTheme(""","dim":"loud"""")).isEqualTo(OmniaChatTheme(0xFF112233.toInt(), "mxc://example.com/abc"))
    }

    @Test
    fun `no dim is written when it is 0 or there is no photo`() {
        val noDim = OmniaChatThemes.serialize(
            mapOf(a to OmniaChatTheme(color = 0xFF112233.toInt(), wallpaper = "mxc://example.com/abc"))
        )
        assertThat(noDim).doesNotContain("dim")
        val noPhoto = OmniaChatThemes.serialize(mapOf(a to OmniaChatTheme(color = 0xFF112233.toInt(), dim = 0.4f)))
        assertThat(noPhoto).doesNotContain("dim")
    }

    @Test
    fun `a dim without a photo is ignored`() {
        val content = """{"rooms":{"${a.value}":{"color":"#112233","dim":0.4}}}"""
        assertThat(OmniaChatThemes.parse(content)).containsExactly(a, OmniaChatTheme(color = 0xFF112233.toInt()))
    }

    @Test
    fun `normalizeDim clamps, rounds and rejects what is not a dim`() {
        assertThat(OmniaChatThemes.normalizeDim(null)).isEqualTo(0f)
        assertThat(OmniaChatThemes.normalizeDim(Float.NaN)).isEqualTo(0f)
        assertThat(OmniaChatThemes.normalizeDim(Float.POSITIVE_INFINITY)).isEqualTo(0f)
        assertThat(OmniaChatThemes.normalizeDim(-0.1f)).isEqualTo(0f)
        assertThat(OmniaChatThemes.normalizeDim(0f)).isEqualTo(0f)
        assertThat(OmniaChatThemes.normalizeDim(0.3f)).isEqualTo(0.3f)
        assertThat(OmniaChatThemes.normalizeDim(0.333f)).isEqualTo(0.33f)
        assertThat(OmniaChatThemes.normalizeDim(0.9f)).isEqualTo(0.6f)
    }

    @Test
    fun `keys this app doesn't know are kept when the dim is changed or dropped`() {
        val stored = """{"rooms":{"${a.value}":{"color":"#112233","wallpaper":"mxc://example.com/abc","dim":0.4,"future":[1]}},"top":true}"""
        // Dimming less keeps what a newer client added.
        val dimmed = OmniaChatThemes.serialize(
            mapOf(a to OmniaChatTheme(color = 0xFF112233.toInt(), wallpaper = "mxc://example.com/abc", dim = 0.2f))
        )
        val merged = Json.parseToJsonElement(OmniaAccountDataKeep.merged(stored, dimmed, OmniaChatThemes.SHAPE)).jsonObject
        assertThat(merged["top"]).isEqualTo(JsonPrimitive(true))
        val room = merged["rooms"]!!.jsonObject[a.value]!!.jsonObject
        assertThat(room["dim"]).isEqualTo(JsonPrimitive(0.2))
        assertThat(room["future"]).isNotNull()
        // No dim: its key goes, the unknown one stays.
        val undimmed = OmniaChatThemes.serialize(
            mapOf(a to OmniaChatTheme(color = 0xFF112233.toInt(), wallpaper = "mxc://example.com/abc"))
        )
        val mergedUndimmed = Json.parseToJsonElement(OmniaAccountDataKeep.merged(stored, undimmed, OmniaChatThemes.SHAPE)).jsonObject
        val roomUndimmed = mergedUndimmed["rooms"]!!.jsonObject[a.value]!!.jsonObject
        assertThat(roomUndimmed.containsKey("dim")).isFalse()
        assertThat(roomUndimmed["future"]).isNotNull()
    }

    @Test
    fun `a custom colour is a six digit hex, with or without the hash`() {
        assertThat(OmniaChatThemes.parseColor("#1A73E8")).isEqualTo(0xFF1A73E8.toInt())
        assertThat(OmniaChatThemes.parseColor("1a73e8")).isEqualTo(0xFF1A73E8.toInt())
        assertThat(OmniaChatThemes.parseColor("  #000000 ")).isEqualTo(0xFF000000.toInt())
        assertThat(OmniaChatThemes.parseColor("#FFFFFF")).isEqualTo(0xFFFFFFFF.toInt())
        val color = OmniaChatThemes.parseColor("#8B5CF6")!!
        assertThat(OmniaChatThemes.formatColor(color)).isEqualTo("#8B5CF6")
        val stored = OmniaChatThemes.serialize(mapOf(a to OmniaChatTheme(color = color)))
        assertThat(OmniaChatThemes.parse(stored)).containsExactly(a, OmniaChatTheme(color = color))
    }

    @Test
    fun `a custom colour that isn't a six digit hex is rejected`() {
        for (text in listOf("", "#", "#12345", "#1234567", "#GGGGGG", "#12 456", "-12345", "+12345", "##123456", "#1A73E8FF", "blue")) {
            assertThat(OmniaChatThemes.parseColor(text)).isNull()
        }
    }

    @Test
    fun `a photo's theme is made from its most striking colour`() {
        // Mostly dull grey, with a patch of strong red.
        val pixels = IntArray(4000) { if (it < 800) 0xFFD32F2F.toInt() else 0xFF808080.toInt() }
        val seed = OmniaChatPalette.seedOf(pixels)
        assertThat(seed and 0xFF0000 shr 16).isGreaterThan(seed and 0xFF)
        assertThat(seed and 0xFF0000 shr 16).isGreaterThan(seed and 0xFF00 shr 8)
    }

    @Test
    fun `a black and white photo gets the first preset`() {
        val pixels = IntArray(1000) { if (it % 2 == 0) 0xFF000000.toInt() else 0xFFFFFFFF.toInt() }
        assertThat(OmniaChatPalette.seedOf(pixels)).isEqualTo(OmniaChatThemes.PRESETS.first())
    }

    @Test
    fun `every preset gives your bubbles white text and others' bubbles readable text`() {
        for (preset in OmniaChatThemes.PRESETS) {
            val light = OmniaChatPalette.from(preset, isDark = false)
            val dark = OmniaChatPalette.from(preset, isDark = true)
            assertThat(light.myBubble.luminance()).isLessThan(0.5f)
            assertThat(dark.myBubble.luminance()).isLessThan(0.5f)
            // Light mode's text is dark, dark mode's light: others' bubbles must be the opposite.
            assertThat(light.otherBubble.luminance()).isGreaterThan(0.5f)
            assertThat(dark.otherBubble.luminance()).isLessThan(0.5f)
            assertThat(light.myBubble.toArgb()).isNotEqualTo(dark.otherBubble.toArgb())
        }
    }
}
