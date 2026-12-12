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
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.util.UUID

/**
 * A folder of chats on the chat list. [rooms] are the chats' rooms (a merged chat's main room). A [muted] folder's
 * chats are muted (Matrix's per-room mute), including chats added to it later. A [pinned] folder sorts first in the inbox.
 */
data class OmniaFolder(
    val id: String,
    val name: String,
    val rooms: List<RoomId>,
    val muted: Boolean = false,
    val pinned: Boolean = false,
)

/**
 * Folders on the chat list: chats in a folder are shown inside it instead of in the inbox.
 *
 * Folders are stored in the user's account data, so every Omnia client shows the same ones, as
 * `{"folders": [{"id": "<id>", "name": "<name>", "rooms": ["<room id>", ...], "muted": false, "pinned": false}, ...]}`, in display order. A room is in
 * at most one folder.
 */
@Inject
@SingleIn(SessionScope::class)
class OmniaFolders(
    private val client: MatrixClient,
    @SessionCoroutineScope
    sessionCoroutineScope: CoroutineScope,
) {
    private val _folders = MutableStateFlow<List<OmniaFolder>>(emptyList())
    val folders: StateFlow<List<OmniaFolder>> = _folders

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
            _folders.value = content?.let(::parse).orEmpty().also { OmniaNotificationRules.invalidate() }
        }
    }

    init {
        sessionCoroutineScope.launch { refresh() }
    }

    private suspend fun ensureLoadedLocked(preferServer: Boolean = false) {
        if (preferServer) {
            client.getServerOmniaAccountData(EVENT_TYPE).onSuccess { content ->
                loaded = true
                _folders.value = content?.let(::parse).orEmpty().also { OmniaNotificationRules.invalidate() }
                return
            }
        }
        if (loaded) return
        client.getAccountData(EVENT_TYPE).onSuccess { content ->
            loaded = true
            if (content != null) {
                _folders.value = parse(content).also { OmniaNotificationRules.invalidate() }
            }
        }
    }

    /** Makes a new folder called [name] holding [roomIds], also removing [alsoRemove] (e.g. a merged chat's other rooms) from old folders. */
    suspend fun create(name: String, roomIds: List<RoomId>, alsoRemove: Collection<RoomId> = emptyList()): Result<Unit> = update {
        moved(it + OmniaFolder(id = UUID.randomUUID().toString(), name = name.trim(), rooms = emptyList()), it.size, roomIds, alsoRemove)
    }

    /** Moves [roomIds] into the folder [folderId], out of any other folder (also taking [alsoRemove] out of old folders). */
    suspend fun add(folderId: String, roomIds: List<RoomId>, alsoRemove: Collection<RoomId> = emptyList()): Result<Unit> = update { folders ->
        val index = folders.indexOfFirst { it.id == folderId }
        if (index == -1) folders else moved(folders, index, roomIds, alsoRemove)
    }

    /** Takes [roomIds] out of their folders, back to the inbox. */
    suspend fun remove(roomIds: List<RoomId>): Result<Unit> = update { removed(it, roomIds) }

    suspend fun rename(folderId: String, name: String): Result<Unit> = update { folders ->
        folders.map { if (it.id == folderId) it.copy(name = name.trim()) else it }
    }

    suspend fun setMuted(folderId: String, muted: Boolean): Result<Unit> = update { folders ->
        folders.map { if (it.id == folderId) it.copy(muted = muted) else it }
    }

    suspend fun setPinned(folderId: String, pinned: Boolean): Result<Unit> = update { folders ->
        folders.map { if (it.id == folderId) it.copy(pinned = pinned) else it }
    }

    /** Deletes the folder [folderId]; its chats go back to the inbox. */
    suspend fun delete(folderId: String): Result<Unit> = update { folders -> folders.filterNot { it.id == folderId } }

    private suspend fun update(change: (List<OmniaFolder>) -> List<OmniaFolder>): Result<Unit> = mutex.withLock {
        ensureLoadedLocked(preferServer = true)
        val previous = _folders.value
        val previousWriteAt = lastWriteAt
        val updated = change(previous)
        lastWriteAt = System.currentTimeMillis()
        _folders.value = updated.also { OmniaNotificationRules.invalidate() }
        client.setOmniaAccountData(EVENT_TYPE, serialize(updated), SHAPE).onFailure {
            _folders.value = previous.also { OmniaNotificationRules.invalidate() }
            lastWriteAt = previousWriteAt
        }
    }

    companion object {
        val EVENT_TYPE: String get() = OmniaNamespace.type("folders")

        /** What this app writes: anything else in the stored event is kept. */
        internal val SHAPE = OmniaJsonShape.Obj(
            "folders",
            fields = mapOf(
                "folders" to OmniaJsonShape.ListOf(OmniaJsonShape.Obj("id", "name", "rooms", "muted", "pinned"), OmniaAccountDataKeep.stringId("id")),
            ),
        )

        /** The folder holding any of [roomIds], if one does. */
        fun folderOf(folders: List<OmniaFolder>, roomIds: Collection<RoomId>): OmniaFolder? {
            return folders.firstOrNull { folder -> folder.rooms.any { it in roomIds } }
        }

        internal fun removed(folders: List<OmniaFolder>, roomIds: Collection<RoomId>): List<OmniaFolder> {
            return folders.map { folder -> folder.copy(rooms = folder.rooms.filterNot { it in roomIds }) }
        }

        internal fun moved(
            folders: List<OmniaFolder>,
            index: Int,
            roomIds: Collection<RoomId>,
            alsoRemove: Collection<RoomId> = emptyList(),
        ): List<OmniaFolder> {
            return removed(folders, roomIds + alsoRemove).mapIndexed { i, folder ->
                if (i == index) folder.copy(rooms = folder.rooms + roomIds.distinct()) else folder
            }
        }

        internal fun parse(content: String): List<OmniaFolder> {
            val folders = runCatching { Json.parseToJsonElement(content).jsonObject["folders"] as? JsonArray }.getOrNull() ?: return emptyList()
            val seen = mutableSetOf<RoomId>()
            return folders.mapNotNull { element ->
                val folder = element as? JsonObject ?: return@mapNotNull null
                val id = runCatching { folder["id"]?.jsonPrimitive?.contentOrNull }.getOrNull() ?: return@mapNotNull null
                val name = runCatching { folder["name"]?.jsonPrimitive?.contentOrNull }.getOrNull().orEmpty()
                val rooms = (folder["rooms"] as? JsonArray).orEmpty()
                    .mapNotNull { runCatching { RoomId(it.jsonPrimitive.contentOrNull!!) }.getOrNull() }
                    // A room can only be in one folder.
                    .filter { seen.add(it) }
                val muted = runCatching { folder["muted"]?.jsonPrimitive?.booleanOrNull }.getOrNull() ?: false
                val pinned = runCatching { folder["pinned"]?.jsonPrimitive?.booleanOrNull }.getOrNull() ?: false
                OmniaFolder(id = id, name = name, rooms = rooms, muted = muted, pinned = pinned)
            }
        }

        internal fun serialize(folders: List<OmniaFolder>): String {
            return buildJsonObject {
                putJsonArray("folders") {
                    folders.forEach { folder ->
                        addJsonObject {
                            put("id", folder.id)
                            put("name", folder.name)
                            putJsonArray("rooms") { folder.rooms.forEach { add(it.value) } }
                            put("muted", folder.muted)
                            if (folder.pinned) put("pinned", true)
                        }
                    }
                }
            }.toString()
        }
    }
}

/**
 * Replaces the chats that are in [folders] with one entry per folder, made by [folderEntry] from the folder's chats, in
 * the place of its first chat. Folders with no chat in the list are left out. [roomIds] gives a chat's rooms.
 */
fun <T> List<T>.groupedIntoFolders(
    folders: List<OmniaFolder>,
    roomIds: (T) -> Collection<RoomId>,
    folderEntry: (OmniaFolder, List<T>) -> T,
): List<T> {
    if (folders.none { it.rooms.isNotEmpty() }) return this
    // The first folder (in list order) holding any of a chat's rooms, like OmniaFolders.folderOf, found by room
    // instead of searching every folder for every chat.
    val firstFolderOfRoom = HashMap<RoomId, Int>()
    folders.forEachIndexed { index, folder -> folder.rooms.forEach { firstFolderOfRoom.putIfAbsent(it, index) } }
    val folderOfChat = map { chat -> roomIds(chat).mapNotNull { firstFolderOfRoom[it] }.minOrNull() }
    val chatsByFolder = HashMap<Int, MutableList<T>>()
    forEachIndexed { index, chat -> folderOfChat[index]?.let { chatsByFolder.getOrPut(it) { mutableListOf() }.add(chat) } }
    val added = HashSet<Int>()
    return mapIndexedNotNull { index, chat ->
        val folderIndex = folderOfChat[index] ?: return@mapIndexedNotNull chat
        if (added.add(folderIndex)) folderEntry(folders[folderIndex], chatsByFolder.getValue(folderIndex)) else null
    }
}
