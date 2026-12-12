/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2023-2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.home.impl.roomlist

import io.element.android.features.home.impl.model.RoomListRoomSummary
import io.element.android.features.home.impl.omnia.OmniaChatSelectionEvent
import io.element.android.features.home.impl.omnia.OmniaContactEvent
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.omnia.OmniaMuteDuration

sealed interface RoomListEvent {
    data class UpdateVisibleRange(val range: IntRange) : RoomListEvent
    data object DismissRequestVerificationPrompt : RoomListEvent
    data object DismissBanner : RoomListEvent
    data object DismissNewNotificationSoundBanner : RoomListEvent
    data object DismissSwipeAvatarBanner : RoomListEvent
    data object ToggleSearchResults : RoomListEvent
    data class ShowContextMenu(val roomSummary: RoomListRoomSummary) : RoomListEvent

    data class AcceptInvite(val roomSummary: RoomListRoomSummary) : RoomListEvent
    data class DeclineInvite(val roomSummary: RoomListRoomSummary, val blockUser: Boolean) : RoomListEvent
    data class ShowDeclineInviteMenu(val roomSummary: RoomListRoomSummary) : RoomListEvent
    data object HideDeclineInviteMenu : RoomListEvent

    // Omnia: folders on the chat list.
    data class OpenFolder(val folderId: String) : RoomListEvent
    data object CloseFolder : RoomListEvent
    data class ToggleFolderExpanded(val folderId: String) : RoomListEvent
    data class ShowFolderMenu(val folderId: String) : RoomListEvent
    data class OmniaDropIntoFolder(val folderId: String, val roomIds: List<RoomId>) : RoomListEvent
    data class OmniaDropPin(val roomIds: List<RoomId>) : RoomListEvent
    data class OmniaDropRemoveFromFolder(val roomIds: List<RoomId>) : RoomListEvent

    // Omnia: the network status banner.
    data object OmniaStatusAlertClick : RoomListEvent

    // Omnia: NSFW mode on or off.
    data object OmniaToggleNsfwMode : RoomListEvent

    // Omnia: pull to refresh on the chat list (restarts the sync).
    data object OmniaRefresh : RoomListEvent
    data class DismissOmniaStatusAlert(val key: String) : RoomListEvent

    // Omnia: multi-select on the chat list.
    data class OmniaSelection(val event: OmniaChatSelectionEvent) : RoomListEvent

    /** Omnia: the People list's contact cards. */
    data class OmniaContact(val event: OmniaContactEvent) : RoomListEvent

    /** Omnia: puts these chats in a folder, picked in the folder sheet. */
    data class OmniaMoveToFolder(val roomIds: List<RoomId>) : RoomListEvent

    /** Omnia: multi-select batch actions written in a single account-data update. */
    data class OmniaBatchArchive(val roomIds: List<RoomId>, val isArchived: Boolean) : RoomListEvent
    data class OmniaBatchHide(val roomIds: List<RoomId>, val isHidden: Boolean) : RoomListEvent
    data class OmniaBatchMute(val roomIds: List<RoomId>, val duration: OmniaMuteDuration) : RoomListEvent
    data class OmniaBatchUnmute(val roomIds: List<RoomId>) : RoomListEvent
    data class OmniaBatchSnooze(val chats: List<Pair<RoomId, String?>>, val at: Long) : RoomListEvent

    sealed interface ContextMenuEvent : RoomListEvent
    data object HideContextMenu : ContextMenuEvent
    data class LeaveRoom(val roomId: RoomId, val needsConfirmation: Boolean) : ContextMenuEvent
    data class MarkAsRead(val roomId: RoomId) : ContextMenuEvent
    data class MarkAsUnread(val roomId: RoomId) : ContextMenuEvent
    data class SetRoomIsFavorite(val roomId: RoomId, val isFavorite: Boolean) : ContextMenuEvent

    // Omnia
    data class SetRoomIsLowPriority(val roomId: RoomId, val isLowPriority: Boolean) : ContextMenuEvent
    data class SetRoomIsArchived(val roomId: RoomId, val isArchived: Boolean) : ContextMenuEvent
    data class MergeChat(val roomId: RoomId) : ContextMenuEvent
    data class UnmergeChat(val roomId: RoomId) : ContextMenuEvent
    data class MergeChatWith(val roomId: RoomId, val otherRoomId: RoomId) : ContextMenuEvent

    /** Omnia: merges one person's chats from the People list (the first, their newest, becomes the main room). */
    data class OmniaMergePerson(val roomIds: List<RoomId>) : ContextMenuEvent
    data class AddToFolder(val roomId: RoomId, val roomName: String?) : ContextMenuEvent
    data class RemoveFromFolder(val roomId: RoomId) : ContextMenuEvent
    data class SetChatHidden(val roomId: RoomId, val isHidden: Boolean) : ContextMenuEvent

    /** Omnia: mutes the chat (every room of a merged chat) for [duration]; it ends by itself, even with the app closed. */
    data class MuteChat(val roomId: RoomId, val duration: OmniaMuteDuration) : ContextMenuEvent
    data class UnmuteChat(val roomId: RoomId) : ContextMenuEvent

    /** Omnia: starts selecting chats, with this one selected. */
    data class OmniaSelectChat(val roomId: RoomId) : ContextMenuEvent
    data class SetReminder(val roomId: RoomId, val roomName: String?, val at: Long?, val snooze: Boolean = false) : ContextMenuEvent

    /** Omnia: the chat's own name, in omnia only; null or blank goes back to the real name. */
    data class SetChatName(val roomId: RoomId, val name: String?) : ContextMenuEvent

    /** Omnia: the chat's own photo as a JPEG, in omnia only; null goes back to the real photo. */
    class SetChatPhoto(val roomId: RoomId, val jpeg: ByteArray?) : ContextMenuEvent
}
