/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2024, 2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.home.impl.components

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.features.home.impl.R
import io.element.android.features.home.impl.contentType
import io.element.android.features.home.impl.filters.RoomListFilter
import io.element.android.features.home.impl.filters.RoomListFiltersEmptyStateResources
import io.element.android.features.home.impl.filters.RoomListFiltersState
import io.element.android.features.home.impl.filters.aRoomListFiltersState
import io.element.android.features.home.impl.filters.selection.FilterSelectionState
import io.element.android.features.home.impl.model.RoomListRoomSummary
import io.element.android.features.home.impl.model.RoomSummaryDisplayType
import io.element.android.features.home.impl.omnia.OmniaChatSelectionEvent
import io.element.android.features.home.impl.omnia.OmniaChatSelectionState
import io.element.android.features.home.impl.omnia.OmniaDragGhost
import io.element.android.features.home.impl.omnia.OmniaDropAction
import io.element.android.features.home.impl.omnia.OmniaEmptyListText
import io.element.android.features.home.impl.omnia.OmniaFolderHeader
import io.element.android.features.home.impl.omnia.OmniaPeopleFilterBar
import io.element.android.features.home.impl.omnia.OmniaPinnedChats
import io.element.android.features.home.impl.omnia.OmniaPullToRefresh
import io.element.android.features.home.impl.omnia.OmniaStatusBanner
import io.element.android.features.home.impl.omnia.OmniaStoriesRow
import io.element.android.features.home.impl.omnia.OmniaSwipeableRoomRow
import io.element.android.features.home.impl.omnia.OmniaView
import io.element.android.features.home.impl.omnia.filterOmniaPeople
import io.element.android.features.home.impl.omnia.omniaCanSelect
import io.element.android.features.home.impl.omnia.omniaDragItems
import io.element.android.features.home.impl.omnia.omniaEmptyListText
import io.element.android.features.home.impl.omnia.omniaPersonLetter
import io.element.android.features.home.impl.omnia.rememberOmniaChatDragState
import io.element.android.features.home.impl.roomlist.RoomListBanner
import io.element.android.features.home.impl.roomlist.RoomListContentState
import io.element.android.features.home.impl.roomlist.RoomListContentStatePreviewParam
import io.element.android.features.home.impl.roomlist.RoomListEvent
import io.element.android.features.home.impl.roomlist.toRoomListBanner
import io.element.android.features.home.impl.spacefilters.SpaceFiltersState
import io.element.android.features.home.impl.spacefilters.anUnselectedSpaceFiltersState
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.theme.components.Button
import io.element.android.libraries.designsystem.theme.components.HorizontalDivider
import io.element.android.libraries.designsystem.theme.components.IconSource
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.designsystem.utils.OnVisibleRangeChangeEffect
import io.element.android.libraries.fullscreenintent.api.FullScreenIntentPermissionsEvent
import io.element.android.libraries.omnia.OmniaFolder
import io.element.android.libraries.omnia.omniaCleanLayout
import io.element.android.libraries.push.api.battery.BatteryOptimizationEvent
import io.element.android.libraries.ui.strings.CommonStrings
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.launch
import io.element.android.libraries.omnia.R as OmniaR

@Composable
fun RoomListContentView(
    contentState: RoomListContentState,
    filtersState: RoomListFiltersState,
    spaceFiltersState: SpaceFiltersState,
    lazyListState: LazyListState,
    hideInvitesAvatars: Boolean,
    eventSink: (RoomListEvent) -> Unit,
    onSetUpRecoveryClick: () -> Unit,
    onConfirmRecoveryKeyClick: () -> Unit,
    onRoomClick: (RoomListRoomSummary) -> Unit,
    onCreateRoomClick: () -> Unit,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
    // Omnia: the folder whose chats are shown, if one is open.
    omniaOpenFolder: OmniaFolder? = null,
    // Omnia: pull to refresh is running.
    omniaRefreshing: Boolean = false,
    // Omnia: the list shown, for its empty text.
    omniaView: OmniaView = OmniaView.Inbox,
    // Omnia: multi-select.
    omniaSelection: OmniaChatSelectionState = OmniaChatSelectionState.Default,
) {
    // Omnia: back closes the open folder.
    BackHandler(enabled = omniaOpenFolder != null) { eventSink(RoomListEvent.CloseFolder) }
    // To the top when a folder opens or closes, not when this view is (re)created: that kept the list from scrolling.
    var omniaShownFolderId by rememberSaveable { mutableStateOf(omniaOpenFolder?.id) }
    LaunchedEffect(omniaOpenFolder?.id) {
        if (omniaOpenFolder?.id != omniaShownFolderId) {
            omniaShownFolderId = omniaOpenFolder?.id
            lazyListState.scrollToItem(0)
        }
    }
    // Omnia: quick filter query for the People list, cleared when switching away.
    var omniaPeopleQuery by rememberSaveable { mutableStateOf("") }
    LaunchedEffect(omniaView) {
        if (omniaView != OmniaView.People && omniaPeopleQuery.isNotEmpty()) {
            omniaPeopleQuery = ""
        }
    }
    when (contentState) {
        is RoomListContentState.Skeleton -> {
            SkeletonView(
                modifier = modifier,
                count = contentState.count,
                contentPadding = contentPadding,
            )
        }
        is RoomListContentState.Empty -> {
            EmptyView(
                modifier = modifier.padding(contentPadding),
                state = contentState,
                eventSink = eventSink,
                onSetUpRecoveryClick = onSetUpRecoveryClick,
                onConfirmRecoveryKeyClick = onConfirmRecoveryKeyClick,
                onCreateRoomClick = onCreateRoomClick,
            )
        }
        is RoomListContentState.Rooms -> Column(modifier) {
            if (omniaOpenFolder != null) {
                OmniaFolderHeader(folder = omniaOpenFolder, onBack = { eventSink(RoomListEvent.CloseFolder) })
            }
            if (omniaView == OmniaView.People && contentState.summaries.isNotEmpty()) {
                OmniaPeopleFilterBar(
                    query = omniaPeopleQuery,
                    onQueryChange = { omniaPeopleQuery = it },
                )
            }
            // Omnia: pull down to sync now.
            OmniaPullToRefresh(
                isRefreshing = omniaRefreshing,
                onRefresh = { eventSink(RoomListEvent.OmniaRefresh) },
                topPadding = contentPadding.calculateTopPadding(),
                modifier = Modifier.weight(1f),
            ) {
                RoomsView(
                    modifier = Modifier.fillMaxSize(),
                    state = contentState,
                    hideInvitesAvatars = hideInvitesAvatars,
                    filtersState = filtersState,
                    spaceFiltersState = spaceFiltersState,
                    eventSink = eventSink,
                    onSetUpRecoveryClick = onSetUpRecoveryClick,
                    onConfirmRecoveryKeyClick = onConfirmRecoveryKeyClick,
                    onRoomClick = onRoomClick,
                    lazyListState = lazyListState,
                    contentPadding = contentPadding,
                    omniaEmptyText = omniaEmptyListText(omniaView, inFolder = omniaOpenFolder != null),
                    omniaSelection = omniaSelection,
                    omniaView = omniaView,
                    omniaOpenFolder = omniaOpenFolder,
                    omniaPeopleQuery = omniaPeopleQuery,
                )
            }
        }
    }
}

@Composable
private fun SkeletonView(
    count: Int,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
) {
    LazyColumn(
        modifier = modifier,
        contentPadding = contentPadding,
    ) {
        repeat(count) { index ->
            item {
                RoomSummaryPlaceholderRow()
                if (index != count - 1) {
                    HorizontalDivider()
                }
            }
        }
    }
}

/**
 * Ref: https://www.figma.com/design/pDlJZGBsri47FNTXMnEdXB/Compound-Android-Templates?node-id=8-4656
 */
@Composable
private fun EmptyView(
    state: RoomListContentState.Empty,
    eventSink: (RoomListEvent) -> Unit,
    onSetUpRecoveryClick: () -> Unit,
    onConfirmRecoveryKeyClick: () -> Unit,
    onCreateRoomClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(modifier.fillMaxSize()) {
        val text = buildString {
            append(stringResource(R.string.screen_roomlist_empty_title))
            append("\n")
            append(stringResource(R.string.screen_roomlist_empty_message))
        }
        EmptyScaffold(
            title = null,
            subtitle = text,
            bottomPart = {
                Spacer(modifier = Modifier.height(16.dp))
                Button(
                    text = stringResource(CommonStrings.action_start_chat),
                    leadingIcon = IconSource.Vector(CompoundIcons.Chat()),
                    onClick = onCreateRoomClick,
                )
            },
            modifier = Modifier.align(Alignment.Center),
        )
        RoomListBannerContainer(
            banner = state.securityBannerState.toRoomListBanner(),
        ) { banner ->
            RoomListBannerView(
                banner = banner,
                onActionClick = {
                    when (banner) {
                        RoomListBanner.SetUpRecovery -> onSetUpRecoveryClick()
                        RoomListBanner.RecoveryKeyConfirmation -> onConfirmRecoveryKeyClick()
                        RoomListBanner.FullScreenIntentPermission,
                        RoomListBanner.BatteryOptimization,
                        RoomListBanner.NewNotificationSound,
                        RoomListBanner.SwipeAvatar -> Unit
                    }
                },
                onDismissClick = { eventSink(RoomListEvent.DismissBanner) },
            )
        }
    }
}

@Composable
private fun RoomsView(
    state: RoomListContentState.Rooms,
    hideInvitesAvatars: Boolean,
    filtersState: RoomListFiltersState,
    spaceFiltersState: SpaceFiltersState,
    eventSink: (RoomListEvent) -> Unit,
    onSetUpRecoveryClick: () -> Unit,
    onConfirmRecoveryKeyClick: () -> Unit,
    onRoomClick: (RoomListRoomSummary) -> Unit,
    contentPadding: PaddingValues,
    lazyListState: LazyListState,
    modifier: Modifier = Modifier,
    omniaEmptyText: OmniaEmptyListText? = null,
    omniaSelection: OmniaChatSelectionState = OmniaChatSelectionState.Default,
    omniaView: OmniaView = OmniaView.Inbox,
    omniaOpenFolder: OmniaFolder? = null,
    omniaPeopleQuery: String = "",
) {
    val isSpaceFilterSelected = spaceFiltersState is SpaceFiltersState.Selected
    val hasAnyFilterSelected = filtersState.hasAnyFilterSelected || isSpaceFilterSelected
    val displayedSummaries = remember(state.summaries, omniaView, omniaPeopleQuery) {
        if (omniaView == OmniaView.People && omniaPeopleQuery.isNotBlank()) {
            filterOmniaPeople(state.summaries, omniaPeopleQuery).toImmutableList()
        } else {
            state.summaries
        }
    }
    if (state.summaries.isEmpty() && hasAnyFilterSelected) {
        EmptyViewForFilterStates(
            selectedFilters = filtersState.selectedFilters(),
            isSpaceFilterSelected = isSpaceFilterSelected,
            modifier = modifier.fillMaxSize()
        )
    } else if (omniaView == OmniaView.People && omniaPeopleQuery.isNotBlank() && displayedSummaries.isEmpty()) {
        EmptyScaffold(
            title = null,
            subtitle = stringResource(OmniaR.string.omnia_people_filter_empty),
            modifier = modifier.fillMaxSize().padding(contentPadding),
            bottomPart = { Spacer(modifier = Modifier.height(32.dp)) },
        )
    } else if (state.summaries.isEmpty() && state.omniaPinned.isEmpty() && omniaEmptyText != null) {
        // Omnia: an empty list (Archive, Reminders, a folder...) says how chats get there, instead of a blank screen.
        EmptyScaffold(
            title = stringResource(omniaEmptyText.title),
            subtitle = stringResource(omniaEmptyText.hint),
            modifier = modifier.fillMaxSize().padding(contentPadding),
            bottomPart = { Spacer(modifier = Modifier.height(32.dp)) },
        )
    } else {
        RoomsViewList(
            state = if (displayedSummaries === state.summaries) state else state.copy(summaries = displayedSummaries),
            hideInvitesAvatars = hideInvitesAvatars,
            eventSink = eventSink,
            onSetUpRecoveryClick = onSetUpRecoveryClick,
            onConfirmRecoveryKeyClick = onConfirmRecoveryKeyClick,
            onRoomClick = onRoomClick,
            contentPadding = contentPadding,
            lazyListState = lazyListState,
            modifier = modifier.fillMaxSize(),
            omniaSelection = omniaSelection,
            omniaView = omniaView,
            omniaDragEnabled = (omniaView == OmniaView.Inbox || omniaView == OmniaView.Hidden) && omniaOpenFolder == null && !hasAnyFilterSelected,
            omniaAllowEmptyPinnedDrop = omniaView == OmniaView.Inbox && omniaOpenFolder == null && !hasAnyFilterSelected,
        )
    }
}

@Composable
private fun RoomsViewList(
    state: RoomListContentState.Rooms,
    hideInvitesAvatars: Boolean,
    eventSink: (RoomListEvent) -> Unit,
    onSetUpRecoveryClick: () -> Unit,
    onConfirmRecoveryKeyClick: () -> Unit,
    onRoomClick: (RoomListRoomSummary) -> Unit,
    contentPadding: PaddingValues,
    lazyListState: LazyListState,
    modifier: Modifier = Modifier,
    omniaSelection: OmniaChatSelectionState = OmniaChatSelectionState.Default,
    omniaView: OmniaView = OmniaView.Inbox,
    omniaDragEnabled: Boolean = false,
    omniaAllowEmptyPinnedDrop: Boolean = false,
) {
    val banner = state.toRoomListBanner()
    val scope = rememberCoroutineScope()
    val dragState = rememberOmniaChatDragState()
    val handleDrop: (OmniaDropAction) -> Unit = { action ->
        when (action) {
            is OmniaDropAction.AddToFolder -> eventSink(RoomListEvent.OmniaDropIntoFolder(action.folderId, action.roomIds))
            is OmniaDropAction.Pin -> eventSink(RoomListEvent.OmniaDropPin(action.roomIds))
            is OmniaDropAction.RemoveFromFolder -> eventSink(RoomListEvent.OmniaDropRemoveFromFolder(action.roomIds))
        }
        if (omniaSelection.isActive) {
            eventSink(RoomListEvent.OmniaSelection(OmniaChatSelectionEvent.Exit))
        }
    }
    // The banner slot must never be 0px high, else the LazyColumn considers that it is not visible and it is
    // removed from the composition. A new banner would then be added above the visible area of the list.
    val bannerSlotMinHeight = with(LocalDensity.current) { 1.toDp() }
    OnVisibleRangeChangeEffect(lazyListState) { visibleRange ->
        // The first item of the list is the banner slot, remove it to get the range of the rooms
        val roomsRange = (visibleRange.first - 1).coerceAtLeast(0)..<visibleRange.last
        eventSink(RoomListEvent.UpdateVisibleRange(roomsRange))
    }
    Box(
        modifier = modifier.onGloballyPositioned { coords ->
            if (coords.isAttached) {
                dragState.containerPositionInRoot = coords.positionInRoot()
                dragState.registerListBounds(coords.boundsInRoot())
            }
        }
    ) {
        LazyColumn(
            state = lazyListState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = contentPadding,
        ) {
            // The banner slot is always the first item of the list, even when there is no banner to display,
            // so that the rooms keep the same index when a banner is added or removed. Since the rooms do not
            // have a key, this is required to keep the scroll position.
            item {
                Column {
                    RoomListBannerContainer(
                        banner = banner,
                        modifier = Modifier.heightIn(min = bannerSlotMinHeight),
                    ) { displayedBanner ->
                        RoomListBannerView(
                            banner = displayedBanner,
                            onActionClick = {
                                when (displayedBanner) {
                                    RoomListBanner.SetUpRecovery -> onSetUpRecoveryClick()
                                    RoomListBanner.RecoveryKeyConfirmation -> onConfirmRecoveryKeyClick()
                                    RoomListBanner.FullScreenIntentPermission ->
                                        state.fullScreenIntentPermissionsState.eventSink(FullScreenIntentPermissionsEvent.OpenSettings)
                                    RoomListBanner.BatteryOptimization ->
                                        state.batteryOptimizationState.eventSink(BatteryOptimizationEvent.RequestDisableOptimizations)
                                    RoomListBanner.NewNotificationSound,
                                    RoomListBanner.SwipeAvatar -> Unit
                                }
                            },
                            onDismissClick = {
                                when (displayedBanner) {
                                    RoomListBanner.SetUpRecovery,
                                    RoomListBanner.RecoveryKeyConfirmation -> eventSink(RoomListEvent.DismissBanner)
                                    RoomListBanner.FullScreenIntentPermission ->
                                        state.fullScreenIntentPermissionsState.eventSink(FullScreenIntentPermissionsEvent.Dismiss)
                                    RoomListBanner.BatteryOptimization -> state.batteryOptimizationState.eventSink(BatteryOptimizationEvent.Dismiss)
                                    RoomListBanner.NewNotificationSound -> eventSink(RoomListEvent.DismissNewNotificationSoundBanner)
                                    RoomListBanner.SwipeAvatar -> eventSink(RoomListEvent.DismissSwipeAvatarBanner)
                                }
                            },
                        )
                    }
                    // Omnia: a network that needs attention ("Instagram is logged out").
                    state.omniaStatusAlert?.let { alert ->
                        OmniaStatusBanner(
                            alert = alert,
                            onClick = { eventSink(RoomListEvent.OmniaStatusAlertClick) },
                            onDismiss = { eventSink(RoomListEvent.DismissOmniaStatusAlert(alert.key)) },
                        )
                    }
                    // Omnia: WhatsApp statuses, in the WhatsApp space; the menu's "Open chat" opens the status chat itself.
                    OmniaStoriesRow(state = state.omniaStories, onOpenChat = onRoomClick)
                    // Omnia: pinned chats as circles at the top, like Beeper. In the banner's item so the rooms keep their indexes.
                    OmniaPinnedChats(
                        chats = state.omniaPinned,
                        selected = omniaSelection.selected,
                        dragState = dragState.takeIf { omniaDragEnabled },
                        allowEmptyDropTarget = omniaAllowEmptyPinnedDrop,
                        onClick = {
                            if (omniaSelection.isActive && it.omniaCanSelect()) {
                                eventSink(RoomListEvent.OmniaSelection(OmniaChatSelectionEvent.Toggle(it.roomId)))
                            } else if (it.omniaFolder != null) {
                                val willExpand = !it.omniaFolder.isExpanded
                                eventSink(RoomListEvent.ToggleFolderExpanded(it.omniaFolder.id))
                                if (willExpand) scope.launch { lazyListState.animateScrollToItem(0) }
                            } else {
                                onRoomClick(it)
                            }
                        },
                        onLongClick = {
                            if (omniaSelection.isActive) {
                                if (it.omniaCanSelect()) eventSink(RoomListEvent.OmniaSelection(OmniaChatSelectionEvent.Toggle(it.roomId)))
                            } else if (it.omniaFolder != null) {
                                eventSink(RoomListEvent.ShowFolderMenu(it.omniaFolder.id))
                            } else {
                                eventSink(RoomListEvent.ShowContextMenu(it))
                            }
                        },
                    )
                }
            }
            // Note: do not use a key for the LazyColumn, or the scroll will not behave as expected if a room
            // is moved to the top of the list.
            itemsIndexed(
                items = state.summaries,
                contentType = { _, room -> room.contentType() },
            ) { index, room ->
                // Omnia: A–Z letter headers in the People list (drawn inside the first item of each letter group).
                if (omniaView == OmniaView.People) {
                    val letter = omniaPersonLetter(room.name)
                    val prevLetter = state.summaries.getOrNull(index - 1)?.let { omniaPersonLetter(it.name) }
                    if (letter != prevLetter) {
                        Text(
                            text = letter,
                            style = ElementTheme.typography.fontBodySmMedium,
                            color = ElementTheme.colors.textSecondary,
                            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = if (index == 0) 4.dp else 14.dp, bottom = 4.dp),
                        )
                    }
                }
                // Omnia: a header above the low priority chats, which sort last. Drawn in the chat's item so indexes don't move.
                if (room.isLowPriority && room.omniaFolderParentId == null &&
                    state.summaries.getOrNull(index - 1)?.let { it.isLowPriority && it.omniaFolderParentId == null } != true) {
                    Text(
                        text = stringResource(OmniaR.string.omnia_section_low_priority),
                        style = ElementTheme.typography.fontBodySmMedium,
                        color = ElementTheme.colors.textSecondary,
                        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp),
                    )
                }
                // Omnia: swipe a chat to mark it read or unread, or archive it.
                OmniaSwipeableRoomRow(room = room, eventSink = eventSink, swipeEnabled = !omniaSelection.isActive && !dragState.isDragging) {
                    RoomSummaryRow(
                        room = room,
                        hideInviteAvatars = hideInvitesAvatars,
                        isInviteSeen = room.displayType == RoomSummaryDisplayType.INVITE &&
                            state.seenRoomInvites.contains(room.roomId),
                        showUnreadCount = state.showUnreadCount,
                        showAllActivity = state.showAllActivity,
                        // Omnia: a folder expands/collapses in place on the chat list.
                        onClick = {
                            if (omniaSelection.isActive) {
                                // Omnia: while selecting, a tap toggles a chat; folders, invites and knocks do nothing.
                                if (it.omniaCanSelect()) eventSink(RoomListEvent.OmniaSelection(OmniaChatSelectionEvent.Toggle(it.roomId)))
                            } else if (it.omniaFolder != null) {
                                eventSink(RoomListEvent.ToggleFolderExpanded(it.omniaFolder.id))
                            } else {
                                onRoomClick(it)
                            }
                        },
                        eventSink = eventSink,
                        omniaSelecting = omniaSelection.isActive,
                        omniaSelected = room.roomId in omniaSelection.selected,
                        omniaDragState = dragState.takeIf { omniaDragEnabled },
                        omniaDragItems = if (omniaDragEnabled) {
                            { omniaDragItems(room, omniaSelection.selected, state.summaries + state.omniaPinned) }
                        } else {
                            null
                        },
                        onOmniaDrop = handleDrop.takeIf { omniaDragEnabled },
                    )
                }
                // Omnia: Beeper's hairline divider, starting where the chat's text starts; none in the clean layout.
                if (index != state.summaries.lastIndex && !omniaCleanLayout()) {
                    HorizontalDivider(modifier = Modifier.padding(start = if (room.omniaFolderParentId != null) 88.dp else 76.dp), thickness = 0.5.dp)
                }
            }
        }
        if (omniaDragEnabled) {
            OmniaDragGhost(dragState = dragState)
        }
    }
}

/**
 * Displays the [banner] at the top of the room list, and animates every change: when the banner is
 * dismissed, when it is replaced by another banner, and when a banner appears.
 * The size of the slot is animated, so that the items below it are not moved abruptly.
 *
 * @param banner the banner to display, or null if there is no banner to display.
 * @param modifier the modifier to apply to the slot.
 * @param content renders the given banner.
 */
@Composable
private fun RoomListBannerContainer(
    banner: RoomListBanner?,
    modifier: Modifier = Modifier,
    content: @Composable (RoomListBanner) -> Unit,
) {
    AnimatedContent(
        targetState = banner,
        // Fill the width so that only the height is animated
        modifier = modifier.fillMaxWidth(),
        transitionSpec = {
            fadeIn(tween(durationMillis = HALF_DURATION_MILLIS, delayMillis = HALF_DURATION_MILLIS)) togetherWith
                fadeOut(tween(durationMillis = HALF_DURATION_MILLIS)) using
                SizeTransform { _, _ -> tween(durationMillis = 2 * HALF_DURATION_MILLIS) }
        },
        contentAlignment = Alignment.Center,
        label = "RoomListBannerContainer",
    ) { targetBanner ->
        if (targetBanner != null) {
            content(targetBanner)
        }
    }
}

private const val HALF_DURATION_MILLIS = 150

@Composable
private fun RoomListBannerView(
    banner: RoomListBanner,
    onActionClick: () -> Unit,
    onDismissClick: () -> Unit,
) {
    when (banner) {
        RoomListBanner.SetUpRecovery -> SetUpRecoveryKeyBanner(
            onContinueClick = onActionClick,
            onDismissClick = onDismissClick,
        )
        RoomListBanner.RecoveryKeyConfirmation -> ConfirmRecoveryKeyBanner(
            onContinueClick = onActionClick,
            onDismissClick = onDismissClick,
        )
        RoomListBanner.FullScreenIntentPermission -> FullScreenIntentPermissionBanner(
            onActionClick = onActionClick,
            onDismissClick = onDismissClick,
        )
        RoomListBanner.BatteryOptimization -> BatteryOptimizationBanner(
            onActionClick = onActionClick,
            onDismissClick = onDismissClick,
        )
        RoomListBanner.NewNotificationSound -> NewNotificationSoundBanner(
            onDismissClick = onDismissClick,
        )
        RoomListBanner.SwipeAvatar -> SwipeAvatarBanner(
            onDismissClick = onDismissClick,
        )
    }
}

@Composable
private fun EmptyViewForFilterStates(
    selectedFilters: ImmutableList<RoomListFilter>,
    isSpaceFilterSelected: Boolean,
    modifier: Modifier = Modifier,
) {
    val emptyStateResources = RoomListFiltersEmptyStateResources.fromSelectedFilters(selectedFilters, isSpaceFilterSelected) ?: return
    EmptyScaffold(
        title = stringResource(emptyStateResources.title),
        subtitle = stringResource(emptyStateResources.subtitle),
        modifier = modifier,
        bottomPart = {
            // Keep a spacer so that the content is not too low on the screen
            Spacer(modifier = Modifier.height(32.dp))
        }
    )
}

@Composable
private fun EmptyScaffold(
    title: String?,
    subtitle: String,
    modifier: Modifier = Modifier,
    bottomPart: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier = modifier.padding(horizontal = 60.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        if (title != null) {
            Text(
                text = title,
                style = ElementTheme.typography.fontHeadingMdBold,
                color = ElementTheme.colors.textPrimary,
                textAlign = TextAlign.Center,
            )
            Spacer(modifier = Modifier.height(16.dp))
        }
        Text(
            text = subtitle,
            style = ElementTheme.typography.fontBodyLgRegular,
            color = ElementTheme.colors.textSecondary,
            textAlign = TextAlign.Center,
        )
        bottomPart()
    }
}

@PreviewsDayNight
@Composable
internal fun RoomListContentViewPreview(@PreviewParameter(RoomListContentStatePreviewParam::class) state: RoomListContentState) = ElementPreview {
    RoomListContentView(
        contentState = state,
        filtersState = aRoomListFiltersState(
            filterSelectionStates = RoomListFilter.entries.map {
                FilterSelectionState(
                    filter = it,
                    isSelected = true
                )
            }
        ),
        spaceFiltersState = anUnselectedSpaceFiltersState(),
        hideInvitesAvatars = false,
        eventSink = {},
        onSetUpRecoveryClick = {},
        onConfirmRecoveryKeyClick = {},
        onRoomClick = {},
        onCreateRoomClick = {},
        lazyListState = rememberLazyListState(),
        contentPadding = PaddingValues(0.dp),
    )
}
