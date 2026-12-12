/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import androidx.annotation.StringRes
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.di.annotations.SessionCoroutineScope
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.notificationsettings.NotificationSettingsService
import io.element.android.libraries.matrix.api.room.RoomNotificationMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import timber.log.Timber
import java.text.DateFormat
import java.util.Calendar
import java.util.Date

/** How long the chat menu's "Mute" lasts. */
enum class OmniaMuteDuration(@StringRes val label: Int, private val millis: Long?) {
    OneHour(R.string.omnia_mute_1_hour, HOUR_MS),
    EightHours(R.string.omnia_mute_8_hours, 8 * HOUR_MS),
    OneWeek(R.string.omnia_mute_1_week, 7 * 24 * HOUR_MS),
    Always(R.string.omnia_mute_always, null);

    /** When the mute ends, from [now]; null never ends. */
    fun until(now: Long = System.currentTimeMillis()): Long? = millis?.let { now + it }
}

private const val HOUR_MS = 60 * 60 * 1000L

/** Ends each timed mute when it's due, even with the app closed. Implemented with Android alarms in `libraries/push/impl`. */
interface OmniaMuteScheduler {
    /** Replaces [sessionId]'s scheduled mute endings with [mutes] (room to the time it ends, ms since the epoch). */
    fun schedule(sessionId: SessionId, mutes: Map<RoomId, Long>)
}

/**
 * Timed mutes on chats ("mute for 8 hours"). The mute itself is Matrix's per-room mute push rule (so the server sends no
 * push), which doesn't end by itself: this keeps when each timed one ends, in the user's account data as
 * `{"rooms": {"<room id>": <ends at, ms>}}` (a room muted "always" isn't listed), and restores the default mode when it's
 * due: by an alarm ([OmniaMuteScheduler]) if the app is closed, and by [expireDue] whenever the app refreshes.
 */
@Inject
@SingleIn(SessionScope::class)
class OmniaMutedUntil(
    private val client: MatrixClient,
    private val scheduler: OmniaMuteScheduler,
    @SessionCoroutineScope
    sessionCoroutineScope: CoroutineScope,
) {
    private val _mutedUntil = MutableStateFlow<Map<RoomId, Long>>(emptyMap())

    /** When each timed mute ends. */
    val mutedUntil: StateFlow<Map<RoomId, Long>> = _mutedUntil

    private val mutex = Mutex()

    private var loaded = false

    // When this phone last changed it: a refresh soon after could read the old value back before sync catches up.
    @Volatile
    private var lastWriteAt = 0L

    /** Reloads from account data, which another Omnia client may have changed, and ends the mutes that are due. */
    suspend fun refresh() = mutex.withLock {
        val settle = System.currentTimeMillis() - lastWriteAt < WRITE_SETTLE_MS
        client.getLatestOmniaAccountData(EVENT_TYPE, writeSettleActive = settle).onSuccess { content ->
            loaded = true
            val parsed = content?.let { parse(it) }.orEmpty()
            if (parsed != _mutedUntil.value) {
                _mutedUntil.value = parsed
                scheduler.schedule(client.sessionId, parsed)
            }
        }
        expireDueLocked()
    }

    init {
        sessionCoroutineScope.launch {
            mutex.withLock {
                ensureLoadedLocked()
                scheduler.schedule(client.sessionId, _mutedUntil.value)
                expireDueLocked()
            }
        }
    }

    private suspend fun ensureLoadedLocked(preferServer: Boolean = false) {
        if (preferServer) {
            client.getServerOmniaAccountData(EVENT_TYPE).onSuccess { content ->
                loaded = true
                _mutedUntil.value = content?.let(::parse).orEmpty()
                return
            }
        }
        if (loaded) return
        client.getAccountData(EVENT_TYPE)
            .onSuccess { content ->
                loaded = true
                if (content != null) _mutedUntil.value = parse(content)
            }
            .onFailure { Timber.w(it, "Could not load the Omnia timed mutes") }
    }

    /** Mutes [roomIds] (every room of a merged chat) until [until], or for good if it's null. */
    suspend fun mute(roomIds: List<RoomId>, until: Long?): Result<Unit> = mutex.withLock {
        ensureLoadedLocked(preferServer = true)
        val muted = roomIds.filter { roomId ->
            client.notificationSettingsService.muteRoom(roomId).onFailure { Timber.e(it, "Could not mute $roomId") }.isSuccess
        }
        val failure = if (muted.size < roomIds.size) Result.failure<Unit>(IllegalStateException("Could not mute every room")) else Result.success(Unit)
        if (muted.isEmpty()) return@withLock failure
        val updated = if (until == null) _mutedUntil.value - muted.toSet() else _mutedUntil.value + muted.associateWith { until }
        store(updated).fold(onSuccess = { failure }, onFailure = { Result.failure(it) })
    }

    /** Unmutes [roomIds]: they follow the default again. */
    suspend fun unmute(roomIds: List<RoomId>): Result<Unit> = mutex.withLock {
        ensureLoadedLocked(preferServer = true)
        val restored = roomIds.filter { roomId ->
            client.notificationSettingsService.restoreDefaultRoomNotificationMode(roomId)
                .onFailure { Timber.e(it, "Could not unmute $roomId") }.isSuccess
        }
        val failure = if (restored.size < roomIds.size) Result.failure<Unit>(IllegalStateException("Could not unmute every room")) else Result.success(Unit)
        if (restored.isEmpty()) return@withLock failure
        store(_mutedUntil.value - restored.toSet()).fold(onSuccess = { failure }, onFailure = { Result.failure(it) })
    }

    /** Ends the mutes that are due now (also done by the alarm, if the app is closed). */
    suspend fun expireDue(now: Long = System.currentTimeMillis()): Unit = mutex.withLock {
        ensureLoadedLocked()
        expireDueLocked(now)
    }

    private suspend fun expireDueLocked(now: Long = System.currentTimeMillis()) {
        val all = _mutedUntil.value
        val (due, running) = all.entries.partition { it.value <= now }
        if (due.isEmpty()) return
        val ended = due.map { it.key }.filter { roomId -> client.notificationSettingsService.endMuteIfStillMuted(roomId) }.toSet()
        // A mute that couldn't be ended (or checked) stays listed, to be tried again.
        val remaining = (running + due.filter { it.key !in ended }).associate { it.key to it.value }
        store(remaining)
    }

    private suspend fun store(updated: Map<RoomId, Long>): Result<Unit> {
        val previous = _mutedUntil.value
        val previousWriteAt = lastWriteAt
        lastWriteAt = System.currentTimeMillis()
        _mutedUntil.value = updated
        scheduler.schedule(client.sessionId, updated)
        return client.setOmniaAccountData(EVENT_TYPE, serialize(updated), SHAPE).onFailure {
            _mutedUntil.value = previous
            lastWriteAt = previousWriteAt
            scheduler.schedule(client.sessionId, previous)
        }
    }

    companion object {
        val EVENT_TYPE: String get() = OmniaNamespace.type("muted_until")

        /** What this app writes: anything else in the stored event is kept. */
        internal val SHAPE = OmniaJsonShape.Obj("rooms", fields = mapOf("rooms" to OmniaJsonShape.MapOf()))

        internal fun parse(content: String): Map<RoomId, Long> {
            val rooms = runCatching { Json.parseToJsonElement(content).jsonObject["rooms"]?.jsonObject }.getOrNull() ?: return emptyMap()
            return rooms.mapNotNull { (roomId, value) ->
                val until = runCatching { value.jsonPrimitive.longOrNull }.getOrNull() ?: return@mapNotNull null
                runCatching { RoomId(roomId) }.getOrNull()?.let { it to until }
            }.toMap()
        }

        internal fun serialize(mutes: Map<RoomId, Long>): String = buildJsonObject {
            putJsonObject("rooms") { mutes.forEach { (roomId, until) -> put(roomId.value, until) } }
        }.toString()
    }
}

/**
 * Ends the timed mute of [roomId] that is due: restores the default mode only if the room is still muted. If the user has
 * since picked another mode (or gone back to the default), that choice is kept and the stale entry is just dropped.
 * Returns whether the entry can be dropped from the stored list; false (couldn't check, or couldn't restore) keeps it to retry.
 */
internal suspend fun NotificationSettingsService.endMuteIfStillMuted(roomId: RoomId): Boolean {
    // Only the room's own rule matters here, so the encryption/DM defaults it falls back to are irrelevant.
    val mode = getRoomNotificationSettings(roomId, isEncrypted = false, isOneToOne = false)
        .onFailure { Timber.e(it, "Could not check the mute of $roomId") }
        .getOrNull()?.mode ?: return false
    if (mode != RoomNotificationMode.MUTE) return true
    return restoreDefaultRoomNotificationMode(roomId)
        .onFailure { Timber.e(it, "Could not end the mute of $roomId") }.isSuccess
}

/**
 * Ends the timed mutes that are due, for the alarm (the app may not be running, so no [OmniaMutedUntil]): restores each
 * due room's default notification mode and takes it out of the stored list.
 */
object OmniaMuteExpiry {
    /** The mutes still running, or null if the stored list couldn't be read. */
    suspend fun expire(client: MatrixClient, now: Long = System.currentTimeMillis()): Map<RoomId, Long>? {
        val stored = client.getLatestOmniaAccountData(OmniaMutedUntil.EVENT_TYPE, writeSettleActive = false).getOrElse {
            Timber.w(it, "Could not read the Omnia timed mutes")
            return null
        } ?: return emptyMap()
        val all = OmniaMutedUntil.parse(stored)
        val (due, running) = all.entries.partition { it.value <= now }
        if (due.isEmpty()) return all
        val ended = due.map { it.key }.filter { roomId -> client.notificationSettingsService.endMuteIfStillMuted(roomId) }.toSet()
        // A mute that couldn't be ended (or checked) stays listed, to be tried again.
        val remaining = (running + due.filter { it.key !in ended }).associate { it.key to it.value }
        client.setOmniaAccountData(OmniaMutedUntil.EVENT_TYPE, OmniaMutedUntil.serialize(remaining), OmniaMutedUntil.SHAPE)
            .onFailure {
                Timber.w(it, "Could not store the Omnia timed mutes")
                return null
            }
        return remaining
    }
}

/** When a timed mute ends: just the time if it's today, else the date too ("18:30", "19/10/26, 15:00"). */
fun formatOmniaMuteEnd(until: Long, now: Long = System.currentTimeMillis()): String {
    val end = Calendar.getInstance().apply { timeInMillis = until }
    val today = Calendar.getInstance().apply { timeInMillis = now }
    val sameDay = end.get(Calendar.YEAR) == today.get(Calendar.YEAR) && end.get(Calendar.DAY_OF_YEAR) == today.get(Calendar.DAY_OF_YEAR)
    return if (sameDay) DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(until)) else formatOmniaTime(until)
}
