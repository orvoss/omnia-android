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
import kotlinx.serialization.json.addJsonArray
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import timber.log.Timber
import java.util.UUID

/** A person the user put together by hand: their chats (any of a merged chat's rooms) and the name they gave them. */
data class OmniaContact(val id: String, val name: String?, val rooms: List<RoomId>)

/** The user's own word on who is who, which the People list's guesses (names, phone numbers) never override. */
data class OmniaContactBook(
    val contacts: List<OmniaContact> = emptyList(),
    /** Chats the user said are different people, as pairs of rooms (sorted, so each pair is stored once). */
    val apart: Set<Pair<RoomId, RoomId>> = emptySet(),
) {
    fun contactOf(roomIds: Collection<RoomId>): OmniaContact? = contacts.firstOrNull { contact -> contact.rooms.any { it in roomIds } }
}

internal fun apartPair(a: RoomId, b: RoomId): Pair<RoomId, RoomId> = if (a.value <= b.value) a to b else b to a

/**
 * Omnia's contacts: the People list's corrections, synced in account data `app.omnia.contacts` as
 * `{"version": 1, "contacts": [{"id", "name", "rooms": [...]}], "apart": [["<room>", "<room>"], ...]}`.
 */
@Inject
@SingleIn(SessionScope::class)
class OmniaContacts(
    private val client: MatrixClient,
    @SessionCoroutineScope
    sessionCoroutineScope: CoroutineScope,
) {
    private val _book = MutableStateFlow(OmniaContactBook())
    val book: StateFlow<OmniaContactBook> = _book

    private val mutex = Mutex()

    private var loaded = false

    @Volatile
    private var lastWriteAt = 0L

    init {
        sessionCoroutineScope.launch {
            mutex.withLock { ensureLoadedLocked() }
        }
    }

    private suspend fun ensureLoadedLocked(preferServer: Boolean = false) {
        if (preferServer) {
            client.getServerOmniaAccountData(EVENT_TYPE).onSuccess { content ->
                loaded = true
                _book.value = content?.let(::parse) ?: OmniaContactBook()
                return
            }
        }
        if (loaded) return
        client.getAccountData(EVENT_TYPE)
            .onSuccess { content ->
                loaded = true
                if (content != null) _book.value = parse(content)
            }
            .onFailure { Timber.w(it, "Could not load the omnia contacts") }
    }

    suspend fun refresh(): Unit = mutex.withLock {
        val settle = System.currentTimeMillis() - lastWriteAt < WRITE_SETTLE_MS
        client.getLatestOmniaAccountData(EVENT_TYPE, writeSettleActive = settle).onSuccess { content ->
            loaded = true
            _book.value = content?.let(::parse) ?: OmniaContactBook()
        }
    }

    /** Names the person whose chats are [roomIds] (and keeps those chats together); a blank name goes back to the chat's. */
    suspend fun setName(roomIds: List<RoomId>, name: String?): Result<Unit> = update { book -> book.withRename(roomIds, name) }

    /** Puts the chats [roomIds] and [otherRoomIds] together as one person (from "Add a chat"). */
    suspend fun link(roomIds: List<RoomId>, otherRoomIds: List<RoomId>): Result<Unit> = update { book -> book.withLink(roomIds, otherRoomIds) }

    /** "Not this person": the chat [chatRoomIds] is a different person from the chats [otherRoomIds]. */
    suspend fun separate(chatRoomIds: List<RoomId>, otherRoomIds: List<RoomId>): Result<Unit> = update { book ->
        book.withSeparated(chatRoomIds, otherRoomIds)
    }

    private suspend fun update(change: (OmniaContactBook) -> OmniaContactBook): Result<Unit> = mutex.withLock {
        ensureLoadedLocked(preferServer = true)
        val previous = _book.value
        val previousWriteAt = lastWriteAt
        val updated = change(previous)
        lastWriteAt = System.currentTimeMillis()
        _book.value = updated
        client.setOmniaAccountData(EVENT_TYPE, serialize(updated), SHAPE).onFailure {
            _book.value = previous
            lastWriteAt = previousWriteAt
        }
    }

    companion object {
        val EVENT_TYPE: String get() = OmniaNamespace.type("contacts")
        private const val VERSION = 1

        internal val SHAPE = OmniaJsonShape.Obj(
            "version",
            "contacts",
            "apart",
            fields = mapOf(
                "contacts" to OmniaJsonShape.ListOf(OmniaJsonShape.Obj("id", "name", "rooms")) { contact ->
                    runCatching { contact["id"]?.jsonPrimitive?.contentOrNull }.getOrNull()
                },
            ),
        )

        internal fun OmniaContactBook.withRename(roomIds: List<RoomId>, name: String?): OmniaContactBook {
            val cleaned = name?.trim()?.takeIf { it.isNotEmpty() }
            val existing = contactOf(roomIds)
            return if (existing == null) {
                if (cleaned == null) return this
                copy(contacts = contacts + OmniaContact(UUID.randomUUID().toString(), cleaned, roomIds.distinct()))
            } else {
                replacing(existing, existing.copy(name = cleaned, rooms = (existing.rooms + roomIds).distinct()))
            }
        }

        internal fun OmniaContactBook.withLink(roomIds: List<RoomId>, otherRoomIds: List<RoomId>): OmniaContactBook {
            val all = roomIds + otherRoomIds
            val joined = contacts.filter { contact -> contact.rooms.any { it in all } }
            val merged = OmniaContact(
                id = joined.firstOrNull()?.id ?: UUID.randomUUID().toString(),
                name = joined.firstNotNullOfOrNull { it.name },
                rooms = (joined.flatMap { it.rooms } + all).distinct(),
            )
            val rooms = merged.rooms.toSet()
            return copy(
                contacts = contacts.filterNot { it in joined } + merged,
                apart = apart.filterNot { (a, b) -> a in rooms && b in rooms }.toSet(),
            )
        }

        internal fun OmniaContactBook.withSeparated(chatRoomIds: List<RoomId>, otherRoomIds: List<RoomId>): OmniaContactBook {
            val chat = chatRoomIds.toSet()
            val kept = contacts.mapNotNull { contact ->
                // Keep a name for the rest; a contact with no chats left (or one unnamed chat) means nothing.
                contact.copy(rooms = contact.rooms.filterNot { it in chat })
                    .takeIf { it.rooms.size >= 2 || (it.rooms.isNotEmpty() && it.name != null) }
            }
            val pairs = chatRoomIds.flatMap { a -> otherRoomIds.filter { it !in chat }.map { b -> apartPair(a, b) } }
            return copy(contacts = kept, apart = apart + pairs)
        }

        private fun OmniaContactBook.replacing(old: OmniaContact, new: OmniaContact) =
            copy(contacts = contacts.map { if (it == old) new else it })

        internal fun parse(content: String): OmniaContactBook {
            val json = runCatching { Json.parseToJsonElement(content).jsonObject }.getOrNull() ?: return OmniaContactBook()
            fun JsonArray?.rooms() = orEmpty().mapNotNull { runCatching { RoomId(it.jsonPrimitive.contentOrNull!!) }.getOrNull() }
            val seen = HashSet<RoomId>()
            val contacts = (json["contacts"] as? JsonArray).orEmpty().mapNotNull { element ->
                val obj = element as? JsonObject ?: return@mapNotNull null
                val id = runCatching { obj["id"]?.jsonPrimitive?.contentOrNull }.getOrNull() ?: return@mapNotNull null
                // A room belongs to one contact: a later copy is dropped.
                val rooms = (obj["rooms"] as? JsonArray).rooms().filter { seen.add(it) }
                val name = runCatching { obj["name"]?.jsonPrimitive?.contentOrNull }.getOrNull()?.trim()?.takeIf { it.isNotEmpty() }
                OmniaContact(id, name, rooms).takeIf { rooms.isNotEmpty() }
            }
            val apart = (json["apart"] as? JsonArray).orEmpty().mapNotNull { element ->
                val pair = (element as? JsonArray).rooms()
                if (pair.size == 2 && pair[0] != pair[1]) apartPair(pair[0], pair[1]) else null
            }.toSet()
            return OmniaContactBook(contacts, apart)
        }

        internal fun serialize(book: OmniaContactBook): String = buildJsonObject {
            put("version", VERSION)
            putJsonArray("contacts") {
                book.contacts.forEach { contact ->
                    addJsonObject {
                        put("id", contact.id)
                        contact.name?.let { put("name", it) }
                        putJsonArray("rooms") { contact.rooms.forEach { add(it.value) } }
                    }
                }
            }
            putJsonArray("apart") {
                book.apart.sortedBy { it.first.value + it.second.value }.forEach { (a, b) ->
                    addJsonArray {
                        add(a.value)
                        add(b.value)
                    }
                }
            }
        }.toString()
    }
}
