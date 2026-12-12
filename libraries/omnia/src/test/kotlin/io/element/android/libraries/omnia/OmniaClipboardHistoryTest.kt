/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class OmniaClipboardHistoryTest {
    private fun OmniaClipboardHistory.text(text: String, at: Long = 1L, device: String? = "Desktop") =
        record(
            kind = OmniaClipboardHistoryKind.Text,
            preview = text,
            senderDevice = device,
            timestampMs = at,
            textContent = text,
        )

    @Test
    fun `items are newest first`() {
        val history = OmniaClipboardHistory()

        history.text("one", at = 1)
        history.text("two", at = 2)
        history.text("three", at = 3)

        assertThat(history.items().map { it.textContent }).containsExactly("three", "two", "one").inOrder()
        assertThat(history.itemsFlow.value).isEqualTo(history.items())
    }

    @Test
    fun `ids are unique and increase`() {
        val history = OmniaClipboardHistory()

        val ids = listOf("a", "b", "c").map { history.text(it).id }

        assertThat(ids).containsNoDuplicates()
        assertThat(ids).isInOrder()
    }

    @Test
    fun `the ring holds 8 items and evicts the oldest`() {
        val history = OmniaClipboardHistory()

        (1..10).forEach { history.text("item $it", at = it.toLong()) }

        assertThat(OmniaClipboardHistory.MAX_ITEMS).isEqualTo(8)
        assertThat(history.items()).hasSize(8)
        assertThat(history.items().first().textContent).isEqualTo("item 10")
        assertThat(history.items().last().textContent).isEqualTo("item 3")
    }

    @Test
    fun `a smaller capacity is respected and never below one`() {
        val small = OmniaClipboardHistory(capacity = 2)
        listOf("a", "b", "c").forEach { small.text(it) }
        assertThat(small.items().map { it.textContent }).containsExactly("c", "b").inOrder()

        val zero = OmniaClipboardHistory(capacity = 0)
        zero.text("a")
        zero.text("b")
        assertThat(zero.items().map { it.textContent }).containsExactly("b")
    }

    @Test
    fun `copying the same text again moves it to the front instead of adding a duplicate`() {
        val history = OmniaClipboardHistory()
        history.text("first", at = 1)
        history.text("second", at = 2)

        history.text("first", at = 3, device = "Laptop")

        assertThat(history.items().map { it.textContent }).containsExactly("first", "second").inOrder()
        assertThat(history.items().first().senderDevice).isEqualTo("Laptop")
        assertThat(history.items().first().timestampMs).isEqualTo(3L)
    }

    @Test
    fun `the same file by hash is one entry, and different files are kept apart`() {
        val history = OmniaClipboardHistory()
        fun file(name: String, sha: String, path: String) = history.record(
            kind = OmniaClipboardHistoryKind.File,
            preview = "$name · 1.0 KB",
            senderDevice = "Desktop",
            timestampMs = 1L,
            filePath = path,
            fileName = name,
            mimeType = "application/pdf",
            sha256 = sha,
        )

        file("a.pdf", "aaa", "/cache/1_a.pdf")
        file("b.pdf", "bbb", "/cache/2_b.pdf")
        file("a.pdf", "aaa", "/cache/3_a.pdf")

        assertThat(history.items().map { it.filePath }).containsExactly("/cache/3_a.pdf", "/cache/2_b.pdf").inOrder()
    }

    @Test
    fun `an image and a file with the same hash are different entries`() {
        val history = OmniaClipboardHistory()

        history.record(OmniaClipboardHistoryKind.Image, "pic", null, 1L, filePath = "/c/a.png", sha256 = "abc")
        history.record(OmniaClipboardHistoryKind.File, "file", null, 2L, filePath = "/c/a.bin", sha256 = "abc")

        assertThat(history.items().map { it.kind })
            .containsExactly(OmniaClipboardHistoryKind.File, OmniaClipboardHistoryKind.Image).inOrder()
    }

    @Test
    fun `clear empties the ring and the flow, and it can be used again`() {
        val history = OmniaClipboardHistory()
        history.text("one")
        history.text("two")

        history.clear()

        assertThat(history.items()).isEmpty()
        assertThat(history.itemsFlow.value).isEmpty()
        assertThat(history.toJson()).isEqualTo("[]")

        history.text("three")
        assertThat(history.items().map { it.textContent }).containsExactly("three")
    }

    @Test
    fun `json round trip keeps every field and the order`() {
        val history = OmniaClipboardHistory()
        history.text("hello \"world\"\nline two ✓", at = 10, device = "Desktop")
        history.record(
            kind = OmniaClipboardHistoryKind.Image,
            preview = "photo.png · 2.0 KB",
            senderDevice = null,
            timestampMs = 20L,
            filePath = "/cache/20_photo.png",
            fileName = "photo.png",
            mimeType = "image/png",
            sha256 = "deadbeef",
        )
        history.record(
            kind = OmniaClipboardHistoryKind.File,
            preview = "report.pdf · 1.0 MB",
            senderDevice = "Laptop",
            timestampMs = 30L,
            filePath = "/cache/30_report.pdf",
            fileName = "report.pdf",
            mimeType = "application/pdf",
        )

        val restored = OmniaClipboardHistory()
        assertThat(restored.restore(history.toJson())).isTrue()

        assertThat(restored.items()).isEqualTo(history.items())
        assertThat(restored.items().map { it.kind }).containsExactly(
            OmniaClipboardHistoryKind.File,
            OmniaClipboardHistoryKind.Image,
            OmniaClipboardHistoryKind.Text,
        ).inOrder()
        assertThat(restored.items()[1].senderDevice).isNull()
        assertThat(restored.items()[2].textContent).isEqualTo("hello \"world\"\nline two ✓")
    }

    @Test
    fun `ids carry on after a restore so a new item never reuses an id`() {
        val history = OmniaClipboardHistory()
        history.text("a")
        history.text("b")
        val highest = history.items().maxOf { it.id }

        val restored = OmniaClipboardHistory()
        restored.restore(history.toJson())
        val added = restored.text("c")

        assertThat(added.id).isGreaterThan(highest)
    }

    @Test
    fun `restore keeps only the newest items when more than the capacity are saved`() {
        val big = OmniaClipboardHistory(capacity = 20)
        (1..12).forEach { big.text("item $it") }

        val restored = OmniaClipboardHistory()
        assertThat(restored.restore(big.toJson())).isTrue()

        assertThat(restored.items()).hasSize(8)
        assertThat(restored.items().first().textContent).isEqualTo("item 12")
    }

    @Test
    fun `restore skips unreadable entries and refuses text that isn't a list`() {
        val history = OmniaClipboardHistory()
        history.text("keep me")

        assertThat(history.restore("not json")).isFalse()
        assertThat(history.restore("""{"id":1}""")).isFalse()
        assertThat(history.items().map { it.textContent }).containsExactly("keep me")

        val json = """[
            {"id":1,"kind":"Text","preview":"ok","timestampMs":5,"textContent":"ok"},
            {"id":2,"kind":"Unknown","preview":"bad kind"},
            {"kind":"Text","preview":"no id"},
            "junk"
        ]"""
        assertThat(history.restore(json)).isTrue()
        assertThat(history.items().map { it.textContent }).containsExactly("ok")
    }
}
