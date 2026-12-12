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
import io.element.android.libraries.matrix.api.core.SessionId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import timber.log.Timber

/**
 * A reminder to look at the chat [roomId] (called [name]) at [at] (ms since the epoch).
 *
 * A snooze is a reminder that also hides the chat: [snoozedAt] is when it was snoozed. Until [at] the chat is left out of
 * the lists (a message newer than [snoozedAt] brings it back early, like the archive); at [at] it comes back marked unread
 * at the top of the inbox ([returned]) until it's read.
 */
data class OmniaReminder(
    val roomId: RoomId,
    val at: Long,
    val name: String?,
    val snoozedAt: Long? = null,
    val returned: Boolean = false,
) {
    val isSnooze: Boolean get() = snoozedAt != null

    /** Whether the snoozed chat is still left out of the lists, given its latest message's time. */
    fun hidesChat(latestMessageAt: Long?, now: Long): Boolean {
        val since = snoozedAt ?: return false
        return !returned && at > now && (latestMessageAt == null || latestMessageAt <= since)
    }
}

/** Shows a notification for each reminder when it's due. Implemented with Android alarms in `libraries/push/impl`. */
interface OmniaReminderScheduler {
    /** Replaces [sessionId]'s scheduled reminders with [reminders]. */
    fun schedule(sessionId: SessionId, reminders: List<OmniaReminder>)
}

/**
 * Reminders on chats ("remind me in 1 hour"), like Beeper. Stored in the user's account data so they sync to every
 * Omnia client, as `{"reminders": {"<room id>": {"at": <ms>, "name": "<chat name>", "snoozed_at": <ms>, "returned": true}}}`
 * (the last two for a snooze, see [OmniaReminder]); each device notifies with a local alarm. A chat has at most one
 * reminder. Reminders more than a day old are dropped.
 */
@Inject
@SingleIn(SessionScope::class)
class OmniaReminders(
    private val client: MatrixClient,
    private val scheduler: OmniaReminderScheduler,
    @SessionCoroutineScope
    sessionCoroutineScope: CoroutineScope,
) {
    private val _reminders = MutableStateFlow<Map<RoomId, OmniaReminder>>(emptyMap())
    val reminders: StateFlow<Map<RoomId, OmniaReminder>> = _reminders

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
            val parsed = content?.let { parse(it) }.orEmpty()
            if (parsed != _reminders.value) {
                _reminders.value = parsed
                scheduler.schedule(client.sessionId, parsed.values.toList())
            }
        }
    }

    init {
        sessionCoroutineScope.launch {
            mutex.withLock {
                ensureLoadedLocked()
                scheduler.schedule(client.sessionId, _reminders.value.values.toList())
            }
        }
    }

    private suspend fun ensureLoadedLocked(preferServer: Boolean = false) {
        if (preferServer) {
            client.getServerOmniaAccountData(EVENT_TYPE).onSuccess { content ->
                loaded = true
                _reminders.value = content?.let(::parse).orEmpty()
                return
            }
        }
        if (loaded) return
        client.getAccountData(EVENT_TYPE)
            .onSuccess { content ->
                loaded = true
                if (content != null) _reminders.value = parse(content)
            }
            .onFailure { Timber.w(it, "Could not load the Omnia reminders") }
    }

    /** Sets [roomId]'s reminder to [at], or clears it if [at] is null. With [snooze], the chat is hidden until then. */
    suspend fun set(
        roomId: RoomId,
        name: String?,
        at: Long?,
        snooze: Boolean = false,
        now: Long = System.currentTimeMillis(),
    ): Result<Unit> = setAll(listOf(roomId to name), at, snooze, now)

    /** Sets or clears reminders/snoozes for multiple chats in a single account-data write. */
    suspend fun setAll(
        chats: Collection<Pair<RoomId, String?>>,
        at: Long?,
        snooze: Boolean = false,
        now: Long = System.currentTimeMillis(),
    ): Result<Unit> = update(now) { kept ->
        if (at == null) {
            kept - chats.mapTo(HashSet()) { it.first }
        } else {
            kept + chats.associate { (roomId, name) -> roomId to OmniaReminder(roomId, at, name, snoozedAt = now.takeIf { snooze }) }
        }
    }

    /** Brings back [roomId]'s snoozed chat: marks it unread, then the snooze as returned (top of the inbox until read). */
    suspend fun returnSnoozed(roomId: RoomId): Result<Unit> {
        client.getRoom(roomId)?.use { room -> room.setUnreadFlag(isUnread = true) }
            ?.onFailure { Timber.w(it, "Could not mark the snoozed chat unread") }
        return markReturned(roomId)
    }

    private suspend fun markReturned(roomId: RoomId): Result<Unit> = update { kept ->
        val reminder = kept[roomId]?.takeIf { it.isSnooze && !it.returned } ?: return@update kept
        kept + (roomId to reminder.copy(returned = true))
    }

    /** Removes [roomId]'s reminder if it's still [reminder] (another device may have changed it meanwhile). */
    suspend fun remove(roomId: RoomId, reminder: OmniaReminder): Result<Unit> = update { kept ->
        if (kept[roomId] == reminder) kept - roomId else kept
    }

    private suspend fun update(
        now: Long = System.currentTimeMillis(),
        change: (Map<RoomId, OmniaReminder>) -> Map<RoomId, OmniaReminder>,
    ): Result<Unit> = mutex.withLock {
        ensureLoadedLocked(preferServer = true)
        val previous = _reminders.value
        val previousWriteAt = lastWriteAt
        // Old reminders are dropped, but not a snoozed chat that came back and hasn't been read yet.
        val kept = previous.filterValues { it.at > now - KEEP_MS || it.returned }
        val updated = change(kept)
        if (updated == previous) return@withLock Result.success(Unit)
        lastWriteAt = System.currentTimeMillis()
        _reminders.value = updated
        scheduler.schedule(client.sessionId, updated.values.toList())
        client.setOmniaAccountData(EVENT_TYPE, serialize(updated.values), SHAPE).onFailure {
            _reminders.value = previous
            lastWriteAt = previousWriteAt
            scheduler.schedule(client.sessionId, previous.values.toList())
        }
    }

    companion object {
        val EVENT_TYPE: String get() = OmniaNamespace.type("reminders")

        /** What this app writes: anything else in the stored event is kept. */
        internal val SHAPE = OmniaJsonShape.Obj("reminders", fields = mapOf("reminders" to OmniaJsonShape.MapOf(OmniaJsonShape.Obj("at", "name", "snoozed_at", "returned"))))
        private const val KEEP_MS = 24 * 60 * 60 * 1000L

        internal fun parse(content: String): Map<RoomId, OmniaReminder> {
            val reminders = runCatching { Json.parseToJsonElement(content).jsonObject["reminders"]?.jsonObject }.getOrNull() ?: return emptyMap()
            return reminders.mapNotNull { (roomIdValue, value) ->
                val reminder = value as? JsonObject ?: return@mapNotNull null
                val roomId = runCatching { RoomId(roomIdValue) }.getOrNull() ?: return@mapNotNull null
                val at = runCatching { reminder["at"]?.jsonPrimitive?.longOrNull }.getOrNull() ?: return@mapNotNull null
                val name = runCatching { reminder["name"]?.jsonPrimitive?.contentOrNull }.getOrNull()
                val snoozedAt = runCatching { reminder["snoozed_at"]?.jsonPrimitive?.longOrNull }.getOrNull()
                val returned = runCatching { reminder["returned"]?.jsonPrimitive?.booleanOrNull }.getOrNull() == true
                roomId to OmniaReminder(roomId, at, name, snoozedAt, returned = returned && snoozedAt != null)
            }.toMap()
        }

        internal fun serialize(reminders: Collection<OmniaReminder>): String {
            return buildJsonObject {
                putJsonObject("reminders") {
                    reminders.forEach { reminder ->
                        putJsonObject(reminder.roomId.value) {
                            put("at", reminder.at)
                            reminder.name?.let { put("name", it) }
                            reminder.snoozedAt?.let { put("snoozed_at", it) }
                            if (reminder.returned) put("returned", true)
                        }
                    }
                }
            }.toString()
        }
    }
}
