/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.EventId
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Test

class OmniaTelegramExtrasTest {
    @Test
    fun `the server's answer gives each message's album, buttons and link`() {
        val answer = Json.parseToJsonElement(
            """
            {"telegram": true, "messages": {
                "${'$'}a": {"album": "123", "buttons": null, "link": "tg://openmessage?user_id=1&message_id=2"},
                "${'$'}b": {"album": null, "link": "https://not-telegram", "buttons": [
                    [{"text": "Site", "type": "url", "url": "https://x"}, {"text": "Yes", "type": "callback", "data": "eTE="}],
                    [{"text": "Code", "type": "copy", "copy": "123"}, {"text": "Buy", "type": "other"}, {"text": "Bad", "type": "url"}],
                    [],
                    [{"text": "Menu", "type": "text"}]
                ]},
                "not an event": {"album": "1"}
            }}
            """.trimIndent()
        ).jsonObject
        val messages = OmniaServerTelegramExtras.parseMessages(answer)
        assertThat(messages.keys).containsExactly(EventId("${'$'}a"), EventId("${'$'}b"))
        val a = messages.getValue(EventId("${'$'}a"))
        assertThat(a.album).isEqualTo("123")
        assertThat(a.buttons).isEmpty()
        assertThat(a.link).startsWith("tg://")
        val b = messages.getValue(EventId("${'$'}b"))
        assertThat(b.album).isNull()
        assertThat(b.link).isNull()
        assertThat(b.buttons.map { row -> row.map { it.type } }).containsExactly(
            listOf(OmniaTelegramButton.Type.Url, OmniaTelegramButton.Type.Callback),
            listOf(OmniaTelegramButton.Type.Copy, OmniaTelegramButton.Type.Other, OmniaTelegramButton.Type.Other),
            listOf(OmniaTelegramButton.Type.Text),
        ).inOrder()
        assertThat(b.buttons[0][1].data).isEqualTo("eTE=")
        assertThat(b.buttons[1][0].copyText).isEqualTo("123")
    }

    @Test
    fun `the server's answer gives each message's Telegram reaction counts`() {
        val answer = Json.parseToJsonElement(
            """
            {"telegram": true, "messages": {
                "${'$'}a": {"album": null, "buttons": null, "link": null, "reactions": [["👍", 12], ["❤", 3], ["", 1], ["🔥", 0], "bad"]},
                "${'$'}b": {"album": null, "buttons": null, "link": null}
            }}
            """.trimIndent()
        ).jsonObject
        val messages = OmniaServerTelegramExtras.parseMessages(answer)
        assertThat(messages.getValue(EventId("${'$'}a")).reactions).containsExactly("👍" to 12, "❤" to 3).inOrder()
        assertThat(messages.getValue(EventId("${'$'}b")).reactions).isEmpty()
    }

    @Test
    fun `a channel post's comment count, discussion post link, and none without a comment section`() {
        val answer = Json.parseToJsonElement(
            """
            {"telegram": true, "messages": {
                "${'$'}a": {"comments": 4, "discussion_post": {"room": "!grp:s", "event_id": "${'$'}fwd", "link": "tg://privatepost?channel=9&post=5"}},
                "${'$'}b": {"comments": null},
                "${'$'}c": {}
            }}
            """.trimIndent()
        ).jsonObject
        val messages = OmniaServerTelegramExtras.parseMessages(answer)
        val a = messages.getValue(EventId("${'$'}a"))
        assertThat(a.comments).isEqualTo(4)
        assertThat(a.discussionPost).isEqualTo(
            OmniaTelegramChannelPost(
                roomId = io.element.android.libraries.matrix.api.core.RoomId("!grp:s"),
                eventId = EventId("${'$'}fwd"),
                link = "tg://privatepost?channel=9&post=5",
            )
        )
        assertThat(messages.getValue(EventId("${'$'}b")).comments).isNull()
        assertThat(messages.getValue(EventId("${'$'}c")).comments).isNull()
    }

    @Test
    fun `the comments answer gives each comment's text, links and Telegram link`() {
        val answer = Json.parseToJsonElement(
            """
            {"total": 3, "link": "tg://privatepost?channel=1&post=2&comment=10", "comments": [
                {"id": 10, "sender": "Channel", "text": "Link here", "timestamp": 1000, "media": null,
                 "links": [{"text": "here", "url": "https://x.example"}, {"text": "", "url": "https://y.example"}, {"url": ""}],
                 "link": "tg://privatepost?channel=1&post=2&comment=10", "reactions": [["👍", 2]], "chosen": ["👍"]},
                {"id": 11, "sender": "Bob", "text": "", "timestamp": 2000, "media": "photo", "links": [], "link": "https://no"},
                {"sender": "no id"}
            ]}
            """.trimIndent()
        ).jsonObject
        val comments = OmniaServerTelegramExtras.parseComments(answer)
        assertThat(comments.total).isEqualTo(3)
        assertThat(comments.link).startsWith("tg://")
        assertThat(comments.comments.map { it.id }).containsExactly(10L, 11L).inOrder()
        val first = comments.comments[0]
        assertThat(first.links).containsExactly("here" to "https://x.example", "https://y.example" to "https://y.example").inOrder()
        assertThat(first.link).startsWith("tg://")
        assertThat(comments.comments[1].media).isEqualTo("photo")
        assertThat(comments.comments[1].link).isNull()
        assertThat(first.chosen).containsExactly("👍")
        assertThat(comments.comments[1].chosen).isEmpty()
    }

    private class FakeClock(var now: Long = 1_000_000L) : () -> Long {
        override fun invoke() = now
    }

    private val jpeg = byteArrayOf(1, 2, 3)

    @Test
    fun `a real 404 or an empty answer stays missing past a minute`() {
        val clock = FakeClock()
        val cache = OmniaNegativeCache(failureTtlMs = 60_000L, clock = clock)
        assertThat(cache.record("avatar:a", Result.success(null))).isNull()
        assertThat(cache.record("avatar:b", Result.success(ByteArray(0)))).isNull()
        assertThat(cache.isMissing("avatar:a")).isTrue()
        assertThat(cache.isMissing("avatar:b")).isTrue()
        clock.now += 60_001L
        assertThat(cache.isMissing("avatar:a")).isTrue()
        clock.now += 24 * 3_600_000L
        assertThat(cache.isMissing("avatar:b")).isTrue()
    }

    @Test
    fun `a transient failure is only remembered for a minute, then asked again`() {
        val clock = FakeClock()
        val cache = OmniaNegativeCache(failureTtlMs = 60_000L, clock = clock)
        assertThat(cache.record("avatar:a", Result.failure(java.net.SocketTimeoutException("slow")))).isNull()
        assertThat(cache.isMissing("avatar:a")).isTrue()
        clock.now += 59_999L
        assertThat(cache.isMissing("avatar:a")).isTrue()
        clock.now += 1L
        // Expired: the next request goes to the server again, and its answer is used.
        assertThat(cache.isMissing("avatar:a")).isFalse()
        assertThat(cache.record("avatar:a", Result.success(jpeg))).isEqualTo(jpeg)
        assertThat(cache.isMissing("avatar:a")).isFalse()
    }

    @Test
    fun `a failure never downgrades a real miss, and a later picture clears one`() {
        val clock = FakeClock()
        val cache = OmniaNegativeCache(failureTtlMs = 60_000L, clock = clock)
        cache.markMissing("k")
        cache.markFailed("k")
        clock.now += 120_000L
        assertThat(cache.isMissing("k")).isTrue()

        cache.markFailed("other")
        assertThat(cache.record("other", Result.success(jpeg))).isEqualTo(jpeg)
        assertThat(cache.isMissing("other")).isFalse()
    }

    @Test
    fun `the negative cache is bounded, dropping the least recently used key`() {
        val cache = OmniaNegativeCache(maxEntries = 3, clock = FakeClock())
        listOf("a", "b", "c").forEach(cache::markMissing)
        // Reading "a" makes it the newest, so "b" goes first.
        assertThat(cache.isMissing("a")).isTrue()
        cache.markFailed("d")
        assertThat(cache.size).isEqualTo(3)
        assertThat(cache.isMissing("b")).isFalse()
        assertThat(cache.isMissing("a")).isTrue()
        assertThat(cache.isMissing("c")).isTrue()
        assertThat(cache.isMissing("d")).isTrue()
        repeat(100) { cache.markMissing("k$it") }
        assertThat(cache.size).isEqualTo(3)
    }

    @Test
    fun `the events asked about are bounded and asked again after the refresh time`() {
        val asked = OmniaLruCache<EventId, Long>(3)
        val ids = (1..5).map { EventId("${'$'}e$it") }
        assertThat(asked.claimStale(ids.take(2), now = 0L, refreshAfterMs = 300L)).containsExactlyElementsIn(ids.take(2)).inOrder()
        // Not again while fresh, nor twice in one call.
        assertThat(asked.claimStale(listOf(ids[0], ids[0], ids[2]), now = 100L, refreshAfterMs = 300L)).containsExactly(ids[2])
        // Past the refresh time.
        assertThat(asked.claimStale(listOf(ids[1]), now = 400L, refreshAfterMs = 300L)).containsExactly(ids[1])
        // Over capacity: the oldest are forgotten (and so asked again), memory stays bounded.
        asked.claimStale(listOf(ids[3], ids[4]), now = 500L, refreshAfterMs = 300L)
        assertThat(asked.size).isEqualTo(3)
        assertThat(asked.keys()).containsExactly(ids[1], ids[3], ids[4]).inOrder()
        assertThat(asked.claimStale(listOf(ids[0]), now = 510L, refreshAfterMs = 300L)).containsExactly(ids[0])
    }

    @Test
    fun `the extras kept per event are bounded, the oldest dropped and a re-found event made the newest`() {
        fun extra(album: String) = OmniaTelegramMessageExtras(album = album, buttons = emptyList(), link = null)
        fun id(n: Int) = EventId("${'$'}e$n")
        val first = (1..3).associate { id(it) to extra("old$it") }
        val merged = first.mergedBounded(mapOf(id(1) to extra("new1"), id(4) to extra("new4")), max = 3)
        assertThat(merged.keys).containsExactly(id(3), id(1), id(4)).inOrder()
        assertThat(merged.getValue(id(1)).album).isEqualTo("new1")
        assertThat(merged.getValue(id(3)).album).isEqualTo("old3")

        var big: Map<EventId, OmniaTelegramMessageExtras> = emptyMap()
        for (batch in 0 until 60) {
            big = big.mergedBounded((0 until 100).associate { id(batch * 100 + it) to extra("x") }, max = 5_000)
            assertThat(big.size).isAtMost(5_000)
        }
        assertThat(big.size).isEqualTo(5_000)
        assertThat(big).containsKey(id(5_999))
        assertThat(big).doesNotContainKey(id(0))
        // Nothing found: unchanged.
        assertThat(big.mergedBounded(emptyMap(), max = 5_000)).isEqualTo(big)
    }
}
