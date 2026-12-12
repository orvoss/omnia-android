/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.notification.LoadedRoomEvent
import io.element.android.libraries.matrix.api.notification.NotificationContent
import io.element.android.libraries.matrix.api.timeline.item.event.AudioMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.EmoteMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.FileMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.ImageMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.LocationMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.NoticeMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.StickerMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.TextMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.VideoMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.VoiceMessageType
import io.element.android.libraries.sessionstorage.api.SessionData
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.net.URLEncoder

/**
 * Omnia: watches synced reactions in encrypted rooms for a [MatrixClient] so reactions to the user's messages notify
 * even when Synapse's MSC3664 `reaction_to_me` push rule cannot inspect encrypted content. Bound in `libraries/push/impl`.
 */
fun interface OmniaEncryptedReactionWatcher {
    fun watch(client: MatrixClient)

    companion object {
        val None = OmniaEncryptedReactionWatcher { }
    }
}

/**
 * Omnia: notifications for reactions to your messages, like Messenger's and Instagram's. omnia-server's status service
 * keeps a push rule that notifies for a reaction to one of the user's messages (MSC3664's related event match), and the
 * app reads the reaction and the message from the server, as the SDK only gives the reacted message's ID.
 * For encrypted rooms, [OmniaEncryptedReactionWatcher] inspects locally decrypted synced reactions via [parseContent]
 * and [fromLoadedEvent].
 */
object OmniaReactionNotifications {
    /** What a reacted message was, for the notification's text. */
    enum class Kind { Text, Image, Video, Voice, Audio, File, Sticker, Location, Other }

    data class ReactionContent(
        val reactedEventId: String,
        val key: String,
    )

    data class Reaction(
        val key: String,
        /** Who reacted. */
        val sender: String,
        /** Who sent the reacted message. */
        val reactedSender: String,
        val reactedKind: Kind,
        /** Its text, shortened (only for [Kind.Text]). */
        val reactedText: String?,
    )

    /** Extracts the target event ID and emoji key from a decrypted `m.reaction` event's `content` JSON. */
    fun parseContent(contentJson: String): ReactionContent? {
        val content = runCatching { Json.parseToJsonElement(contentJson).jsonObject }.getOrNull() ?: return null
        val relatesTo = content.obj("m.relates_to") ?: return null
        val relType = relatesTo.string("rel_type")
        if (relType != null && relType != "m.annotation") return null
        val reactedEventId = relatesTo.string("event_id")?.takeIf { it.isNotBlank() } ?: return null
        val key = relatesTo.string("key")?.takeIf { it.isNotBlank() } ?: return null
        return ReactionContent(reactedEventId = reactedEventId, key = key)
    }

    /** Builds a [Reaction] from a decrypted synced reaction and the locally decrypted target event. */
    fun fromLoadedEvent(key: String, sender: UserId, reacted: LoadedRoomEvent): Reaction {
        val (kind, rawBody) = when (val content = reacted.content) {
            is NotificationContent.MessageLike.Sticker -> Kind.Sticker to null
            is NotificationContent.MessageLike.RoomMessage -> when (val msg = content.messageType) {
                is TextMessageType -> Kind.Text to msg.body
                is NoticeMessageType -> Kind.Text to msg.body
                is EmoteMessageType -> Kind.Text to msg.body
                is ImageMessageType -> Kind.Image to null
                is VideoMessageType -> Kind.Video to null
                is VoiceMessageType -> Kind.Voice to null
                is AudioMessageType -> Kind.Audio to null
                is FileMessageType -> Kind.File to null
                is StickerMessageType -> Kind.Sticker to null
                is LocationMessageType -> Kind.Location to null
                else -> Kind.Other to null
            }
            else -> Kind.Other to null
        }
        val text = rawBody?.takeIf { kind == Kind.Text }?.let(::shortened)?.ifEmpty { null }
        val shownKind = if (kind == Kind.Text && text == null) Kind.Other else kind
        return Reaction(
            key = key,
            sender = sender.value,
            reactedSender = reacted.senderId.value,
            reactedKind = shownKind,
            reactedText = text,
        )
    }

    /** The reaction [reactionEventId] and the message it's on, or null if either can't be read. */
    suspend fun read(session: SessionData, roomId: String, reactionEventId: String, reactedEventId: String): Reaction? {
        val reaction = event(session, roomId, reactionEventId) ?: return null
        val reacted = event(session, roomId, reactedEventId) ?: return null
        return parse(reaction, reacted)
    }

    fun parse(reaction: JsonObject, reacted: JsonObject): Reaction? {
        if (reaction.string("type") != "m.reaction") return null
        val key = reaction.obj("content")?.obj("m.relates_to")?.string("key")?.takeIf { it.isNotBlank() } ?: return null
        val reactionSender = reaction.string("sender") ?: return null
        val reactedSender = reacted.string("sender") ?: return null
        val content = reacted.obj("content")
        val kind = when (reacted.string("type")) {
            "m.sticker" -> Kind.Sticker
            "m.room.message" -> when (content?.string("msgtype")) {
                "m.text", "m.notice", "m.emote" -> Kind.Text
                "m.image" -> Kind.Image
                "m.video" -> Kind.Video
                "m.audio" -> if (content.containsKey("org.matrix.msc3245.voice")) Kind.Voice else Kind.Audio
                "m.file" -> Kind.File
                "m.location" -> Kind.Location
                else -> Kind.Other
            }
            else -> Kind.Other
        }
        val text = content?.string("body")?.takeIf { kind == Kind.Text }?.let(::shortened)?.ifEmpty { null }
        // A text message with no text left (only a reply fallback) is just "your message".
        val shownKind = if (kind == Kind.Text && text == null) Kind.Other else kind
        return Reaction(key, reactionSender, reactedSender, shownKind, text)
    }

    /** One line of the message: no reply fallback ("> ..." lines), whitespace collapsed, at most [MAX_TEXT] characters. */
    fun shortened(body: String): String {
        val lines = body.lines()
        val withoutFallback = if (lines.firstOrNull()?.startsWith("> ") == true) lines.dropWhile { it.startsWith(">") } else lines
        val line = withoutFallback.joinToString(" ").replace(Regex("\\s+"), " ").trim()
        return if (line.length <= MAX_TEXT) line else line.take(MAX_TEXT - 1).trimEnd() + "…"
    }

    private suspend fun event(session: SessionData, roomId: String, eventId: String): JsonObject? {
        val path = "/_matrix/client/v3/rooms/${roomId.urlEncoded()}/event/${eventId.urlEncoded()}"
        val response = runCatching { OmniaHomeserverApi.request(session, "GET", path, readTimeoutMs = 8_000) }.getOrNull()
        return response?.takeIf { it.isSuccess }?.body
    }

    private const val MAX_TEXT = 60

    private fun String.urlEncoded(): String = URLEncoder.encode(this, "UTF-8").replace("+", "%20")
    private fun JsonObject.string(key: String) = runCatching { get(key)?.jsonPrimitive?.contentOrNull }.getOrNull()
    private fun JsonObject.obj(key: String) = runCatching { get(key)?.jsonObject }.getOrNull()
}
