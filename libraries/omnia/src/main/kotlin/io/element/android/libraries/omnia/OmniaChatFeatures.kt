/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.room.BaseRoom
import io.element.android.libraries.matrix.api.room.JoinedRoom
import io.element.android.libraries.matrix.api.timeline.item.event.EventOrTransactionId
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

/**
 * What a bridged chat's network supports, from the bridge's `com.beeper.room_features` state. Support levels are
 * mautrix's: -2 rejected, -1 dropped, 0 unsupported (may fall back, e.g. a reply sent as a quote), 1 partial, 2 full;
 * a feature the bridge doesn't list is 0.
 */
data class OmniaChatFeatures(
    /** The bridge's id for this feature set, e.g. `fi.mau.gmessages.capabilities.2026_10_01.rcs+dm`. */
    val id: String? = null,
    val edit: Int = 0,
    /** Seconds after sending that a message can still be edited, if limited. */
    val editMaxAge: Long? = null,
    val delete: Int = 0,
    val deleteMaxAge: Long? = null,
    val reaction: Int = 0,
    /** The only reactions the network takes, if it limits them. */
    val allowedReactions: List<String>? = null,
    val reply: Int = 0,
    val thread: Int = 0,
    val poll: Int = 0,
    val location: Int = 0,
    val maxTextLength: Int? = null,
    /** What the network takes per file message type ("m.image", "m.video", "m.audio", "m.file"); null if the bridge doesn't say. */
    val files: Map<String, OmniaFileFeatures>? = null,
) {
    /** Whether a caption on a [msgType] file would be lost (e.g. Instagram), so it has to go as its own message. */
    fun dropsCaption(msgType: String) = (files?.get(msgType)?.caption ?: 0) < 0

    /**
     * Why the bridge would refuse a [msgType] file of [mimeType] and [size] bytes, or null if it would go through. Like
     * mautrix's bridgev2 check: a message type the bridge doesn't list is refused, as is a MIME type it rejects.
     */
    fun fileProblem(msgType: String, mimeType: String?, size: Long?): OmniaFileProblem? {
        val files = files ?: return null
        val feature = files[msgType] ?: return OmniaFileProblem.UnsupportedType
        if (feature.maxSize != null && size != null && size > feature.maxSize) return OmniaFileProblem.TooLarge(feature.maxSize)
        if (!mimeType.isNullOrEmpty() && feature.mimeSupport(mimeType) <= REJECTED) return OmniaFileProblem.UnsupportedType
        return null
    }

    fun canEdit(sentAt: Long, now: Long = System.currentTimeMillis()) = edit >= PARTIAL && withinAge(editMaxAge, sentAt, now)
    fun canDelete(sentAt: Long, now: Long = System.currentTimeMillis()) = delete >= PARTIAL && withinAge(deleteMaxAge, sentAt, now)
    val canReact get() = reaction >= PARTIAL

    /** Replying works as long as the bridge doesn't drop it: unsupported networks get the reply as a quote. */
    val canReply get() = reply >= UNSUPPORTED_WITH_FALLBACK
    val canThread get() = thread >= PARTIAL
    val canPoll get() = poll >= PARTIAL
    val canShareLocation get() = location >= PARTIAL

    /** For a Google Messages chat, whether it goes over RCS or SMS/MMS (the last part of the bridge's feature set id); else null. */
    val textingProtocol: OmniaTextingProtocol?
        get() = when (id?.takeIf { it.startsWith(GMESSAGES_FEATURES_PREFIX) }?.substringAfterLast('.')?.substringBefore('+')) {
            "rcs" -> OmniaTextingProtocol.Rcs
            "sms" -> OmniaTextingProtocol.Sms
            else -> null
        }

    private fun withinAge(maxAgeSeconds: Long?, sentAt: Long, now: Long) = maxAgeSeconds == null || now - sentAt <= maxAgeSeconds * 1000

    companion object {
        internal const val REJECTED = -2
        private const val UNSUPPORTED_WITH_FALLBACK = 0
        private const val PARTIAL = 1
        private const val GMESSAGES_FEATURES_PREFIX = "fi.mau.gmessages.capabilities."

        fun parse(content: JsonObject): OmniaChatFeatures {
            fun int(key: String) = runCatching { content[key]?.jsonPrimitive?.intOrNull }.getOrNull()
            fun long(key: String) = runCatching { content[key]?.jsonPrimitive?.longOrNull }.getOrNull()
            return OmniaChatFeatures(
                id = runCatching { content["id"]?.jsonPrimitive?.contentOrNull }.getOrNull(),
                edit = int("edit") ?: 0,
                editMaxAge = long("edit_max_age"),
                delete = int("delete") ?: 0,
                deleteMaxAge = long("delete_max_age"),
                reaction = int("reaction") ?: 0,
                allowedReactions = runCatching { content["allowed_reactions"]?.jsonArray?.mapNotNull { it.jsonPrimitive.contentOrNull } }
                    .getOrNull()?.takeIf { it.isNotEmpty() },
                reply = int("reply") ?: 0,
                thread = int("thread") ?: 0,
                poll = int("poll") ?: 0,
                location = int("location_message") ?: 0,
                maxTextLength = int("max_text_length")?.takeIf { it > 0 },
                files = runCatching { content["file"]?.jsonObject }.getOrNull()
                    ?.mapNotNull { (type, value) -> runCatching { type to OmniaFileFeatures.parse(value.jsonObject) }.getOrNull() }
                    ?.toMap(),
            )
        }
    }
}

/** How a Google Messages chat's messages go: RCS (chat features) or SMS/MMS (plain texts). */
enum class OmniaTextingProtocol { Rcs, Sms }

/** What a network takes for one file message type: mautrix's `FileFeatures`. */
data class OmniaFileFeatures(
    /** Support level per MIME type; keys can also be a whole kind ("image" + "/" + "*") or any type. */
    val mimeTypes: Map<String, Int> = emptyMap(),
    /** A type listed without "caption" doesn't support captions but may fall back (level 0). */
    val caption: Int = 0,
    val maxSize: Long? = null,
) {
    /** mautrix's `GetMimeSupport`: the exact type, then without parameters, then its whole kind, then any type; else rejected. */
    fun mimeSupport(mimeType: String): Int {
        val plain = mimeType.substringBefore(';').trim().lowercase()
        return mimeTypes[mimeType]
            ?: mimeTypes[plain]
            ?: plain.substringBefore('/', "").takeIf { it.isNotEmpty() }?.let { mimeTypes["$it/*"] }
            ?: mimeTypes["*/*"]
            ?: OmniaChatFeatures.REJECTED
    }

    companion object {
        fun parse(content: JsonObject) = OmniaFileFeatures(
            mimeTypes = runCatching { content["mime_types"]?.jsonObject }.getOrNull()
                ?.mapNotNull { (type, level) -> runCatching { level.jsonPrimitive.intOrNull }.getOrNull()?.let { type to it } }
                ?.toMap()
                .orEmpty(),
            caption = runCatching { content["caption"]?.jsonPrimitive?.intOrNull }.getOrNull() ?: 0,
            maxSize = runCatching { content["max_size"]?.jsonPrimitive?.longOrNull }.getOrNull()?.takeIf { it > 0 },
        )
    }
}

/** Why a network won't take a file. */
sealed interface OmniaFileProblem {
    data object UnsupportedType : OmniaFileProblem
    data class TooLarge(val maxSize: Long) : OmniaFileProblem
}

/** The room a message is in: in a merged chat, its own network's room; otherwise [room]'s. */
fun messageRoomId(room: BaseRoom, id: EventOrTransactionId): RoomId =
    (room as? JoinedRoom)?.liveTimeline?.asMergedTimeline()?.roomOf(id) ?: room.roomId

/** What each chat supports; null for a chat with no bridge limits (a Matrix room, or not known yet). */
interface OmniaChatFeaturesProvider {
    fun featuresOf(roomId: RoomId): OmniaChatFeatures?

    /** Re-reads the features, e.g. when a chat opens. */
    suspend fun refresh()

    object None : OmniaChatFeaturesProvider {
        override fun featuresOf(roomId: RoomId): OmniaChatFeatures? = null
        override suspend fun refresh() = Unit
    }
}

/**
 * The features from account data `app.omnia.room_features`, written by the server's status service
 * (omnia-server `scripts/omnia-status.py`), because Element's sync doesn't fetch `com.beeper.room_features`:
 * `{"features": {"<id>": <room_features content>}, "rooms": {"<room>": "<id>"}}`.
 */
@SingleIn(SessionScope::class)
@ContributesBinding(SessionScope::class)
class AccountDataOmniaChatFeatures(
    private val client: MatrixClient,
) : OmniaChatFeaturesProvider {
    @Volatile
    private var byRoom: Map<RoomId, OmniaChatFeatures> = emptyMap()

    override fun featuresOf(roomId: RoomId): OmniaChatFeatures? = byRoom[roomId]

    /** Reads them from the server when reachable (the local sync cache can lag the status service's writes), else the cache. */
    override suspend fun refresh() {
        client.getLatestOmniaAccountData(EVENT_TYPE, writeSettleActive = false).onSuccess { content -> if (content != null) byRoom = parse(content) }
    }

    companion object {
        val EVENT_TYPE: String get() = OmniaNamespace.type("room_features")

        fun parse(content: String): Map<RoomId, OmniaChatFeatures> {
            val json = runCatching { Json.parseToJsonElement(content).jsonObject }.getOrNull() ?: return emptyMap()
            val features = runCatching { json["features"]?.jsonObject }.getOrNull()
                ?.mapNotNull { (id, value) -> runCatching { id to OmniaChatFeatures.parse(value.jsonObject) }.getOrNull() }
                ?.toMap()
                .orEmpty()
            val rooms = runCatching { json["rooms"]?.jsonObject }.getOrNull() ?: return emptyMap()
            return rooms.mapNotNull { (roomId, id) ->
                val featureId = runCatching { id.jsonPrimitive.contentOrNull }.getOrNull()
                val room = runCatching { RoomId(roomId) }.getOrNull()
                features[featureId]?.let { f -> room?.let { it to f } }
            }.toMap()
        }
    }
}
