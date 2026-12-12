/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.RoomIdOrAlias
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.core.ThreadId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.room.BaseRoom
import io.element.android.libraries.matrix.api.room.CreateTimelineParams
import io.element.android.libraries.matrix.api.room.JoinedRoom
import io.element.android.libraries.matrix.api.room.RoomInfo
import io.element.android.libraries.matrix.api.room.RoomMember
import io.element.android.libraries.matrix.api.room.RoomMembersState
import io.element.android.libraries.matrix.api.room.alias.matches
import io.element.android.libraries.matrix.api.room.roomMembers
import io.element.android.libraries.matrix.api.room.threads.ThreadListItem
import io.element.android.libraries.matrix.api.room.threads.ThreadListPaginationStatus
import io.element.android.libraries.matrix.api.room.threads.ThreadsListService
import io.element.android.libraries.matrix.api.timeline.Timeline
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber
import java.util.Collections
import kotlin.time.Duration.Companion.seconds

private data class MergedRoomKey(
    val sessionId: SessionId,
    val roomId: RoomId,
)

private class CachedMergedRoom(
    val baseRoom: JoinedRoom,
    val others: List<RoomId>,
    val merged: OmniaMergedRoom,
    val cleanup: () -> Unit,
)

// Keyed by (sessionId, roomId) so screen recreation (which recreates JoinedRoomLoadedFlowNode while skipping destroy()
// on configuration changes) either reuses the same OmniaMergedRoom when the same JoinedRoom instance is passed, or
// cleans up the previous secondary rooms before loading a replacement for a new JoinedRoom instance.
private val mergedRoomCache = HashMap<MergedRoomKey, CachedMergedRoom>()

/**
 * [room], with a live timeline that also shows the other rooms of its merged chat, if it is in one.
 *
 * Everything that sends through the room's live timeline (composer, attachments, location, polls…) then goes
 * through the [MergedTimeline]. The other rooms are loaded in the background and released with [room].
 */
fun OmniaMergedChats.mergedRoom(
    room: JoinedRoom,
    client: MatrixClient,
    roomIndex: OmniaRoomIndex = OmniaRoomIndex.None,
): JoinedRoom {
    if (room is OmniaMergedRoom) return room
    val others = roomsMergedWith(room.roomId) - room.roomId
    if (others.isEmpty()) return room
    val key = MergedRoomKey(room.sessionId, room.roomId)
    val job = room.roomCoroutineScope.coroutineContext.job
    var stale: CachedMergedRoom? = null
    synchronized(mergedRoomCache) {
        val existing = mergedRoomCache[key]
        if (existing != null && existing.baseRoom === room && existing.others == others && job.isActive) {
            return existing.merged
        }
        if (existing != null) {
            stale = existing
            mergedRoomCache.remove(key)
        }
    }
    stale?.cleanup?.invoke()
    val allRoomIds = setOf(room.roomId) + others
    val timeline = MergedTimeline(
        main = room.toMember(room.liveTimeline, roomIndex),
        coroutineScope = room.roomCoroutineScope,
        allRoomIds = allRoomIds,
    )
    val loaded = Collections.synchronizedList(mutableListOf<JoinedRoom>())
    var closed = false
    // The other rooms as they load, so typing notices can come from all of them.
    val otherRooms = MutableStateFlow<List<JoinedRoom>>(emptyList())
    val othersLoaded = CompletableDeferred<Unit>()
    val mergedRoom = OmniaMergedRoom(room, timeline, otherRooms, othersLoaded, roomIndex, allRoomIds)
    var loadJob: kotlinx.coroutines.Job? = null
    val cleanup: () -> Unit = {
        loadJob?.cancel()
        synchronized(loaded) {
            if (!closed) {
                closed = true
                loaded.forEach { it.destroy() }
                loaded.clear()
            }
        }
        othersLoaded.complete(Unit)
    }
    val entry = CachedMergedRoom(room, others, mergedRoom, cleanup)
    if (job.isActive) {
        synchronized(mergedRoomCache) {
            mergedRoomCache[key] = entry
        }
    }
    job.invokeOnCompletion {
        synchronized(mergedRoomCache) {
            if (mergedRoomCache[key] === entry) {
                mergedRoomCache.remove(key)
            }
        }
        cleanup()
    }
    loadJob = room.roomCoroutineScope.launch {
        try {
            coroutineScope {
                for (roomId in others) {
                    launch {
                        val other = client.getJoinedRoom(roomId)
                        if (other == null) {
                            Timber.w("Merged chat room $roomId isn't joined")
                            return@launch
                        }
                        val added = synchronized(loaded) {
                            if (closed) false else loaded.add(other)
                        }
                        if (!added) {
                            other.destroy()
                            return@launch
                        }
                        otherRooms.update { it + other }
                        other.subscribeToSync()
                        room.roomCoroutineScope.launch { other.updateMembers() }
                        timeline.addMember(other.toMember(other.liveTimeline, roomIndex))
                    }
                }
            }
        } finally {
            othersLoaded.complete(Unit)
        }
    }
    return mergedRoom
}

/**
 * Whether [roomIdOrAlias] refers to this room or any room of its merged chat (so permalinks and reply jumps to a
 * secondary room stay inside the open merged chat instead of opening that room standalone).
 */
fun BaseRoom.omniaMatches(roomIdOrAlias: RoomIdOrAlias): Boolean {
    if (matches(roomIdOrAlias)) return true
    if (roomIdOrAlias !is RoomIdOrAlias.Id) return false
    val merged = (this as? JoinedRoom)?.liveTimeline?.asMergedTimeline()
    if (merged != null && (roomIdOrAlias.roomId in merged.allRoomIds || merged.sendOptions.value.any { it.roomId == roomIdOrAlias.roomId })) {
        return true
    }
    return this is OmniaMergedRoom && roomIdOrAlias.roomId in allRoomIds
}

private val OTHER_ROOMS_WAIT = 5.seconds

@OptIn(ExperimentalCoroutinesApi::class)
private class OmniaMergedRoom(
    private val room: JoinedRoom,
    override val liveTimeline: MergedTimeline,
    private val otherRooms: StateFlow<List<JoinedRoom>>,
    private val othersLoaded: CompletableDeferred<Unit>,
    private val roomIndex: OmniaRoomIndex,
    val allRoomIds: Set<RoomId>,
) : JoinedRoom by room {
    // Combine pinned event IDs across all rooms of the merged chat so the pinned banner and room details reflect all pins.
    override val roomInfoFlow: StateFlow<RoomInfo> = combine(
        room.roomInfoFlow,
        otherRooms.flatMapLatest { others ->
            if (others.isEmpty()) flowOf(emptyList()) else combine(others.map { it.roomInfoFlow }) { it.toList() }
        },
    ) { main, others ->
        val allPinned = (main.pinnedEventIds + others.flatMap { it.pinnedEventIds }).distinct().toImmutableList()
        if (allPinned == main.pinnedEventIds) main else main.copy(pinnedEventIds = allPinned)
    }.stateIn(room.roomCoroutineScope, SharingStarted.Eagerly, room.roomInfoFlow.value)

    override fun info(): RoomInfo = roomInfoFlow.value

    // Combine threads from all rooms of the merged chat, newest reply first.
    override val threadsListService: ThreadsListService = MergedThreadsListService(room.threadsListService, otherRooms)

    // Someone typing in any of the chat's rooms.
    override val roomTypingMembersFlow: Flow<List<UserId>> = otherRooms.flatMapLatest { others ->
        combine(listOf(room.roomTypingMembersFlow) + others.map { it.roomTypingMembersFlow }) { lists -> lists.flatMap { it }.distinct() }
    }

    // The members of all the chat's rooms, the main room's first, so names (read receipts, typing, reactions) are found
    // for people in the other rooms too, and DM screens still pick the main room's contact.
    override val membersStateFlow: StateFlow<RoomMembersState> = combine(
        room.membersStateFlow,
        otherRooms.flatMapLatest { others ->
            if (others.isEmpty()) flowOf(emptyList()) else combine(others.map { it.membersStateFlow }) { states -> states.toList() }
        },
    ) { main, others -> main.withMembersOf(others) }
        .stateIn(room.roomCoroutineScope, SharingStarted.Eagerly, room.membersStateFlow.value)

    override suspend fun updateMembers() {
        room.updateMembers()
        otherRooms.value.forEach { it.updateMembers() }
    }

    // Focused/MediaOnlyFocused/Threaded look in each room of the chat; PinnedOnly and MediaOnly merge across all rooms.
    override suspend fun createTimeline(createTimelineParams: CreateTimelineParams): Result<Timeline> {
        return when (createTimelineParams) {
            is CreateTimelineParams.Focused,
            is CreateTimelineParams.MediaOnlyFocused,
            is CreateTimelineParams.Threaded -> {
                val fromMain = room.createTimeline(createTimelineParams)
                if (fromMain.isSuccess) return fromMain
                withTimeoutOrNull(OTHER_ROOMS_WAIT) { othersLoaded.await() }
                for (other in otherRooms.value) {
                    other.createTimeline(createTimelineParams).onSuccess { return Result.success(it) }
                }
                fromMain
            }
            CreateTimelineParams.PinnedOnly,
            CreateTimelineParams.MediaOnly -> {
                withTimeoutOrNull(OTHER_ROOMS_WAIT) { othersLoaded.await() }
                val mainTimeline = room.createTimeline(createTimelineParams).getOrElse { return Result.failure(it) }
                val others = otherRooms.value.mapNotNull { other ->
                    other.createTimeline(createTimelineParams).getOrNull()?.let { other to it }
                }
                if (others.isEmpty()) return Result.success(mainTimeline)
                val scope = CoroutineScope(SupervisorJob(room.roomCoroutineScope.coroutineContext.job))
                val merged = MergedTimeline(
                    main = room.toMember(mainTimeline, roomIndex),
                    coroutineScope = scope,
                    onClose = {
                        scope.cancel()
                        mainTimeline.close()
                        others.forEach { (_, tl) -> tl.close() }
                    },
                )
                others.forEach { (otherRoom, tl) -> merged.addMember(otherRoom.toMember(tl, roomIndex)) }
                Result.success(merged)
            }
        }
    }

    // Focusing a message first asks which thread it's in; one from another room of the chat (a notification's, a
    // search result's) isn't in the main room, which made opening the chat from its notification show an error.
    override suspend fun threadRootIdForEvent(eventId: EventId): Result<ThreadId?> {
        val fromMain = room.threadRootIdForEvent(eventId)
        if (fromMain.getOrNull() != null) return fromMain
        withTimeoutOrNull(OTHER_ROOMS_WAIT) { othersLoaded.await() }
        var firstSuccess: Result<ThreadId?>? = fromMain.takeIf { it.isSuccess }
        for (other in otherRooms.value) {
            val res = other.threadRootIdForEvent(eventId)
            if (res.getOrNull() != null) return res
            if (firstSuccess == null && res.isSuccess) firstSuccess = res
        }
        return firstSuccess ?: fromMain
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
internal class MergedThreadsListService(
    private val main: ThreadsListService,
    private val otherRooms: StateFlow<List<JoinedRoom>>,
) : ThreadsListService {
    private fun allServices(): List<ThreadsListService> = listOf(main) + otherRooms.value.map { it.threadsListService }

    override fun subscribeToItemUpdates(): Flow<List<ThreadListItem>> = otherRooms.flatMapLatest { others ->
        val services = listOf(main) + others.map { it.threadsListService }
        combine(services.map { it.subscribeToItemUpdates() }) { lists ->
            lists.flatMap { it }
                .distinctBy { it.rootEvent.eventId }
                .sortedByDescending { it.latestEvent?.timestamp ?: it.rootEvent.timestamp }
        }
    }

    override fun subscribeToPaginationUpdates(): Flow<ThreadListPaginationStatus> = otherRooms.flatMapLatest { others ->
        val services = listOf(main) + others.map { it.threadsListService }
        combine(services.map { it.subscribeToPaginationUpdates() }) { statuses ->
            when {
                statuses.any { it is ThreadListPaginationStatus.Loading } -> ThreadListPaginationStatus.Loading
                else -> ThreadListPaginationStatus.Idle(
                    hasMoreToLoad = statuses.any { (it as? ThreadListPaginationStatus.Idle)?.hasMoreToLoad == true }
                )
            }
        }
    }

    override suspend fun paginate(): Result<Unit> = coroutineScope {
        val results = allServices().map { async { it.paginate() } }.awaitAll()
        if (results.any { it.isSuccess }) Result.success(Unit) else results.firstOrNull() ?: Result.success(Unit)
    }

    override suspend fun reset(): Result<Unit> = coroutineScope {
        val results = allServices().map { async { it.reset() } }.awaitAll()
        if (results.any { it.isSuccess }) Result.success(Unit) else results.firstOrNull() ?: Result.success(Unit)
    }

    override fun destroy() {
        allServices().forEach { it.destroy() }
    }
}

/** This state with the members of [others] added after its own (each person once). */
internal fun RoomMembersState.withMembersOf(others: List<RoomMembersState>): RoomMembersState {
    fun plusOthers(members: List<RoomMember>): ImmutableList<RoomMember> {
        val known = members.mapTo(HashSet()) { it.userId }
        return (members + others.flatMap { it.roomMembers().orEmpty() }.filter { known.add(it.userId) }).toImmutableList()
    }
    return when (this) {
        is RoomMembersState.Ready -> RoomMembersState.Ready(plusOthers(roomMembers))
        is RoomMembersState.Pending -> RoomMembersState.Pending(prevRoomMembers?.let(::plusOthers))
        is RoomMembersState.Error -> RoomMembersState.Error(failure, prevRoomMembers?.let(::plusOthers))
        RoomMembersState.Unknown -> RoomMembersState.Unknown
    }
}

private fun BaseRoom.toMember(
    timeline: Timeline,
    roomIndex: OmniaRoomIndex = OmniaRoomIndex.None,
): MergedTimeline.Member {
    val info = info()
    return MergedTimeline.Member(
        roomId = roomId,
        network = roomIndex.rooms.value[roomId]?.network ?: OmniaNetwork.ofRoom(info.creators, info.heroes.map { it.userId }),
        name = info.name,
        timeline = timeline,
    )
}
