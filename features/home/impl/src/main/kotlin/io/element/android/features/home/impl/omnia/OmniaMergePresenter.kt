/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.home.impl.omnia

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import dev.zacsweers.metro.Inject
import io.element.android.features.home.impl.datasource.RoomListDataSource
import io.element.android.features.home.impl.model.RoomListRoomSummary
import io.element.android.features.home.impl.model.RoomSummaryDisplayType
import io.element.android.libraries.architecture.Presenter
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.omnia.OmniaChatOverrides
import io.element.android.libraries.omnia.OmniaMergedChats
import io.element.android.libraries.omnia.mergeKeys
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.launch
import timber.log.Timber

/** Omnia: picks a chat to merge with another, suggesting the ones that look like the same person first. */
@Inject
class OmniaMergePresenter(
    private val roomListDataSource: RoomListDataSource,
    private val mergedChats: OmniaMergedChats,
    private val chatOverrides: OmniaChatOverrides,
    private val reviewPresenter: OmniaMergeReviewPresenter,
) : Presenter<OmniaMergeState> {
    @Composable
    override fun present(): OmniaMergeState {
        val coroutineScope = rememberCoroutineScope()
        val review = reviewPresenter.present()
        var chatId by remember { mutableStateOf<RoomId?>(null) }
        var query by remember { mutableStateOf("") }
        // Only watch the room list while the picker is open, with every chat loaded (not just the inbox's newest).
        val isOpen = chatId != null
        DisposableEffect(isOpen) {
            val release = if (isOpen) roomListDataSource.omnia.loadAllRooms() else null
            onDispose { release?.invoke() }
        }
        val realRooms = if (isOpen) roomListDataSource.omnia.allRoomSummaries.collectAsState().value else persistentListOf()
        // The names and photos the owner gave the chats, which suggestions also match on.
        val overrides by chatOverrides.overrides.collectAsState()
        val allRooms = remember(realRooms, overrides) { realRooms.withChatOverrides(overrides) }
        val chats by mergedChats.chats.collectAsState()
        val chat = chatId?.let { id -> allRooms.firstOrNull { it.roomId == id } }
        val candidates = remember(chat, allRooms, chats, query) {
            chat?.let { mergeCandidates(it, allRooms, chats, query) }
        }
        val mergedRooms = remember(chatId, allRooms, chats) {
            val roomIds = chatId?.let { OmniaMergedChats.roomsMergedWith(chats, it) }.orEmpty()
            roomIds.mapNotNull { id -> allRooms.firstOrNull { it.roomId == id } }.toImmutableList()
        }

        fun handleEvent(event: OmniaMergeEvent) {
            when (event) {
                is OmniaMergeEvent.Open -> {
                    chatId = event.roomId
                    query = ""
                    // Another Omnia client may have changed the merges.
                    coroutineScope.launch { mergedChats.refresh() }
                }
                OmniaMergeEvent.Close -> chatId = null
                is OmniaMergeEvent.UpdateQuery -> query = event.query
                is OmniaMergeEvent.TakeOut -> {
                    // The picker stays open on what's left of the chat, unless that's no longer a merged chat.
                    if (event.roomId == chatId || mergedRooms.size <= 2) chatId = null
                    coroutineScope.launch {
                        mergedChats.takeOut(event.roomId).onFailure { Timber.e(it, "Could not take a chat out") }
                    }
                }
                is OmniaMergeEvent.MergeWith -> {
                    val roomId = chatId ?: return
                    chatId = null
                    coroutineScope.launch {
                        mergedChats.merge(roomId, event.roomId).onFailure { Timber.e(it, "Could not merge chats") }
                    }
                }
            }
        }

        return OmniaMergeState(
            chat = chat,
            query = query,
            suggestions = candidates?.first ?: OmniaMergeState.Hidden.suggestions,
            otherChats = candidates?.second ?: OmniaMergeState.Hidden.otherChats,
            eventSink = ::handleEvent,
            mergedRooms = mergedRooms,
            review = review,
        )
    }
}

/**
 * The chats [chat] can be merged with, newest first, matching [query]: those that share a name or phone number with
 * any of [chat]'s rooms ([mergeKeys]), then the rest.
 */
internal fun mergeCandidates(
    chat: RoomListRoomSummary,
    allRooms: List<RoomListRoomSummary>,
    chats: List<List<RoomId>>,
    query: String,
): Pair<ImmutableList<RoomListRoomSummary>, ImmutableList<RoomListRoomSummary>> {
    val chatRoomIds = OmniaMergedChats.roomsMergedWith(chats, chat.roomId).ifEmpty { listOf(chat.roomId) }.toSet()
    val chatKeys = allRooms.filter { it.roomId in chatRoomIds }.flatMap { it.mergeKeys() }.toSet()
    val search = query.trim()
    val candidates = allRooms
        .filter { room ->
            room.roomId !in chatRoomIds &&
                !room.isSpace &&
                room.displayType == RoomSummaryDisplayType.ROOM &&
                (search.isEmpty() || room.name.orEmpty().contains(search, ignoreCase = true))
        }
        .sortedByDescending { it.latestEventTimestamp ?: Long.MIN_VALUE }
    val (suggestions, others) = candidates.partition { room -> room.mergeKeys().any { it in chatKeys } }
    return suggestions.toImmutableList() to others.toImmutableList()
}

private fun RoomListRoomSummary.mergeKeys() = mergeKeys(name, heroes.map { it.id })
