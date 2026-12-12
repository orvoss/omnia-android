/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.media.AudioInfo
import io.element.android.libraries.matrix.api.media.FileInfo
import io.element.android.libraries.matrix.api.media.GalleryItemInfo
import io.element.android.libraries.matrix.api.media.ImageInfo
import io.element.android.libraries.matrix.api.media.MediaUploadHandler
import io.element.android.libraries.matrix.api.media.VideoInfo
import io.element.android.libraries.matrix.api.room.CreateTimelineParams
import io.element.android.libraries.matrix.api.room.IntentionalMention
import io.element.android.libraries.matrix.api.room.JoinedRoom
import io.element.android.libraries.matrix.api.timeline.MsgType
import io.element.android.libraries.matrix.api.timeline.Timeline
import java.io.File
import kotlin.coroutines.cancellation.CancellationException

/**
 * [room], whose live (and threaded) timelines translate text messages before sending them when outgoing translation is on for it
 * ([OmniaTranslations.outgoingLanguage]), like writing in English to a Chinese chat. Off, it sends as usual. A photo, video or
 * file sent with text always goes as two messages, the file and then the text (the owner's choice; some networks, like
 * Instagram, drop captions). Multi-media galleries are also sent as individual media messages in order (followed by any caption),
 * because mautrix bridges reject `dm.filament.gallery`.
 */
fun omniaTranslatingRoom(room: JoinedRoom, translations: OmniaTranslations): JoinedRoom {
    return OmniaTranslatingRoom(
        room = room,
        liveTimeline = OmniaTranslatingTimeline(room.liveTimeline, room.roomId.value, translations),
        translations = translations,
    )
}

private class OmniaTranslatingRoom(
    private val room: JoinedRoom,
    override val liveTimeline: Timeline,
    private val translations: OmniaTranslations,
) : JoinedRoom by room {
    override suspend fun createTimeline(createTimelineParams: CreateTimelineParams): Result<Timeline> {
        return room.createTimeline(createTimelineParams).map { timeline ->
            if (createTimelineParams is CreateTimelineParams.Threaded) {
                OmniaTranslatingTimeline(timeline, room.roomId.value, translations)
            } else {
                timeline
            }
        }
    }
}

class OmniaTranslatingTimeline(
    val inner: Timeline,
    private val roomId: String,
    private val translations: OmniaTranslations,
) : Timeline by inner {
    /** Sends the file without its caption, then the caption as its own text message. */
    private suspend fun withCaption(
        caption: String?,
        formattedCaption: String?,
        send: suspend (caption: String?, formattedCaption: String?) -> Result<MediaUploadHandler>,
    ): Result<MediaUploadHandler> {
        if (caption.isNullOrBlank()) return send(caption, formattedCaption)
        return send(null, null).onSuccess { sendMessage(caption, formattedCaption, emptyList()) }
    }

    override suspend fun sendImage(
        file: File,
        thumbnailFile: File?,
        imageInfo: ImageInfo,
        caption: String?,
        formattedCaption: String?,
        inReplyToEventId: EventId?,
    ) = withCaption(caption, formattedCaption) { c, f -> inner.sendImage(file, thumbnailFile, imageInfo, c, f, inReplyToEventId) }

    override suspend fun sendVideo(
        file: File,
        thumbnailFile: File?,
        videoInfo: VideoInfo,
        caption: String?,
        formattedCaption: String?,
        inReplyToEventId: EventId?,
    ) = withCaption(caption, formattedCaption) { c, f -> inner.sendVideo(file, thumbnailFile, videoInfo, c, f, inReplyToEventId) }

    override suspend fun sendAudio(
        file: File,
        audioInfo: AudioInfo,
        caption: String?,
        formattedCaption: String?,
        inReplyToEventId: EventId?,
    ) = withCaption(caption, formattedCaption) { c, f -> inner.sendAudio(file, audioInfo, c, f, inReplyToEventId) }

    override suspend fun sendFile(
        file: File,
        fileInfo: FileInfo,
        caption: String?,
        formattedCaption: String?,
        inReplyToEventId: EventId?,
    ) = withCaption(caption, formattedCaption) { c, f -> inner.sendFile(file, fileInfo, c, f, inReplyToEventId) }

    /**
     * Sends each item as its own standard media message instead of `dm.filament.gallery`, which mautrix bridges reject as
     * unsupported. Only the first item carries [inReplyToEventId] (which in a merged chat also routes the rest of the batch
     * and any caption to that message's room).
     */
    override suspend fun sendGallery(
        items: List<GalleryItemInfo>,
        caption: String?,
        formattedCaption: String?,
        inReplyToEventId: EventId?,
    ): Result<MediaUploadHandler> {
        return Result.success(
            object : MediaUploadHandler {
                @Volatile
                private var cancelled = false

                @Volatile
                private var active: MediaUploadHandler? = null

                override suspend fun await(): Result<Unit> {
                    try {
                        for ((index, item) in items.withIndex()) {
                            if (cancelled) return Result.failure(CancellationException("Media upload cancelled"))
                            val reply = if (index == 0) inReplyToEventId else null
                            val handler = sendGalleryItem(item, reply).getOrElse { return Result.failure(it) }
                            active = handler
                            if (cancelled) {
                                handler.cancel()
                                active = null
                                return Result.failure(CancellationException("Media upload cancelled"))
                            }
                            val result = handler.await()
                            active = null
                            if (result.isFailure) return result
                        }
                        if (cancelled) return Result.failure(CancellationException("Media upload cancelled"))
                        if (!caption.isNullOrBlank()) {
                            sendMessage(caption, formattedCaption, emptyList())
                        }
                        return Result.success(Unit)
                    } catch (e: CancellationException) {
                        cancelled = true
                        active?.cancel()
                        active = null
                        throw e
                    }
                }

                override fun cancel() {
                    cancelled = true
                    active?.cancel()
                }
            }
        )
    }

    private suspend fun sendGalleryItem(
        item: GalleryItemInfo,
        inReplyToEventId: EventId?,
    ): Result<MediaUploadHandler> = when (item) {
        is GalleryItemInfo.Image -> inner.sendImage(item.file, item.thumbnailFile, item.imageInfo, null, null, inReplyToEventId)
        is GalleryItemInfo.Video -> inner.sendVideo(item.file, item.thumbnailFile, item.videoInfo, null, null, inReplyToEventId)
        is GalleryItemInfo.Audio -> inner.sendAudio(item.file, item.audioInfo, null, null, inReplyToEventId)
        is GalleryItemInfo.MediaFile -> inner.sendFile(item.file, item.fileInfo, null, null, inReplyToEventId)
    }

    // The text to send: translated (losing formatting) if outgoing translation is on and it worked, else as written.
    private suspend fun outgoing(body: String, htmlBody: String?): Pair<String, String?> {
        val language = translations.outgoingLanguage(roomId) ?: return body to htmlBody
        val translated = translations.translate(listOf(body), target = language).firstOrNull()?.text ?: return body to htmlBody
        return translated to null
    }

    override suspend fun sendMessage(
        body: String,
        htmlBody: String?,
        intentionalMentions: List<IntentionalMention>,
        msgType: MsgType,
        asPlainText: Boolean,
    ): Result<Unit> {
        val (text, html) = outgoing(body, htmlBody)
        return inner.sendMessage(text, html, intentionalMentions, msgType, asPlainText)
    }

    override suspend fun replyMessage(
        repliedToEventId: EventId,
        body: String,
        htmlBody: String?,
        intentionalMentions: List<IntentionalMention>,
        fromNotification: Boolean,
        msgType: MsgType,
    ): Result<Unit> {
        val (text, html) = outgoing(body, htmlBody)
        return inner.replyMessage(repliedToEventId, text, html, intentionalMentions, fromNotification, msgType)
    }
}

/** The merged chat's timeline under any Omnia wrapper, or null if this isn't a merged chat. */
fun Timeline.asMergedTimeline(): MergedTimeline? = when (this) {
    is MergedTimeline -> this
    is OmniaTranslatingTimeline -> inner.asMergedTimeline()
    else -> null
}
