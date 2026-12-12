/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Test

class OmniaLinkPreviewsTest {
    private fun event(previews: String?) = """{"type":"m.room.message","content":{"msgtype":"m.text","body":"see https://example.com/a"""" +
        (previews?.let { ""","com.beeper.linkpreviews":$it""" } ?: "") + "}}"

    @Test
    fun `a bridge's preview is read`() {
        val json = event(
            """[{"matched_url":"https://example.com/a","og:url":"https://example.com/a","og:title":"Title","og:description":"About",
            "og:image":"mxc://example.com/img","og:image:width":1200,"og:image:height":630,"og:image:type":"image/jpeg",
            "matrix:image:size":12345}]"""
        )
        val preview = linkPreviewsIn(json)!!.single()
        assertThat(preview.url).isEqualTo("https://example.com/a")
        assertThat(preview.title).isEqualTo("Title")
        assertThat(preview.description).isEqualTo("About")
        assertThat(preview.imageUrl).isEqualTo("mxc://example.com/img")
        assertThat(preview.imageEncryptionJson).isNull()
        assertThat(preview.hasWideImage).isTrue()
        assertThat(preview.displaySite).isEqualTo("example.com")
    }

    @Test
    fun `an empty list means no preview, a missing key means ask the server`() {
        assertThat(linkPreviewsIn(event("[]"))).isEmpty()
        assertThat(linkPreviewsIn(event(null))).isNull()
        assertThat(linkPreviewsIn(null)).isNull()
        assertThat(linkPreviewsIn("not json com.beeper.linkpreviews")).isNull()
    }

    @Test
    fun `an encrypted image keeps its file json`() {
        val json = event(
            """[{"matched_url":"https://example.com/a","og:title":"T",
            "beeper:image:encryption":{"url":"mxc://example.com/enc","key":{"k":"abc"},"iv":"iv","hashes":{"sha256":"h"},"v":"v2"}}]"""
        )
        val preview = linkPreviewsIn(json)!!.single()
        assertThat(preview.imageUrl).isEqualTo("mxc://example.com/enc")
        val source = preview.imageSource!!
        assertThat(Json.parseToJsonElement(source.json!!).jsonObject["iv"].toString()).isEqualTo("\"iv\"")
    }

    @Test
    fun `a preview with no title or description is dropped, and an image that isn't mxc is ignored`() {
        assertThat(linkPreviewsIn(event("""[{"matched_url":"https://example.com/a","og:image":"mxc://x/y"}]"""))).isEmpty()
        val preview = linkPreviewsIn(event("""[{"matched_url":"https://example.com/a","og:title":"T","og:image":"https://x/y.png"}]"""))!!.single()
        assertThat(preview.imageSource).isNull()
    }

    @Test
    fun `wide images go on top, small and square ones at the side`() {
        fun preview(width: Int?, height: Int?) = OmniaLinkPreview("https://a.b", "t", null, null, "mxc://a/b", width, height, null)
        assertThat(preview(1200, 630).hasWideImage).isTrue()
        assertThat(preview(300, 200).hasWideImage).isTrue()
        assertThat(preview(299, 150).hasWideImage).isFalse()
        assertThat(preview(600, 600).hasWideImage).isFalse()
        assertThat(preview(null, null).hasWideImage).isFalse()
    }

    @Test
    fun `the server's answer is read`() {
        val body = Json.parseToJsonElement(
            """{"og:title":"T","og:description":"D","og:site_name":"Site","og:image":"mxc://s/i","og:image:width":"640","og:image:height":480}"""
        ).jsonObject
        val preview = serverLinkPreviewOf("https://www.site.com/x", body)!!
        assertThat(preview.displaySite).isEqualTo("Site")
        assertThat(preview.imageWidth).isEqualTo(640)
        assertThat(preview.imageHeight).isEqualTo(480)
        assertThat(serverLinkPreviewOf("https://www.site.com/x", Json.parseToJsonElement("{}").jsonObject)).isNull()
    }

    @Test
    fun `the first link is picked, trimmed of punctuation`() {
        assertThat(previewUrlIn("look at https://example.com/a?b=1, and https://other.com")).isEqualTo("https://example.com/a?b=1")
        assertThat(previewUrlIn("(see https://example.com/a).")).isEqualTo("https://example.com/a")
        assertThat(previewUrlIn("HTTP://Example.com")).isEqualTo("HTTP://Example.com")
    }

    @Test
    fun `no link, permalinks and reels give no preview`() {
        assertThat(previewUrlIn("no link here, example.com")).isNull()
        assertThat(previewUrlIn(null)).isNull()
        assertThat(previewUrlIn("https://matrix.to/#/!room:server/\$event")).isNull()
        assertThat(previewUrlIn("https://www.instagram.com/reel/ABC123/")).isNull()
        assertThat(previewUrlIn("ftp://example.com/file")).isNull()
        assertThat(isPermalink("matrix:roomid/abc")).isTrue()
        assertThat(isPermalink("https://example.com")).isFalse()
    }

    @Test
    fun `hosts lose www`() {
        assertThat(hostOf("https://www.Example.com/a")).isEqualTo("example.com")
        assertThat(hostOf("not a url")).isNull()
    }

    @Test
    fun `the cache drops the least recently used entry past its capacity`() {
        val cache = OmniaLruCache<String, Int>(capacity = 3)
        cache.put("a", 1)
        cache.put("b", 2)
        cache.put("c", 3)
        // Reading "a" makes "b" the oldest.
        assertThat(cache.get("a")).isEqualTo(1)
        cache.put("d", 4)
        assertThat(cache.size).isEqualTo(3)
        assertThat(cache.get("b")).isNull()
        assertThat(cache.keys()).containsExactly("c", "a", "d").inOrder()
    }

    @Test
    fun `the cache never grows past its capacity and a capacity under one holds one entry`() {
        val cache = OmniaLruCache<Int, Int>(capacity = 300)
        repeat(1000) { cache.put(it, it) }
        assertThat(cache.size).isEqualTo(300)
        assertThat(cache.get(0)).isNull()
        assertThat(cache.get(999)).isEqualTo(999)
        val tiny = OmniaLruCache<Int, Int>(capacity = 0)
        tiny.put(1, 1)
        tiny.put(2, 2)
        assertThat(tiny.keys()).containsExactly(2)
    }

    @Test
    fun `compute updates an entry in place and removing frees its slot`() {
        val cache = OmniaLruCache<String, Int>(capacity = 2)
        assertThat(cache.compute("a") { (it ?: 0) + 1 }).isEqualTo(1)
        assertThat(cache.compute("a") { (it ?: 0) + 1 }).isEqualTo(2)
        assertThat(cache.remove("a")).isEqualTo(2)
        assertThat(cache.size).isEqualTo(0)
    }

    private fun preview(url: String) = OmniaLinkPreview(url, "Title $url", null, null, null, null, null, null)

    @Test
    fun `the loader evicts the least recently used link at capacity and asks again for it`() = runTest {
        val asked = mutableListOf<String>()
        val loader = OmniaLinkPreviewLoader(
            enabled = { true },
            scope = backgroundScope,
            dispatcher = UnconfinedTestDispatcher(testScheduler),
            capacity = 2,
            fetch = { url ->
                asked += url
                preview(url)
            },
        )
        loader.load("https://a.example")
        loader.load("https://b.example")
        // A repeated link comes from the cache.
        loader.load("https://a.example")
        assertThat(asked).containsExactly("https://a.example", "https://b.example").inOrder()
        loader.load("https://c.example")
        assertThat(loader.cachedUrls()).containsExactly("https://a.example", "https://c.example").inOrder()
        // "b" was dropped, so it's asked for again.
        assertThat(loader.load("https://b.example")?.url).isEqualTo("https://b.example")
        assertThat(asked.count { it == "https://b.example" }).isEqualTo(2)
    }

    @Test
    fun `failures are asked again only after a while`() = runTest {
        var time = 1_000L
        var calls = 0
        val loader = OmniaLinkPreviewLoader(
            enabled = { true },
            scope = backgroundScope,
            dispatcher = UnconfinedTestDispatcher(testScheduler),
            now = { time },
            fetch = {
                calls++
                null
            },
        )
        assertThat(loader.load("https://a.example")).isNull()
        assertThat(loader.load("https://a.example")).isNull()
        assertThat(calls).isEqualTo(1)
        time += OmniaLinkPreviewLoader.FAILURE_RETRY_MS
        assertThat(loader.load("https://a.example")).isNull()
        assertThat(calls).isEqualTo(2)
    }

    @Test
    fun `nothing is asked while link previews are off, and asking resumes when they are turned back on`() = runTest {
        val prefs = InMemoryOmniaLinkPreviewsPrefs(initial = false)
        var calls = 0
        val loader = OmniaLinkPreviewLoader(
            enabled = { prefs.enabled.value },
            scope = backgroundScope,
            dispatcher = UnconfinedTestDispatcher(testScheduler),
            fetch = { url ->
                calls++
                preview(url)
            },
        )
        assertThat(loader.load("https://a.example")).isNull()
        assertThat(calls).isEqualTo(0)
        assertThat(loader.cachedUrls()).isEmpty()
        prefs.setEnabled(true)
        assertThat(loader.load("https://a.example")?.url).isEqualTo("https://a.example")
        assertThat(calls).isEqualTo(1)
        prefs.setEnabled(false)
        assertThat(loader.load("https://b.example")).isNull()
        assertThat(calls).isEqualTo(1)
    }

    @Test
    fun `link previews are on by default and the setting is observable`() {
        val prefs = InMemoryOmniaLinkPreviewsPrefs()
        assertThat(prefs.enabled.value).isTrue()
        prefs.setEnabled(false)
        assertThat(prefs.enabled.value).isFalse()
        assertThat(OmniaLinkPreviews.None.enabled.value).isTrue()
    }
}
