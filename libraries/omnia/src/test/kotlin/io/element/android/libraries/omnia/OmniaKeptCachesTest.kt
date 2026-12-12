/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.media.MediaSource
import io.element.android.libraries.matrix.api.timeline.item.event.ImageMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.TextMessageType
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** [OmniaKeptMessagesCache] (the kept copies' look-ups) and [OmniaKeptMedia]'s throttled pruning. */
class OmniaKeptCachesTest {
    @get:Rule
    val folder = TemporaryFolder()

    private fun text(body: String) = TextMessageType(body, null)

    @Test
    fun `a look-up reads the database once, misses too`() {
        val cache = OmniaKeptMessagesCache(maxSize = 10)
        var reads = 0
        val load = {
            reads++
            text("kept")
        }
        repeat(3) { assertThat(cache.getOrLoad("\$a", load).getOrNull()).isEqualTo(text("kept")) }
        repeat(3) {
            assertThat(cache.getOrLoad("\$none") {
                reads++
                null
            }.getOrNull()).isNull()
        }
        assertThat(reads).isEqualTo(2)
    }

    @Test
    fun `a write updates the cached copy, a failed write and dropping old copies forget it`() {
        val cache = OmniaKeptMessagesCache(maxSize = 10)
        var stored: TextMessageType? = null
        var reads = 0
        val load = {
            reads++
            stored
        }
        assertThat(cache.getOrLoad("\$a", load).getOrNull()).isNull()
        stored = text("new")
        cache.put("\$a", stored)
        assertThat(cache.getOrLoad("\$a", load).getOrNull()).isEqualTo(text("new"))
        assertThat(reads).isEqualTo(1)

        cache.invalidate("\$a")
        stored = text("from the database")
        assertThat(cache.getOrLoad("\$a", load).getOrNull()).isEqualTo(text("from the database"))
        assertThat(reads).isEqualTo(2)

        cache.clear()
        stored = null
        assertThat(cache.getOrLoad("\$a", load).getOrNull()).isNull()
        assertThat(reads).isEqualTo(3)
    }

    @Test
    fun `the least recently used entry goes first`() {
        val cache = OmniaKeptMessagesCache(maxSize = 2)
        var reads = 0
        val load = {
            reads++
            text("x")
        }
        cache.getOrLoad("\$1", load)
        cache.getOrLoad("\$2", load)
        // Used again: now the newest.
        cache.getOrLoad("\$1", load)
        cache.getOrLoad("\$3", load)
        assertThat(cache.size).isEqualTo(2)
        assertThat(reads).isEqualTo(3)
        cache.getOrLoad("\$1", load)
        assertThat(reads).isEqualTo(3)
        cache.getOrLoad("\$2", load)
        assertThat(reads).isEqualTo(4)
    }

    @Test
    fun `a read that raced a write doesn't put its older answer back`() {
        val cache = OmniaKeptMessagesCache(maxSize = 10)
        val result = cache.getOrLoad("\$a") {
            // The writer stores the message while this read is under way.
            cache.put("\$a", text("written"))
            null
        }
        assertThat(result.getOrNull()).isNull()
        assertThat(cache.getOrLoad("\$a") { error("cached") }.getOrNull()).isEqualTo(text("written"))
    }

    @Test
    fun `a failed read isn't remembered`() {
        val cache = OmniaKeptMessagesCache(maxSize = 10)
        assertThat(cache.getOrLoad("\$a") { error("database") }.isFailure).isTrue()
        assertThat(cache.getOrLoad("\$a") { text("ok") }.getOrNull()).isEqualTo(text("ok"))
    }

    @Test
    fun `media is pruned when due, not after every saved file`() {
        var now = 0L
        val pruned = ArrayList<Runnable>()
        val dir = folder.newFolder("kept")
        val media = OmniaKeptMedia(dir, maxBytes = 1_000_000, clock = { now }, runPrune = { pruned += it })

        // The first save prunes (none yet), then the next ones don't, until it's due.
        media.pruneSoon(10)
        assertThat(pruned).hasSize(1)
        pruned.removeAt(0).run()
        repeat(OmniaKeptMedia.PRUNE_EVERY_SAVES - 1) { media.pruneSoon(10) }
        assertThat(pruned).isEmpty()
        // The Nth save since the last prune.
        media.pruneSoon(10)
        assertThat(pruned).hasSize(1)
        // While one is queued, no other is.
        media.pruneSoon(10)
        assertThat(pruned).hasSize(1)
        pruned.removeAt(0).run()

        // After PRUNE_EVERY_MS.
        media.pruneSoon(10)
        assertThat(pruned).isEmpty()
        now += OmniaKeptMedia.PRUNE_EVERY_MS
        media.pruneSoon(10)
        assertThat(pruned).hasSize(1)
        pruned.removeAt(0).run()

        // After a tenth of the space.
        media.pruneSoon(100_000)
        assertThat(pruned).hasSize(1)
    }

    @Test
    fun `saving media still keeps the folder within bounds`() {
        val pruned = ArrayList<Runnable>()
        val media = OmniaKeptMedia(folder.newFolder("kept"), maxBytes = 30, runPrune = { pruned += it })
        val sources = (1..3).map { MediaSource("mxc://example.com/photo$it") }
        sources.forEach { source ->
            assertThat(media.want(ImageMessageType("p.jpg", null, null, source, null))).isTrue()
            media.save(source, ByteArray(20))
        }
        // The first save asked for a prune (the second and third were a tenth of the space, but one was queued).
        assertThat(pruned).hasSize(1)
        pruned.single().run()
        assertThat(sources.count { media.has(it) }).isEqualTo(1)
    }
}
