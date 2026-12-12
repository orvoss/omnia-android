/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2023-2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.home.impl

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.plus
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.FabPosition
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberTopAppBarState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.features.home.impl.components.HomeTopBar
import io.element.android.features.home.impl.components.MultiAccountAnnouncementBottomSheet
import io.element.android.features.home.impl.components.RoomListContentView
import io.element.android.features.home.impl.components.RoomListMenuAction
import io.element.android.features.home.impl.filters.RoomListFiltersEvent
import io.element.android.features.home.impl.model.RoomListRoomSummary
import io.element.android.features.home.impl.omnia.LocalOmniaChatListTyping
import io.element.android.features.home.impl.omnia.OmniaAccountsEvent
import io.element.android.features.home.impl.omnia.OmniaAccountsSheet
import io.element.android.features.home.impl.omnia.OmniaBottomBar
import io.element.android.features.home.impl.omnia.OmniaBottomFade
import io.element.android.features.home.impl.omnia.OmniaChatSelectionEvent
import io.element.android.features.home.impl.omnia.OmniaChatSelectionTopBar
import io.element.android.features.home.impl.omnia.OmniaContactSheet
import io.element.android.features.home.impl.omnia.OmniaFolderSheets
import io.element.android.features.home.impl.omnia.OmniaFoldersEvent
import io.element.android.features.home.impl.omnia.OmniaHomeMenu
import io.element.android.features.home.impl.omnia.OmniaMatrixSpacesSheet
import io.element.android.features.home.impl.omnia.OmniaMergeReviewEvent
import io.element.android.features.home.impl.omnia.OmniaMergeReviewSheet
import io.element.android.features.home.impl.omnia.OmniaMergeSheet
import io.element.android.features.home.impl.omnia.OmniaNavigationBar
import io.element.android.features.home.impl.omnia.OmniaSpacesSheet
import io.element.android.features.home.impl.omnia.OmniaSpacesSheetMode
import io.element.android.features.home.impl.omnia.OmniaView
import io.element.android.features.home.impl.omnia.labelRes
import io.element.android.features.home.impl.omnia.rememberOmniaBarViews
import io.element.android.features.home.impl.roomlist.RoomListContextMenu
import io.element.android.features.home.impl.roomlist.RoomListDeclineInviteMenu
import io.element.android.features.home.impl.roomlist.RoomListEvent
import io.element.android.features.home.impl.roomlist.RoomListState
import io.element.android.features.home.impl.search.GlobalSearchEvent
import io.element.android.features.home.impl.search.GlobalSearchView
import io.element.android.features.home.impl.search.RoomListSearchView
import io.element.android.features.home.impl.spacefilters.SpaceFiltersEvent
import io.element.android.features.home.impl.spacefilters.SpaceFiltersState
import io.element.android.features.home.impl.spacefilters.SpaceFiltersView
import io.element.android.features.home.impl.spaces.HomeSpacesView
import io.element.android.libraries.androidutils.throttler.FirstThrottler
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.theme.components.Scaffold
import io.element.android.libraries.designsystem.utils.lazyColumnContentPadding
import io.element.android.libraries.designsystem.utils.scaffoldScrollableContentInsets
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarHost
import io.element.android.libraries.designsystem.utils.snackbar.rememberSnackbarHostState
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.omnia.omniaCleanLayout
import kotlinx.coroutines.launch

@Composable
fun HomeView(
    homeState: HomeState,
    onRoomClick: (RoomId, EventId?) -> Unit,
    onSettingsClick: () -> Unit,
    onAddAccountClick: () -> Unit,
    onSwitchToAccount: (SessionId) -> Unit,
    onSetUpRecoveryClick: () -> Unit,
    onConfirmRecoveryKeyClick: () -> Unit,
    onStartChatClick: () -> Unit,
    onCreateSpaceClick: () -> Unit,
    onRoomSettingsClick: (roomId: RoomId) -> Unit,
    onMenuActionClick: (RoomListMenuAction) -> Unit,
    onReportRoomClick: (roomId: RoomId) -> Unit,
    onDeclineInviteAndBlockUser: (roomSummary: RoomListRoomSummary) -> Unit,
    acceptDeclineInviteView: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    leaveRoomView: @Composable () -> Unit,
) {
    val state: RoomListState = homeState.roomListState
    val coroutineScope = rememberCoroutineScope()
    val firstThrottler = remember { FirstThrottler(300, coroutineScope) }
    Box(modifier) {
        if (state.contextMenu is RoomListState.ContextMenu.Shown) {
            RoomListContextMenu(
                contextMenu = state.contextMenu,
                canReportRoom = state.canReportRoom,
                eventSink = state.eventSink,
                onRoomSettingsClick = onRoomSettingsClick,
                onReportRoomClick = onReportRoomClick,
            )
        }
        // Omnia
        OmniaMergeSheet(state = state.omniaMergeState)
        OmniaMergeReviewSheet(state = state.omniaMergeState.review)
        OmniaContactSheet(state = state.omniaContact, onOpenRoom = { roomId -> onRoomClick(roomId, null) })
        OmniaFolderSheets(state = state.omniaFoldersState)
        OmniaAccountsSheet(state = state.omniaAccountsState, onOpenRoom = { roomId -> onRoomClick(roomId, null) })
        if (state.declineInviteMenu is RoomListState.DeclineInviteMenu.Shown) {
            RoomListDeclineInviteMenu(
                menu = state.declineInviteMenu,
                canReportRoom = state.canReportRoom,
                eventSink = state.eventSink,
                onDeclineAndBlockClick = onDeclineInviteAndBlockUser,
            )
        }

        if (homeState.showMultiAccountAnnouncement) {
            MultiAccountAnnouncementBottomSheet(
                onDismiss = { homeState.eventSink(HomeEvent.DismissMultiAccountAnnouncement) },
                onAddAccountClick = { if (firstThrottler.canHandle()) onAddAccountClick() },
            )
        }

        leaveRoomView()

        HomeScaffold(
            state = homeState,
            onSetUpRecoveryClick = onSetUpRecoveryClick,
            onConfirmRecoveryKeyClick = onConfirmRecoveryKeyClick,
            onRoomClick = { roomId -> if (firstThrottler.canHandle()) onRoomClick(roomId, null) },
            onOpenSettings = { if (firstThrottler.canHandle()) onSettingsClick() },
            onStartChatClick = { if (firstThrottler.canHandle()) onStartChatClick() },
            onCreateSpaceClick = { if (firstThrottler.canHandle()) onCreateSpaceClick() },
            onMenuActionClick = onMenuActionClick,
            onSwitchToAccount = onSwitchToAccount,
        )

        if (state.globalSearchState.isEnabled) {
            GlobalSearchView(
                state = state.globalSearchState,
                onSelectSearchResult = { roomId, eventId -> if (firstThrottler.canHandle()) onRoomClick(roomId, eventId) },
                modifier = Modifier
                    .fillMaxSize()
                    .background(ElementTheme.colors.bgCanvasDefault),
            )
        } else {
            // This overlaid view will only be visible when state.displaySearchResults is true
            RoomListSearchView(
                state = state.searchState,
                eventSink = state.eventSink,
                hideInvitesAvatars = state.hideInvitesAvatars,
                onRoomClick = { roomId -> if (firstThrottler.canHandle()) onRoomClick(roomId, null) },
                modifier = Modifier
                    .fillMaxSize()
                    .background(ElementTheme.colors.bgCanvasDefault)
            )
        }

        acceptDeclineInviteView()
    }
}

@Composable
private fun HomeScaffold(
    state: HomeState,
    onSetUpRecoveryClick: () -> Unit,
    onConfirmRecoveryKeyClick: () -> Unit,
    onRoomClick: (RoomId) -> Unit,
    onOpenSettings: () -> Unit,
    onStartChatClick: () -> Unit,
    onCreateSpaceClick: () -> Unit,
    onMenuActionClick: (RoomListMenuAction) -> Unit,
    onSwitchToAccount: (SessionId) -> Unit,
    modifier: Modifier = Modifier,
) {
    fun onRoomClick(room: RoomListRoomSummary) {
        onRoomClick(room.roomId)
    }

    val appBarState = rememberTopAppBarState()
    val scrollBehavior = TopAppBarDefaults.enterAlwaysScrollBehavior(appBarState)
    val snackbarHostState = rememberSnackbarHostState(snackbarMessage = state.snackbarMessage)
    val roomListState: RoomListState = state.roomListState

    BackHandler(enabled = state.isBackHandlerEnabled) {
        if (state.currentHomeNavigationBarItem != HomeNavigationBarItem.Chats) {
            state.eventSink(HomeEvent.SelectHomeNavigationBarItem(HomeNavigationBarItem.Chats))
        } else {
            val spaceFiltersState = state.roomListState.spaceFiltersState
            if (spaceFiltersState is SpaceFiltersState.Selected) {
                spaceFiltersState.eventSink(SpaceFiltersEvent.Selected.ClearSelection)
            }
        }
    }

    // Omnia: back stops selecting chats (declared after the others, so it takes priority).
    BackHandler(enabled = state.roomListState.omniaSelection.isActive) {
        state.roomListState.omniaSelection.eventSink(OmniaChatSelectionEvent.Exit)
    }

    val roomsLazyListState = rememberLazyListState()
    val spacesLazyListState = rememberLazyListState()
    // Omnia: the filter chips show when the bottom bar's filter button is on, like Beeper's.
    var omniaShowFilters by rememberSaveable { mutableStateOf(false) }
    val omniaToggleSearch = {
        if (roomListState.globalSearchState.isEnabled) {
            roomListState.globalSearchState.eventSink(GlobalSearchEvent.ToggleSearchVisibility)
        } else {
            roomListState.eventSink(RoomListEvent.ToggleSearchResults)
        }
    }

    // Omnia: Beeper's Spaces sheet, from the bottom bar's Spaces button (or a long press on the bar, to edit it).
    val omniaBarViews = rememberOmniaBarViews(roomListState.omniaBottomBarLayout)
    val omniaClean = omniaCleanLayout()
    var omniaSpacesSheet by rememberSaveable { mutableStateOf<OmniaSpacesSheetMode?>(null) }
    val omniaShowView = { view: OmniaView ->
        roomListState.omniaFoldersState.eventSink(OmniaFoldersEvent.ShowView(view))
        if (state.currentHomeNavigationBarItem != HomeNavigationBarItem.Chats) {
            state.eventSink(HomeEvent.SelectHomeNavigationBarItem(HomeNavigationBarItem.Chats))
        }
    }
    omniaSpacesSheet?.let { mode ->
        val filtersState = roomListState.filtersState
        OmniaSpacesSheet(
            selectedView = roomListState.omniaFoldersState.view,
            selectedNetwork = filtersState.selectedNetwork,
            networks = filtersState.networks,
            barViews = omniaBarViews,
            startEditing = mode == OmniaSpacesSheetMode.Edit,
            onViewClick = { view ->
                omniaSpacesSheet = null
                filtersState.selectedNetwork?.let { filtersState.eventSink(RoomListFiltersEvent.ToggleNetwork(it)) }
                omniaShowView(view)
            },
            onNetworkClick = { network ->
                omniaSpacesSheet = null
                if (filtersState.selectedNetwork != network) filtersState.eventSink(RoomListFiltersEvent.ToggleNetwork(network))
                omniaShowView(OmniaView.Inbox)
            },
            onDismiss = { omniaSpacesSheet = null },
        )
    }
    // Omnia: Matrix spaces have their own sheet, from the title's menu, instead of the Spaces sheet.
    var omniaMatrixSpacesSheet by rememberSaveable { mutableStateOf(false) }
    if (omniaMatrixSpacesSheet) {
        OmniaMatrixSpacesSheet(
            spaces = state.homeSpacesState.spaceRooms,
            onSpaceClick = { spaceId ->
                omniaMatrixSpacesSheet = false
                onRoomClick(spaceId)
            },
            onNewSpaceClick = {
                omniaMatrixSpacesSheet = false
                onCreateSpaceClick()
            },
            onDismiss = { omniaMatrixSpacesSheet = false },
        )
    }

    Scaffold(
        modifier = modifier,
        topBar = {
            // Omnia: while chats are selected, the selection bar takes the top bar's place.
            if (roomListState.omniaSelection.isActive) {
                OmniaChatSelectionTopBar(state = roomListState.omniaSelection, scrollBehavior = scrollBehavior)
            } else {
                HomeTopBar(
                    selectedNavigationItem = state.currentHomeNavigationBarItem,
                    currentUserAndNeighbors = state.currentUserAndNeighbors,
                    showAvatarIndicator = state.showAvatarIndicator,
                    areSearchResultsDisplayed = if (roomListState.globalSearchState.isEnabled) {
                        roomListState.globalSearchState.isSearchActive
                    } else {
                        roomListState.searchState.isSearchActive
                    },
                    onToggleSearch = {
                        if (roomListState.globalSearchState.isEnabled) {
                            roomListState.globalSearchState.eventSink(GlobalSearchEvent.ToggleSearchVisibility)
                        } else {
                            roomListState.eventSink(RoomListEvent.ToggleSearchResults)
                        }
                    },
                    onMenuActionClick = onMenuActionClick,
                    onOpenSettings = onOpenSettings,
                    onAccountSwitch = { sessionId ->
                        // The user has switched account by swiping their avatar, so they know the gesture.
                        state.eventSink(HomeEvent.DismissSwipeAvatarAnnouncement)
                        onSwitchToAccount(sessionId)
                    },
                    scrollBehavior = scrollBehavior,
                    displayFilters = state.displayRoomListFilters && omniaShowFilters,
                    filtersState = roomListState.filtersState,
                    spaceFiltersState = roomListState.spaceFiltersState,
                    canReportBug = state.canReportBug,
                    onOmniaAccountsClick = { roomListState.omniaAccountsState.eventSink(OmniaAccountsEvent.Show) },
                    omniaMenu = OmniaHomeMenu(
                        onInbox = { omniaShowView(OmniaView.Inbox) },
                        onArchive = { omniaShowView(OmniaView.Archive) },
                        onAccounts = { roomListState.omniaAccountsState.eventSink(OmniaAccountsEvent.Show) },
                        onSettings = onOpenSettings,
                        onCompose = onStartChatClick,
                        nsfwMode = roomListState.omniaNsfwMode,
                        onToggleNsfwMode = { roomListState.eventSink(RoomListEvent.OmniaToggleNsfwMode) },
                        onMatrixSpaces = { omniaMatrixSpacesSheet = true },
                        onFindMerges = { roomListState.omniaMergeState.review.eventSink(OmniaMergeReviewEvent.Open) },
                        health = roomListState.omniaHealth,
                        filtersShown = omniaShowFilters,
                        onToggleFilters = { omniaShowFilters = !omniaShowFilters },
                        onHidden = { omniaShowView(OmniaView.Hidden) },
                        networks = roomListState.filtersState.networks,
                        selectedNetwork = roomListState.filtersState.selectedNetwork,
                        onSelectNetwork = { network ->
                            val filtersState = roomListState.filtersState
                            if (network == null) {
                                filtersState.selectedNetwork?.let { filtersState.eventSink(RoomListFiltersEvent.ToggleNetwork(it)) }
                            } else {
                                if (filtersState.selectedNetwork != network) filtersState.eventSink(RoomListFiltersEvent.ToggleNetwork(network))
                                omniaShowView(OmniaView.Inbox)
                            }
                        },
                    ),
                    omniaTitle = roomListState.filtersState.selectedNetwork
                        ?.takeIf { roomListState.omniaFoldersState.view == OmniaView.Inbox }
                        ?.displayName
                        ?: stringResource(roomListState.omniaFoldersState.view.labelRes),
                )
            }
        },
        bottomBar = {
            // Omnia: the clean layout's flat navigation bar, every list named (search and filters are at the top). Hidden while selecting.
            if (omniaClean && !roomListState.omniaSelection.isActive) {
                val coroutineScope = rememberCoroutineScope()
                val foldersState = roomListState.omniaFoldersState
                val onChats = state.currentHomeNavigationBarItem == HomeNavigationBarItem.Chats
                OmniaNavigationBar(
                    barViews = omniaBarViews.views,
                    selectedView = foldersState.view.takeIf { onChats },
                    inboxUnreadCount = roomListState.omniaUnreadCount ?: 0,
                    onViewClick = { view ->
                        if (onChats && view == foldersState.view && foldersState.openFolder == null) {
                            coroutineScope.launch {
                                scrollBehavior.state.heightOffset = 0f
                                roomsLazyListState.animateScrollToItem(0)
                            }
                        } else {
                            omniaShowView(view)
                        }
                    },
                    onSpacesClick = { omniaSpacesSheet = OmniaSpacesSheetMode.Browse },
                    onEditClick = { omniaSpacesSheet = OmniaSpacesSheetMode.Edit },
                )
            }
        },
        floatingActionButton = {
            if (!omniaClean && !roomListState.omniaSelection.isActive) {
                val coroutineScope = rememberCoroutineScope()
                // Omnia: Beeper's bottom bar (the user picks its lists) instead of Element's Chats/Spaces tabs.
                val foldersState = roomListState.omniaFoldersState
                val onChats = state.currentHomeNavigationBarItem == HomeNavigationBarItem.Chats
                OmniaBottomBar(
                    // The Scaffold uses top-only insets so the scrollable content can go edge-to-edge behind the
                    // navigation bar, so the floating toolbar has to apply the bottom inset itself to avoid overlapping it.
                    modifier = Modifier.windowInsetsPadding(WindowInsets.navigationBars),
                    barViews = omniaBarViews.views,
                    selectedView = foldersState.view.takeIf { onChats },
                    filtersShown = omniaShowFilters,
                    onFilterClick = { omniaShowFilters = !omniaShowFilters },
                    onViewClick = { view ->
                        if (onChats && view == foldersState.view && foldersState.openFolder == null) {
                            // scroll to top if selecting the same item
                            coroutineScope.launch {
                                if (roomsLazyListState.firstVisibleItemIndex > 10) {
                                    roomsLazyListState.scrollToItem(10)
                                }
                                // Also reset the scrollBehavior height offset as it's not triggered by programmatic scrolls
                                scrollBehavior.state.heightOffset = 0f
                                roomsLazyListState.animateScrollToItem(0)
                            }
                        } else {
                            omniaShowView(view)
                        }
                    },
                    onSpacesClick = { omniaSpacesSheet = OmniaSpacesSheetMode.Browse },
                    onEditClick = { omniaSpacesSheet = OmniaSpacesSheetMode.Edit },
                    onSearchClick = omniaToggleSearch,
                )
            }
        },
        floatingActionButtonPosition = FabPosition.Center,
        contentWindowInsets = scaffoldScrollableContentInsets,
        content = { padding ->
            val outerPadding = PaddingValues(
                start = padding.calculateStartPadding(LocalLayoutDirection.current),
                end = padding.calculateEndPadding(LocalLayoutDirection.current),
                // Remove these two lines once https://issuetracker.google.com/issues/436432313 has been fixed
                bottom = padding.calculateBottomPadding(),
                top = padding.calculateTopPadding()
            )
            val contentPadding = PaddingValues(
                // Omnia: room under Beeper's floating bar; the clean layout's bar takes its own space.
                bottom = if (omniaClean) 16.dp else 96.dp,
            )
            // The nested scroll connection is set on the content and not on the Scaffold, else the top bar would
            // consume the scroll events of its own content.
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .nestedScroll(scrollBehavior.nestedScrollConnection)
            ) {
                when (state.currentHomeNavigationBarItem) {
                    HomeNavigationBarItem.Chats -> CompositionLocalProvider(LocalOmniaChatListTyping provides roomListState.omniaTyping) {
                        RoomListContentView(
                            contentState = roomListState.contentState,
                            filtersState = roomListState.filtersState,
                            spaceFiltersState = roomListState.spaceFiltersState,
                            lazyListState = roomsLazyListState,
                            hideInvitesAvatars = roomListState.hideInvitesAvatars,
                            eventSink = roomListState.eventSink,
                            onSetUpRecoveryClick = onSetUpRecoveryClick,
                            onConfirmRecoveryKeyClick = onConfirmRecoveryKeyClick,
                            onRoomClick = ::onRoomClick,
                            onCreateRoomClick = onStartChatClick,
                            contentPadding = lazyColumnContentPadding + contentPadding,
                            modifier = Modifier
                                .padding(outerPadding)
                                .consumeWindowInsets(outerPadding),
                            // Omnia
                            omniaOpenFolder = roomListState.omniaFoldersState.openFolder,
                            omniaRefreshing = roomListState.omniaRefreshing,
                            omniaView = roomListState.omniaFoldersState.view,
                            omniaSelection = roomListState.omniaSelection,
                        )
                        SpaceFiltersView(roomListState.spaceFiltersState)
                    }
                    HomeNavigationBarItem.Spaces -> {
                        HomeSpacesView(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(outerPadding)
                                .consumeWindowInsets(outerPadding),
                            contentPadding = lazyColumnContentPadding + contentPadding,
                            state = state.homeSpacesState,
                            lazyListState = spacesLazyListState,
                            onSpaceClick = { spaceId ->
                                onRoomClick(spaceId)
                            },
                            onCreateSpaceClick = onCreateSpaceClick,
                            // TODO use actual callbacks for this
                            onExploreClick = {},
                        )
                    }
                }
                // Omnia: the list fades out behind the floating bottom bar.
                if (!omniaClean) {
                    OmniaBottomFade(modifier = Modifier.align(Alignment.BottomCenter))
                }
            }
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    )
}

internal fun RoomListRoomSummary.contentType() = displayType.ordinal

@PreviewsDayNight
@Composable
internal fun HomeViewPreview(@PreviewParameter(HomeStatePreviewParam::class) state: HomeState) = ElementPreview {
    HomeView(
        homeState = state,
        onRoomClick = { _, _ -> },
        onSettingsClick = {},
        onAddAccountClick = {},
        onSwitchToAccount = {},
        onSetUpRecoveryClick = {},
        onConfirmRecoveryKeyClick = {},
        onStartChatClick = {},
        onCreateSpaceClick = {},
        onRoomSettingsClick = {},
        onReportRoomClick = {},
        onMenuActionClick = {},
        onDeclineInviteAndBlockUser = {},
        acceptDeclineInviteView = {},
        leaveRoomView = {}
    )
}

@Preview
@Composable
internal fun HomeViewA11yPreview() = ElementPreview {
    HomeView(
        homeState = aHomeState(),
        onRoomClick = { _, _ -> },
        onSettingsClick = {},
        onAddAccountClick = {},
        onSwitchToAccount = {},
        onSetUpRecoveryClick = {},
        onConfirmRecoveryKeyClick = {},
        onStartChatClick = {},
        onCreateSpaceClick = {},
        onRoomSettingsClick = {},
        onReportRoomClick = {},
        onMenuActionClick = {},
        onDeclineInviteAndBlockUser = {},
        acceptDeclineInviteView = {},
        leaveRoomView = {}
    )
}
