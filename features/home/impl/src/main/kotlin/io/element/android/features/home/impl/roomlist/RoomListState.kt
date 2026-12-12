/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2023-2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.home.impl.roomlist

import androidx.compose.runtime.Immutable
import io.element.android.features.home.impl.filters.RoomListFiltersState
import io.element.android.features.home.impl.model.RoomListRoomSummary
import io.element.android.features.home.impl.omnia.OmniaAccountsState
import io.element.android.features.home.impl.omnia.OmniaChatSelectionState
import io.element.android.features.home.impl.omnia.OmniaContactState
import io.element.android.features.home.impl.omnia.OmniaFoldersState
import io.element.android.features.home.impl.omnia.OmniaMergeState
import io.element.android.features.home.impl.omnia.OmniaStatusAlert
import io.element.android.features.home.impl.omnia.OmniaStoriesState
import io.element.android.features.home.impl.search.GlobalSearchState
import io.element.android.features.home.impl.search.RoomListSearchState
import io.element.android.features.home.impl.spacefilters.SpaceFiltersState
import io.element.android.features.invite.api.acceptdecline.AcceptDeclineInviteState
import io.element.android.features.leaveroom.api.LeaveRoomState
import io.element.android.libraries.fullscreenintent.api.FullScreenIntentPermissionsState
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.omnia.OmniaBottomBarLayout
import io.element.android.libraries.omnia.OmniaHealth
import io.element.android.libraries.push.api.battery.BatteryOptimizationState
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.ImmutableMap
import kotlinx.collections.immutable.ImmutableSet
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentMapOf

data class RoomListState(
    val contextMenu: ContextMenu,
    val declineInviteMenu: DeclineInviteMenu,
    val leaveRoomState: LeaveRoomState,
    val filtersState: RoomListFiltersState,
    val searchState: RoomListSearchState,
    val globalSearchState: GlobalSearchState,
    val spaceFiltersState: SpaceFiltersState,
    val contentState: RoomListContentState,
    val acceptDeclineInviteState: AcceptDeclineInviteState,
    val hideInvitesAvatars: Boolean,
    val canReportRoom: Boolean,
    val eventSink: (RoomListEvent) -> Unit,
    // Omnia
    val omniaMergeState: OmniaMergeState = OmniaMergeState.Hidden,
    val omniaFoldersState: OmniaFoldersState = OmniaFoldersState.Default,
    val omniaAccountsState: OmniaAccountsState = OmniaAccountsState.Hidden,
    // Omnia: unread notifications, leaving out hidden chats; null until the chat list has loaded.
    val omniaUnreadCount: Int? = null,
    // Omnia: NSFW mode, photo and video thumbnails hidden.
    val omniaNsfwMode: Boolean = false,
    // Omnia: whether everything is working, for the top bar's dot.
    val omniaHealth: OmniaHealth = OmniaHealth.Unknown,
    // Omnia: a pull to refresh is running.
    val omniaRefreshing: Boolean = false,
    // Omnia: the bottom bar's lists, synced between devices (null in previews and tests).
    val omniaBottomBarLayout: OmniaBottomBarLayout? = null,
    // Omnia: multi-select on the chat list.
    val omniaSelection: OmniaChatSelectionState = OmniaChatSelectionState.Default,
    // Omnia: a person's contact card, from the People list.
    val omniaContact: OmniaContactState = OmniaContactState.Closed,
    // Omnia: who is typing in the visible chats.
    val omniaTyping: ImmutableMap<RoomId, ImmutableList<String>> = persistentMapOf(),
) {
    val displayFilters = contentState is RoomListContentState.Rooms

    sealed interface ContextMenu {
        data object Hidden : ContextMenu
        data class Shown(
            val roomId: RoomId,
            val roomName: String?,
            val isDm: Boolean,
            val isFavorite: Boolean,
            val hasNewContent: Boolean,
            // Omnia
            val isLowPriority: Boolean = false,
            val isArchived: Boolean = false,
            val isMerged: Boolean = false,
            val isInFolder: Boolean = false,
            val isHidden: Boolean = false,
            val reminderAt: Long? = null,
            // Omnia: whether [reminderAt] is a snooze (the chat is hidden until then).
            val isSnoozed: Boolean = false,
            // Omnia: muted, and when a timed mute ends (null: until unmuted).
            val isMuted: Boolean = false,
            val mutedUntil: Long? = null,
            // Omnia: a chat on one of the bridged networks (a plain Matrix room can be reported to the homeserver, these can't).
            val isBridged: Boolean = false,
            // Omnia: whether the chat has its own name / photo (set in omnia only).
            val hasOwnName: Boolean = false,
            val hasOwnPhoto: Boolean = false,
            // Omnia: a chat that's probably the same person on another network, to merge with in one tap.
            val suggestedMergeRoomId: RoomId? = null,
            val suggestedMergeName: String? = null,
        ) : ContextMenu
    }

    sealed interface DeclineInviteMenu {
        data object Hidden : DeclineInviteMenu
        data class Shown(val roomSummary: RoomListRoomSummary) : DeclineInviteMenu
    }
}

enum class SecurityBannerState {
    None,
    SetUpRecovery,
    RecoveryKeyConfirmation,
}

@Immutable
sealed interface RoomListContentState {
    data class Skeleton(val count: Int) : RoomListContentState
    data class Empty(
        val securityBannerState: SecurityBannerState,
    ) : RoomListContentState

    data class Rooms(
        val securityBannerState: SecurityBannerState,
        val fullScreenIntentPermissionsState: FullScreenIntentPermissionsState,
        val batteryOptimizationState: BatteryOptimizationState,
        val showNewNotificationSoundBanner: Boolean,
        val showSwipeAvatarBanner: Boolean,
        val showUnreadCount: Boolean,
        val summaries: ImmutableList<RoomListRoomSummary>,
        val seenRoomInvites: ImmutableSet<RoomId>,
        val showAllActivity: Boolean,
        // Omnia: pinned chats, shown as circles above the list.
        val omniaPinned: ImmutableList<RoomListRoomSummary> = persistentListOf(),
        // Omnia: a network that needs attention, shown as a banner.
        val omniaStatusAlert: OmniaStatusAlert? = null,
        // Omnia: WhatsApp statuses as Stories, in the WhatsApp space only.
        val omniaStories: OmniaStoriesState = OmniaStoriesState.None,
    ) : RoomListContentState
}
