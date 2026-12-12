/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.home.impl.omnia

import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.di.annotations.SessionCoroutineScope
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.omnia.OmniaJsonShape
import io.element.android.libraries.omnia.OmniaNamespace
import io.element.android.libraries.omnia.WRITE_SETTLE_MS
import io.element.android.libraries.omnia.getLatestOmniaAccountData
import io.element.android.libraries.omnia.getServerOmniaAccountData
import io.element.android.libraries.omnia.setOmniaAccountData
import kotlinx.collections.immutable.ImmutableMap
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.collections.immutable.toImmutableMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import timber.log.Timber

/**
 * Omnia: archived chats, like Beeper. Matrix has no archive, so the archive is stored in the user's
 * account data (so it syncs to every Omnia client) as `{"rooms": {"<room id>": <archived at, ms>}}`.
 * A chat stays hidden until a message newer than when it was archived arrives.
 */
@Inject
@SingleIn(SessionScope::class)
class OmniaArchive(
    private val client: MatrixClient,
    @SessionCoroutineScope
    sessionCoroutineScope: CoroutineScope,
) {
    private val _archived = MutableStateFlow<ImmutableMap<RoomId, Long>>(persistentMapOf())

    /** When each archived chat was archived. */
    val archived: StateFlow<ImmutableMap<RoomId, Long>> = _archived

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
            _archived.value = content?.let(::parse) ?: persistentMapOf()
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
                _archived.value = content?.let(::parse) ?: persistentMapOf()
                return
            }
        }
        if (loaded) return
        client.getAccountData(EVENT_TYPE)
            .onSuccess { content ->
                loaded = true
                if (content != null) _archived.value = parse(content)
            }
            .onFailure { Timber.w(it, "Could not load the Omnia archive") }
    }

    suspend fun setArchived(roomId: RoomId, archived: Boolean, now: Long = System.currentTimeMillis()): Result<Unit> =
        setArchivedAll(listOf(roomId), archived, now)

    /** Omnia: archives or unarchives multiple chats in a single server-first account-data write. */
    suspend fun setArchivedAll(roomIds: Collection<RoomId>, archived: Boolean, now: Long = System.currentTimeMillis()): Result<Unit> = mutex.withLock {
        if (roomIds.isEmpty()) return@withLock Result.success(Unit)
        ensureLoadedLocked(preferServer = true)
        val previous = _archived.value
        val previousWriteAt = lastWriteAt
        val updated = if (archived) previous + roomIds.associateWith { now } else previous - roomIds.toSet()
        lastWriteAt = System.currentTimeMillis()
        _archived.value = updated.toImmutableMap()
        client.setOmniaAccountData(EVENT_TYPE, serialize(updated), SHAPE).onFailure {
            _archived.value = previous
            lastWriteAt = previousWriteAt
        }
    }

    companion object {
        val EVENT_TYPE: String get() = OmniaNamespace.type("archived")

        /** What this app writes: anything else in the stored event is kept. */
        internal val SHAPE = OmniaJsonShape.Obj("rooms", fields = mapOf("rooms" to OmniaJsonShape.MapOf()))

        /** Whether a chat archived at [archivedAt] is still hidden, given its latest message's time. */
        fun isHidden(archivedAt: Long?, latestEventTimestamp: Long?): Boolean {
            return archivedAt != null && (latestEventTimestamp == null || latestEventTimestamp <= archivedAt)
        }

        internal fun parse(content: String): ImmutableMap<RoomId, Long> {
            val rooms = runCatching { Json.parseToJsonElement(content).jsonObject["rooms"]?.jsonObject }.getOrNull() ?: return persistentMapOf()
            return rooms.mapNotNull { (roomId, value) ->
                val archivedAt = runCatching { value.jsonPrimitive.longOrNull }.getOrNull() ?: return@mapNotNull null
                runCatching { RoomId(roomId) }.getOrNull()?.let { it to archivedAt }
            }.toMap().toImmutableMap()
        }

        internal fun serialize(archived: Map<RoomId, Long>): String {
            val json: JsonObject = buildJsonObject {
                putJsonObject("rooms") {
                    archived.forEach { (roomId, archivedAt) -> put(roomId.value, archivedAt) }
                }
            }
            return json.toString()
        }
    }
}
