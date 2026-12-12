/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.home.impl.omnia

import android.content.Context
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import io.element.android.libraries.core.coroutine.CoroutineDispatchers
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.di.annotations.ApplicationContext
import io.element.android.libraries.di.annotations.SessionCoroutineScope
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.timeline.item.event.EventTimelineItem
import io.element.android.libraries.omnia.OmniaNetwork
import io.element.android.libraries.omnia.OmniaRoomFacts
import io.element.android.libraries.omnia.OmniaRoomIndex
import io.element.android.libraries.omnia.countsForChatOrder
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import timber.log.Timber
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * Omnia: when each chat's latest *message* was sent, for ordering the chat list (see [DefaultOmniaMessageTimes]).
 */
interface OmniaMessageTimes {
    /** Changes when a looked-up time arrives, so the chat list re-sorts. */
    val changes: StateFlow<Int>

    /** Records the latest message's time, when the chat's latest event is a message. */
    fun record(roomId: RoomId, time: Long)

    /**
     * The time to sort [roomId] by when the SDK says its latest event is a message sent at [latestMessage]: that time
     * (recorded), unless omnia's server knows better (see [DefaultOmniaMessageTimes.messageTime]).
     */
    fun messageTime(roomId: RoomId, latestMessage: Long): Long {
        record(roomId, latestMessage)
        return latestMessage
    }

    /**
     * The last message time known for [roomId]. Unknown, it's looked up in the background, and meanwhile the chat counts
     * as having no message (last on the list) once the server's room map has loaded, else null (the SDK's place).
     * [latestEventTime] is the time of the chat's latest event (not a message): when it moves, a look-up that failed is
     * tried again at once.
     */
    fun timeOf(roomId: RoomId, latestEventTime: Long? = null): Long?
}

/**
 * When each chat's latest *message* was sent, for ordering the chat list. A chat's latest event can be a join, an
 * accepted invite or a bridge's housekeeping, which shouldn't move it; then the last message time seen for it is used:
 * the newer of the one kept on this phone and omnia's server's ([OmniaRoomIndex]), or else found once by looking back
 * through its timeline. [NO_MESSAGE] means it has none.
 */
@SingleIn(SessionScope::class)
@ContributesBinding(SessionScope::class)
class DefaultOmniaMessageTimes(
    @ApplicationContext context: Context,
    private val client: MatrixClient,
    @SessionCoroutineScope
    sessionCoroutineScope: CoroutineScope,
    coroutineDispatchers: CoroutineDispatchers,
    private val roomIndex: OmniaRoomIndex,
) : OmniaMessageTimes {
    // Declared first: the stored times' load can finish (on another thread) before the rest of the class is set up.
    private val _changes = MutableStateFlow(0)
    override val changes: StateFlow<Int> = _changes

    // Read from disk and written in batches off the main thread; see OmniaStoredTimes.
    private val stored = OmniaStoredTimes(
        disk = SharedPreferencesTimesDisk(context, "omnia_message_times_${client.sessionId.value.hashCode()}"),
        scope = sessionCoroutineScope,
        dispatcher = coroutineDispatchers.io,
        // The chats were sorted without the kept times until now.
        onLoaded = { _changes.update { it + 1 } },
    )

    private val requested = ConcurrentHashMap.newKeySet<RoomId>()

    // Each with the time of the chat's latest event when it was asked for.
    private val lookUps = Channel<Pair<RoomId, Long?>>(Channel.UNLIMITED)
    private val retries = OmniaLookUpRetries()

    init {
        // Not on the session scope's main dispatcher: looking up hundreds of rooms would block the UI.
        // A new room map can move chats whose latest event isn't a message.
        sessionCoroutineScope.launch(coroutineDispatchers.computation) {
            roomIndex.rooms.drop(1).collect { _changes.update { it + 1 } }
        }
        sessionCoroutineScope.launch(coroutineDispatchers.computation) {
            // The server's times first, so only chats it doesn't know are looked up.
            runCatching { roomIndex.refresh() }.onFailure { Timber.w(it, "Could not read omnia's room map") }
            // What's kept on this phone first, or a chat it knows would be looked up again.
            stored.awaitLoaded()
            for ((roomId, latestEventTime) in lookUps) {
                // Known after all (the server's room map, or a message seen since): the change already re-sorts the list.
                if (roomIndex.rooms.value.containsKey(roomId) || stored.contains(roomId.value)) {
                    retries.succeeded(roomId)
                    continue
                }
                val time = runCatching { latestMessageTime(roomId) }
                    .onFailure { Timber.w(it, "Could not find the latest message of $roomId") }
                    .getOrNull()
                if (time != null) {
                    record(roomId, time)
                    _changes.update { it + 1 }
                } else {
                    // Looked up again after a while (longer each time, then not until its latest event moves), so a
                    // failed look-up doesn't leave the chat at the SDK's place for good, nor retry it every minute
                    // forever. Nothing changed, so the list isn't re-sorted.
                    val retry = retries.failed(roomId, latestEventTime) ?: continue
                    sessionCoroutineScope.launch(coroutineDispatchers.computation) {
                        delay(retry.after)
                        if (retries.isCurrent(roomId, retry.token)) lookUps.trySend(roomId to latestEventTime)
                    }
                }
            }
        }
    }

    override fun record(roomId: RoomId, time: Long) {
        retries.succeeded(roomId)
        stored.put(roomId.value, time)
    }

    /**
     * The SDK takes an edit for the chat's latest message, at the edit's time (a bridge edits old messages, e.g. Google
     * Messages' images after a new login: 9 old chats jumped to the top on 2026-11-14). The server's room map leaves
     * edits out. When the map already has a newer message from any chat but this chat's is older than [latestMessage],
     * the server has seen past that event and it wasn't a real message, so the server's time is used.
     */
    override fun messageTime(roomId: RoomId, latestMessage: Long): Long {
        val rooms = roomIndex.rooms.value
        val server = rooms[roomId]?.let { it.lastMessage ?: NO_MESSAGE }
        if (wasNotAMessage(server, newestIn(rooms), latestMessage)) {
            return maxOf(stored[roomId.value] ?: NO_MESSAGE, server ?: NO_MESSAGE)
        }
        record(roomId, latestMessage)
        return latestMessage
    }

    @Volatile private var newest: Pair<Map<RoomId, OmniaRoomFacts>, Long>? = null

    private fun newestIn(rooms: Map<RoomId, OmniaRoomFacts>): Long {
        newest?.let { (map, time) -> if (map === rooms) return time }
        return (rooms.values.maxOfOrNull { it.lastMessage ?: NO_MESSAGE } ?: NO_MESSAGE).also { newest = rooms to it }
    }

    override fun timeOf(roomId: RoomId, latestEventTime: Long?): Long? {
        val local = stored[roomId.value]
        val server = roomIndex.rooms.value[roomId]?.let { it.lastMessage ?: NO_MESSAGE }
        if (local != null || server != null) {
            retries.succeeded(roomId)
            return maxOf(local ?: NO_MESSAGE, server ?: NO_MESSAGE)
        }
        // What's kept on this phone isn't read yet: the SDK's place for now, and no look-up of a chat it may know.
        if (!stored.isLoaded) return null
        // Something new happened in a chat whose look-up failed: look again now.
        if (retries.latestEventChanged(roomId, latestEventTime)) requested.remove(roomId)
        if (requested.add(roomId)) lookUps.trySend(roomId to latestEventTime)
        // The map has every chat it has seen; one it doesn't know yet is new (it's published every 2 minutes), and a new
        // chat whose latest event isn't a message has none yet. Left at the SDK's place, a bridge's burst of new empty
        // chats (a Google Messages relogin, 2026-11-20) sat at the top while each was looked up, one at a time.
        return NO_MESSAGE.takeIf { roomIndex.rooms.value.isNotEmpty() }
    }

    private suspend fun latestMessageTime(roomId: RoomId): Long? {
        val room = client.getJoinedRoom(roomId) ?: return null
        val isBotChat = room.info().heroes.let { heroes -> heroes.isNotEmpty() && heroes.all { OmniaNetwork.isBridgeBot(it.userId) } }
        return room.use {
            val countsForOrder = { event: EventTimelineItem -> countsForChatOrder(event.sender, event.content, isBotChat) }
            val paged = room.liveTimeline.omniaPageBack(MAX_PAGES) { events -> events.none(countsForOrder) } ?: return@use null
            paged.events.lastOrNull(countsForOrder)?.timestamp ?: NO_MESSAGE.takeIf { paged.reachedStart }
        }
    }

    companion object {
        /** The time used for a chat with no messages at all: last on the list. */
        const val NO_MESSAGE = 0L

        /**
         * Whether the event the SDK calls a chat's latest message, sent at [latestMessage], can't be one: the server's
         * map ([newestOnServer] its newest message) has seen past it, but its time for the chat ([server], null when
         * the chat isn't in the map) is older.
         */
        fun wasNotAMessage(server: Long?, newestOnServer: Long, latestMessage: Long): Boolean =
            server != null && server < latestMessage && newestOnServer > latestMessage
        private const val MAX_PAGES = 5
    }
}

/** Where [OmniaStoredTimes] keeps the times. */
internal interface OmniaTimesDisk {
    /** The kept times (blocking: call off the main thread). */
    fun load(): Map<String, Long>

    /** Adds or changes [times] (blocking: call off the main thread). */
    fun write(times: Map<String, Long>)
}

internal class SharedPreferencesTimesDisk(private val context: Context, private val name: String) : OmniaTimesDisk {
    private val preferences by lazy { context.getSharedPreferences(name, Context.MODE_PRIVATE) }

    override fun load(): Map<String, Long> {
        // Times kept before version 2 can be an invite's (see OmniaRoomListArranger.withMessageTime), before 3 an edit's (see
        // messageTime): start again, from the server's room map and the chats' latest events.
        if (preferences.getInt(VERSION_KEY, 1) < VERSION) {
            preferences.edit().clear().putInt(VERSION_KEY, VERSION).apply()
            return emptyMap()
        }
        return preferences.all.mapNotNull { (roomId, time) -> if (roomId != VERSION_KEY && time is Long) roomId to time else null }.toMap()
    }

    override fun write(times: Map<String, Long>) {
        preferences.edit().apply { times.forEach { (roomId, time) -> putLong(roomId, time) } }.apply()
    }

    private companion object {
        const val VERSION_KEY = "omnia_version"

        // 3: times kept before then can be an edit's (see messageTime).
        const val VERSION = 3
    }
}

/**
 * The message times kept on this phone: read from [disk] once on [dispatcher], not by the constructor on the main thread
 * (until then [isLoaded] is false and nothing is known), and written back in batches: changes made within [flushDelay]
 * of each other (an `arrange()` pass records one per chat) are one write, not one each.
 */
internal class OmniaStoredTimes(
    private val disk: OmniaTimesDisk,
    scope: CoroutineScope,
    dispatcher: CoroutineDispatcher,
    private val flushDelay: Duration = FLUSH_DELAY,
    onLoaded: () -> Unit = {},
) {
    private val times = ConcurrentHashMap<String, Long>()
    private val dirty = ConcurrentHashMap<String, Long>()
    private val flushRequests = Channel<Unit>(Channel.CONFLATED)

    @Volatile
    var isLoaded = false
        private set

    private val loading: Job = scope.launch(dispatcher) {
        runCatching { disk.load() }
            .onFailure { Timber.w(it, "Could not read the kept message times") }
            .getOrNull()
            // A time recorded since the start is newer than the one on disk.
            ?.forEach { (roomId, time) -> times.putIfAbsent(roomId, time) }
        isLoaded = true
        onLoaded()
    }

    init {
        scope.launch(dispatcher) {
            for (request in flushRequests) {
                // After the load, which can clear the disk's old versions.
                loading.join()
                delay(flushDelay)
                flush()
            }
        }
    }

    suspend fun awaitLoaded() = loading.join()

    operator fun get(roomId: String): Long? = times[roomId]

    fun contains(roomId: String): Boolean = times.containsKey(roomId)

    /** Keeps [time] for [roomId]; written to disk with the next batch. */
    fun put(roomId: String, time: Long) {
        if (times.put(roomId, time) == time) return
        dirty[roomId] = time
        flushRequests.trySend(Unit)
    }

    /** Writes what changed since the last write. */
    fun flush() {
        val batch = dirty.entries.associate { it.key to it.value }
        if (batch.isEmpty()) return
        // A change made meanwhile stays dirty for the next batch.
        batch.forEach { (roomId, time) -> dirty.remove(roomId, time) }
        runCatching { disk.write(batch) }.onFailure { Timber.w(it, "Could not keep the message times") }
    }

    companion object {
        val FLUSH_DELAY = 2.seconds
    }
}

/**
 * When to look up a chat's latest message again after a failed look-up: after [firstDelay], doubling each time (1, 2,
 * 4, 8, 16 minutes), and after [maxRetries] retries not again until the chat's latest event moves
 * ([latestEventChanged]) or a time is found ([succeeded]).
 */
internal class OmniaLookUpRetries(
    private val maxRetries: Int = MAX_RETRIES,
    private val firstDelay: Duration = 1.minutes,
) {
    /** A retry to run [after] a wait, unless [token] is no longer [isCurrent] by then. */
    data class Retry(val after: Duration, val token: Long)

    private data class State(val failures: Int, val latestEventTime: Long?, val token: Long)

    private val states = ConcurrentHashMap<RoomId, State>()
    private val tokens = AtomicLong()

    /** Records a failed look-up of [roomId], whose latest event was at [latestEventTime]; null: given up for now. */
    fun failed(roomId: RoomId, latestEventTime: Long?): Retry? {
        val failures = (states[roomId]?.failures ?: 0) + 1
        val token = tokens.incrementAndGet()
        states[roomId] = State(failures, latestEventTime, token)
        if (failures > maxRetries) return null
        return Retry(after = firstDelay * (1 shl (failures - 1)), token = token)
    }

    /** Whether the retry with [token] is still wanted: no newer failure, success or reset since. */
    fun isCurrent(roomId: RoomId, token: Long): Boolean = states[roomId]?.token == token

    fun succeeded(roomId: RoomId) {
        states.remove(roomId)
    }

    /** Whether [roomId] has failed look-ups and its latest event has moved since; if so they're forgotten. */
    fun latestEventChanged(roomId: RoomId, latestEventTime: Long?): Boolean {
        val state = states[roomId] ?: return false
        if (latestEventTime == null || latestEventTime == state.latestEventTime) return false
        return states.remove(roomId, state)
    }

    /** How many look-ups of [roomId] have failed in a row. */
    fun failures(roomId: RoomId): Int = states[roomId]?.failures ?: 0

    companion object {
        const val MAX_RETRIES = 5
    }
}
