/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2023-2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.home.impl.roomlist

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import dev.zacsweers.metro.Inject
import im.vector.app.features.analytics.plan.Interaction
import io.element.android.features.announcement.api.Announcement
import io.element.android.features.announcement.api.AnnouncementService
import io.element.android.features.home.impl.datasource.RoomListDataSource
import io.element.android.features.home.impl.filters.RoomListFiltersState
import io.element.android.features.home.impl.filters.into
import io.element.android.features.home.impl.omnia.OmniaAccountsEvent
import io.element.android.features.home.impl.omnia.OmniaAccountsPresenter
import io.element.android.features.home.impl.omnia.OmniaArchive
import io.element.android.features.home.impl.omnia.OmniaChatSelectionEvent
import io.element.android.features.home.impl.omnia.OmniaChatSelectionPresenter
import io.element.android.features.home.impl.omnia.OmniaContactEvent
import io.element.android.features.home.impl.omnia.OmniaContactPresenter
import io.element.android.features.home.impl.omnia.OmniaFoldersEvent
import io.element.android.features.home.impl.omnia.OmniaFoldersPresenter
import io.element.android.features.home.impl.omnia.OmniaFoldersState
import io.element.android.features.home.impl.omnia.OmniaLiveSync
import io.element.android.features.home.impl.omnia.OmniaMergeEvent
import io.element.android.features.home.impl.omnia.OmniaMergePresenter
import io.element.android.features.home.impl.omnia.OmniaStatusAlert
import io.element.android.features.home.impl.omnia.OmniaStoriesPresenter
import io.element.android.features.home.impl.omnia.mergeCandidates
import io.element.android.features.home.impl.omnia.withChatOverride
import io.element.android.features.home.impl.search.GlobalSearchState
import io.element.android.features.home.impl.search.RoomListSearchEvent
import io.element.android.features.home.impl.search.RoomListSearchState
import io.element.android.features.home.impl.spacefilters.SpaceFiltersState
import io.element.android.features.home.impl.spacefilters.into
import io.element.android.features.home.impl.spacefilters.selectedFilter
import io.element.android.features.invite.api.SeenInvitesStore
import io.element.android.features.invite.api.acceptdecline.AcceptDeclineInviteEvent.AcceptInvite
import io.element.android.features.invite.api.acceptdecline.AcceptDeclineInviteEvent.DeclineInvite
import io.element.android.features.invite.api.acceptdecline.AcceptDeclineInviteState
import io.element.android.features.leaveroom.api.LeaveRoomEvent
import io.element.android.features.leaveroom.api.LeaveRoomState
import io.element.android.features.preferences.impl.tasks.MarkRoomAsRead
import io.element.android.libraries.architecture.AsyncData
import io.element.android.libraries.architecture.Presenter
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.featureflag.api.FeatureFlagService
import io.element.android.libraries.featureflag.api.FeatureFlags
import io.element.android.libraries.featureflag.api.ShowAllActivityInRoomListFeature
import io.element.android.libraries.fullscreenintent.api.FullScreenIntentPermissionsState
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.encryption.RecoveryState
import io.element.android.libraries.matrix.api.room.RoomNotificationMode
import io.element.android.libraries.matrix.api.roomlist.RoomList
import io.element.android.libraries.matrix.api.roomlist.RoomListFilter
import io.element.android.libraries.matrix.api.sync.SyncState
import io.element.android.libraries.matrix.ui.safety.rememberHideInvitesAvatar
import io.element.android.libraries.omnia.OmniaChatOverrides
import io.element.android.libraries.omnia.OmniaFolders
import io.element.android.libraries.omnia.OmniaHealth
import io.element.android.libraries.omnia.OmniaHidden
import io.element.android.libraries.omnia.OmniaLinkState
import io.element.android.libraries.omnia.OmniaMergedChats
import io.element.android.libraries.omnia.OmniaMutedUntil
import io.element.android.libraries.omnia.OmniaReminders
import io.element.android.libraries.omnia.OmniaServiceStatus
import io.element.android.libraries.omnia.omniaNsfwMode
import io.element.android.libraries.omnia.toggleOmniaNsfwMode
import io.element.android.libraries.push.api.battery.BatteryOptimizationState
import io.element.android.libraries.sessionstorage.api.SessionStore
import io.element.android.services.analytics.api.AnalyticsService
import io.element.android.services.analytics.api.watchers.AnalyticsColdStartWatcher
import io.element.android.services.analyticsproviders.api.trackers.captureInteraction
import kotlinx.collections.immutable.toImmutableList
import kotlinx.collections.immutable.toImmutableSet
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.launch
import timber.log.Timber

@Inject
class RoomListPresenter(
    private val client: MatrixClient,
    private val leaveRoomPresenter: Presenter<LeaveRoomState>,
    private val roomListDataSource: RoomListDataSource,
    private val filtersPresenter: Presenter<RoomListFiltersState>,
    private val searchPresenter: Presenter<RoomListSearchState>,
    private val analyticsService: AnalyticsService,
    private val acceptDeclineInvitePresenter: Presenter<AcceptDeclineInviteState>,
    private val fullScreenIntentPermissionsPresenter: Presenter<FullScreenIntentPermissionsState>,
    private val batteryOptimizationPresenter: Presenter<BatteryOptimizationState>,
    private val markRoomAsRead: MarkRoomAsRead,
    private val seenInvitesStore: SeenInvitesStore,
    private val announcementService: AnnouncementService,
    private val coldStartWatcher: AnalyticsColdStartWatcher,
    private val spaceFiltersPresenter: Presenter<SpaceFiltersState>,
    private val globalSearchPresenter: Presenter<GlobalSearchState>,
    private val featureFlagService: FeatureFlagService,
    private val sessionStore: SessionStore,
    // Omnia
    private val omniaArchive: OmniaArchive,
    private val omniaMergedChats: OmniaMergedChats,
    private val omniaMergePresenter: OmniaMergePresenter,
    private val omniaFolders: OmniaFolders,
    private val omniaFoldersPresenter: OmniaFoldersPresenter,
    private val omniaHidden: OmniaHidden,
    private val omniaChatOverrides: OmniaChatOverrides,
    private val omniaReminders: OmniaReminders,
    private val omniaMutedUntil: OmniaMutedUntil,
    private val omniaAccountsPresenter: OmniaAccountsPresenter,
    private val omniaServiceStatus: OmniaServiceStatus,
    // Started by being created: keeps Omnia's account data in step with other clients.
    private val omniaLiveSync: OmniaLiveSync,
    private val omniaStoriesPresenter: OmniaStoriesPresenter,
    private val omniaChatSelectionPresenter: OmniaChatSelectionPresenter,
    private val omniaContactPresenter: OmniaContactPresenter,
) : Presenter<RoomListState> {
    private val encryptionService = client.encryptionService

    @Composable
    override fun present(): RoomListState {
        val coroutineScope = rememberCoroutineScope()
        val leaveRoomState = leaveRoomPresenter.present()
        val filtersState = filtersPresenter.present()
        val searchState = searchPresenter.present()
        val spaceFiltersState = spaceFiltersPresenter.present()
        val acceptDeclineInviteState = acceptDeclineInvitePresenter.present()
        val globalSearchState = globalSearchPresenter.present()
        val omniaMergeState = omniaMergePresenter.present()
        // Omnia: "Mark as read" on a folder marks all its chats' rooms read, as the chat menu does.
        val omniaFoldersState = omniaFoldersPresenter.present().let { folders ->
            folders.copy(
                eventSink = { event ->
                    if (event is OmniaFoldersEvent.MarkAsRead) {
                        folders.eventSink(OmniaFoldersEvent.HideMenu)
                        folders.folders.firstOrNull { it.id == event.folderId }?.rooms.orEmpty()
                            .flatMap { roomId -> omniaMergedChats.roomsMergedWith(roomId).ifEmpty { listOf(roomId) } }
                            .distinct()
                            .forEach { coroutineScope.markAsRead(it) }
                    } else {
                        folders.eventSink(event)
                    }
                }
            )
        }
        val omniaAccountsState = omniaAccountsPresenter.present()
        val omniaUnreadCount by roomListDataSource.omnia.unreadCount.collectAsState()
        val omniaTyping by roomListDataSource.omnia.typing.collectAsState()
        val omniaHealth = omniaHealth()

        LaunchedEffect(Unit) {
            roomListDataSource.launchIn(this)
        }

        var securityBannerDismissed by rememberSaveable { mutableStateOf(false) }
        // Omnia: status banners dismissed this session (until the network's state changes).
        var omniaDismissedAlerts by remember { mutableStateOf(emptySet<String>()) }
        var omniaRefreshing by remember { mutableStateOf(false) }
        // Omnia: set below, once the chats on screen are known; the selection's actions are this presenter's own events.
        val omniaSelectionSink = remember { OmniaSelectionSink() }
        val omniaContactSink = remember { OmniaContactSink() }
        val omniaHiddenItems by omniaHidden.hidden.collectAsState()
        val showNewNotificationSoundBanner by remember {
            announcementService.announcementsToShowFlow().map { announcements ->
                announcements.contains(Announcement.NewNotificationSound)
            }
        }.collectAsState(false)
        val showSwipeAvatarBanner by remember {
            combine(
                announcementService.announcementsToShowFlow(),
                sessionStore.sessionsFlow(),
            ) { announcements, sessions ->
                // The swipe gesture on the avatar is only available when there are several accounts
                sessions.size >= 2 && announcements.contains(Announcement.SwipeAvatarToSwitchAccount)
            }
        }.collectAsState(false)

        // Avatar indicator
        val hideInvitesAvatar by client.rememberHideInvitesAvatar()
        val omniaNsfwMode = client.mediaPreviewService.omniaNsfwMode()

        val contextMenu = remember { mutableStateOf<RoomListState.ContextMenu>(RoomListState.ContextMenu.Hidden) }
        val declineInviteMenu = remember { mutableStateOf<RoomListState.DeclineInviteMenu>(RoomListState.DeclineInviteMenu.Hidden) }

        val showAllActivity by produceState(initialValue = false) {
            featureFlagService.isFeatureEnabledFlow(ShowAllActivityInRoomListFeature).collect { value = it }
        }

        fun handleEvent(event: RoomListEvent) {
            when (event) {
                is RoomListEvent.UpdateVisibleRange -> coroutineScope.launch {
                    roomListDataSource.updateVisibleRange(event.range)
                }
                RoomListEvent.DismissRequestVerificationPrompt -> securityBannerDismissed = true
                RoomListEvent.DismissBanner -> securityBannerDismissed = true
                RoomListEvent.OmniaStatusAlertClick -> {
                    val alert = OmniaStatusAlert.from(omniaServiceStatus.status.value, omniaDismissedAlerts)
                    omniaAccountsState.eventSink(
                        when {
                            alert == null -> OmniaAccountsEvent.Show
                            alert.health.state == OmniaLinkState.NeedsLogin -> OmniaAccountsEvent.LogIn(alert.network)
                            else -> OmniaAccountsEvent.ShowNetwork(alert.network)
                        }
                    )
                }
                RoomListEvent.OmniaToggleNsfwMode -> coroutineScope.launch {
                    client.mediaPreviewService.toggleOmniaNsfwMode().onFailure { Timber.w(it, "Omnia: couldn't toggle NSFW mode") }
                }
                RoomListEvent.OmniaRefresh -> if (!omniaRefreshing) {
                    omniaRefreshing = true
                    coroutineScope.launch {
                        runCatchingExceptions { omniaLiveSync.forceSync() }.onFailure { Timber.w(it, "Omnia: refresh failed") }
                        omniaRefreshing = false
                    }
                }
                is RoomListEvent.DismissOmniaStatusAlert -> omniaDismissedAlerts = omniaDismissedAlerts + event.key
                RoomListEvent.DismissNewNotificationSoundBanner -> coroutineScope.launch {
                    announcementService.onAnnouncementDismissed(Announcement.NewNotificationSound)
                }
                RoomListEvent.DismissSwipeAvatarBanner -> coroutineScope.launch {
                    announcementService.onAnnouncementDismissed(Announcement.SwipeAvatarToSwitchAccount)
                }
                RoomListEvent.ToggleSearchResults -> searchState.eventSink(RoomListSearchEvent.ToggleSearchVisibility)
                is RoomListEvent.ShowContextMenu -> {
                    coroutineScope.showContextMenu(event, contextMenu)
                }
                is RoomListEvent.HideContextMenu -> {
                    contextMenu.value = RoomListState.ContextMenu.Hidden
                }
                is RoomListEvent.LeaveRoom -> {
                    leaveRoomState.eventSink(LeaveRoomEvent.LeaveRoom(event.roomId, needsConfirmation = event.needsConfirmation))
                }
                is RoomListEvent.SetRoomIsFavorite -> coroutineScope.setRoomIsFavorite(event.roomId, event.isFavorite)
                // Omnia
                is RoomListEvent.SetRoomIsLowPriority -> coroutineScope.launch {
                    // Every room of a merged chat, as the chat list shows its main room's tags.
                    omniaMergedChats.roomsMergedWith(event.roomId).ifEmpty { listOf(event.roomId) }.forEach { roomId ->
                        client.getRoom(roomId)?.use { room -> room.setIsLowPriority(event.isLowPriority) }
                    }
                }
                is RoomListEvent.SetRoomIsArchived -> coroutineScope.launch {
                    omniaArchive.setArchived(event.roomId, event.isArchived)
                }
                is RoomListEvent.MergeChat -> omniaMergeState.eventSink(OmniaMergeEvent.Open(event.roomId))
                is RoomListEvent.MergeChatWith -> coroutineScope.launch {
                    omniaMergedChats.merge(event.roomId, event.otherRoomId).onFailure { Timber.e(it, "Could not merge chats") }
                }
                is RoomListEvent.OmniaMergePerson -> coroutineScope.launch {
                    omniaMergedChats.mergeAll(event.roomIds).onFailure { Timber.e(it, "Could not merge the person's chats") }
                }
                is RoomListEvent.UnmergeChat -> coroutineScope.launch {
                    omniaMergedChats.unmerge(event.roomId)
                }
                // Omnia: marking a merged chat as read marks all its rooms.
                is RoomListEvent.MarkAsRead -> omniaMergedChats.roomsMergedWith(event.roomId).ifEmpty { listOf(event.roomId) }.forEach {
                    coroutineScope.markAsRead(it)
                }
                is RoomListEvent.MarkAsUnread -> coroutineScope.markAsUnread(event.roomId)
                // Omnia: folders.
                // Omnia: multi-select on the chat list.
                is RoomListEvent.OmniaSelectChat -> omniaSelectionSink.send(OmniaChatSelectionEvent.Enter(event.roomId))
                is RoomListEvent.OmniaSelection -> omniaSelectionSink.send(event.event)
                is RoomListEvent.OmniaContact -> omniaContactSink.target(event.event)
                is RoomListEvent.OmniaMoveToFolder -> event.roomIds.firstOrNull()?.let { first ->
                    omniaFoldersState.eventSink(OmniaFoldersEvent.ShowPicker(OmniaFoldersState.Chat(first, name = null, more = event.roomIds.drop(1))))
                }
                is RoomListEvent.OmniaBatchArchive -> coroutineScope.launch {
                    omniaArchive.setArchivedAll(event.roomIds, event.isArchived)
                        .onFailure { Timber.e(it, "Could not update archive for selected chats") }
                }
                is RoomListEvent.OmniaBatchHide -> omniaFoldersState.eventSink(OmniaFoldersEvent.SetChatsHidden(event.roomIds, event.isHidden))
                is RoomListEvent.OmniaBatchMute -> coroutineScope.launch {
                    val rooms = event.roomIds.flatMap { omniaMergedChats.roomsMergedWith(it).ifEmpty { listOf(it) } }.distinct()
                    omniaMutedUntil.mute(rooms, event.duration.until())
                        .onFailure { Timber.e(it, "Could not mute the selected chats") }
                }
                is RoomListEvent.OmniaBatchUnmute -> coroutineScope.launch {
                    val rooms = event.roomIds.flatMap { omniaMergedChats.roomsMergedWith(it).ifEmpty { listOf(it) } }.distinct()
                    omniaMutedUntil.unmute(rooms)
                        .onFailure { Timber.e(it, "Could not unmute the selected chats") }
                }
                is RoomListEvent.OmniaBatchSnooze -> coroutineScope.launch {
                    omniaReminders.setAll(event.chats, event.at, snooze = true)
                        .onFailure { Timber.e(it, "Could not snooze the selected chats") }
                }
                is RoomListEvent.AddToFolder -> omniaFoldersState.eventSink(
                    OmniaFoldersEvent.ShowPicker(OmniaFoldersState.Chat(event.roomId, event.roomName))
                )
                // Omnia: muting a merged chat mutes all its rooms, as the chat list shows the main room's.
                is RoomListEvent.MuteChat -> coroutineScope.launch {
                    omniaMutedUntil.mute(omniaMergedChats.roomsMergedWith(event.roomId).ifEmpty { listOf(event.roomId) }, event.duration.until())
                        .onFailure { Timber.e(it, "Could not mute the chat") }
                }
                is RoomListEvent.UnmuteChat -> coroutineScope.launch {
                    omniaMutedUntil.unmute(omniaMergedChats.roomsMergedWith(event.roomId).ifEmpty { listOf(event.roomId) })
                        .onFailure { Timber.e(it, "Could not unmute the chat") }
                }
                is RoomListEvent.SetReminder -> coroutineScope.launch {
                    omniaReminders.set(event.roomId, event.roomName, event.at, snooze = event.snooze)
                }
                // Omnia: the chat's own name and photo.
                is RoomListEvent.SetChatName -> coroutineScope.launch {
                    omniaChatOverrides.setName(event.roomId, event.name).onFailure { Timber.e(it, "Could not set the chat's name") }
                }
                is RoomListEvent.SetChatPhoto -> coroutineScope.launch {
                    val result = if (event.jpeg == null) {
                        omniaChatOverrides.setAvatar(event.roomId, null)
                    } else {
                        omniaChatOverrides.uploadAvatar(event.roomId, "image/jpeg", event.jpeg)
                    }
                    result.onFailure { Timber.e(it, "Could not set the chat's photo") }
                }
                is RoomListEvent.SetChatHidden -> omniaFoldersState.eventSink(OmniaFoldersEvent.SetChatHidden(event.roomId, event.isHidden))
                is RoomListEvent.RemoveFromFolder -> omniaFoldersState.eventSink(OmniaFoldersEvent.RemoveFromFolder(event.roomId))
                is RoomListEvent.OpenFolder -> omniaFoldersState.eventSink(OmniaFoldersEvent.Open(event.folderId))
                RoomListEvent.CloseFolder -> omniaFoldersState.eventSink(OmniaFoldersEvent.Close)
                is RoomListEvent.ToggleFolderExpanded -> omniaFoldersState.eventSink(OmniaFoldersEvent.ToggleExpanded(event.folderId))
                is RoomListEvent.ShowFolderMenu -> omniaFoldersState.eventSink(OmniaFoldersEvent.ShowMenu(event.folderId))
                is RoomListEvent.OmniaDropIntoFolder -> omniaFoldersState.eventSink(OmniaFoldersEvent.AddRoomsTo(event.folderId, event.roomIds))
                is RoomListEvent.OmniaDropPin -> event.roomIds.forEach { coroutineScope.setRoomIsFavorite(it, true) }
                is RoomListEvent.OmniaDropRemoveFromFolder -> omniaFoldersState.eventSink(OmniaFoldersEvent.RemoveRoomsFromFolder(event.roomIds))
                is RoomListEvent.AcceptInvite -> {
                    acceptDeclineInviteState.eventSink(
                        AcceptInvite(event.roomSummary.toInviteData())
                    )
                }
                is RoomListEvent.DeclineInvite -> {
                    acceptDeclineInviteState.eventSink(
                        DeclineInvite(event.roomSummary.toInviteData(), blockUser = event.blockUser, shouldConfirm = false)
                    )
                }
                is RoomListEvent.ShowDeclineInviteMenu -> declineInviteMenu.value = RoomListState.DeclineInviteMenu.Shown(event.roomSummary)
                RoomListEvent.HideDeclineInviteMenu -> declineInviteMenu.value = RoomListState.DeclineInviteMenu.Hidden
            }
        }

        LaunchedEffect(filtersState.filterSelectionStates, spaceFiltersState.selectedFilter()) {
            val selectedFilters = filtersState.selectedFilters().map { filter -> filter.into() }
            val selectedSpaceFilter = spaceFiltersState.selectedFilter().into()
            val allFilters = RoomListFilter.All(selectedFilters + listOfNotNull(selectedSpaceFilter))
            roomListDataSource.updateFilter(allFilters)
        }

        val canReportRoom by produceState(false) { value = client.canReportRoom() }
        val showUnreadCount by produceState(false) {
            featureFlagService.isFeatureEnabledFlow(FeatureFlags.UnreadIndicatorCount).collect { value = it }
        }

        val contentState = roomListContentState(
            securityBannerDismissed,
            showNewNotificationSoundBanner,
            showSwipeAvatarBanner,
            showUnreadCount,
            showAllActivity,
            omniaDismissedAlerts,
        )

        val omniaSelection = omniaChatSelectionPresenter.present(
            summaries = (contentState as? RoomListContentState.Rooms)?.let { it.summaries + it.omniaPinned }.orEmpty(),
            hiddenRooms = omniaHiddenItems.rooms + omniaFoldersState.folders
                .filter { it.id in omniaHiddenItems.folders }
                .flatMap { it.rooms },
            dispatch = ::handleEvent,
        )
        omniaSelectionSink.target = omniaSelection.eventSink
        val omniaContact = omniaContactPresenter.present(
            people = (contentState as? RoomListContentState.Rooms)?.summaries.orEmpty().filter { it.omniaPerson != null },
        )
        omniaContactSink.target = omniaContact.eventSink

        return RoomListState(
            contextMenu = contextMenu.value,
            declineInviteMenu = declineInviteMenu.value,
            leaveRoomState = leaveRoomState,
            filtersState = filtersState,
            searchState = searchState,
            globalSearchState = globalSearchState,
            spaceFiltersState = spaceFiltersState,
            contentState = contentState,
            acceptDeclineInviteState = acceptDeclineInviteState,
            hideInvitesAvatars = hideInvitesAvatar,
            canReportRoom = canReportRoom,
            eventSink = ::handleEvent,
            omniaMergeState = omniaMergeState,
            omniaFoldersState = omniaFoldersState,
            omniaAccountsState = omniaAccountsState,
            omniaUnreadCount = omniaUnreadCount,
            omniaNsfwMode = omniaNsfwMode,
            omniaHealth = omniaHealth,
            omniaRefreshing = omniaRefreshing,
            omniaBottomBarLayout = omniaLiveSync.bottomBarLayout,
            omniaSelection = omniaSelection,
            omniaContact = omniaContact,
            omniaTyping = omniaTyping,
        )
    }

    /** Omnia: the server's status and whether this phone can sync; re-checked when the report would go stale. */
    @Composable
    private fun omniaHealth(): OmniaHealth {
        val status by omniaServiceStatus.status.collectAsState()
        val syncState by client.syncService.syncState.collectAsState()
        val now by produceState(System.currentTimeMillis(), status) {
            val staleIn = status?.staleAt?.let { it - System.currentTimeMillis() }
            if (staleIn != null && staleIn > 0) {
                delay(staleIn + 1)
                value = System.currentTimeMillis()
            }
        }
        return when {
            syncState == SyncState.Offline -> OmniaHealth.Problem
            else -> status?.overall(now) ?: OmniaHealth.Unknown
        }
    }

    @Composable
    private fun rememberSecurityBannerState(
        securityBannerDismissed: Boolean,
    ): State<SecurityBannerState> {
        val currentSecurityBannerDismissed by rememberUpdatedState(securityBannerDismissed)
        val recoveryState by encryptionService.recoveryStateStateFlow.collectAsState()
        return remember {
            derivedStateOf {
                calculateBannerState(
                    securityBannerDismissed = currentSecurityBannerDismissed,
                    recoveryState = recoveryState,
                )
            }
        }
    }

    private fun calculateBannerState(
        securityBannerDismissed: Boolean,
        recoveryState: RecoveryState,
    ): SecurityBannerState {
        if (securityBannerDismissed) {
            return SecurityBannerState.None
        }

        when (recoveryState) {
            RecoveryState.DISABLED -> return SecurityBannerState.SetUpRecovery
            RecoveryState.INCOMPLETE -> return SecurityBannerState.RecoveryKeyConfirmation
            RecoveryState.UNKNOWN,
            RecoveryState.WAITING_FOR_SYNC,
            RecoveryState.ENABLED -> Unit
        }

        return SecurityBannerState.None
    }

    @Composable
    private fun roomListContentState(
        securityBannerDismissed: Boolean,
        showNewNotificationSoundBanner: Boolean,
        showSwipeAvatarBanner: Boolean,
        showUnreadCount: Boolean,
        showAllActivity: Boolean,
        omniaDismissedAlerts: Set<String>,
    ): RoomListContentState {
        val roomSummaries by produceState(initialValue = AsyncData.Loading()) {
            roomListDataSource.roomSummariesFlow.collect { value = AsyncData.Success(it) }
        }
        val loadingState by roomListDataSource.loadingState.collectAsState()
        val showEmpty by remember {
            derivedStateOf {
                (loadingState as? RoomList.LoadingState.Loaded)?.numberOfRooms == 0
            }
        }
        val showSkeleton by remember {
            derivedStateOf {
                loadingState == RoomList.LoadingState.NotLoaded || roomSummaries is AsyncData.Loading
            }
        }
        val seenRoomInvites by remember { seenInvitesStore.seenRoomIds() }.collectAsState(emptySet())
        val omniaPinned by roomListDataSource.omnia.pinnedSummaries.collectAsState()
        val omniaStories = omniaStoriesPresenter.present()
        val omniaStatus by omniaServiceStatus.status.collectAsState()
        val securityBannerState by rememberSecurityBannerState(securityBannerDismissed)
        return when {
            showEmpty -> RoomListContentState.Empty(
                securityBannerState = securityBannerState,
            )
            showSkeleton -> RoomListContentState.Skeleton(count = 16)
            else -> {
                coldStartWatcher.onRoomListVisible()

                RoomListContentState.Rooms(
                    securityBannerState = securityBannerState,
                    showNewNotificationSoundBanner = showNewNotificationSoundBanner,
                    showSwipeAvatarBanner = showSwipeAvatarBanner,
                    showUnreadCount = showUnreadCount,
                    fullScreenIntentPermissionsState = fullScreenIntentPermissionsPresenter.present(),
                    batteryOptimizationState = batteryOptimizationPresenter.present(),
                    summaries = roomSummaries.dataOrNull().orEmpty().toImmutableList(),
                    showAllActivity = showAllActivity,
                    seenRoomInvites = seenRoomInvites.toImmutableSet(),
                    omniaPinned = omniaPinned,
                    omniaStatusAlert = OmniaStatusAlert.from(omniaStatus, omniaDismissedAlerts),
                    omniaStories = omniaStories,
                )
            }
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun CoroutineScope.showContextMenu(event: RoomListEvent.ShowContextMenu, contextMenuState: MutableState<RoomListState.ContextMenu>) = launch {
        // Omnia: the best merge suggestion, as in the merge picker (not for folders).
        val suggestedMerge = if (event.roomSummary.omniaFolder == null) {
            mergeCandidates(event.roomSummary, roomListDataSource.omnia.allRoomSummaries.value, omniaMergedChats.chats.value, query = "").first.firstOrNull()
                ?.let { it.withChatOverride(omniaChatOverrides.overrides.value[it.roomId]) }
        } else {
            null
        }
        val initialState = RoomListState.ContextMenu.Shown(
            roomId = event.roomSummary.roomId,
            roomName = event.roomSummary.name,
            isDm = event.roomSummary.isDm,
            isFavorite = event.roomSummary.isFavorite,
            hasNewContent = event.roomSummary.hasNewContent,
            isLowPriority = event.roomSummary.isLowPriority,
            isArchived = event.roomSummary.isArchived,
            isMerged = event.roomSummary.mergedRoomIds.isNotEmpty(),
            isInFolder = OmniaFolders.folderOf(omniaFolders.folders.value, event.roomSummary.mergedRoomIds + event.roomSummary.roomId) != null,
            reminderAt = omniaReminders.reminders.value[event.roomSummary.roomId]?.at,
            isSnoozed = omniaReminders.reminders.value[event.roomSummary.roomId]?.let { it.isSnooze && !it.returned } == true,
            isMuted = event.roomSummary.userDefinedNotificationMode == RoomNotificationMode.MUTE,
            mutedUntil = omniaMutedUntil.mutedUntil.value[event.roomSummary.roomId],
            isBridged = event.roomSummary.network != null,
            isHidden = (event.roomSummary.mergedRoomIds + event.roomSummary.roomId).any { it in omniaHidden.hidden.value.rooms },
            hasOwnName = omniaChatOverrides.overrides.value[event.roomSummary.roomId]?.name != null,
            hasOwnPhoto = omniaChatOverrides.overrides.value[event.roomSummary.roomId]?.avatar != null,
            suggestedMergeRoomId = suggestedMerge?.roomId,
            suggestedMergeName = suggestedMerge?.name,
        )
        contextMenuState.value = initialState

        client.getRoom(event.roomSummary.roomId)?.use { room ->

            val isShowingContextMenuFlow = snapshotFlow { contextMenuState.value is RoomListState.ContextMenu.Shown }
                .distinctUntilChanged()

            val isFavoriteFlow = room.roomInfoFlow
                .map { it.isFavorite }
                .distinctUntilChanged()

            isFavoriteFlow
                .onEach { isFavorite ->
                    contextMenuState.value = initialState.copy(isFavorite = isFavorite)
                }
                .flatMapLatest { isShowingContextMenuFlow }
                .takeWhile { isShowingContextMenu -> isShowingContextMenu }
                .collect()
        }
    }

    private fun CoroutineScope.setRoomIsFavorite(roomId: RoomId, isFavorite: Boolean) = launch {
        // Omnia: every room of a merged chat, so none stays pinned underneath (and comes back if they're unmerged).
        omniaMergedChats.roomsMergedWith(roomId).ifEmpty { listOf(roomId) }.forEach { id ->
            client.getRoom(id)?.use { room ->
                room.setIsFavorite(isFavorite)
                    .onSuccess {
                        if (id == roomId) analyticsService.captureInteraction(name = Interaction.Name.MobileRoomListRoomContextMenuFavouriteToggle)
                    }
                    .onFailure { Timber.e(it, "Could not change the pin of $id") }
            }
        }
    }

    private fun CoroutineScope.markAsRead(roomId: RoomId) = launch {
        markRoomAsRead(roomId)
            .onSuccess {
                analyticsService.captureInteraction(name = Interaction.Name.MobileRoomListRoomContextMenuUnreadToggle)
            }
    }

    private fun CoroutineScope.markAsUnread(roomId: RoomId) = launch {
        client.getRoom(roomId)?.use { room ->
            room.setUnreadFlag(isUnread = true)
                .onSuccess {
                    analyticsService.captureInteraction(name = Interaction.Name.MobileRoomListRoomContextMenuUnreadToggle)
                }
        }
    }
}

/** Omnia: reaches the selection's event sink, which only exists once the room list's content has been presented. */
private class OmniaContactSink {
    var target: (OmniaContactEvent) -> Unit = {}
}

private class OmniaSelectionSink {
    var target: (OmniaChatSelectionEvent) -> Unit = {}

    fun send(event: OmniaChatSelectionEvent) = target(event)
}
