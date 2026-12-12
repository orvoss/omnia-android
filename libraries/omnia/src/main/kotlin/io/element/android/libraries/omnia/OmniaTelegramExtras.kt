/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import android.content.Context
import android.net.Uri
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.di.annotations.ApplicationContext
import io.element.android.libraries.di.annotations.SessionCoroutineScope
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.sessionstorage.api.SessionStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import timber.log.Timber
import java.net.HttpURLConnection
import java.net.URL

/** A Telegram bot's button under a message. */
data class OmniaTelegramButton(
    val text: String,
    val type: Type,
    /** For [Type.Url]. */
    val url: String? = null,
    /** For [Type.Callback]: the button's data, base64, sent back with [OmniaTelegramExtras.press]. */
    val data: String? = null,
    /** For [Type.Copy]. */
    val copyText: String? = null,
) {
    enum class Type {
        /** Opens [url]. */
        Url,

        /** Pressed on Telegram through omnia's server; the bot may answer. */
        Callback,

        /** Copies [copyText]. */
        Copy,

        /** A bot's reply keyboard: sends [text] as a message. */
        Text,

        /** Anything else (payments, games, inline queries...): opens the message in Telegram. */
        Other,
    }
}

/** What the Telegram bridge drops from a message: its album, its buttons and (in channels) its reactions. */
data class OmniaTelegramMessageExtras(
    /** Telegram's album (grouped_id) the message is part of, or null. */
    val album: String?,
    /** Rows of buttons. */
    val buttons: List<List<OmniaTelegramButton>>,
    /** Opens the message in Telegram's app. */
    val link: String?,
    /** Telegram's reaction counts (emoji to count, most first): the bridge can't bring a channel's over. */
    val reactions: List<Pair<String, Int>> = emptyList(),
    /** How many comments a channel post has (its discussion group's replies), or null if it has no comment section. */
    val comments: Int? = null,
    /** The latest few commenters, whose pictures Telegram shows on the post. */
    val commenters: List<OmniaTelegramPeer> = emptyList(),
    /** There are comments the user hasn't read. */
    val commentsUnread: Boolean = false,
    /** In a discussion group: the channel post this message is Telegram's automatic copy of. */
    val channelPost: OmniaTelegramChannelPost? = null,
    /** In a channel: the discussion group's automatic copy of this post, when the server reports it. */
    val discussionPost: OmniaTelegramChannelPost? = null,
)

/** A channel post, as a discussion group's copy of it points back: its Matrix room and event when it's bridged. */
data class OmniaTelegramChannelPost(
    val roomId: RoomId?,
    val eventId: EventId?,
    /** Opens the post in Telegram's app. */
    val link: String?,
)

/** Someone on Telegram: [id] is "user:<id>", "channel:<id>" or "chat:<id>", for [OmniaTelegramExtras.avatar]. */
data class OmniaTelegramPeer(val id: String, val name: String)

/** A channel's discussion group, or the channel a discussion group belongs to. */
data class OmniaTelegramLinkedChat(
    /** The linked chat is the discussion group (this chat is its channel), or the channel. */
    val isGroup: Boolean,
    val title: String,
    /** Its Matrix room, when it's bridged. */
    val roomId: RoomId?,
    /** Opens it in Telegram's app. */
    val link: String?,
)

/** A comment under a Telegram channel post. */
data class OmniaTelegramComment(
    val id: Long,
    val sender: String,
    val text: String,
    val timestamp: Long,
    /** The comment's links, those hidden behind text included: text to URL. */
    val links: List<Pair<String, String>>,
    /** "photo", "video", "sticker", "voice" or "file" when the comment has media, else null. */
    val media: String?,
    /** Opens the comment in Telegram's app. */
    val link: String?,
    /** Who wrote it, for their picture. */
    val senderPeer: String? = null,
    /** The comment this one answers, or null when it answers the post. */
    val replyTo: Long? = null,
    /** [OmniaTelegramExtras.commentMedia] has a picture of its photo, video or sticker. */
    val hasThumb: Boolean = false,
    /** Its reactions as Telegram counts them: emoji to count, most first. */
    val reactions: List<Pair<String, Int>> = emptyList(),
    /** A voice message's or video's length in seconds. */
    val duration: Int? = null,
    /** Its file's type, size in bytes and name, for [OmniaTelegramExtras.commentFile]. */
    val mime: String? = null,
    val size: Long? = null,
    val fileName: String? = null,
    /** The user's own reactions to it. */
    val chosen: List<String> = emptyList(),
)

/** A Telegram channel post's comments, oldest first. */
data class OmniaTelegramComments(
    val total: Int,
    /** Opens the post's comments in Telegram's app. */
    val link: String?,
    val comments: List<OmniaTelegramComment>,
)

/** A bot's answer to a pressed button. */
data class OmniaTelegramPressAnswer(
    val message: String?,
    /** Show [message] as a dialog rather than briefly. */
    val alert: Boolean,
    val url: String?,
)

/**
 * The albums and buttons of bridged Telegram messages, from omnia's server (`telegram-reactions`' `/extras` and
 * `/press`), as the bridge drops a message's `reply_markup` and `grouped_id`.
 */
interface OmniaTelegramExtras {
    /** What's known so far, by event. An event that's here was looked up (its album may be null). */
    val extras: StateFlow<Map<EventId, OmniaTelegramMessageExtras>>

    /** Looks up those of [eventIds] in [roomId] not looked up yet (in the background). */
    fun load(roomId: RoomId, eventIds: List<EventId>)

    /** Presses a [OmniaTelegramButton.Type.Callback] button, then looks the message up again, as bots often change it. */
    suspend fun press(roomId: RoomId, eventId: EventId, data: String): Result<OmniaTelegramPressAnswer>

    /** A channel post's comments, which the bridge doesn't bring over. */
    suspend fun comments(roomId: RoomId, eventId: EventId): Result<OmniaTelegramComments> = Result.failure(UnsupportedOperationException())

    /** Posts the user's comment under a channel post, or as an answer to its comment [replyTo]. */
    suspend fun sendComment(roomId: RoomId, eventId: EventId, text: String, replyTo: Long?): Result<Unit> =
        Result.failure(UnsupportedOperationException())

    /** Sets the user's reaction to comment [commentId] of a channel post ([emoji] null takes it back). */
    suspend fun reactToComment(roomId: RoomId, eventId: EventId, commentId: Long, emoji: String?): Result<Unit> =
        Result.failure(UnsupportedOperationException())

    /**
     * Posts a photo, video or file ([data], called [name]) with [caption] under a channel post, or as an answer to its
     * comment [replyTo]. At most [COMMENT_UPLOAD_MAX] bytes.
     */
    suspend fun sendCommentFile(
        roomId: RoomId,
        eventId: EventId,
        data: ByteArray,
        mime: String?,
        name: String,
        caption: String,
        replyTo: Long?,
    ): Result<Unit> = Result.failure(UnsupportedOperationException())

    /** A comment's photo, or its video's preview (JPEG), or null. */
    suspend fun commentMedia(roomId: RoomId, eventId: EventId, commentId: Long): ByteArray? = null

    /** A Telegram profile's small picture (JPEG), or null. */
    suspend fun avatar(peer: String): ByteArray? = null

    /** A channel's discussion group or a discussion group's channel; null when there's none or it isn't a Telegram chat. */
    suspend fun linkedChat(roomId: RoomId): OmniaTelegramLinkedChat? = null

    /** Downloads a comment's voice message, video or file [into] a file. Returns its type (MIME), or fails. */
    suspend fun commentFile(roomId: RoomId, eventId: EventId, commentId: Long, into: java.io.File): Result<String?> =
        Result.failure(UnsupportedOperationException())

    /**
     * Bridged discussion groups and their channel (group to channel), from `/linked_pairs`: the chat list shows the
     * pair as the channel alone. Kept on the phone between runs; [refreshLinkedPairs] asks the server again.
     */
    val linkedGroups: StateFlow<Map<RoomId, RoomId>> get() = MutableStateFlow(emptyMap())

    suspend fun refreshLinkedPairs() = Unit

    companion object {
        /** The largest file the server posts as a comment (its `UPLOAD_MAX`). */
        const val COMMENT_UPLOAD_MAX = 20L * 1024 * 1024

        /** Telegram's caption limit, without Premium. */
        const val COMMENT_CAPTION_MAX = 1024
    }

    object None : OmniaTelegramExtras {
        override val extras: StateFlow<Map<EventId, OmniaTelegramMessageExtras>> = MutableStateFlow(emptyMap())
        override fun load(roomId: RoomId, eventIds: List<EventId>) = Unit
        override suspend fun press(roomId: RoomId, eventId: EventId, data: String) = Result.failure<OmniaTelegramPressAnswer>(IllegalStateException())
    }
}

@SingleIn(SessionScope::class)
@ContributesBinding(SessionScope::class)
class OmniaServerTelegramExtras(
    private val sessionStore: SessionStore,
    @SessionCoroutineScope private val coroutineScope: CoroutineScope,
    @ApplicationContext private val context: Context,
) : OmniaTelegramExtras {
    override val extras = MutableStateFlow<Map<EventId, OmniaTelegramMessageExtras>>(emptyMap())

    private val prefs by lazy { context.getSharedPreferences(PREFS, Context.MODE_PRIVATE) }

    // Empty until the saved pairs are read, on Dispatchers.IO (the chat list asks for it on the main thread).
    override val linkedGroups = MutableStateFlow<Map<RoomId, RoomId>>(emptyMap())

    init {
        coroutineScope.launch(Dispatchers.IO) {
            val saved = runCatching {
                parseLinkedPairs(Json.parseToJsonElement(prefs.getString(PREF_PAIRS, null) ?: "{}").jsonObject)
            }.getOrElse { emptyMap() }
            // Unless the server's answer came first, which is newer.
            if (saved.isNotEmpty()) linkedGroups.compareAndSet(emptyMap(), saved)
        }
    }

    override suspend fun refreshLinkedPairs() {
        val answer = post("linked_pairs", buildJsonObject { }, readTimeoutMs = 30_000)
            .onFailure { Timber.d("No linked Telegram pairs: ${it.message}") }
            .getOrNull() ?: return
        val pairs = parseLinkedPairs(answer)
        if (pairs != linkedGroups.value) {
            linkedGroups.value = pairs
            withContext(Dispatchers.IO) { prefs.edit().putString(PREF_PAIRS, answer.toString()).apply() }
        }
    }

    override suspend fun commentFile(roomId: RoomId, eventId: EventId, commentId: Long, into: java.io.File): Result<String?> =
        withContext(Dispatchers.IO) {
            runCatching {
                val connection = open("comment_file", readTimeoutMs = 180_000)
                try {
                    val body = buildJsonObject {
                        put("room", roomId.value)
                        put("event_id", eventId.value)
                        put("comment", commentId)
                    }
                    connection.outputStream.use { it.write(body.toString().toByteArray()) }
                    val code = connection.responseCode
                    if (code != 200) error("the server returned $code")
                    connection.requireDeclaredLengthAtMost(OmniaReadLimits.FILE_DOWNLOAD_BYTES)
                    val partial = java.io.File(into.path + ".part")
                    try {
                        connection.inputStream.use { input ->
                            partial.outputStream().use { input.copyToCapped(it, OmniaReadLimits.FILE_DOWNLOAD_BYTES) }
                        }
                        if (!partial.renameTo(into)) error("couldn't keep the file")
                    } finally {
                        partial.delete()
                    }
                    connection.contentType?.substringBefore(';')?.trim()
                } finally {
                    connection.disconnect()
                }
            }
        }

    private val lock = Mutex()

    // When each event was last asked about: asked again after REFRESH_AFTER_MS, as reaction counts change. Bounded
    // (least recently used dropped), so a long session doesn't keep every event it ever scrolled past.
    private val asked = OmniaLruCache<EventId, Long>(MAX_ASKED)
    private val notTelegram = HashSet<RoomId>()

    // A room whose look-up failed (the service not set up, Telegram not answering) isn't asked again until then.
    private val retryAt = OmniaLruCache<RoomId, Long>(MAX_ROOMS)

    // One look-up at a time, so a long chat's history doesn't send a burst of requests.
    private val requests = Mutex()

    override fun load(roomId: RoomId, eventIds: List<EventId>) {
        coroutineScope.launch(Dispatchers.IO) {
            val wanted = lock.withLock {
                val now = System.currentTimeMillis()
                if (roomId in notTelegram) return@withLock emptyList()
                retryAt.get(roomId)?.let { until -> if (until > now) return@withLock emptyList() else retryAt.remove(roomId) }
                asked.claimStale(eventIds, now, REFRESH_AFTER_MS)
            }
            wanted.chunked(MAX_EVENTS).forEach { chunk -> requests.withLock { fetch(roomId, chunk) } }
        }
    }

    private suspend fun fetch(roomId: RoomId, eventIds: List<EventId>) {
        val body = buildJsonObject {
            put("room", roomId.value)
            putJsonArray("event_ids") { eventIds.forEach { add(it.value) } }
        }
        val answer = post("extras", body, readTimeoutMs = 60_000)
            .onFailure { Timber.w(it, "No Telegram buttons or albums for $roomId") }
            .getOrNull()
        if (answer == null) {
            lock.withLock {
                eventIds.forEach { asked.remove(it) }
                retryAt.put(roomId, System.currentTimeMillis() + RETRY_AFTER_MS)
            }
            return
        }
        if (answer["telegram"]?.jsonPrimitive?.booleanOrNull == false) lock.withLock { notTelegram.add(roomId) }
        val found = parseMessages(answer)
        if (found.isNotEmpty()) extras.update { it.mergedBounded(found, MAX_EXTRAS) }
    }

    override suspend fun press(roomId: RoomId, eventId: EventId, data: String): Result<OmniaTelegramPressAnswer> {
        val body = buildJsonObject {
            put("room", roomId.value)
            put("event_id", eventId.value)
            put("data", data)
        }
        val result = post("press", body, readTimeoutMs = 30_000).map { answer ->
            OmniaTelegramPressAnswer(
                message = answer["message"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() },
                alert = answer["alert"]?.jsonPrimitive?.booleanOrNull == true,
                url = answer["url"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() },
            )
        }
        // The bot usually edits the message or its buttons: look it up again once that has happened.
        coroutineScope.launch(Dispatchers.IO) {
            delay(RELOAD_AFTER_PRESS_MS)
            lock.withLock { asked.remove(eventId) }
            load(roomId, listOf(eventId))
        }
        return result
    }

    override suspend fun comments(roomId: RoomId, eventId: EventId): Result<OmniaTelegramComments> {
        val body = buildJsonObject {
            put("room", roomId.value)
            put("event_id", eventId.value)
        }
        return post("comments", body, readTimeoutMs = 60_000).map(::parseComments)
    }

    override suspend fun sendComment(roomId: RoomId, eventId: EventId, text: String, replyTo: Long?): Result<Unit> {
        val body = buildJsonObject {
            put("room", roomId.value)
            put("event_id", eventId.value)
            put("text", text)
            put("reply_to", replyTo)
        }
        return post("comment", body, readTimeoutMs = 30_000).map {
            // Its count and commenters changed.
            lock.withLock { asked.remove(eventId) }
            load(roomId, listOf(eventId))
        }
    }

    override suspend fun reactToComment(roomId: RoomId, eventId: EventId, commentId: Long, emoji: String?): Result<Unit> {
        val body = buildJsonObject {
            put("room", roomId.value)
            put("event_id", eventId.value)
            put("comment", commentId)
            put("emoji", emoji)
        }
        return post("comment_react", body, readTimeoutMs = 30_000).map { }
    }

    override suspend fun sendCommentFile(
        roomId: RoomId,
        eventId: EventId,
        data: ByteArray,
        mime: String?,
        name: String,
        caption: String,
        replyTo: Long?,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val query = buildString {
                append("comment_upload?room=").append(Uri.encode(roomId.value))
                append("&event_id=").append(Uri.encode(eventId.value))
                append("&name=").append(Uri.encode(name))
                if (caption.isNotBlank()) append("&caption=").append(Uri.encode(caption))
                replyTo?.let { append("&reply_to=").append(it) }
            }
            val connection = open(query, readTimeoutMs = 180_000)
            try {
                connection.setRequestProperty("Content-Type", mime ?: "application/octet-stream")
                connection.setFixedLengthStreamingMode(data.size)
                connection.outputStream.use { it.write(data) }
                val code = connection.responseCode
                if (code != 200) error("the server returned $code")
            } finally {
                connection.disconnect()
            }
        }.map {
            lock.withLock { asked.remove(eventId) }
            load(roomId, listOf(eventId))
        }
    }

    // Pictures are small and asked for again as rows scroll back into view.
    private val pictures = object : android.util.LruCache<String, ByteArray>(PICTURES_CACHE_BYTES) {
        override fun sizeOf(key: String, value: ByteArray) = value.size.coerceAtLeast(1)
    }

    // A real 404 or an empty answer stays missing; a hiccup (network, timeout, 5xx) is only remembered for a minute.
    private val noPicture = OmniaNegativeCache(maxEntries = MAX_NO_PICTURES)

    private suspend fun picture(key: String, path: String, body: JsonObject): ByteArray? {
        pictures.get(key)?.let { return it }
        if (noPicture.isMissing(key)) return null
        val bytes = noPicture.record(
            key,
            postForBytes(path, body).onFailure { Timber.d("No Telegram picture: ${it.message}") },
        ) ?: return null
        pictures.put(key, bytes)
        return bytes
    }

    override suspend fun commentMedia(roomId: RoomId, eventId: EventId, commentId: Long): ByteArray? = picture(
        key = "media:${roomId.value}:${eventId.value}:$commentId",
        path = "comment_media",
        body = buildJsonObject {
            put("room", roomId.value)
            put("event_id", eventId.value)
            put("comment", commentId)
        },
    )

    override suspend fun avatar(peer: String): ByteArray? = picture(
        key = "avatar:$peer",
        path = "avatar",
        body = buildJsonObject { put("peer", peer) },
    )

    private val linked = OmniaLruCache<RoomId, Pair<Long, OmniaTelegramLinkedChat?>>(MAX_ROOMS)

    override suspend fun linkedChat(roomId: RoomId): OmniaTelegramLinkedChat? {
        lock.withLock {
            if (roomId in notTelegram) return null
            linked.get(roomId)?.let { (at, chat) ->
                if (System.currentTimeMillis() - at < LINKED_REFRESH_MS) return chat
                linked.remove(roomId)
            }
        }
        val answer = post("linked", buildJsonObject { put("room", roomId.value) }, readTimeoutMs = 30_000)
            .onFailure { Timber.w(it, "No linked Telegram chat for $roomId") }
            .getOrNull() ?: return null
        if (answer["telegram"]?.jsonPrimitive?.booleanOrNull == false) {
            lock.withLock { notTelegram.add(roomId) }
            return null
        }
        val chat = parseLinked(answer)
        lock.withLock { linked.put(roomId, System.currentTimeMillis() to chat) }
        return chat
    }

    private suspend fun postForBytes(path: String, body: JsonObject): Result<ByteArray?> = withContext(Dispatchers.IO) {
        runCatching {
            val connection = open(path, readTimeoutMs = 30_000)
            try {
                connection.outputStream.use { it.write(body.toString().toByteArray()) }
                when (val code = connection.responseCode) {
                    200 -> {
                        connection.requireDeclaredLengthAtMost(OmniaReadLimits.IN_MEMORY_MEDIA_BYTES)
                        connection.inputStream.use { it.readBytesCapped(OmniaReadLimits.IN_MEMORY_MEDIA_BYTES) }
                    }
                    404 -> null
                    else -> error("the server returned $code")
                }
            } finally {
                connection.disconnect()
            }
        }
    }

    private suspend fun open(path: String, readTimeoutMs: Int): HttpURLConnection {
        val session = sessionStore.getLatestSession() ?: error("no session")
        val url = URL(session.homeserverUrl.trimEnd('/') + "/_omnia/telegram-reactions/" + path)
        return (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 5_000
            readTimeout = readTimeoutMs
            setRequestProperty("Authorization", "Bearer ${session.accessToken}")
            setRequestProperty("Content-Type", "application/json")
        }
    }

    private suspend fun post(path: String, body: JsonObject, readTimeoutMs: Int): Result<JsonObject> = withContext(Dispatchers.IO) {
        runCatching {
            val connection = open(path, readTimeoutMs)
            try {
                connection.outputStream.use { it.write(body.toString().toByteArray()) }
                val code = connection.responseCode
                if (code != 200) error("the server returned $code")
                Json.parseToJsonElement(connection.readSuccessTextCapped(OmniaReadLimits.JSON_BYTES)).jsonObject
            } finally {
                connection.disconnect()
            }
        }
    }

    companion object {
        private const val MAX_EVENTS = 100
        private const val RETRY_AFTER_MS = 5 * 60_000L
        private const val RELOAD_AFTER_PRESS_MS = 2_000L
        private const val REFRESH_AFTER_MS = 5 * 60_000L
        private const val LINKED_REFRESH_MS = 10 * 60_000L
        private const val PICTURES_CACHE_BYTES = 16 * 1024 * 1024

        // Bounds, so memory stays flat over a long session: events looked up (and kept in [extras]), rooms, pictures known missing.
        internal const val MAX_EXTRAS = 5_000
        internal const val MAX_ASKED = 5_000
        internal const val MAX_ROOMS = 500
        internal const val MAX_NO_PICTURES = 1_000
        private const val PREFS = "omnia_telegram"
        private const val PREF_PAIRS = "linked_pairs"

        /** A `/linked_pairs` answer: each bridged discussion group to its channel. */
        fun parseLinkedPairs(answer: JsonObject): Map<RoomId, RoomId> =
            (answer["pairs"] as? JsonArray).orEmpty().mapNotNull { value ->
                val pair = value as? JsonObject ?: return@mapNotNull null
                fun room(key: String) = runCatching { pair[key]?.jsonPrimitive?.contentOrNull?.let(::RoomId) }.getOrNull()
                val channel = room("channel") ?: return@mapNotNull null
                val group = room("group") ?: return@mapNotNull null
                group to channel
            }.toMap()

        /** A `/linked` answer's chat. */
        fun parseLinked(answer: JsonObject): OmniaTelegramLinkedChat? {
            val linked = answer["linked"] as? JsonObject ?: return null
            fun string(key: String) = runCatching { linked[key]?.jsonPrimitive?.contentOrNull }.getOrNull()
            return OmniaTelegramLinkedChat(
                isGroup = string("kind") != "channel",
                title = string("title").orEmpty(),
                roomId = string("room")?.let { runCatching { RoomId(it) }.getOrNull() },
                link = string("link")?.takeIf { it.startsWith("tg://") },
            )
        }

        /** The `messages` of an `/extras` answer. */
        fun parseMessages(answer: JsonObject): Map<EventId, OmniaTelegramMessageExtras> {
            val messages = runCatching { answer["messages"]?.jsonObject }.getOrNull() ?: return emptyMap()
            return messages.mapNotNull { (eventId, value) ->
                val item = value as? JsonObject ?: return@mapNotNull null
                val id = runCatching { EventId(eventId) }.getOrNull() ?: return@mapNotNull null
                val rows = (item["buttons"] as? JsonArray).orEmpty().mapNotNull { row ->
                    (row as? JsonArray)?.mapNotNull { parseButton(it as? JsonObject) }?.takeIf { it.isNotEmpty() }
                }
                id to OmniaTelegramMessageExtras(
                    album = runCatching { item["album"]?.jsonPrimitive?.contentOrNull }.getOrNull(),
                    buttons = rows,
                    link = runCatching { item["link"]?.jsonPrimitive?.contentOrNull }.getOrNull()?.takeIf { it.startsWith("tg://") },
                    reactions = parseReactions(item["reactions"]),
                    comments = runCatching { item["comments"]?.jsonPrimitive?.intOrNull }.getOrNull(),
                    commenters = (item["commenters"] as? JsonArray).orEmpty().mapNotNull { peer ->
                        val obj = peer as? JsonObject ?: return@mapNotNull null
                        val id = runCatching { obj["peer"]?.jsonPrimitive?.contentOrNull }.getOrNull() ?: return@mapNotNull null
                        OmniaTelegramPeer(id = id, name = runCatching { obj["name"]?.jsonPrimitive?.contentOrNull }.getOrNull().orEmpty())
                    },
                    commentsUnread = runCatching { item["comments_unread"]?.jsonPrimitive?.booleanOrNull }.getOrNull() == true,
                    channelPost = parseLinkedPost(item["channel_post"] as? JsonObject),
                    discussionPost = parseLinkedPost(item["discussion_post"] as? JsonObject),
                )
            }.toMap()
        }

        private fun parseLinkedPost(post: JsonObject?): OmniaTelegramChannelPost? {
            post ?: return null
            fun string(key: String) = runCatching { post[key]?.jsonPrimitive?.contentOrNull }.getOrNull()
            return OmniaTelegramChannelPost(
                roomId = string("room")?.let { runCatching { RoomId(it) }.getOrNull() },
                eventId = string("event_id")?.let { runCatching { EventId(it) }.getOrNull() },
                link = string("link")?.takeIf { it.startsWith("tg://") },
            )
        }

        /** A `/comments` answer. */
        fun parseComments(answer: JsonObject): OmniaTelegramComments {
            fun JsonObject.string(key: String) = runCatching { this[key]?.jsonPrimitive?.contentOrNull }.getOrNull()
            val comments = (answer["comments"] as? JsonArray).orEmpty().mapNotNull { value ->
                val item = value as? JsonObject ?: return@mapNotNull null
                OmniaTelegramComment(
                    id = runCatching { item["id"]?.jsonPrimitive?.longOrNull }.getOrNull() ?: return@mapNotNull null,
                    sender = item.string("sender").orEmpty(),
                    text = item.string("text").orEmpty(),
                    timestamp = runCatching { item["timestamp"]?.jsonPrimitive?.longOrNull }.getOrNull() ?: 0L,
                    links = (item["links"] as? JsonArray).orEmpty().mapNotNull { link ->
                        val obj = link as? JsonObject ?: return@mapNotNull null
                        val url = obj.string("url")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                        (obj.string("text")?.takeIf { it.isNotBlank() } ?: url) to url
                    },
                    media = item.string("media"),
                    link = item.string("link")?.takeIf { it.startsWith("tg://") },
                    senderPeer = item.string("sender_peer"),
                    replyTo = runCatching { item["reply_to"]?.jsonPrimitive?.longOrNull }.getOrNull(),
                    hasThumb = runCatching { item["has_thumb"]?.jsonPrimitive?.booleanOrNull }.getOrNull() == true,
                    reactions = parseReactions(item["reactions"]),
                    duration = runCatching { item["duration"]?.jsonPrimitive?.intOrNull }.getOrNull(),
                    mime = item.string("mime"),
                    size = runCatching { item["size"]?.jsonPrimitive?.longOrNull }.getOrNull(),
                    fileName = item.string("file_name"),
                    chosen = (item["chosen"] as? JsonArray).orEmpty().mapNotNull {
                        runCatching { it.jsonPrimitive.contentOrNull }.getOrNull()?.takeIf(String::isNotEmpty)
                    },
                )
            }
            return OmniaTelegramComments(
                total = runCatching { answer["total"]?.jsonPrimitive?.intOrNull }.getOrNull() ?: comments.size,
                link = answer.string("link")?.takeIf { it.startsWith("tg://") },
                comments = comments,
            )
        }

        /** `[[emoji, count], ...]`. */
        private fun parseReactions(value: JsonElement?): List<Pair<String, Int>> =
            (value as? JsonArray).orEmpty().mapNotNull { pair ->
                val parts = pair as? JsonArray ?: return@mapNotNull null
                val emoji = runCatching { parts.getOrNull(0)?.jsonPrimitive?.contentOrNull }.getOrNull()?.takeIf { it.isNotEmpty() }
                val count = runCatching { parts.getOrNull(1)?.jsonPrimitive?.intOrNull }.getOrNull()?.takeIf { it > 0 }
                if (emoji != null && count != null) emoji to count else null
            }

        private fun parseButton(button: JsonObject?): OmniaTelegramButton? {
            button ?: return null
            fun string(key: String) = runCatching { button[key]?.jsonPrimitive?.contentOrNull }.getOrNull()
            val text = string("text") ?: return null
            val url = string("url")
            val data = string("data")
            val copy = string("copy")
            val type = when (string("type")) {
                "url" -> OmniaTelegramButton.Type.Url.takeIf { url != null }
                "callback" -> OmniaTelegramButton.Type.Callback.takeIf { data != null }
                "copy" -> OmniaTelegramButton.Type.Copy.takeIf { copy != null }
                "text" -> OmniaTelegramButton.Type.Text
                else -> null
            } ?: OmniaTelegramButton.Type.Other
            return OmniaTelegramButton(text = text, type = type, url = url, data = data, copyText = copy)
        }
    }
}

/**
 * The events of [ids] not asked about yet, or last asked [refreshAfterMs] or more before [now], marked as asked at [now].
 * The cache is bounded, so an event that fell out of it (long ago) is simply asked about again.
 */
internal fun OmniaLruCache<EventId, Long>.claimStale(ids: List<EventId>, now: Long, refreshAfterMs: Long): List<EventId> =
    ids.filter { id ->
        val stale = get(id)?.let { now - it >= refreshAfterMs } ?: true
        if (stale) put(id, now)
        stale
    }

/**
 * This map with [found] on top (a re-found key becomes the newest), keeping at most [max] entries: when there are more,
 * the oldest go first.
 */
internal fun <K, V> Map<K, V>.mergedBounded(found: Map<K, V>, max: Int): Map<K, V> {
    val merged = LinkedHashMap<K, V>(size + found.size)
    forEach { (key, value) -> if (key !in found) merged[key] = value }
    merged.putAll(found)
    var excess = merged.size - max.coerceAtLeast(1)
    if (excess > 0) {
        val iterator = merged.entries.iterator()
        while (excess > 0 && iterator.hasNext()) {
            iterator.next()
            iterator.remove()
            excess--
        }
    }
    return merged
}
