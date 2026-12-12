/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import androidx.compose.ui.graphics.Color
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.designsystem.theme.OmniaVsCodeColors
import io.element.android.libraries.matrix.test.FakeMatrixClient
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class OmniaSyncedThemesTest {
    private fun theme(name: String, background: Long = 0xFF282A36, dark: OmniaVsCodeColors? = null, isDark: Boolean = dark == null) = OmniaVsCodeColors(
        name = name,
        isDark = isDark,
        colors = mapOf("editor.background" to Color(background)),
        tokens = mapOf("keyword" to Color(0xFFFF79C6)),
        dark = dark,
    )

    private fun names(content: String) = OmniaSyncedThemes.parse(content).map { it.name }

    @Test
    fun `themes keep their stored order`() {
        val stored = OmniaSyncedThemes.serialize(listOf(theme("Zed"), theme("alpha"), theme("Mid")))
        assertThat(names(stored)).containsExactly("Zed", "alpha", "Mid").inOrder()
    }

    @Test
    fun `the first theme of a name wins and names are trimmed`() {
        val content = """{"themes":[
            {"name":"Dracula","type":"dark","colors":{"editor.background":"#111111"}},
            {"name":"  Dracula ","type":"dark","colors":{"editor.background":"#222222"}},
            {"name":"Other","type":"light"}]}"""
        val themes = OmniaSyncedThemes.parse(content)
        assertThat(themes.map { it.name }).containsExactly("Dracula", "Other").inOrder()
        assertThat(themes.first().colors["editor.background"]).isEqualTo(Color(0xFF111111))
    }

    @Test
    fun `malformed entries and a missing list are skipped`() {
        assertThat(OmniaSyncedThemes.parse("not json")).isEmpty()
        assertThat(OmniaSyncedThemes.parse("""{"themes":3}""")).isEmpty()
        assertThat(OmniaSyncedThemes.parse("{}")).isEmpty()
        val content = """{"themes":[5,"x",{"type":"dark"},{"name":" "},{"name":"Good","type":"dark"}]}"""
        assertThat(names(content)).containsExactly("Good")
    }

    @Test
    fun `built-in names are skipped when reading`() {
        val content = """{"themes":[{"name":"Dracula PyCharm","type":"dark"},{"name":"Material You","type":"dark"},
            {"name":"T3 Code","type":"dark"},{"name":"Mine","type":"dark"}]}"""
        assertThat(names(content)).containsExactly("Mine")
    }

    @Test
    fun `built-in names are never written`() {
        val result = OmniaSyncedThemes.withImported(listOf(theme("Mine")), listOf(theme("Dracula PyCharm"), theme("Material You"), theme("New")))!!
        assertThat(result.map { it.name }).containsExactly("Mine", "New").inOrder()
    }

    @Test
    fun `a new theme goes at the end and a same-name import replaces in place`() {
        val current = listOf(theme("B"), theme("A", background = 0xFF111111), theme("C"))
        val result = OmniaSyncedThemes.withImported(current, listOf(theme("D"), theme(" A ", background = 0xFF999999)))!!
        assertThat(result.map { it.name }).containsExactly("B", "A", "C", "D").inOrder()
        assertThat(result[1].colors["editor.background"]).isEqualTo(Color(0xFF999999))
    }

    @Test
    fun `the dark half survives being stored`() {
        val t3 = theme("Pair", background = 0xFFFFFFFF, dark = theme("Pair", background = 0xFF000000, isDark = true))
        val stored = OmniaSyncedThemes.serialize(listOf(t3, theme("Single")))
        val back = OmniaSyncedThemes.parse(stored)
        assertThat(back.first().hasBothModes).isTrue()
        assertThat(back.first().isDark).isFalse()
        assertThat(back.first().dark!!.isDark).isTrue()
        assertThat(back.first().dark!!.colors["editor.background"]).isEqualTo(Color(0xFF000000))
        assertThat(back.first().forMode(isDark = true).colors["editor.background"]).isEqualTo(Color(0xFF000000))
        assertThat(back.last().hasBothModes).isFalse()
        assertThat(back).isEqualTo(listOf(t3, theme("Single")))
    }

    @Test
    fun `the list holds at most 100 themes`() {
        val full = (1..OmniaSyncedThemes.MAX_THEMES).map { theme("Theme $it") }
        assertThat(OmniaSyncedThemes.withImported(full, listOf(theme("One more")))).isNull()
        // Replacing one of the same name keeps the count.
        assertThat(OmniaSyncedThemes.withImported(full, listOf(theme("Theme 5", background = 0xFF010101)))).hasSize(100)
        assertThat(OmniaSyncedThemes.withImported(full.drop(1), listOf(theme("One more")))).hasSize(100)
        // Moving over fills only what fits.
        val moved = OmniaSyncedThemes.withMovedOver(full.drop(2), listOf(theme("L1"), theme("L2"), theme("L3")))
        assertThat(moved.map { it.name }.takeLast(2)).containsExactly("L1", "L2").inOrder()
        assertThat(moved).hasSize(100)
    }

    @Test
    fun `moving over keeps listed themes, adds the rest and skips built-in ones`() {
        val synced = listOf(theme("Kept", background = 0xFF111111))
        val local = listOf(theme("Kept", background = 0xFF999999), theme("Local"), theme("Dracula PyCharm"))
        val moved = OmniaSyncedThemes.withMovedOver(synced, local)
        assertThat(moved.map { it.name }).containsExactly("Kept", "Local").inOrder()
        assertThat(moved.first().colors["editor.background"]).isEqualTo(Color(0xFF111111))
    }

    @Test
    fun `a rewrite keeps unknown keys of the event and of each theme, matched by name`() {
        val stored = """{"future":1,"themes":[
            {"name":"B","type":"dark","note":"keep me","colors":{"editor.background":"#000000"},"dark":{"extra":2}},
            {"name":"A","type":"dark","extra":{"x":1}},
            {"name":"Gone","type":"dark","extra":true}]}"""
        // A is moved before B, Gone is removed, and B is renamed with spaces around it in the stored copy.
        val written = OmniaSyncedThemes.serialize(listOf(theme("A"), theme(" B "), theme("New")))
        val merged = Json.parseToJsonElement(OmniaAccountDataKeep.merged(stored, written, OmniaSyncedThemes.SHAPE)).jsonObject
        assertThat(merged["future"]!!.jsonPrimitive.content).isEqualTo("1")
        val list = merged["themes"]!!.jsonArray
        assertThat(list.map { it.jsonObject["name"]!!.jsonPrimitive.content }).containsExactly("A", " B ", "New").inOrder()
        assertThat(list[0].jsonObject["extra"].toString()).isEqualTo("""{"x":1}""")
        // B's stored name is "B" and the written one " B ": matched by trimmed name.
        assertThat(list[1].jsonObject["note"]!!.jsonPrimitive.content).isEqualTo("keep me")
        assertThat(list[2].jsonObject.keys).doesNotContain("extra")
        assertThat(list.toString()).doesNotContain("Gone")
    }

    @Test
    fun `unknown keys of a dark half are kept`() {
        val stored = """{"themes":[{"name":"P","type":"light","dark":{"name":"P","type":"dark","extra":7}}]}"""
        val pair = theme("P", dark = theme("P", isDark = true))
        val merged = Json.parseToJsonElement(
            OmniaAccountDataKeep.merged(stored, OmniaSyncedThemes.serialize(listOf(pair)), OmniaSyncedThemes.SHAPE)
        ).jsonObject
        assertThat(merged["themes"]!!.jsonArray.single().jsonObject["dark"]!!.jsonObject["extra"]!!.jsonPrimitive.content).isEqualTo("7")
    }

    // The store itself, with a fake account data.

    private class Setup(val themes: OmniaSyncedThemes, val stored: () -> String?, val movedOver: () -> Boolean)

    private fun TestScope.setup(initial: String? = null, local: List<OmniaVsCodeColors>? = null): Setup {
        var stored = initial
        var done = false
        val themes = OmniaSyncedThemes(
            client = FakeMatrixClient(
                getAccountDataLambda = { Result.success(stored) },
                setAccountDataLambda = { _, content ->
                    stored = content
                    Result.success(Unit)
                },
            ),
            moveOver = object : OmniaThemeMoveOver {
                override fun pending() = if (done) null else local
                override fun markDone() {
                    done = true
                }
            },
            sessionCoroutineScope = backgroundScope,
        )
        runCurrent()
        return Setup(themes, { stored }) { done }
    }

    @Test
    fun `this phone's themes are moved to the synced list once`() = runTest {
        val setup = setup(
            initial = OmniaSyncedThemes.serialize(listOf(theme("Remote"))),
            local = listOf(theme("Local")),
        )
        assertThat(setup.themes.themes.value.map { it.name }).containsExactly("Remote", "Local").inOrder()
        assertThat(names(setup.stored()!!)).containsExactly("Remote", "Local").inOrder()
        assertThat(setup.movedOver()).isTrue()
        // Removing it elsewhere isn't undone: the flag is set, so nothing is moved again.
        setup.themes.remove("Local")
        assertThat(names(setup.stored()!!)).containsExactly("Remote")
    }

    @Test
    fun `importing, replacing and removing write the list`() = runTest {
        val setup = setup()
        assertThat(setup.themes.import(listOf(theme("One"), theme("Two"))).isSuccess).isTrue()
        assertThat(setup.themes.import(listOf(theme("One", background = 0xFF010203))).isSuccess).isTrue()
        assertThat(names(setup.stored()!!)).containsExactly("One", "Two").inOrder()
        assertThat(OmniaSyncedThemes.parse(setup.stored()!!).first().colors["editor.background"]).isEqualTo(Color(0xFF010203))
        assertThat(setup.themes.remove("One").isSuccess).isTrue()
        assertThat(names(setup.stored()!!)).containsExactly("Two")
        assertThat(((Json.parseToJsonElement(setup.stored()!!) as JsonObject)["themes"] as JsonArray)).hasSize(1)
    }

    @Test
    fun `an import over the limit is refused and changes nothing`() = runTest {
        val full = (1..OmniaSyncedThemes.MAX_THEMES).map { theme("Theme $it") }
        val setup = setup(initial = OmniaSyncedThemes.serialize(full))
        val result = setup.themes.import(listOf(theme("Extra")))
        assertThat(result.exceptionOrNull()).isInstanceOf(OmniaTooManyThemesException::class.java)
        assertThat(setup.themes.themes.value).hasSize(100)
        assertThat(names(setup.stored()!!)).hasSize(100)
    }
}
