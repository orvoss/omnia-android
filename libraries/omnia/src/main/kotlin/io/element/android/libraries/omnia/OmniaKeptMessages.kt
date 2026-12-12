/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.util.LruCache
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import io.element.android.libraries.di.annotations.ApplicationContext
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.media.AudioDetails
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
import io.element.android.libraries.matrix.api.timeline.item.event.LocationMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.MessageFormat
import io.element.android.libraries.matrix.api.timeline.item.event.MessageType
import io.element.android.libraries.matrix.api.timeline.item.event.NoticeMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.StickerMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.TextMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.VideoMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.VoiceMessageType
import io.element.android.libraries.sessionstorage.api.SessionStore
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import timber.log.Timber
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.milliseconds

/**
 * Omnia: deleted messages stay readable. Bridged chats are end-to-end encrypted and the SDK wipes a message when its
 * deletion arrives, so the only copy is the one the phone saw: each message from someone else is kept here when its
 * notification is resolved or its chat shows it, and a deleted message is drawn from that copy (marked "Deleted").
 * Media is kept as its link (and keys), so it still shows while the file is on the server.
 */
interface OmniaKeptMessages {
    /**
     * Keeps [type] for [eventId], sent at [sentAt] (replacing an older version, e.g. before an edit), unless it's too old.
     * With [fetchMedia], its photo (or video thumbnail, or short video) is downloaded too ([OmniaKeptMedia]).
     */
    fun keep(eventId: EventId, sentAt: Long, type: MessageType, fetchMedia: Boolean = true)

    /** The kept message for [eventId], if any. Reads the phone's storage, so not from the main thread. */
    fun kept(eventId: EventId): MessageType?

    /** Keeps nothing (tests). */
    object None : OmniaKeptMessages {
        override fun keep(eventId: EventId, sentAt: Long, type: MessageType, fetchMedia: Boolean) = Unit
        override fun kept(eventId: EventId): MessageType? = null
    }
}

private const val MEDIA_FETCH_DELAY_SECONDS = 15L
private const val MEDIA_FETCH_PARALLELISM = 2

/** Kept messages are dropped once they're this old. */
val OMNIA_KEPT_MESSAGES_FOR = 30.days

/**
 * In an SQLite table in the app's no-backup folder, so the copies never leave the phone. Writes go to one background
 * thread; messages written lately are remembered so a chat being redrawn doesn't write them again.
 */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class OmniaKeptMessagesStore(
    @ApplicationContext context: Context,
    private val sessionStore: SessionStore,
) : OmniaKeptMessages {
    private val helper = object : SQLiteOpenHelper(context, File(context.noBackupFilesDir, "omnia_kept_messages.db").path, null, 1) {
        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL("CREATE TABLE kept (event_id TEXT PRIMARY KEY, sent_at INTEGER NOT NULL, content TEXT NOT NULL)")
            db.execSQL("CREATE INDEX kept_sent_at ON kept (sent_at)")
        }

        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
    }
    private val writer = Executors.newSingleThreadExecutor { Thread(it, "omnia-kept-messages").apply { isDaemon = true } }
    private val written = LruCache<String, Boolean>(5000)
    private val mediaScheduled = LruCache<String, Boolean>(5000)
    private val media = OmniaKeptMedia.inCache(context.cacheDir)

    // Owned by this (app-wide) store; at most two downloads at once, as the two-thread pool this replaces allowed.
    private val mediaScope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(MEDIA_FETCH_PARALLELISM))

    // Look-ups (a redacted message is drawn on every redraw of its chat) answer from memory after the first.
    private val readCache = OmniaKeptMessagesCache(KEPT_CACHE_SIZE)

    init {
        writer.execute {
            runCatching {
                val cutoff = System.currentTimeMillis() - OMNIA_KEPT_MESSAGES_FOR.inWholeMilliseconds
                val dropped = helper.writableDatabase.delete("kept", "sent_at < ?", arrayOf(cutoff.toString()))
                if (dropped > 0) readCache.clear()
            }.onFailure { Timber.w(it, "Could not drop old kept messages") }
            media.prune()
        }
    }

    override fun keep(eventId: EventId, sentAt: Long, type: MessageType, fetchMedia: Boolean) {
        if (sentAt < System.currentTimeMillis() - OMNIA_KEPT_MESSAGES_FOR.inWholeMilliseconds) return
        val key = "${eventId.value}:${type.hashCode()}"
        if (written.get(key) == null) {
            written.put(key, true)
            writer.execute {
                runCatching {
                    val content = OmniaKeptMessageCodec.encode(type) ?: return@runCatching
                    val values = ContentValues().apply {
                        put("event_id", eventId.value)
                        put("sent_at", sentAt)
                        put("content", content)
                    }
                    helper.writableDatabase.insertWithOnConflict("kept", null, values, SQLiteDatabase.CONFLICT_REPLACE)
                    // What was stored, decoded as kept() would read it back.
                    readCache.put(eventId.value, OmniaKeptMessageCodec.decode(content))
                }.onFailure {
                    written.remove(key)
                    readCache.invalidate(eventId.value)
                    Timber.w(it, "Could not keep message %s", eventId)
                }
            }
        }
        // Track media fetches separately so a message first seen with fetchMedia = false (hidden chat, Telegram group)
        // still downloads its media once the chat is opened.
        if (fetchMedia && mediaScheduled.get(key) == null && sentAt >= System.currentTimeMillis() - OMNIA_KEPT_MEDIA_FOR.inWholeMilliseconds &&
            media.want(type)) {
            mediaScheduled.put(key, true)
            // A little later, so a chat showing it now downloads it once, for both (OmniaKeptMedia.save).
            // On a coroutine (not runBlocking on a pool thread): the wait and the session look-up hold no thread.
            mediaScope.launch {
                delay(TimeUnit.SECONDS.toMillis(MEDIA_FETCH_DELAY_SECONDS))
                val session = runCatching { sessionStore.getLatestSession() }.getOrNull() ?: return@launch
                runCatching { media.fetchFor(type, session.homeserverUrl, session.accessToken) }
                    .onFailure { Timber.w(it, "Could not fetch kept media") }
            }
        }
    }

    override fun kept(eventId: EventId): MessageType? = readCache.getOrLoad(eventId.value) {
        helper.readableDatabase.query("kept", arrayOf("content"), "event_id = ?", arrayOf(eventId.value), null, null, null).use { cursor ->
            if (cursor.moveToFirst()) OmniaKeptMessageCodec.decode(cursor.getString(0)) else null
        }
    }.onFailure { Timber.w(it, "Could not read kept message %s", eventId) }.getOrNull()

    private companion object {
        const val KEPT_CACHE_SIZE = 500
    }
}

/**
 * The newest [maxSize] look-ups of [OmniaKeptMessagesStore.kept], misses too (most redacted messages have no copy), so
 * a chat's redraws don't query SQLite each time. Kept true by the store: [put] after every write, [invalidate] after a
 * failed one, [clear] when old copies are dropped. A failed read isn't remembered.
 */
internal class OmniaKeptMessagesCache(private val maxSize: Int) {
    // The value is the message, or null for "no copy". accessOrder: the least recently used goes first.
    private val entries = object : LinkedHashMap<String, MessageType?>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, MessageType?>?) = size > maxSize
    }

    // Bumped by every change, so a read from the database that raced a write can't store its older answer.
    private var generation = 0L

    val size: Int get() = synchronized(this) { entries.size }

    fun getOrLoad(eventId: String, load: () -> MessageType?): Result<MessageType?> {
        val started = synchronized(this) {
            if (entries.containsKey(eventId)) return Result.success(entries[eventId])
            generation
        }
        return runCatching(load).onSuccess { loaded ->
            synchronized(this) { if (generation == started) entries[eventId] = loaded }
        }
    }

    fun put(eventId: String, type: MessageType?): Unit = synchronized(this) {
        generation++
        entries[eventId] = type
    }

    fun invalidate(eventId: String): Unit = synchronized(this) {
        generation++
        entries.remove(eventId)
    }

    fun clear(): Unit = synchronized(this) {
        generation++
        entries.clear()
    }
}

/** A [MessageType] as JSON and back. Galleries and unknown types aren't kept. */
internal object OmniaKeptMessageCodec {
    fun encode(type: MessageType): String? = when (type) {
        is TextMessageType -> text("text", type.body, type.formatted)
        is NoticeMessageType -> text("notice", type.body, type.formatted)
        is EmoteMessageType -> text("emote", type.body, type.formatted)
        is ImageMessageType -> attachment("image", type.filename, type.caption, type.formattedCaption, type.source) { image(type.info) }
        is StickerMessageType -> attachment("sticker", type.filename, type.caption, type.formattedCaption, type.source) { image(type.info) }
        is VideoMessageType -> attachment("video", type.filename, type.caption, type.formattedCaption, type.source) {
            type.info?.let { info ->
                putJsonObject("info") {
                    put("duration", info.duration?.inWholeMilliseconds)
                    put("h", info.height)
                    put("w", info.width)
                    put("mime", info.mimetype)
                    put("size", info.size)
                    thumbnail(info.thumbnailInfo, info.thumbnailSource)
                    put("blurhash", info.blurhash)
                }
            }
        }
        is AudioMessageType -> attachment("audio", type.filename, type.caption, type.formattedCaption, type.source) { audio(type.info) }
        is VoiceMessageType -> attachment("voice", type.filename, type.caption, type.formattedCaption, type.source) {
            audio(type.info)
            type.details?.let { details ->
                putJsonObject("details") {
                    put("duration", details.duration.inWholeMilliseconds)
                    putJsonArray("waveform") { details.waveform.forEach { add(JsonPrimitive(it)) } }
                }
            }
        }
        is FileMessageType -> attachment("file", type.filename, type.caption, type.formattedCaption, type.source) {
            type.info?.let { info ->
                putJsonObject("info") {
                    put("mime", info.mimetype)
                    put("size", info.size)
                    thumbnail(info.thumbnailInfo, info.thumbnailSource)
                }
            }
        }
        is LocationMessageType -> buildJsonObject {
            put("kind", "location")
            put("body", type.body)
            put("geo", type.geoUri)
            put("description", type.description)
        }.toString()
        else -> null
    }

    fun decode(content: String): MessageType? = runCatching {
        val json = Json.parseToJsonElement(content).jsonObject
        when (json.string("kind")) {
            "text" -> TextMessageType(json.string("body").orEmpty(), json.formatted("formatted"))
            "notice" -> NoticeMessageType(json.string("body").orEmpty(), json.formatted("formatted"))
            "emote" -> EmoteMessageType(json.string("body").orEmpty(), json.formatted("formatted"))
            "image" -> ImageMessageType(json.filename(), json.string("caption"), json.formatted("caption_formatted"), json.source("source")!!, json.imageInfo())
            "sticker" -> StickerMessageType(
                json.filename(),
                json.string("caption"),
                json.formatted("caption_formatted"),
                json.source("source")!!,
                json.imageInfo()
            )
            "video" -> VideoMessageType(
                filename = json.filename(),
                caption = json.string("caption"),
                formattedCaption = json.formatted("caption_formatted"),
                source = json.source("source")!!,
                info = json.obj("info")?.let { info ->
                    VideoInfo(
                        duration = info.long("duration")?.milliseconds,
                        height = info.long("h"),
                        width = info.long("w"),
                        mimetype = info.string("mime"),
                        size = info.long("size"),
                        thumbnailInfo = info.thumbnailInfo(),
                        thumbnailSource = info.source("thumb_source"),
                        blurhash = info.string("blurhash"),
                    )
                },
            )
            "audio" -> AudioMessageType(json.filename(), json.string("caption"), json.formatted("caption_formatted"), json.source("source")!!, json.audioInfo())
            "voice" -> VoiceMessageType(
                filename = json.filename(),
                caption = json.string("caption"),
                formattedCaption = json.formatted("caption_formatted"),
                source = json.source("source")!!,
                info = json.audioInfo(),
                details = json.obj("details")?.let { details ->
                    AudioDetails(
                        duration = (details.long("duration") ?: 0L).milliseconds,
                        waveform = details["waveform"]?.jsonArray.orEmpty().mapNotNull { it.jsonPrimitive.floatOrNull }.toImmutableList(),
                    )
                },
            )
            "file" -> FileMessageType(
                filename = json.filename(),
                caption = json.string("caption"),
                formattedCaption = json.formatted("caption_formatted"),
                source = json.source("source")!!,
                info = json.obj("info")?.let { info ->
                    FileInfo(
                        mimetype = info.string("mime"),
                        size = info.long("size"),
                        thumbnailInfo = info.thumbnailInfo(),
                        thumbnailSource = info.source("thumb_source"),
                    )
                },
            )
            "location" -> LocationMessageType(
                body = json.string("body").orEmpty(),
                geoUri = json.string("geo").orEmpty(),
                description = json.string("description"),
                assetType = null,
            )
            else -> null
        }
    }.getOrNull()

    private fun text(kind: String, body: String, formatted: FormattedBody?) = buildJsonObject {
        put("kind", kind)
        put("body", body)
        formatted(formatted, "formatted")
    }.toString()

    private fun attachment(
        kind: String,
        filename: String,
        caption: String?,
        formattedCaption: FormattedBody?,
        source: MediaSource,
        info: JsonObjectBuilder.() -> Unit,
    ) = buildJsonObject {
        put("kind", kind)
        put("filename", filename)
        put("caption", caption)
        formatted(formattedCaption, "caption_formatted")
        source(source, "source")
        info()
    }.toString()

    private fun JsonObjectBuilder.formatted(formatted: FormattedBody?, key: String) {
        formatted ?: return
        putJsonObject(key) {
            put("format", formatted.format.name)
            put("body", formatted.body)
        }
    }

    private fun JsonObjectBuilder.source(source: MediaSource?, key: String) {
        source ?: return
        putJsonObject(key) {
            put("url", source.safeUrl)
            put("json", source.json)
        }
    }

    private fun JsonObjectBuilder.thumbnail(info: ThumbnailInfo?, source: MediaSource?) {
        info?.let {
            putJsonObject("thumb") {
                put("h", it.height)
                put("w", it.width)
                put("mime", it.mimetype)
                put("size", it.size)
            }
        }
        source(source, "thumb_source")
    }

    private fun JsonObjectBuilder.image(info: ImageInfo?) {
        info ?: return
        putJsonObject("info") {
            put("h", info.height)
            put("w", info.width)
            put("mime", info.mimetype)
            put("size", info.size)
            thumbnail(info.thumbnailInfo, info.thumbnailSource)
            put("blurhash", info.blurhash)
        }
    }

    private fun JsonObjectBuilder.audio(info: AudioInfo?) {
        info ?: return
        putJsonObject("info") {
            put("duration", info.duration?.inWholeMilliseconds)
            put("size", info.size)
            put("mime", info.mimetype)
        }
    }

    private fun JsonObject.obj(key: String): JsonObject? = (get(key) as? JsonObject)
    private fun JsonObject.string(key: String): String? = get(key)?.jsonPrimitive?.contentOrNull
    private fun JsonObject.long(key: String): Long? = get(key)?.jsonPrimitive?.longOrNull
    private fun JsonObject.filename(): String = string("filename").orEmpty()

    private fun JsonObject.formatted(key: String): FormattedBody? = obj(key)?.let { formatted ->
        FormattedBody(
            format = MessageFormat.entries.firstOrNull { it.name == formatted.string("format") } ?: MessageFormat.UNKNOWN,
            body = formatted.string("body").orEmpty(),
        )
    }

    private fun JsonObject.source(key: String): MediaSource? = obj(key)?.let { source ->
        source.string("url")?.let { url -> MediaSource(url = url, json = source.string("json")) }
    }

    private fun JsonObject.thumbnailInfo(): ThumbnailInfo? = obj("thumb")?.let { thumb ->
        ThumbnailInfo(height = thumb.long("h"), width = thumb.long("w"), mimetype = thumb.string("mime"), size = thumb.long("size"))
    }

    private fun JsonObject.imageInfo(): ImageInfo? = obj("info")?.let { info ->
        ImageInfo(
            height = info.long("h"),
            width = info.long("w"),
            mimetype = info.string("mime"),
            size = info.long("size"),
            thumbnailInfo = info.thumbnailInfo(),
            thumbnailSource = info.source("thumb_source"),
            blurhash = info.string("blurhash"),
        )
    }

    private fun JsonObject.audioInfo(): AudioInfo? = obj("info")?.let { info ->
        AudioInfo(duration = info.long("duration")?.milliseconds, size = info.long("size"), mimetype = info.string("mime"))
    }
}
