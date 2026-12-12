/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2023-2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.home.impl.omnia

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import dev.zacsweers.metro.Inject
import io.element.android.features.home.impl.model.RoomListRoomSummary
import io.element.android.features.home.impl.model.RoomSummaryDisplayType
import io.element.android.features.home.impl.roomlist.RoomListEvent
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.room.RoomNotificationMode
import io.element.android.libraries.omnia.OmniaMuteDuration
import kotlinx.collections.immutable.ImmutableSet
import kotlinx.collections.immutable.persistentSetOf
import kotlinx.collections.immutable.toImmutableSet

/**
 * Omnia: multi-select on the chat list. While [isActive], rows toggle on tap and the top bar shows the actions;
 * each action is the single-chat [RoomListEvent] sent once per selected chat, so merged chats, folders, archive and
 * the rest behave as they do from a chat's own menu.
 */
data class OmniaChatSelectionState(
    /** The selected chats, by the list entry's room (a merged chat's main room). */
    val selected: ImmutableSet<RoomId>,
    /** Most of the selected chats have new content: the action is "Mark as read", else "Mark as unread". */
    val markAsRead: Boolean,
    /** Every selected chat is pinned: the action is "Unpin". */
    val allPinned: Boolean,
    val allMuted: Boolean,
    val allArchived: Boolean,
    val allLowPriority: Boolean,
    val allHidden: Boolean,
    val eventSink: (OmniaChatSelectionEvent) -> Unit,
    /** Every chat that can be selected is selected: the action is "Deselect all". */
    val allSelected: Boolean = false,
) {
    val isActive get() = selected.isNotEmpty()
    val count get() = selected.size

    companion object {
        val Default = OmniaChatSelectionState(
            selected = persistentSetOf(),
            markAsRead = false,
            allPinned = false,
            allMuted = false,
            allArchived = false,
            allLowPriority = false,
            allHidden = false,
            eventSink = {},
        )
    }
}

sealed interface OmniaChatSelectionEvent {
    /** Starts selecting with this chat selected. */
    data class Enter(val roomId: RoomId) : OmniaChatSelectionEvent

    /** Selects or deselects the chat; deselecting the last one ends the selection. */
    data class Toggle(val roomId: RoomId) : OmniaChatSelectionEvent
    data object Exit : OmniaChatSelectionEvent

    /** Selects every selectable chat, or clears the selection when they all are selected already. */
    data object SelectAll : OmniaChatSelectionEvent
    data object ToggleRead : OmniaChatSelectionEvent
    data object TogglePinned : OmniaChatSelectionEvent
    data object ToggleMuted : OmniaChatSelectionEvent
    data class Mute(val duration: OmniaMuteDuration) : OmniaChatSelectionEvent
    data object Unmute : OmniaChatSelectionEvent
    data class Snooze(val at: Long) : OmniaChatSelectionEvent
    data object ToggleArchived : OmniaChatSelectionEvent
    data object ToggleHidden : OmniaChatSelectionEvent
    data object ToggleLowPriority : OmniaChatSelectionEvent
    data object MoveToFolder : OmniaChatSelectionEvent
}

/** Whether the chat list's entry can be selected: chats only, not a folder, an invite, a knock or a placeholder. */
internal fun RoomListRoomSummary.omniaCanSelect(): Boolean = displayType == RoomSummaryDisplayType.ROOM && omniaFolder == null

@Inject
class OmniaChatSelectionPresenter {
    /**
     * [summaries] are the chats on screen (the list and the pinned circles), [hiddenRooms] the hidden ones; [dispatch]
     * is the room list presenter's event handling, which does what each action means for one chat.
     */
    @Composable
    fun present(
        summaries: List<RoomListRoomSummary>,
        hiddenRooms: Set<RoomId>,
        dispatch: (RoomListEvent) -> Unit,
    ): OmniaChatSelectionState {
        var selectedIds by remember { mutableStateOf<Set<RoomId>>(emptySet()) }
        // Chats that left the list (archived, hidden, merged away) drop out of the selection.
        val selectable = summaries.filter { it.omniaCanSelect() }.distinctBy { it.roomId }
        val chats = selectable.filter { it.roomId in selectedIds }

        fun finish(action: () -> Unit) {
            selectedIds = emptySet()
            action()
        }

        fun handleEvent(event: OmniaChatSelectionEvent) {
            when (event) {
                is OmniaChatSelectionEvent.Enter -> selectedIds = setOf(event.roomId)
                is OmniaChatSelectionEvent.Toggle -> {
                    val target = selectable.firstOrNull { it.roomId == event.roomId } ?: return
                    val current = chats.map { it.roomId }.toSet()
                    selectedIds = if (target.roomId in current) current - target.roomId else current + target.roomId
                }
                OmniaChatSelectionEvent.Exit -> selectedIds = emptySet()
                OmniaChatSelectionEvent.SelectAll -> {
                    selectedIds = if (selectable.isNotEmpty() && chats.size == selectable.size) {
                        emptySet()
                    } else {
                        selectable.map { it.roomId }.toSet()
                    }
                }
                OmniaChatSelectionEvent.ToggleRead -> finish {
                    val read = chats.markAsRead()
                    chats.forEach { dispatch(if (read) RoomListEvent.MarkAsRead(it.roomId) else RoomListEvent.MarkAsUnread(it.roomId)) }
                }
                OmniaChatSelectionEvent.TogglePinned -> finish {
                    val pin = !chats.all { it.isFavorite }
                    chats.forEach { dispatch(RoomListEvent.SetRoomIsFavorite(it.roomId, pin)) }
                }
                OmniaChatSelectionEvent.ToggleMuted -> finish {
                    val ids = chats.map { it.roomId }
                    if (ids.isEmpty()) return@finish
                    if (chats.all { it.isMuted() }) {
                        dispatch(RoomListEvent.OmniaBatchUnmute(ids))
                    } else {
                        dispatch(RoomListEvent.OmniaBatchMute(ids, OmniaMuteDuration.Always))
                    }
                }
                is OmniaChatSelectionEvent.Mute -> finish {
                    val ids = chats.map { it.roomId }
                    if (ids.isNotEmpty()) dispatch(RoomListEvent.OmniaBatchMute(ids, event.duration))
                }
                OmniaChatSelectionEvent.Unmute -> finish {
                    val ids = chats.map { it.roomId }
                    if (ids.isNotEmpty()) dispatch(RoomListEvent.OmniaBatchUnmute(ids))
                }
                is OmniaChatSelectionEvent.Snooze -> finish {
                    if (chats.isNotEmpty()) dispatch(RoomListEvent.OmniaBatchSnooze(chats.map { it.roomId to it.name }, event.at))
                }
                OmniaChatSelectionEvent.ToggleArchived -> finish {
                    val ids = chats.map { it.roomId }
                    if (ids.isNotEmpty()) dispatch(RoomListEvent.OmniaBatchArchive(ids, !chats.all { it.isArchived }))
                }
                OmniaChatSelectionEvent.ToggleHidden -> finish {
                    val ids = chats.map { it.roomId }
                    if (ids.isNotEmpty()) dispatch(RoomListEvent.OmniaBatchHide(ids, !chats.all { it.isHidden(hiddenRooms) }))
                }
                OmniaChatSelectionEvent.ToggleLowPriority -> finish {
                    val lowPriority = !chats.all { it.isLowPriority }
                    chats.forEach { dispatch(RoomListEvent.SetRoomIsLowPriority(it.roomId, lowPriority)) }
                }
                OmniaChatSelectionEvent.MoveToFolder -> finish {
                    if (chats.isNotEmpty()) dispatch(RoomListEvent.OmniaMoveToFolder(chats.map { it.roomId }))
                }
            }
        }

        return OmniaChatSelectionState(
            selected = chats.map { it.roomId }.toImmutableSet(),
            markAsRead = chats.markAsRead(),
            allPinned = chats.isNotEmpty() && chats.all { it.isFavorite },
            allMuted = chats.isNotEmpty() && chats.all { it.isMuted() },
            allArchived = chats.isNotEmpty() && chats.all { it.isArchived },
            allLowPriority = chats.isNotEmpty() && chats.all { it.isLowPriority },
            allHidden = chats.isNotEmpty() && chats.all { it.isHidden(hiddenRooms) },
            eventSink = ::handleEvent,
            allSelected = selectable.isNotEmpty() && chats.size == selectable.size,
        )
    }
}

/** "Mark as read" when at least half of the chats have new content (the one that applies to most). */
private fun List<RoomListRoomSummary>.markAsRead(): Boolean = count { it.hasNewContent } * 2 >= size && isNotEmpty()

private fun RoomListRoomSummary.isMuted() = userDefinedNotificationMode == RoomNotificationMode.MUTE

private fun RoomListRoomSummary.isHidden(hiddenRooms: Set<RoomId>) = (mergedRoomIds + roomId).any { it in hiddenRooms }
