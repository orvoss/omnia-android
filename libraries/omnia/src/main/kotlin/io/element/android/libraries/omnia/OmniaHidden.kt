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
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.putJsonArray
import timber.log.Timber

/** Hidden chats (by room) and hidden folders (by id). */
data class OmniaHiddenItems(
    val rooms: Set<RoomId> = emptySet(),
    val folders: Set<String> = emptySet(),
)

/**
 * Hidden chats and folders: they only show in the chat list's Hidden view, even when new messages arrive.
 *
 * Stored in the user's account data, so every Omnia client hides the same ones, as
 * `{"rooms": ["<room id>", ...], "folders": ["<folder id>", ...]}`.
 */
@Inject
@SingleIn(SessionScope::class)
class OmniaHidden(
    private val client: MatrixClient,
    @SessionCoroutineScope
    sessionCoroutineScope: CoroutineScope,
) {
    private val _hidden = MutableStateFlow(OmniaHiddenItems())
    val hidden: StateFlow<OmniaHiddenItems> = _hidden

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
            _hidden.value = (content?.let(::parse) ?: OmniaHiddenItems()).also { OmniaNotificationRules.invalidate() }
        }
    }

    init {
        sessionCoroutineScope.launch {
            mutex.withLock { ensureLoadedLocked() }
        }
    }

    private suspend fun ensureLoadedLocked(preferServer: Boolean = false) {
        if (preferServer) {
            client.getServerOmniaAccountData(EVENT_TYPE).onSuccess { content ->
                loaded = true
                _hidden.value = (content?.let(::parse) ?: OmniaHiddenItems()).also { OmniaNotificationRules.invalidate() }
                return
            }
        }
        if (loaded) return
        client.getAccountData(EVENT_TYPE)
            .onSuccess { content ->
                loaded = true
                if (content != null) _hidden.value = parse(content).also { OmniaNotificationRules.invalidate() }
            }
            .onFailure { Timber.w(it, "Could not load the Omnia hidden chats") }
    }

    /** Hides or shows a chat; [roomIds] are all its rooms (a merged chat has several). */
    suspend fun setRoomsHidden(roomIds: Collection<RoomId>, hidden: Boolean): Result<Unit> = update {
        it.copy(rooms = if (hidden) it.rooms + roomIds else it.rooms - roomIds.toSet())
    }

    suspend fun setFolderHidden(folderId: String, hidden: Boolean): Result<Unit> = update {
        it.copy(folders = if (hidden) it.folders + folderId else it.folders - folderId)
    }

    private suspend fun update(change: (OmniaHiddenItems) -> OmniaHiddenItems): Result<Unit> = mutex.withLock {
        ensureLoadedLocked(preferServer = true)
        val previous = _hidden.value
        val previousWriteAt = lastWriteAt
        val updated = change(previous)
        lastWriteAt = System.currentTimeMillis()
        _hidden.value = updated.also { OmniaNotificationRules.invalidate() }
        client.setOmniaAccountData(EVENT_TYPE, serialize(updated), SHAPE).onFailure {
            _hidden.value = previous.also { OmniaNotificationRules.invalidate() }
            lastWriteAt = previousWriteAt
        }
    }

    companion object {
        val EVENT_TYPE: String get() = OmniaNamespace.type("hidden")

        /** What this app writes: anything else in the stored event is kept. */
        internal val SHAPE = OmniaJsonShape.Obj("rooms", "folders")

        /** Whether a chat with [roomIds] is hidden, itself or by being in a hidden folder. */
        fun isHidden(hidden: OmniaHiddenItems, folders: List<OmniaFolder>, roomIds: Collection<RoomId>): Boolean {
            return roomIds.any { it in hidden.rooms } || OmniaFolders.folderOf(folders, roomIds)?.id in hidden.folders
        }

        internal fun parse(content: String): OmniaHiddenItems {
            val json = runCatching { Json.parseToJsonElement(content).jsonObject }.getOrNull() ?: return OmniaHiddenItems()
            fun strings(key: String) = (json[key] as? JsonArray).orEmpty().mapNotNull { runCatching { it.jsonPrimitive.contentOrNull }.getOrNull() }
            return OmniaHiddenItems(
                rooms = strings("rooms").mapNotNull { runCatching { RoomId(it) }.getOrNull() }.toSet(),
                folders = strings("folders").toSet(),
            )
        }

        internal fun serialize(hidden: OmniaHiddenItems): String {
            return buildJsonObject {
                putJsonArray("rooms") { hidden.rooms.forEach { add(it.value) } }
                putJsonArray("folders") { hidden.folders.forEach { add(it) } }
            }.toString()
        }
    }
}
