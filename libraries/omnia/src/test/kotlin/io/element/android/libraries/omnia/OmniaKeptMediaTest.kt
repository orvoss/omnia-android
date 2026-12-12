/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.media.MediaSource
import io.element.android.libraries.matrix.api.media.VideoInfo
import io.element.android.libraries.matrix.api.timeline.item.event.ImageMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.TextMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.VideoMessageType
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.Base64
import kotlin.time.Duration.Companion.days

class OmniaKeptMediaTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val key = ByteArray(32) { it.toByte() }
    private val iv = ByteArray(16).also { it[0] = 7 }
    private val encrypted = MediaSource(
        url = "mxc://example.com/photo",
        json = """{"key":{"alg":"A256CTR","k":"${b64(key)}"},"iv":"${b64(iv)}"}""",
    )

    @Test
    fun `a kept file is decrypted with the message's key`() {
        val media = OmniaKeptMedia(folder.newFolder("kept"))
        val photo = "a photo, long enough to span more than one AES block".toByteArray()
        // Kept as the server stores it: encrypted (CTR encrypts and decrypts alike).
        media.fileOf(encrypted).writeBytes(omniaCtrCipher(key, iv, 0).doFinal(photo))
        assertThat(media.read(encrypted)).isEqualTo(photo)
        assertThat(media.read(MediaSource("mxc://example.com/other"))).isNull()
    }

    @Test
    fun `the chat's download is kept only for a wanted message, as the server stores it`() {
        val media = OmniaKeptMedia(folder.newFolder("kept"))
        val photo = "the decrypted photo".toByteArray()
        media.save(encrypted, photo)
        assertThat(media.read(encrypted)).isNull()
        assertThat(media.want(ImageMessageType("p.jpg", null, null, encrypted, null))).isTrue()
        media.save(encrypted, photo)
        assertThat(media.read(encrypted)).isEqualTo(photo)
        assertThat(media.fileOf(encrypted).readBytes()).isEqualTo(omniaCtrCipher(key, iv, 0).doFinal(photo))
        // Kept already: nothing more to fetch.
        assertThat(media.want(ImageMessageType("p.jpg", null, null, encrypted, null))).isFalse()
    }

    @Test
    fun `old files go, then the oldest until the rest fit`() {
        val media = OmniaKeptMedia(folder.newFolder("kept"), maxBytes = 25, keepFor = 7.days)
        val now = System.currentTimeMillis()
        fun file(name: String, size: Int, ageMs: Long) = MediaSource("mxc://s/$name").let { source ->
            media.fileOf(source).apply {
                writeBytes(ByteArray(size))
                setLastModified(now - ageMs)
            }
        }
        val tooOld = file("old", 1, 8.days.inWholeMilliseconds)
        val oldest = file("a", 10, 3_000)
        val middle = file("b", 10, 2_000)
        val newest = file("c", 10, 1_000)
        media.prune(now)
        assertThat(tooOld.exists()).isFalse()
        assertThat(oldest.exists()).isFalse()
        assertThat(middle.exists()).isTrue()
        assertThat(newest.exists()).isTrue()
    }

    @Test
    fun `photos, video thumbnails and short videos are kept`() {
        val thumbnail = MediaSource("mxc://s/thumb")
        assertThat(OmniaKeptMedia.sourcesOf(ImageMessageType("p.jpg", null, null, encrypted, null)).map { it.first }).containsExactly(encrypted)
        fun video(size: Long) = VideoMessageType("v.mp4", null, null, encrypted, VideoInfo(null, null, null, null, size, null, thumbnail, null))
        assertThat(OmniaKeptMedia.sourcesOf(video(5_000_000)).map { it.first }).containsExactly(thumbnail, encrypted)
        assertThat(OmniaKeptMedia.sourcesOf(video(50_000_000)).map { it.first }).containsExactly(thumbnail)
        assertThat(OmniaKeptMedia.sourcesOf(TextMessageType("hi", null))).isEmpty()
    }

    private fun b64(bytes: ByteArray) = Base64.getEncoder().withoutPadding().encodeToString(bytes)
}
