/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.sessionstorage.api.SessionStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import timber.log.Timber
import java.net.HttpURLConnection
import java.net.URL

/** A Telegram message with reactions, as Telegram counts them. */
data class OmniaTelegramTopMessage(
    val roomId: RoomId,
    /** Telegram's id for the message (unique within its chat). */
    val telegramId: Long,
    /** The message's Matrix event, or null when the bridge never imported it. */
    val eventId: EventId?,
    val sender: String,
    /** Opens the message in Telegram's app (a `tg://` link), if the server gave one. */
    val link: String? = null,
    val text: String,
    val hasMedia: Boolean,
    val timestamp: Long,
    /** Each reaction (emoji) and how many sent it, most first. */
    val reactions: List<Pair<String, Int>>,
    val total: Int,
)

/** The answer for a chat: which of its rooms are Telegram chats, and their messages with the most reactions. */
data class OmniaTelegramTop(
    val telegramRooms: Set<RoomId>,
    val messages: List<OmniaTelegramTopMessage>,
)

/**
 * Telegram's own reaction counts, from omnia's server (`$homeserver/_omnia/telegram-reactions`, omnia-server's
 * `telegram-reactions` service). The Telegram bridge can't bring over reactions it can't attribute (a channel's), so
 * Top messages ranks Telegram chats with these.
 */
interface OmniaTelegramReactions {
    /** The top messages since [since] (ms, null for all time) of those of [rooms] that are Telegram chats, or null if the server can't say. */
    suspend fun topMessages(rooms: List<RoomId>, since: Long?): OmniaTelegramTop?

    /** A `tg://` link that opens the Telegram message the bridge made [eventId] in [roomId] for, or null. */
    suspend fun linkFor(roomId: RoomId, eventId: EventId): String? = null

    /**
     * Where a Telegram link ([isOmniaTelegramLink]) leads in omnia: the bridged chat and, for a post's link, its event.
     * Null when the server can't tell (not set up, unreachable); [OmniaTelegramResolvedLink.roomId] null when the chat
     * isn't bridged.
     */
    suspend fun resolveLink(url: String): OmniaTelegramResolvedLink? = null

    /** No Telegram counts (tests, previews). */
    object None : OmniaTelegramReactions {
        override suspend fun topMessages(rooms: List<RoomId>, since: Long?): OmniaTelegramTop? = null
    }
}

/** A Telegram link's chat in omnia (see [OmniaTelegramReactions.resolveLink]). */
data class OmniaTelegramResolvedLink(val roomId: RoomId?, val eventId: EventId?)

/**
 * Whether [url] is a Telegram link to a chat or post (t.me, telegram.me, telegram.dog or Telegram's `tg://` links to a
 * chat), which omnia can open itself when the chat is bridged. The server decides the rest (bot start links, share
 * links...).
 */
fun isOmniaTelegramLink(url: String): Boolean {
    val trimmed = url.trim()
    val lower = trimmed.lowercase()
    if (lower.startsWith("tg://")) return lower.startsWith("tg://resolve") || lower.startsWith("tg://privatepost") || lower.startsWith("tg://join")
    val host = lower.substringAfter("://", lower).substringBefore('/').substringBefore('?').substringBefore('#').removePrefix("www.")
    val path = lower.substringAfter("://", lower).substringAfter('/', "").substringBefore('?').substringBefore('#')
    return host in setOf("t.me", "telegram.me", "telegram.dog") && path.isNotBlank()
}

/**
 * Whether a Telegram link ([isOmniaTelegramLink]) points at one message (a post or a comment), not just its chat:
 * `t.me/<name>/<id>`, `t.me/c/<chat>/<id>` (with a topic or thread in between), `?comment=` and `tg://` links with
 * `post`. When omnia has the chat but not that message (a discussion group's comments, history the bridge didn't bring
 * over), opening the chat would land nowhere near it.
 */
fun omniaTelegramLinkNamesMessage(url: String): Boolean {
    val lower = url.trim().lowercase()
    val query = lower.substringAfter('?', "").substringBefore('#').split('&').map { it.substringBefore('=') }
    if ("comment" in query) return true
    if (lower.startsWith("tg://")) return "post" in query
    val parts = lower.substringAfter("://", lower).substringBefore('?').substringBefore('#').split('/')
        .drop(1).filter { it.isNotEmpty() }.let { if (it.firstOrNull() == "s") it.drop(1) else it }
    val first = parts.firstOrNull() ?: return false
    if (first.startsWith("+") || first == "joinchat") return false
    val numbers = parts.drop(1).count { part -> part.all { it.isDigit() } }
    return if (first == "c") numbers > 1 else numbers > 0
}

@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class OmniaServerTelegramReactions(
    private val sessionStore: SessionStore,
) : OmniaTelegramReactions {
    override suspend fun topMessages(rooms: List<RoomId>, since: Long?): OmniaTelegramTop? = withContext(Dispatchers.IO) {
        val session = sessionStore.getLatestSession() ?: return@withContext null
        runCatching {
            val body = buildJsonObject {
                putJsonArray("rooms") { rooms.forEach { add(it.value) } }
                if (since != null) put("since", since) else put("since", JsonNull)
            }.toString()
            val url = URL(session.homeserverUrl.trimEnd('/') + "/_omnia/telegram-reactions")
            val connection = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = 5_000
                // Reading a busy chat's history from Telegram takes a while.
                readTimeout = 180_000
                setRequestProperty("Authorization", "Bearer ${session.accessToken}")
                setRequestProperty("Content-Type", "application/json")
            }
            try {
                connection.outputStream.use { it.write(body.toByteArray()) }
                val code = connection.responseCode
                if (code != 200) error("the server returned $code")
                parse(connection.readSuccessTextCapped(OmniaReadLimits.LARGE_JSON_BYTES))
            } finally {
                connection.disconnect()
            }
        }
            .onFailure { Timber.w(it, "Telegram reaction counts aren't available") }
            .getOrNull()
    }

    override suspend fun linkFor(roomId: RoomId, eventId: EventId): String? = withContext(Dispatchers.IO) {
        val session = sessionStore.getLatestSession() ?: return@withContext null
        runCatching {
            val body = buildJsonObject {
                put("room", roomId.value)
                put("event_id", eventId.value)
            }.toString()
            val url = URL(session.homeserverUrl.trimEnd('/') + "/_omnia/telegram-reactions/link")
            val connection = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = 5_000
                readTimeout = 10_000
                setRequestProperty("Authorization", "Bearer ${session.accessToken}")
                setRequestProperty("Content-Type", "application/json")
            }
            try {
                connection.outputStream.use { it.write(body.toByteArray()) }
                val code = connection.responseCode
                if (code != 200) error("the server returned $code")
                val answer = Json.parseToJsonElement(connection.readSuccessTextCapped(OmniaReadLimits.SMALL_JSON_BYTES)).jsonObject
                answer["link"]?.jsonPrimitive?.contentOrNull?.takeIf { it.startsWith("tg://") }
            } finally {
                connection.disconnect()
            }
        }
            .onFailure { Timber.w(it, "No Telegram link for $eventId") }
            .getOrNull()
    }

    override suspend fun resolveLink(url: String): OmniaTelegramResolvedLink? = withContext(Dispatchers.IO) {
        val session = sessionStore.getLatestSession() ?: return@withContext null
        runCatching {
            val body = buildJsonObject { put("link", url) }.toString()
            val connection = (URL(session.homeserverUrl.trimEnd('/') + "/_omnia/telegram-reactions/resolve").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = 5_000
                // Looking a username up asks Telegram; a link shouldn't hang for long.
                readTimeout = 15_000
                setRequestProperty("Authorization", "Bearer ${session.accessToken}")
                setRequestProperty("Content-Type", "application/json")
            }
            try {
                connection.outputStream.use { it.write(body.toByteArray()) }
                val code = connection.responseCode
                if (code != 200) error("the server returned $code")
                parseResolvedLink(connection.readSuccessTextCapped(OmniaReadLimits.SMALL_JSON_BYTES))
            } finally {
                connection.disconnect()
            }
        }
            // Never the link: it can name a private chat.
            .onFailure { Timber.w("Could not resolve a Telegram link: ${it.javaClass.simpleName}") }
            .getOrNull()
    }

    companion object {
        /** `/resolve`'s answer; a link that isn't to a Telegram chat gives a result with no room. */
        fun parseResolvedLink(json: String): OmniaTelegramResolvedLink {
            val answer = Json.parseToJsonElement(json).jsonObject
            fun string(key: String) = runCatching { answer[key]?.jsonPrimitive?.contentOrNull }.getOrNull()
            return OmniaTelegramResolvedLink(
                roomId = string("room")?.let { runCatching { RoomId(it) }.getOrNull() },
                eventId = string("event_id")?.let { runCatching { EventId(it) }.getOrNull() },
            )
        }

        internal fun parse(json: String): OmniaTelegramTop {
            val answer = Json.parseToJsonElement(json).jsonObject
            val rooms = answer["rooms"]?.jsonArray.orEmpty().mapNotNull { it.jsonPrimitive.contentOrNull?.let(::RoomId) }.toSet()
            val messages = answer["messages"]?.jsonArray.orEmpty().mapNotNull { element ->
                val item = element as? JsonObject ?: return@mapNotNull null
                fun string(key: String) = item[key]?.jsonPrimitive?.contentOrNull
                val reactions = (item["reactions"] as? JsonArray).orEmpty().mapNotNull { pair ->
                    val parts = pair as? JsonArray ?: return@mapNotNull null
                    val emoji = parts.getOrNull(0)?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                    val count = parts.getOrNull(1)?.jsonPrimitive?.intOrNull ?: return@mapNotNull null
                    emoji to count
                }
                OmniaTelegramTopMessage(
                    roomId = RoomId(string("room") ?: return@mapNotNull null),
                    telegramId = item["message_id"]?.jsonPrimitive?.longOrNull ?: return@mapNotNull null,
                    eventId = string("event_id")?.let(::EventId),
                    sender = string("sender").orEmpty(),
                    link = string("link")?.takeIf { it.startsWith("tg://") },
                    text = string("text").orEmpty(),
                    hasMedia = item["media"]?.jsonPrimitive?.booleanOrNull == true,
                    timestamp = item["timestamp"]?.jsonPrimitive?.longOrNull ?: return@mapNotNull null,
                    reactions = reactions,
                    total = item["total"]?.jsonPrimitive?.intOrNull ?: reactions.sumOf { it.second },
                )
            }
            return OmniaTelegramTop(rooms, messages)
        }
    }
}
