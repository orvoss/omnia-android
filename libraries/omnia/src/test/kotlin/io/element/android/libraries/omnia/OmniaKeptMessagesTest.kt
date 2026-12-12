/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.media.AudioDetails
import io.element.android.libraries.matrix.api.media.AudioInfo
import io.element.android.libraries.matrix.api.media.FileInfo
import io.element.android.libraries.matrix.api.media.ImageInfo
import io.element.android.libraries.matrix.api.media.MediaSource
import io.element.android.libraries.matrix.api.media.ThumbnailInfo
import io.element.android.libraries.matrix.api.media.VideoInfo
import io.element.android.libraries.matrix.api.timeline.item.event.EmoteMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.FileMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.FormattedBody
import io.element.android.libraries.matrix.api.timeline.item.event.GalleryMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.ImageMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.LocationMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.MessageFormat
import io.element.android.libraries.matrix.api.timeline.item.event.NoticeMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.TextMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.VideoMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.VoiceMessageType
import kotlinx.collections.immutable.persistentListOf
import org.junit.Test
import kotlin.time.Duration.Companion.seconds

class OmniaKeptMessagesTest {
    private val encrypted = MediaSource("mxc://example.com/abc", """{"key":{"k":"secret"},"iv":"x"}""")
    private val thumbnail = ThumbnailInfo(height = 90, width = 160, mimetype = "image/jpeg", size = 1200)

    @Test
    fun `messages come back as they were kept`() {
        listOf(
            TextMessageType("Hello \"there\"\nfriend", FormattedBody(MessageFormat.HTML, "<b>Hello</b>")),
            TextMessageType("plain", null),
            NoticeMessageType("notice", null),
            EmoteMessageType("waves", null),
            ImageMessageType(
                filename = "photo.jpg",
                caption = "Look",
                formattedCaption = null,
                source = encrypted,
                info = ImageInfo(1080, 1920, "image/jpeg", 300_000, thumbnail, MediaSource("mxc://example.com/thumb"), "LEHV6nWB"),
            ),
            VideoMessageType(
                filename = "clip.mp4",
                caption = null,
                formattedCaption = null,
                source = encrypted,
                info = VideoInfo(12.seconds, 720, 1280, "video/mp4", 5_000_000, null, null, null),
            ),
            VoiceMessageType(
                filename = "voice.ogg",
                caption = null,
                formattedCaption = null,
                source = encrypted,
                info = AudioInfo(3.seconds, 4000, "audio/ogg"),
                details = AudioDetails(3.seconds, persistentListOf(0.5f, 1f)),
            ),
            FileMessageType("doc.pdf", "The doc", FormattedBody(MessageFormat.HTML, "The <i>doc</i>"), encrypted, FileInfo("application/pdf", 10, null, null)),
            LocationMessageType("Here", "geo:1,2", "Home", null),
        ).forEach { type ->
            val encoded = OmniaKeptMessageCodec.encode(type)
            assertThat(encoded).isNotNull()
            assertThat(OmniaKeptMessageCodec.decode(encoded!!)).isEqualTo(type)
        }
    }

    @Test
    fun `galleries and broken copies aren't kept`() {
        assertThat(OmniaKeptMessageCodec.encode(GalleryMessageType("album", null, emptyList()))).isNull()
        assertThat(OmniaKeptMessageCodec.decode("not json")).isNull()
        assertThat(OmniaKeptMessageCodec.decode("""{"kind":"image"}""")).isNull()
    }
}
