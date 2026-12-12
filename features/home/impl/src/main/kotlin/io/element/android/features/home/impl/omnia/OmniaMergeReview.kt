/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.home.impl.omnia

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.element.android.features.home.impl.datasource.RoomListDataSource
import io.element.android.features.home.impl.model.RoomListRoomSummary
import io.element.android.features.home.impl.model.RoomSummaryDisplayType
import io.element.android.libraries.di.annotations.ApplicationContext
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.omnia.OmniaChatOverrides
import io.element.android.libraries.omnia.OmniaHidden
import io.element.android.libraries.omnia.OmniaMergedChats
import io.element.android.libraries.omnia.OmniaNetwork
import io.element.android.libraries.omnia.mergeKeys
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.ImmutableSet
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentSetOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.collections.immutable.toImmutableSet
import kotlinx.coroutines.launch
import timber.log.Timber

/**
 * Omnia: "Find chats to merge", a review of chats on different networks that look like the same person (same name or
 * phone number, [mergeKeys]). Several chats on one network (a bridge's duplicate rooms, two logins) are never offered:
 * only the newest of them is.
 */
data class OmniaMergeReviewState(
    val isOpen: Boolean,
    /** False until every chat has been loaded, as the room window loads them a page at a time. */
    val isLoading: Boolean,
    val groups: ImmutableList<OmniaMergeGroup>,
    /** Chats the user unticked; they're left out when their group is merged. */
    val unticked: ImmutableSet<RoomId>,
    val eventSink: (OmniaMergeReviewEvent) -> Unit,
) {
    companion object {
        val Closed = OmniaMergeReviewState(isOpen = false, isLoading = false, groups = persistentListOf(), unticked = persistentSetOf(), eventSink = {})
    }
}

/** Chats that are probably one person: each on a network the others aren't on. */
data class OmniaMergeGroup(val key: String, val chats: ImmutableList<OmniaMergeReviewChat>)

/** A chat in a group: a single room, or a chat already merged ([roomIds], main room first, shown as [room]). */
data class OmniaMergeReviewChat(
    val room: RoomListRoomSummary,
    val roomIds: ImmutableList<RoomId>,
    val networks: ImmutableList<OmniaNetwork>,
    val latestEventTimestamp: Long?,
)

sealed interface OmniaMergeReviewEvent {
    data object Open : OmniaMergeReviewEvent
    data object Close : OmniaMergeReviewEvent
    data class Toggle(val roomId: RoomId) : OmniaMergeReviewEvent
    data class Merge(val key: String) : OmniaMergeReviewEvent

    /** "Not the same": the group isn't offered again (until another chat joins it). */
    data class Skip(val key: String) : OmniaMergeReviewEvent
}

/** The groups the user said aren't the same person, by [OmniaMergeGroup.key]. */
interface OmniaMergeSkips {
    fun read(): Set<String>
    fun add(key: String)
}

/** Kept in SharedPreferences `omnia_merge_review`, on this phone only. */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class SharedPrefsOmniaMergeSkips(
    @ApplicationContext private val context: Context,
) : OmniaMergeSkips {
    private val prefs by lazy { context.getSharedPreferences("omnia_merge_review", Context.MODE_PRIVATE) }

    override fun read(): Set<String> = prefs.getStringSet(KEY, emptySet()).orEmpty()

    override fun add(key: String) {
        prefs.edit().putStringSet(KEY, read() + key).apply()
    }

    private companion object {
        const val KEY = "skipped"
    }
}

@Inject
class OmniaMergeReviewPresenter(
    private val roomListDataSource: RoomListDataSource,
    private val mergedChats: OmniaMergedChats,
    private val chatOverrides: OmniaChatOverrides,
    private val hidden: OmniaHidden,
    private val skips: OmniaMergeSkips,
) {
    @Composable
    fun present(): OmniaMergeReviewState {
        val coroutineScope = rememberCoroutineScope()
        var isOpen by remember { mutableStateOf(false) }
        var unticked by remember { mutableStateOf(emptySet<RoomId>()) }
        var skipped by remember { mutableStateOf(emptySet<String>()) }
        // Groups being merged, left out until the merged chats store has them.
        var merging by remember { mutableStateOf(emptySet<String>()) }
        DisposableEffect(isOpen) {
            val release = if (isOpen) roomListDataSource.omnia.loadAllRooms() else null
            onDispose { release?.invoke() }
        }
        val realRooms = if (isOpen) roomListDataSource.omnia.allRoomSummaries.collectAsState().value else persistentListOf()
        val overrides by chatOverrides.overrides.collectAsState()
        val chats by mergedChats.chats.collectAsState()
        val hiddenItems by hidden.hidden.collectAsState()
        val allGroups = remember(realRooms, overrides, chats, hiddenItems, skipped) {
            if (isOpen) mergeReviewGroups(realRooms.withChatOverrides(overrides), chats, hiddenItems.rooms, skipped) else persistentListOf()
        }
        val groups = remember(allGroups, merging) { allGroups.filter { it.key !in merging }.toImmutableList() }

        fun handleEvent(event: OmniaMergeReviewEvent) {
            when (event) {
                OmniaMergeReviewEvent.Open -> {
                    isOpen = true
                    unticked = emptySet()
                    merging = emptySet()
                    skipped = skips.read()
                    coroutineScope.launch { mergedChats.refresh() }
                }
                OmniaMergeReviewEvent.Close -> isOpen = false
                is OmniaMergeReviewEvent.Toggle -> unticked = if (event.roomId in unticked) unticked - event.roomId else unticked + event.roomId
                is OmniaMergeReviewEvent.Skip -> {
                    skips.add(event.key)
                    skipped = skipped + event.key
                }
                is OmniaMergeReviewEvent.Merge -> {
                    val group = groups.firstOrNull { it.key == event.key } ?: return
                    val roomIds = group.chats.map { it.roomIds.first() }.filter { it !in unticked }
                    if (roomIds.size < 2) return
                    merging = merging + group.key
                    coroutineScope.launch {
                        mergedChats.mergeAll(roomIds).onFailure {
                            Timber.e(it, "Could not merge chats")
                            merging = merging - group.key
                        }
                    }
                }
            }
        }

        return OmniaMergeReviewState(
            isOpen = isOpen,
            isLoading = isOpen && realRooms.isEmpty(),
            groups = groups,
            unticked = unticked.toImmutableSet(),
            eventSink = ::handleEvent,
        )
    }
}

/**
 * Groups of chats in [rooms] that share a name or phone number ([mergeKeys]), each group one chat per network: of
 * several chats on one network only the one with the newest message is kept (the others are duplicates, not another
 * way to reach the person), and a chat already merged ([chats]) counts as one, with all its networks. Groups left with
 * one chat, [skipped] ones and anything [hidden] are left out. Newest first.
 */
internal fun mergeReviewGroups(
    rooms: List<RoomListRoomSummary>,
    chats: List<List<RoomId>>,
    hidden: Set<RoomId>,
    skipped: Set<String>,
): ImmutableList<OmniaMergeGroup> {
    val eligible = rooms.filter { !it.isSpace && it.displayType == RoomSummaryDisplayType.ROOM && it.omniaFolder == null }
        .distinctBy { it.roomId }
    val byId = eligible.associateBy { it.roomId }
    val seen = mutableSetOf<RoomId>()
    val units = mutableListOf<OmniaMergeReviewChat>()
    val unitKeys = mutableListOf<Set<String>>()
    for (room in eligible) {
        if (room.roomId in seen) continue
        val ids = OmniaMergedChats.roomsMergedWith(chats, room.roomId).ifEmpty { listOf(room.roomId) }
        seen += ids
        if (ids.any { it in hidden }) continue
        val members = ids.mapNotNull { byId[it] }
        val keys = members.flatMapTo(mutableSetOf()) { mergeKeys(it.name, it.heroes.map { hero -> hero.id }) }
        if (keys.isEmpty()) continue
        units += OmniaMergeReviewChat(
            room = members.first(),
            roomIds = ids.toImmutableList(),
            networks = members.mapNotNull { it.network }.distinct().toImmutableList(),
            latestEventTimestamp = members.mapNotNull { it.latestEventTimestamp }.maxOrNull(),
        )
        unitKeys += keys
    }
    // Chats sharing any key end up in one group (union-find).
    val parent = IntArray(units.size) { it }
    fun find(i: Int): Int {
        var root = i
        while (parent[root] != root) root = parent[root]
        parent[i] = root
        return root
    }
    val firstWithKey = mutableMapOf<String, Int>()
    unitKeys.forEachIndexed { index, keys ->
        keys.forEach { key ->
            val other = firstWithKey.getOrPut(key) { index }
            if (other != index) parent[find(index)] = find(other)
        }
    }
    return units.indices.groupBy(::find).values
        .mapNotNull { members ->
            // Merged chats first (they keep their main room), then newest; a chat adding no new network is a duplicate.
            val sorted = members.map { units[it] }
                .sortedWith(compareByDescending<OmniaMergeReviewChat> { it.roomIds.size > 1 }.thenByDescending { it.latestEventTimestamp ?: Long.MIN_VALUE })
            val covered = mutableSetOf<OmniaNetwork?>()
            val kept = sorted.filter { chat ->
                val networks = chat.networks.ifEmpty { listOf(null) }
                (networks - covered).isNotEmpty().also { covered += networks }
            }
            kept.takeIf { it.size >= 2 }?.let {
                OmniaMergeGroup(
                key = it.flatMap { chat -> chat.roomIds }.map { id -> id.value }.sorted().joinToString(","),
                chats = it.toImmutableList()
            )
            }
        }
        .filter { it.key !in skipped }
        .sortedByDescending { group -> group.chats.maxOf { it.latestEventTimestamp ?: Long.MIN_VALUE } }
        .toImmutableList()
}
