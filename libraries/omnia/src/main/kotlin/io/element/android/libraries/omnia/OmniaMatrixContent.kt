/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import io.element.android.libraries.matrix.api.media.AudioInfo
import io.element.android.libraries.matrix.api.media.FileInfo
import io.element.android.libraries.matrix.api.media.ImageInfo
import io.element.android.libraries.matrix.api.media.MediaSource
import io.element.android.libraries.matrix.api.media.ThumbnailInfo
import io.element.android.libraries.matrix.api.media.VideoInfo
import io.element.android.libraries.matrix.api.timeline.item.event.AudioMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.EmoteMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.FileMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.FormattedBody
import io.element.android.libraries.matrix.api.timeline.item.event.ImageMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.MessageFormat
import io.element.android.libraries.matrix.api.timeline.item.event.MessageType
import io.element.android.libraries.matrix.api.timeline.item.event.NoticeMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.TextMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.VideoMessageType
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlin.time.Duration.Companion.milliseconds

/**
 * Omnia: an `m.room.message` event's content, as the server sends it (unencrypted), as a [MessageType]. For events the
 * SDK doesn't give us: a deleted message's content read back from the server, server-side search results. Text,
 * notices, emotes, photos, videos, audio and files; null for anything else (and encrypted media, which unencrypted
 * chats don't have).
 */
object OmniaMatrixContent {
    fun messageType(content: JsonObject): MessageType? {
        val body = content.string("body") ?: return null
        val formatted = content.string("formatted_body")?.let { html ->
            FormattedBody(if (content.string("format") == "org.matrix.custom.html") MessageFormat.HTML else MessageFormat.UNKNOWN, html)
        }
        val msgtype = content.string("msgtype") ?: return null
        if (msgtype in setOf("m.text", "m.notice", "m.emote")) {
            return when (msgtype) {
                "m.notice" -> NoticeMessageType(body, formatted)
                "m.emote" -> EmoteMessageType(body, formatted)
                else -> TextMessageType(body, formatted)
            }
        }
        val source = content.string("url")?.let { MediaSource(it) } ?: return null
        // With a filename, the body is the caption (if it's not just the filename again).
        val filename = content.string("filename") ?: body
        val caption = body.takeIf { content.string("filename") != null && it != filename }
        val captionFormatted = formatted.takeIf { caption != null }
        val info = content.obj("info")
        val thumbnailSource = info?.string("thumbnail_url")?.let { MediaSource(it) }
        val thumbnailInfo = info?.obj("thumbnail_info")?.let { thumb ->
            ThumbnailInfo(height = thumb.long("h"), width = thumb.long("w"), mimetype = thumb.string("mimetype"), size = thumb.long("size"))
        }
        return when (msgtype) {
            "m.image" -> ImageMessageType(
                filename,
                caption,
                captionFormatted,
                source,
                info?.let {
                    ImageInfo(
                        height = it.long("h"),
                        width = it.long("w"),
                        mimetype = it.string("mimetype"),
                        size = it.long("size"),
                        thumbnailInfo = thumbnailInfo,
                        thumbnailSource = thumbnailSource,
                        blurhash = it.string("xyz.amorgan.blurhash"),
                    )
                },
            )
            "m.video" -> VideoMessageType(
                filename,
                caption,
                captionFormatted,
                source,
                info?.let {
                    VideoInfo(
                        duration = it.long("duration")?.milliseconds,
                        height = it.long("h"),
                        width = it.long("w"),
                        mimetype = it.string("mimetype"),
                        size = it.long("size"),
                        thumbnailInfo = thumbnailInfo,
                        thumbnailSource = thumbnailSource,
                        blurhash = it.string("xyz.amorgan.blurhash"),
                    )
                },
            )
            "m.audio" -> AudioMessageType(
                filename,
                caption,
                captionFormatted,
                source,
                info?.let { AudioInfo(duration = it.long("duration")?.milliseconds, size = it.long("size"), mimetype = it.string("mimetype")) },
            )
            "m.file" -> FileMessageType(
                filename,
                caption,
                captionFormatted,
                source,
                info?.let {
                    FileInfo(
                    mimetype = it.string("mimetype"),
                    size = it.long("size"),
                    thumbnailInfo = thumbnailInfo,
                    thumbnailSource = thumbnailSource
                )
                },
            )
            else -> null
        }
    }

    private fun JsonObject.string(key: String) = runCatching { get(key)?.jsonPrimitive?.contentOrNull }.getOrNull()
    private fun JsonObject.long(key: String) = runCatching { get(key)?.jsonPrimitive?.longOrNull }.getOrNull()
    private fun JsonObject.obj(key: String) = runCatching { get(key)?.jsonObject }.getOrNull()
}
