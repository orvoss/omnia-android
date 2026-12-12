/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.di.annotations.SessionCoroutineScope
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.RoomId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.putJsonArray

/**
 * Merged chats, like Beeper: one person's chats on different networks shown as a single chat.
 *
 * Merges are stored in the user's account data, so every Omnia client shows the same ones, as
 * `{"chats": [{"rooms": ["<room id>", ...]}, ...]}`. The first room of a merged chat is its main room: the chat
 * list shows its name and avatar.
 */
@Inject
@SingleIn(SessionScope::class)
class OmniaMergedChats(
    private val client: MatrixClient,
    @SessionCoroutineScope
    sessionCoroutineScope: CoroutineScope,
) {
    private val _chats = MutableStateFlow<List<List<RoomId>>>(emptyList())

    /** Each merged chat's rooms, main room first. */
    val chats: StateFlow<List<List<RoomId>>> = _chats

    private val mutex = Mutex()

    private var loaded = false

    // When this phone last changed it: a refresh soon after could read the old value back before sync catches up.
    @Volatile
    private var lastWriteAt = 0L

    /** Reloads from account data, which another Omnia client may have changed (server-first when reachable). */
    suspend fun refresh(): Unit = mutex.withLock {
        val settle = System.currentTimeMillis() - lastWriteAt < WRITE_SETTLE_MS
        client.getLatestOmniaAccountData(EVENT_TYPE, writeSettleActive = settle).onSuccess { content ->
            loaded = true
            _chats.value = content?.let(::parse).orEmpty().also { OmniaNotificationRules.invalidate() }
        }
    }

    init {
        sessionCoroutineScope.launch { refresh() }
    }

    private suspend fun ensureLoadedLocked(preferServer: Boolean = false) {
        if (preferServer) {
            client.getServerOmniaAccountData(EVENT_TYPE).onSuccess { content ->
                loaded = true
                _chats.value = content?.let(::parse).orEmpty().also { OmniaNotificationRules.invalidate() }
                return
            }
        }
        if (loaded) return
        client.getAccountData(EVENT_TYPE).onSuccess { content ->
            loaded = true
            if (content != null) {
                _chats.value = parse(content).also { OmniaNotificationRules.invalidate() }
            }
        }
    }

    /** The rooms of the merged chat [roomId] is in, main room first, or an empty list if it isn't merged. */
    fun roomsMergedWith(roomId: RoomId): List<RoomId> = roomsMergedWith(chats.value, roomId)

    /** Merges [other] (and anything merged with it) into [roomId]'s chat. */
    suspend fun merge(roomId: RoomId, other: RoomId): Result<Unit> = update { merged(it, roomId, other) }

    /** Merges every room of [roomIds] (and anything merged with them) into the first one's chat, in one write. */
    suspend fun mergeAll(roomIds: List<RoomId>): Result<Unit> = update { chats ->
        roomIds.drop(1).fold(chats) { acc, other -> merged(acc, roomIds.first(), other) }
    }

    /** Takes [roomId] out of its merged chat, leaving the others merged (if at least two are left). */
    suspend fun takeOut(roomId: RoomId): Result<Unit> = update { takenOut(it, roomId) }

    /** Splits the merged chat [roomId] is in back into separate chats. */
    suspend fun unmerge(roomId: RoomId): Result<Unit> = update { unmerged(it, roomId) }

    private suspend fun update(change: (List<List<RoomId>>) -> List<List<RoomId>>): Result<Unit> = mutex.withLock {
        ensureLoadedLocked(preferServer = true)
        val previous = _chats.value
        val previousWriteAt = lastWriteAt
        val updated = change(previous)
        lastWriteAt = System.currentTimeMillis()
        _chats.value = updated.also { OmniaNotificationRules.invalidate() }
        client.setOmniaAccountData(EVENT_TYPE, serialize(updated), SHAPE).onFailure {
            _chats.value = previous.also { OmniaNotificationRules.invalidate() }
            lastWriteAt = previousWriteAt
        }
    }

    companion object {
        val EVENT_TYPE: String get() = OmniaNamespace.type("merged_chats")

        /** What this app writes: anything else in the stored event is kept. */
        internal val SHAPE = OmniaJsonShape.Obj(
            "chats",
            fields = mapOf(
                // A merged chat is known by its main room.
                "chats" to OmniaJsonShape.ListOf(OmniaJsonShape.Obj("rooms")) { chat ->
                    runCatching { (chat["rooms"] as? JsonArray)?.firstOrNull()?.jsonPrimitive?.contentOrNull }.getOrNull()
                },
            ),
        )

        fun roomsMergedWith(chats: List<List<RoomId>>, roomId: RoomId): List<RoomId> {
            return chats.firstOrNull { roomId in it }.orEmpty()
        }

        internal fun merged(chats: List<List<RoomId>>, roomId: RoomId, other: RoomId): List<List<RoomId>> {
            if (roomId == other) return chats
            val chat = roomsMergedWith(chats, roomId).ifEmpty { listOf(roomId) }
            val otherChat = roomsMergedWith(chats, other).ifEmpty { listOf(other) }
            if (chat == otherChat) return chats
            return chats.filter { it != chat && it != otherChat } + listOf(chat + otherChat)
        }

        internal fun takenOut(chats: List<List<RoomId>>, roomId: RoomId): List<List<RoomId>> {
            return chats.mapNotNull { chat -> (chat - roomId).takeIf { it.size >= 2 } }
        }

        internal fun unmerged(chats: List<List<RoomId>>, roomId: RoomId): List<List<RoomId>> {
            return chats.filterNot { roomId in it }
        }

        internal fun parse(content: String): List<List<RoomId>> {
            val chats = runCatching { Json.parseToJsonElement(content).jsonObject["chats"] as? JsonArray }.getOrNull() ?: return emptyList()
            val seen = mutableSetOf<RoomId>()
            return chats.mapNotNull { chat ->
                val rooms = (chat as? JsonObject)?.get("rooms") as? JsonArray ?: return@mapNotNull null
                rooms
                    .mapNotNull { runCatching { RoomId(it.jsonPrimitive.contentOrNull!!) }.getOrNull() }
                    // A room can only be in one merged chat.
                    .filter { seen.add(it) }
                    .takeIf { it.size >= 2 }
            }
        }

        internal fun serialize(chats: List<List<RoomId>>): String {
            return buildJsonObject {
                putJsonArray("chats") {
                    chats.forEach { rooms ->
                        addJsonObject {
                            putJsonArray("rooms") { rooms.forEach { add(it.value) } }
                        }
                    }
                }
            }.toString()
        }
    }
}
