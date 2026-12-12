/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.ThreadId
import io.element.android.libraries.matrix.api.core.UniqueId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.media.AudioInfo
import io.element.android.libraries.matrix.api.media.FileInfo
import io.element.android.libraries.matrix.api.media.GalleryItemInfo
import io.element.android.libraries.matrix.api.media.ImageInfo
import io.element.android.libraries.matrix.api.media.MediaUploadHandler
import io.element.android.libraries.matrix.api.media.VideoInfo
import io.element.android.libraries.matrix.api.room.CreateTimelineParams
import io.element.android.libraries.matrix.api.timeline.MatrixTimelineItem
import io.element.android.libraries.matrix.test.media.FakeMediaUploadHandler
import io.element.android.libraries.matrix.test.room.FakeBaseRoom
import io.element.android.libraries.matrix.test.room.FakeJoinedRoom
import io.element.android.libraries.matrix.test.timeline.FakeTimeline
import io.element.android.libraries.matrix.test.timeline.aMessageContent
import io.element.android.libraries.matrix.test.timeline.anEventTimelineItem
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Test
import java.io.File
import kotlin.coroutines.cancellation.CancellationException

class OmniaTranslatingRoomTest {
    private val roomId = RoomId("!room:example.com")
    private val replyId = EventId("\$reply")

    @Test
    fun `sendGallery sends each item as its own media message in order then the caption`() = runTest {
        val calls = mutableListOf<String>()
        val timeline = FakeTimeline().apply {
            sendGalleryLambda = { _, _, _, _ -> error("dm.filament.gallery should not be sent") }
            sendImageLambda = { file, _, _, caption, _, reply ->
                calls += "image:${file.name}:caption=$caption:reply=${reply?.value}"
                Result.success(FakeMediaUploadHandler())
            }
            sendVideoLambda = { file, _, _, caption, _, reply ->
                calls += "video:${file.name}:caption=$caption:reply=${reply?.value}"
                Result.success(FakeMediaUploadHandler())
            }
            sendAudioLambda = { file, _, caption, _, reply ->
                calls += "audio:${file.name}:caption=$caption:reply=${reply?.value}"
                Result.success(FakeMediaUploadHandler())
            }
            sendFileLambda = { file, _, caption, _, reply ->
                calls += "file:${file.name}:caption=$caption:reply=${reply?.value}"
                Result.success(FakeMediaUploadHandler())
            }
            sendMessageLambda = { body, html, _, _, _ ->
                calls += "text:$body:html=$html"
                Result.success(Unit)
            }
        }
        val wrapped = omniaTranslatingRoom(FakeJoinedRoom(baseRoom = FakeBaseRoom(roomId = roomId), liveTimeline = timeline), OmniaTranslations.None)
        val items = listOf(
            GalleryItemInfo.Image(File("p1.jpg"), anImageInfo(), null),
            GalleryItemInfo.Video(File("v1.mp4"), aVideoInfo(), null),
            GalleryItemInfo.Audio(File("a1.ogg"), anAudioInfo()),
            GalleryItemInfo.MediaFile(File("f1.pdf"), aFileInfo()),
        )

        val result = wrapped.liveTimeline.sendGallery(items, caption = "hello", formattedCaption = "<b>hello</b>", inReplyToEventId = replyId)
            .getOrThrow()
            .await()

        assertThat(result.isSuccess).isTrue()
        assertThat(calls).containsExactly(
            "image:p1.jpg:caption=null:reply=\$reply",
            "video:v1.mp4:caption=null:reply=null",
            "audio:a1.ogg:caption=null:reply=null",
            "file:f1.pdf:caption=null:reply=null",
            "text:hello:html=<b>hello</b>",
        ).inOrder()
    }

    @Test
    fun `sendGallery omits caption message when caption is blank`() = runTest {
        val calls = mutableListOf<String>()
        val timeline = FakeTimeline().apply {
            sendGalleryLambda = { _, _, _, _ -> error("dm.filament.gallery should not be sent") }
            sendImageLambda = { file, _, _, _, _, _ ->
                calls += "image:${file.name}"
                Result.success(FakeMediaUploadHandler())
            }
            sendMessageLambda = { body, _, _, _, _ ->
                calls += "text:$body"
                Result.success(Unit)
            }
        }
        val wrapped = omniaTranslatingRoom(FakeJoinedRoom(baseRoom = FakeBaseRoom(roomId = roomId), liveTimeline = timeline), OmniaTranslations.None)
        val items = listOf(
            GalleryItemInfo.Image(File("p1.jpg"), anImageInfo(), null),
            GalleryItemInfo.Image(File("p2.jpg"), anImageInfo(), null),
        )

        wrapped.liveTimeline.sendGallery(items, caption = "   ", formattedCaption = null, inReplyToEventId = null)
            .getOrThrow()
            .await()

        assertThat(calls).containsExactly("image:p1.jpg", "image:p2.jpg").inOrder()
    }

    @Test
    fun `sendGallery stops on failure and does not send remaining items or caption`() = runTest {
        val calls = mutableListOf<String>()
        val failure = IllegalStateException("upload failed")
        val timeline = FakeTimeline().apply {
            sendImageLambda = { file, _, _, _, _, _ ->
                calls += "image:${file.name}"
                if (file.name == "p1.jpg") {
                    Result.success(FakeMediaUploadHandler(Result.failure(failure)))
                } else {
                    Result.success(FakeMediaUploadHandler())
                }
            }
            sendMessageLambda = { body, _, _, _, _ ->
                calls += "text:$body"
                Result.success(Unit)
            }
        }
        val wrapped = omniaTranslatingRoom(FakeJoinedRoom(baseRoom = FakeBaseRoom(roomId = roomId), liveTimeline = timeline), OmniaTranslations.None)
        val items = listOf(
            GalleryItemInfo.Image(File("p1.jpg"), anImageInfo(), null),
            GalleryItemInfo.Image(File("p2.jpg"), anImageInfo(), null),
        )

        val result = wrapped.liveTimeline.sendGallery(items, caption = "caption", formattedCaption = null, inReplyToEventId = null)
            .getOrThrow()
            .await()

        assertThat(result.exceptionOrNull()).isSameInstanceAs(failure)
        assertThat(calls).containsExactly("image:p1.jpg")
    }

    @Test
    fun `sendGallery cancels the active upload and skips remaining items when cancelled`() = runTest {
        val calls = mutableListOf<String>()
        val started = CompletableDeferred<Unit>()
        val gate = CompletableDeferred<Unit>()
        var firstCancelled = false
        val timeline = FakeTimeline().apply {
            sendImageLambda = { file, _, _, _, _, _ ->
                calls += "image:${file.name}"
                Result.success(
                    object : MediaUploadHandler {
                        override suspend fun await(): Result<Unit> {
                            started.complete(Unit)
                            gate.await()
                            return Result.success(Unit)
                        }

                        override fun cancel() {
                            firstCancelled = true
                        }
                    }
                )
            }
        }
        val wrapped = omniaTranslatingRoom(FakeJoinedRoom(baseRoom = FakeBaseRoom(roomId = roomId), liveTimeline = timeline), OmniaTranslations.None)
        val items = listOf(
            GalleryItemInfo.Image(File("p1.jpg"), anImageInfo(), null),
            GalleryItemInfo.Image(File("p2.jpg"), anImageInfo(), null),
        )

        val handler = wrapped.liveTimeline.sendGallery(items, caption = "caption", formattedCaption = null, inReplyToEventId = null).getOrThrow()
        val job = async { handler.await() }
        started.await()

        job.cancel()
        assertThat(runCatching { job.await() }.exceptionOrNull()).isInstanceOf(CancellationException::class.java)
        assertThat(firstCancelled).isTrue()
        assertThat(calls).containsExactly("image:p1.jpg")
    }

    @Test
    fun `sendGallery in a merged chat replying to a secondary room routes all items and caption there`() = runTest {
        val mainCalls = mutableListOf<String>()
        val secondaryCalls = mutableListOf<String>()
        val secondaryReplyId = EventId("\$secondary-msg")
        val mainTimeline = FakeTimeline().apply {
            sendImageLambda = { file, _, _, _, _, _ ->
                mainCalls += "image:${file.name}"
                Result.success(FakeMediaUploadHandler())
            }
            sendMessageLambda = { body, _, _, _, _ ->
                mainCalls += "text:$body"
                Result.success(Unit)
            }
        }
        val secondaryTimeline = FakeTimeline(
            timelineItems = MutableStateFlow(
                listOf(
                    MatrixTimelineItem.Event(
                        uniqueId = UniqueId(secondaryReplyId.value),
                        event = anEventTimelineItem(
                            eventId = secondaryReplyId,
                            timestamp = 100L,
                            sender = UserId("@facebook_1:example.com"),
                            content = aMessageContent(body = "hi"),
                        ),
                    )
                )
            ),
        ).apply {
            sendImageLambda = { file, _, _, _, _, reply ->
                secondaryCalls += "image:${file.name}:reply=${reply?.value}"
                Result.success(FakeMediaUploadHandler())
            }
            sendMessageLambda = { body, _, _, _, _ ->
                secondaryCalls += "text:$body"
                Result.success(Unit)
            }
        }
        val merged = MergedTimeline(
            main = MergedTimeline.Member(RoomId("!main:example.com"), OmniaNetwork.Discord, name = null, timeline = mainTimeline),
            coroutineScope = backgroundScope,
        )
        merged.addMember(MergedTimeline.Member(RoomId("!secondary:example.com"), OmniaNetwork.Meta, name = null, timeline = secondaryTimeline))
        merged.timelineItems.first { items -> items.any { (it as? MatrixTimelineItem.Event)?.eventId == secondaryReplyId } }

        val wrapped = OmniaTranslatingTimeline(merged, "!main:example.com", OmniaTranslations.None)
        val items = listOf(
            GalleryItemInfo.Image(File("p1.jpg"), anImageInfo(), null),
            GalleryItemInfo.Image(File("p2.jpg"), anImageInfo(), null),
        )

        wrapped.sendGallery(items, caption = "both", formattedCaption = null, inReplyToEventId = secondaryReplyId)
            .getOrThrow()
            .await()

        assertThat(mainCalls).isEmpty()
        assertThat(secondaryCalls).containsExactly(
            "image:p1.jpg:reply=\$secondary-msg",
            "image:p2.jpg:reply=null",
            "text:both",
        ).inOrder()
    }

    @Test
    fun `createTimeline wraps threaded timelines so galleries split there too`() = runTest {
        val calls = mutableListOf<String>()
        val threaded = FakeTimeline().apply {
            sendGalleryLambda = { _, _, _, _ -> error("dm.filament.gallery should not be sent") }
            sendImageLambda = { file, _, _, _, _, _ ->
                calls += "image:${file.name}"
                Result.success(FakeMediaUploadHandler())
            }
        }
        val focused = FakeTimeline()
        val room = FakeJoinedRoom(
            baseRoom = FakeBaseRoom(roomId = roomId),
            createTimelineResult = { params ->
                when (params) {
                    is CreateTimelineParams.Threaded -> Result.success(threaded)
                    else -> Result.success(focused)
                }
            },
        )
        val wrapped = omniaTranslatingRoom(room, OmniaTranslations.None)

        val threadedTimeline = wrapped.createTimeline(CreateTimelineParams.Threaded(ThreadId("\$root"))).getOrThrow()
        assertThat(threadedTimeline).isInstanceOf(OmniaTranslatingTimeline::class.java)
        threadedTimeline.sendGallery(
            items = listOf(
                GalleryItemInfo.Image(File("p1.jpg"), anImageInfo(), null),
                GalleryItemInfo.Image(File("p2.jpg"), anImageInfo(), null),
            ),
            caption = null,
            formattedCaption = null,
            inReplyToEventId = null,
        ).getOrThrow().await()

        assertThat(calls).containsExactly("image:p1.jpg", "image:p2.jpg").inOrder()
        assertThat(wrapped.createTimeline(CreateTimelineParams.Focused(EventId("\$msg"))).getOrThrow()).isSameInstanceAs(focused)
    }

    @Test
    fun `sendGallery translates outgoing caption when outgoing translation is on`() = runTest {
        val sent = mutableListOf<Pair<String, String?>>()
        val timeline = FakeTimeline().apply {
            sendImageLambda = { _, _, _, _, _, _ -> Result.success(FakeMediaUploadHandler()) }
            sendMessageLambda = { body, html, _, _, _ ->
                sent += body to html
                Result.success(Unit)
            }
        }
        val translations = object : OmniaTranslations by OmniaTranslations.None {
            override fun outgoingLanguage(roomId: String): String = "es"
            override suspend fun translate(texts: List<String>, target: String): List<OmniaTranslated?> {
                return texts.map { OmniaTranslated("hola", "en") }
            }
        }
        val wrapped = omniaTranslatingRoom(FakeJoinedRoom(baseRoom = FakeBaseRoom(roomId = roomId), liveTimeline = timeline), translations)

        wrapped.liveTimeline.sendGallery(
            items = listOf(GalleryItemInfo.Image(File("p1.jpg"), anImageInfo(), null)),
            caption = "hello",
            formattedCaption = "<b>hello</b>",
            inReplyToEventId = null,
        ).getOrThrow().await()

        assertThat(sent).containsExactly("hola" to null)
    }

    private fun anImageInfo() = ImageInfo(
        height = null,
        width = null,
        mimetype = "image/jpeg",
        size = null,
        thumbnailInfo = null,
        thumbnailSource = null,
        blurhash = null,
    )

    private fun aVideoInfo() = VideoInfo(
        duration = null,
        height = null,
        width = null,
        mimetype = "video/mp4",
        size = null,
        thumbnailInfo = null,
        thumbnailSource = null,
        blurhash = null,
    )

    private fun anAudioInfo() = AudioInfo(
        duration = null,
        size = null,
        mimetype = "audio/ogg",
    )

    private fun aFileInfo() = FileInfo(
        mimetype = "application/pdf",
        size = null,
        thumbnailInfo = null,
        thumbnailSource = null,
    )
}
