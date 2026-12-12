/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.sessionstorage.api.SessionStore
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.net.URLEncoder

/**
 * The shape of one of omnia's account data types, as far as this app knows it, so a rewrite keeps what a newer client
 * added (ACCOUNT_DATA.md: "keep unknown keys"). Anything outside the shape is copied over from the stored event.
 */
sealed interface OmniaJsonShape {
    /** An object whose keys [known] this app writes (leaving one out removes it); other keys are kept. */
    class Obj(val known: Set<String>, val fields: Map<String, OmniaJsonShape> = emptyMap()) : OmniaJsonShape {
        constructor(vararg known: String, fields: Map<String, OmniaJsonShape> = emptyMap()) : this(known.toSet(), fields)
    }

    /**
     * An object keyed by ids (rooms, networks). An id this app left out was removed, unless [keepMissing] (an id it
     * doesn't understand). Values that are in both are merged by [value].
     */
    class MapOf(val value: OmniaJsonShape? = null, val keepMissing: (String) -> Boolean = { false }) : OmniaJsonShape

    /** A list of objects; an item is matched with the stored one of the same [id] and merged by [item]. */
    class ListOf(val item: OmniaJsonShape, val id: (JsonObject) -> String?) : OmniaJsonShape
}

object OmniaAccountDataKeep {
    /** [new] with what [old] has outside [shape]. */
    fun merged(old: JsonElement?, new: JsonElement, shape: OmniaJsonShape): JsonElement {
        return when (shape) {
            is OmniaJsonShape.Obj -> {
                if (old !is JsonObject || new !is JsonObject) return new
                val result = LinkedHashMap<String, JsonElement>()
                new.forEach { (key, value) ->
                    val fieldShape = shape.fields[key]
                    result[key] = if (fieldShape != null) merged(old[key], value, fieldShape) else value
                }
                old.forEach { (key, value) -> if (key !in shape.known && key !in result) result[key] = value }
                JsonObject(result)
            }
            is OmniaJsonShape.MapOf -> {
                if (old !is JsonObject || new !is JsonObject) return new
                val result = LinkedHashMap<String, JsonElement>()
                new.forEach { (key, value) ->
                    val oldValue = old[key]
                    result[key] = if (shape.value != null && oldValue != null) merged(oldValue, value, shape.value) else value
                }
                old.forEach { (key, value) -> if (key !in result && shape.keepMissing(key)) result[key] = value }
                JsonObject(result)
            }
            is OmniaJsonShape.ListOf -> {
                if (old !is JsonArray || new !is JsonArray) return new
                val oldById = old.filterIsInstance<JsonObject>().mapNotNull { item -> shape.id(item)?.let { it to item } }.toMap()
                JsonArray(
                    new.map { item ->
                        val oldItem = (item as? JsonObject)?.let(shape.id)?.let(oldById::get)
                        if (oldItem != null) merged(oldItem, item, shape.item) else item
                    }
                )
            }
        }
    }

    /** [content] with what the raw JSON [stored] has outside [shape]; [content] itself if [stored] can't be read. */
    fun merged(stored: String?, content: String, shape: OmniaJsonShape): String {
        if (stored.isNullOrBlank()) return content
        val old = runCatching { Json.parseToJsonElement(stored) }.getOrNull() ?: return content
        val new = runCatching { Json.parseToJsonElement(content) }.getOrNull() ?: return content
        return merged(old, new, shape).toString()
    }

    /** The string [key] of an object, for [OmniaJsonShape.ListOf] ids. */
    fun stringId(key: String): (JsonObject) -> String? = { item -> runCatching { item[key]?.jsonPrimitive?.contentOrNull }.getOrNull() }
}

/**
 * Omnia: fetches global account data directly from Synapse (`GET /_matrix/client/v3/user/{userId}/account_data/{type}`),
 * matching `omnia-windows` so writes and refreshes don't depend on the SDK's potentially stale local sync cache.
 * Falls back cleanly to the local SDK store when offline or unattached (e.g. unit tests).
 */
object OmniaServerAccountData {
    /**
     * How long a server read may stand in for the read a write does to keep unknown keys: a store's pre-write refresh
     * (under its own lock, just before the write) then costs one GET, not two. Reads themselves always ask the server.
     */
    internal const val WRITE_REUSE_MS = 2_000L

    private class Cached(val content: String?, val atMs: Long, val reusable: Boolean)

    private data class Key(val sessionId: SessionId, val eventType: String)

    private val lock = Any()
    private val cache = HashMap<Key, Cached>()

    // Bumped by every write or invalidation, so a GET that was in flight across it can't store what it read.
    private val generations = HashMap<Key, Long>()

    @Volatile
    internal var clock: () -> Long = { System.nanoTime() / 1_000_000 }

    @Volatile
    internal var fetcher: (suspend (SessionId, String) -> Result<String?>)? = null
        set(value) {
            field = value
            clear()
        }

    fun attach(sessionStore: SessionStore) {
        fetcher = { sessionId, eventType -> fetchFromServer(sessionStore, sessionId, eventType) }
    }

    suspend fun fetch(sessionId: SessionId, eventType: String): Result<String?> {
        val fn = fetcher ?: return Result.failure(IllegalStateException("Server account data not attached"))
        val key = Key(sessionId, eventType)
        val generation = synchronized(lock) { generations[key] ?: 0L }
        return fn(sessionId, eventType).onSuccess { content ->
            synchronized(lock) {
                if ((generations[key] ?: 0L) == generation) {
                    cache[key] = Cached(content, clock(), reusable = true)
                }
            }
        }
    }

    /**
     * The server's [eventType] as read in the last [WRITE_REUSE_MS], for one write's merge (it's used up, so the next
     * write reads again); null when there's no such read. The outer null is "nothing fresh", the inner the event's absence.
     */
    internal fun takeFreshForWrite(sessionId: SessionId, eventType: String): Result<String?>? = synchronized(lock) {
        val key = Key(sessionId, eventType)
        val cached = cache[key]?.takeIf { it.reusable && clock() - it.atMs in 0..WRITE_REUSE_MS } ?: return@synchronized null
        cache[key] = Cached(cached.content, cached.atMs, reusable = false)
        Result.success(cached.content)
    }

    /** Records what a successful write stored, so an older GET still in flight can't put its stale copy back. */
    internal fun recordWrite(sessionId: SessionId, eventType: String, content: String): Unit = synchronized(lock) {
        val key = Key(sessionId, eventType)
        generations[key] = (generations[key] ?: 0L) + 1
        cache[key] = Cached(content, clock(), reusable = false)
    }

    /** Forgets [eventType] (a failed write, or another device changed it). */
    fun invalidate(sessionId: SessionId, eventType: String): Unit = synchronized(lock) {
        val key = Key(sessionId, eventType)
        generations[key] = (generations[key] ?: 0L) + 1
        cache.remove(key)
    }

    /** Forgets everything (sign-out, a new fetcher). */
    fun clear(): Unit = synchronized(lock) {
        cache.keys.forEach { generations[it] = (generations[it] ?: 0L) + 1 }
        cache.clear()
    }

    private suspend fun fetchFromServer(sessionStore: SessionStore, sessionId: SessionId, eventType: String): Result<String?> {
        val session = sessionStore.getSession(sessionId.value)
            ?: return Result.failure(IllegalStateException("Session not found"))
        val encodedUser = URLEncoder.encode(session.userId, "UTF-8").replace("+", "%20")
        val encodedType = URLEncoder.encode(eventType, "UTF-8").replace("+", "%20")
        val response = runCatching {
            OmniaHomeserverApi.request(
                session = session,
                method = "GET",
                path = "/_matrix/client/v3/user/$encodedUser/account_data/$encodedType",
                readTimeoutMs = 5_000,
            )
        }.getOrElse { return Result.failure(it) }
        return when {
            response.code == 404 -> Result.success(null)
            response.isSuccess && response.body != null -> Result.success(response.body.toString())
            else -> Result.failure(IllegalStateException("HTTP ${response.code}"))
        }
    }
}

/** Fetches [eventType] straight from Synapse when reachable (404 -> null), else fails so callers can fall back locally. */
suspend fun MatrixClient.getServerOmniaAccountData(eventType: String): Result<String?> =
    OmniaServerAccountData.fetch(sessionId, eventType)

/**
 * Fetches [eventType] from Synapse first (ignoring [writeSettleActive]), falling back to the local SDK cache when
 * offline/unattached (respecting [writeSettleActive] so a stale local sync can't undo a recent write).
 */
suspend fun MatrixClient.getLatestOmniaAccountData(
    eventType: String,
    writeSettleActive: Boolean,
): Result<String?> {
    val fromServer = getServerOmniaAccountData(eventType)
    if (fromServer.isSuccess) return fromServer
    if (writeSettleActive) return Result.failure(IllegalStateException("Within local write settle window"))
    return getAccountData(eventType)
}

/**
 * Writes omnia's account data [eventType] as [content], keeping what the stored event has outside [shape] (keys a
 * newer omnia client added). Reads directly from the server first when reachable so recent cross-device keys aren't lost.
 */
suspend fun MatrixClient.setOmniaAccountData(eventType: String, content: String, shape: OmniaJsonShape): Result<Unit> {
    // A store that has just read the server (its pre-write refresh, under its lock) passes that read on: one GET, not two.
    val stored = (OmniaServerAccountData.takeFreshForWrite(sessionId, eventType) ?: getServerOmniaAccountData(eventType))
        .recoverCatching { getAccountData(eventType).getOrThrow() }
        .getOrElse { return Result.failure(it) }
    val merged = OmniaAccountDataKeep.merged(stored, content, shape)
    return setAccountData(eventType, merged)
        .onSuccess { OmniaServerAccountData.recordWrite(sessionId, eventType, merged) }
        .onFailure { OmniaServerAccountData.invalidate(sessionId, eventType) }
}
