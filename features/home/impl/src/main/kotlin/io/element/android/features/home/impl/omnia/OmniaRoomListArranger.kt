/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.home.impl.omnia

import dev.zacsweers.metro.Inject
import io.element.android.features.home.impl.model.LatestEvent
import io.element.android.features.home.impl.model.RoomListRoomSummary
import io.element.android.features.home.impl.model.RoomSummaryDisplayType
import io.element.android.libraries.core.coroutine.CoroutineDispatchers
import io.element.android.libraries.di.annotations.SessionCoroutineScope
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.roomlist.DynamicRoomList
import io.element.android.libraries.matrix.api.roomlist.RoomListFilter
import io.element.android.libraries.matrix.api.roomlist.RoomListService
import io.element.android.libraries.omnia.OmniaAdFilter
import io.element.android.libraries.omnia.OmniaChatOverrides
import io.element.android.libraries.omnia.OmniaContacts
import io.element.android.libraries.omnia.OmniaFolder
import io.element.android.libraries.omnia.OmniaFolders
import io.element.android.libraries.omnia.OmniaGoneRooms
import io.element.android.libraries.omnia.OmniaHidden
import io.element.android.libraries.omnia.OmniaHiddenIndex
import io.element.android.libraries.omnia.OmniaHiddenItems
import io.element.android.libraries.omnia.OmniaMergedChats
import io.element.android.libraries.omnia.OmniaMessageScheduler
import io.element.android.libraries.omnia.OmniaNetwork
import io.element.android.libraries.omnia.OmniaReminder
import io.element.android.libraries.omnia.OmniaReminders
import io.element.android.libraries.omnia.OmniaRoomIndex
import io.element.android.libraries.omnia.OmniaTelegramExtras
import io.element.android.libraries.omnia.OmniaTranslations
import io.element.android.libraries.omnia.OmniaVerificationCodes
import io.element.android.libraries.omnia.combinedByMergedChats
import io.element.android.libraries.omnia.groupedIntoFolders
import io.element.android.libraries.omnia.sortedByPriorityThenLatestMessage
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.transform
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private const val MESSAGE_TIMES_DEBOUNCE_IN_MILLIS = 500L
private const val PREVIEW_REFRESH_MS = 1000L
private const val CODE_CACHE_SIZE = 4000

// How long after a snoozed chat comes back its unread mark has to arrive before "not unread" means it was read.
private const val SNOOZE_READ_GRACE_MS = 2 * 60 * 1000L

// The least time between two chat list rebuilds from the SDK's updates.
private const val SDK_UPDATE_SPACING_MS = 200L

// The SDK's most recent chats, loaded with the room window when they're newer than its cutoff (the server's room map
// may not know them yet).
private const val OMNIA_SDK_RECENT = 50

/**
 * Omnia's chat list, for `RoomListDataSource` (which only has one-line hooks into this, so upstream merges stay easy):
 * merged chats, folders, the archive, hidden chats, networks, the shown view, the pinned circles, Beeper's order and the
 * room window that loads the inbox a page at a time.
 */
@Inject
class OmniaRoomListArranger(
    private val roomListService: RoomListService,
    private val coroutineDispatchers: CoroutineDispatchers,
    @SessionCoroutineScope
    private val sessionCoroutineScope: CoroutineScope,
    private val omniaFilter: OmniaRoomListFilter,
    private val omniaArchive: OmniaArchive,
    private val omniaMergedChats: OmniaMergedChats,
    private val omniaFolders: OmniaFolders,
    private val omniaHidden: OmniaHidden,
    private val omniaContacts: OmniaContacts,
    private val omniaChatOverrides: OmniaChatOverrides,
    private val omniaReminders: OmniaReminders,
    private val omniaTranslations: OmniaTranslations,
    private val omniaMessageTimes: OmniaMessageTimes,
    private val omniaMessageScheduler: OmniaMessageScheduler,
    private val omniaRoomIndex: OmniaRoomIndex,
    private val omniaGoneRooms: OmniaGoneRooms,
    private val omniaTelegramExtras: OmniaTelegramExtras,
    private val omniaChatsSentIn: OmniaChatsSentIn,
    private val omniaTyping: OmniaChatListTyping,
) {
    /** Who is typing in the subscribed chats, for "typing…" in place of their previews. */
    val typing get() = omniaTyping.typing

    private lateinit var roomList: DynamicRoomList
    private lateinit var rearrange: suspend () -> Unit

    /**
     * Starts arranging [roomList]'s chats. [rearrange] emits [rearranged] (under the data source's lock); [rebuildAll]
     * rebuilds every chat's summary from the SDK.
     */
    fun attach(
        roomList: DynamicRoomList,
        rearrange: suspend () -> Unit,
        rebuildAll: suspend () -> Unit,
    ) {
        this.roomList = roomList
        this.rearrange = rearrange
        observeRoomWindow()
        observeSettings()
        // A chat whose preview is an ad the user just reported shows it no more.
        OmniaAdFilter.current
            .drop(1)
            .onEach { rebuildAll() }
            .launchIn(sessionCoroutineScope)
    }

    /**
     * The SDK's lists, at most one every [SDK_UPDATE_SPACING_MS]: every room is loaded, so each update re-arranges the
     * whole list. During a busy sync only the newest is used (each list is complete, so none is lost).
     */
    fun <T> spaced(summaries: Flow<T>): Flow<T> = summaries.conflate().transform {
        emit(it)
        delay(SDK_UPDATE_SPACING_MS)
    }

    // The filter from Element's chips, which the room window narrows.
    private var userFilter: RoomListFilter = RoomListFilter.all()
    private val hasUserFilter = MutableStateFlow(false)
    private val filterLock = Mutex()

    /** The room window and the page limit it was made for; null while every room is loaded. */
    private data class WindowState(val window: OmniaRoomWindow, val limit: Int)

    // Rebuilt only when the hidden items or the folders change, not on every arranged list.
    private val hiddenIndexMemo = OmniaHiddenIndexMemo()

    @Volatile private var windowState: WindowState? = null
    private val pageLimit = MutableStateFlow(OMNIA_ROOM_PAGE)
    private val allRoomsWanted = MutableStateFlow(0)

    /** Element's chip filter, combined with the room window. */
    suspend fun updateFilter(filter: RoomListFilter) {
        filterLock.withLock {
            userFilter = filter
            val active = isNarrowingFilter(filter)
            hasUserFilter.value = active
            // When any Element filter chip or space filter is active, load all matching rooms so pagination doesn't stall.
            if (active) windowState = null
            roomList.updateFilter(filterFor(windowState?.window))
        }
    }

    private fun isNarrowingFilter(filter: RoomListFilter): Boolean = when (filter) {
        is RoomListFilter.All -> filter.filters.isNotEmpty()
        else -> true
    }

    /**
     * The window's chats, plus every favourite (the pinned circles), unread chat (the unread count) and invite, which
     * aren't in the room map's order.
     */
    private fun filterFor(window: OmniaRoomWindow?): RoomListFilter = if (window == null) {
        userFilter
    } else {
        RoomListFilter.all(
            userFilter,
            RoomListFilter.any(RoomListFilter.Identifiers(window.ids), RoomListFilter.Favorite, RoomListFilter.Unread, RoomListFilter.Invite),
        )
    }

    /** Every chat is loaded (no room window) until the returned function is called; for screens listing them all. */
    fun loadAllRooms(): () -> Unit {
        allRoomsWanted.update { it + 1 }
        var released = false
        return {
            if (!released) {
                released = true
                allRoomsWanted.update { it - 1 }
            }
        }
    }

    /** The next page of the room window once the list is scrolled near the end of what's shown. */
    fun onVisibleRange(visibleRange: IntRange) {
        val state = windowState ?: return
        val shown = shownCount ?: return
        if (pageLimit.value == state.limit && omniaWantsNextPage(visibleRange.last, shown, loadedWindowRooms, state.window.ids.size)) {
            pageLimit.value = state.limit + OMNIA_ROOM_PAGE
        }
    }

    /**
     * The rooms to subscribe to for the [visible] chats: every room of a merged chat (its preview can come from any of
     * them) and the pinned chats, drawn above the list. A folder shows its latest chat, which is its roomId.
     */
    fun roomsToSubscribe(visible: List<RoomListRoomSummary>): List<RoomId> {
        return (visible + pinnedSummaries.value)
            .flatMap { listOf(it.roomId) + it.mergedRoomIds }
            .distinct()
            .also { omniaTyping.watch(it) }
    }

    /**
     * Keeps the room window in step with the room map, the page limit and what the inbox leaves out. Only the plain
     * inbox pages: other views (archive, networks, folders, hidden...) and screens that ask load every room.
     */
    private fun observeRoomWindow() {
        val sdkRecent = roomListService.allRooms.summaries
            .map { summaries -> summaries.take(OMNIA_SDK_RECENT).associate { it.roomId to it.latestEventTimestamp } }
            .distinctUntilChanged()
        combine<Any?, WindowState?>(
            omniaRoomIndex.rooms,
            pageLimit,
            omniaFilter.view,
            omniaFilter.selected,
            omniaFilter.openFolder,
            allRoomsWanted,
            omniaArchive.archived,
            omniaHidden.hidden,
            omniaFolders.folders,
            omniaMergedChats.chats,
            sdkRecent,
            snoozeChanges(),
            hasUserFilter,
            omniaFilter.expandedFolders,
            // Snoozes leave chats out of the window: a new, changed or removed one must redo it.
            omniaReminders.reminders,
        ) { values ->
            val limit = values[1] as Int
            @Suppress("UNCHECKED_CAST")
            val recent = values[10] as Map<RoomId, Long?>
            @Suppress("UNCHECKED_CAST")
            val reminders = values[14] as Map<RoomId, OmniaReminder>
            val pages = omniaFilter.view.value == OmniaView.Inbox && omniaFilter.selected.value == null &&
                omniaFilter.openFolder.value == null && allRoomsWanted.value == 0 && !hasUserFilter.value
            if (!pages) return@combine null
            val archived = omniaArchive.archived.value
            val folders = omniaFolders.folders.value
            val expandedIds = omniaFilter.expandedFolders.value
            val expandedFolderRooms = folders.filter { it.id in expandedIds }.flatMapTo(HashSet()) { it.rooms }
            val hiddenIndex = hiddenIndexMemo.of(omniaHidden.hidden.value, folders)
            omniaRoomWindow(
                roomMap = omniaRoomIndex.rooms.value,
                limit = limit,
                alwaysLoad = omniaMergedChats.chats.value.flatten().toSet() + expandedFolderRooms,
                recent = recent,
                excluded = { roomId, time ->
                    OmniaArchive.isHidden(archived[roomId], time) || hiddenIndex.isHidden(listOf(roomId)) ||
                        reminders[roomId]?.hidesChat(time, System.currentTimeMillis()) == true
                },
            )?.let { WindowState(it, limit) }
        }
            .distinctUntilChanged()
            .onEach { state ->
                val changed = filterLock.withLock {
                    (state != windowState).also { changed ->
                        if (changed) {
                            windowState = state
                            roomList.updateFilter(filterFor(state?.window))
                        }
                    }
                }
                // The cutoff may have moved without the SDK's list changing (nothing to redo before its first list).
                if (changed && shownCount != null) rearrangeNow()
            }
            .launchIn(sessionCoroutineScope)
    }

    private suspend fun rearrangeNow() = withContext(coroutineDispatchers.computation) { rearrange() }

    /** The last list [arrange]d, arranged again for omnia's changed settings. */
    fun rearranged(): ImmutableList<RoomListRoomSummary> = arrange(builtSummaries)

    // The last list built from the SDK, before Omnia's sorting and network filter.
    private var builtSummaries: List<RoomListRoomSummary> = emptyList()

    // How many chats the list shows; null before the first list.
    @Volatile private var shownCount: Int? = null

    // How many of the room window's chats the SDK has loaded (fewer while a first sync brings them in).
    @Volatile private var loadedWindowRooms = 0

    // Pinned (favourite) chats, shown as circles above the inbox instead of in it.
    private val _pinnedSummaries = MutableStateFlow<ImmutableList<RoomListRoomSummary>>(persistentListOf())
    val pinnedSummaries: StateFlow<ImmutableList<RoomListRoomSummary>> = _pinnedSummaries

    // Unread notifications across all rooms except hidden ones, for the bottom bar; null until the list loads.
    private val _unreadCount = MutableStateFlow<Int?>(null)
    val unreadCount: StateFlow<Int?> = _unreadCount

    // Every room, before merging, sorting and filtering; used to pick chats to merge.
    // While the room window is on, only the loaded ones: screens needing every room call loadAllRooms.
    private val _allRoomSummaries = MutableStateFlow<ImmutableList<RoomListRoomSummary>>(persistentListOf())
    val allRoomSummaries: StateFlow<ImmutableList<RoomListRoomSummary>> = _allRoomSummaries

    // Chats per network, for the Accounts sheet; with the room window on, the unloaded ones from the room map.
    private val _networkCounts = MutableStateFlow<Map<OmniaNetwork, Int>>(emptyMap())
    val networkCounts: StateFlow<Map<OmniaNetwork, Int>> = _networkCounts

    /**
     * The list to show from the SDK's [built] chats: combine merged chats, sort like Beeper (favourites first, low
     * priority last, otherwise by latest message), hide archived chats (or show only them) and apply the network filter.
     * In the inbox, chats in a folder are shown as the folder; while a folder is open, only its chats are shown.
     */
    fun arrange(built: List<RoomListRoomSummary>): ImmutableList<RoomListRoomSummary> {
        builtSummaries = built
        // Ask the server about joined rooms missing from the server's room map (purged/dropped rooms).
        omniaGoneRooms.askAbout(
            roomIds = built.filter { it.displayType == RoomSummaryDisplayType.ROOM }.map { it.roomId },
            roomMap = omniaRoomIndex.rooms.value,
        )
        val gone = omniaGoneRooms.gone.value
        // The SDK's list can briefly hold a room twice, which drew pinned chats twice.
        val summaries = built.distinctBy { it.roomId }.filterNot { it.roomId in gone }.withServerNetworks()
        _allRoomSummaries.value = summaries.toImmutableList()
        val window = windowState?.window
        val listedRooms = summaries.mapTo(HashSet()) { it.roomId }
        val unloadedNetworks = if (window == null) {
            emptyList()
        } else {
            loadedWindowRooms = window.ids.count { it in listedRooms }
            omniaRoomIndex.rooms.value.mapNotNull { (roomId, facts) -> facts.network.takeIf { roomId !in listedRooms } }
        }
        val networks = summaries.mapNotNull { it.network } + unloadedNetworks
        _networkCounts.value = networks.groupingBy { it }.eachCount()
        omniaFilter.updateAvailable(networks)
        val network = omniaFilter.selected.value
        val view = omniaFilter.view.value
        val archivedOnly = view == OmniaView.Archive
        val reminders = omniaReminders.reminders.value
        val archived = omniaArchive.archived.value
        val hidden = omniaHidden.hidden.value
        val folders = omniaFolders.folders.value
        val expandedFolders = omniaFilter.expandedFolders.value
        val chatOverrides = omniaChatOverrides.overrides.value
        val openFolder = omniaFilter.openFolder.value?.let { id -> folders.firstOrNull { it.id == id } }
        val openFolderRooms = openFolder?.rooms?.toSet()
        val hiddenIndex = hiddenIndexMemo.of(hidden, folders)
        fun summarizeFolder(folder: OmniaFolder, members: List<RoomListRoomSummary>) =
            folderSummary(folder, members, isExpanded = folder.id in expandedFolders)
        // A Telegram channel and its discussion group are one entry, the channel: the group opens from its Discuss bar.
        // Still listed when the channel isn't, or when the user put the group in a folder or pinned it.
        val linkedGroups = omniaTelegramExtras.linkedGroups.value
        val inFolders = folders.flatMapTo(HashSet()) { it.rooms }
        fun RoomListRoomSummary.isTuckedGroup() = linkedGroups[roomId]?.let { it in listedRooms } == true &&
            !isFavorite && roomId !in inFolders

        // A chat whose latest message is a verification code is only in Codes, unless it looks like a real conversation:
        // the user wrote in it, pinned it or put it in a folder, and the code isn't a business's or a service's (owner,
        // 2026-12-22). The next message that isn't a code brings it back.
        fun RoomListRoomSummary.isInCodes() = omniaCode != null && (
            omniaCodeIsAutomated ||
                !isFavorite && roomIds().none { it in inFolders || omniaChatsSentIn.hasSent(it, latestEventTimestamp) }
            )
        val now = System.currentTimeMillis()
        // Snoozed chats: left out until their time, then back at the top marked unread until read.
        val snoozed = HashSet<RoomId>()
        val allChats = summaries
            .map { it.withMessageTime() }
            .combinedByMergedChats(omniaMergedChats.chats.value, { it.roomId }) { main, rooms -> main.mergedWith(rooms) }
            .map { merged ->
                val reminder = merged.roomIds().mapNotNull { reminders[it]?.takeIf(OmniaReminder::isSnooze) }.minByOrNull { it.at }
                val summary = if (reminder == null) {
                    merged
                } else {
                    handleSnooze(merged, reminder, now)
                    when {
                        reminder.hidesChat(merged.latestEventTimestamp, now) -> merged.also { snoozed += it.roomId }
                        reminder.returned || reminder.at <= now -> merged.copy(latestEventTimestamp = maxOf(merged.latestEventTimestamp ?: 0L, reminder.at))
                        else -> merged
                    }
                }
                val archivedAt = summary.roomIds().mapNotNull { archived[it] }.maxOrNull()
                val isArchived = OmniaArchive.isHidden(archivedAt, summary.latestEventTimestamp)
                val reminderAt = summary.roomIds().mapNotNull { reminders[it]?.at }.minOrNull()
                val code = summary.verificationCode()
                val isAutomated = code != null && summary.isCodeAutomated()
                if (summary.isArchived == isArchived && summary.omniaReminderAt == reminderAt && summary.omniaCode == code &&
                    summary.omniaCodeIsAutomated == isAutomated) {
                    summary
                } else {
                    summary.copy(isArchived = isArchived, omniaReminderAt = reminderAt, omniaCode = code, omniaCodeIsAutomated = isAutomated)
                }
            }
        val codeRooms = allChats.filter { it.isInCodes() }.flatMapTo(HashSet()) { it.roomIds() }
        _unreadCount.value = summaries
            // A tucked discussion group's unreads show on the channel's Discuss button, WhatsApp statuses show as Stories,
            // and chats in Codes aren't in the inbox.
            .filterNot { hiddenIndex.isHidden(listOf(it.roomId)) || it.isTuckedGroup() || it.isOmniaWhatsAppStatusRoom() || it.roomId in codeRooms }
            .sumOf { it.numberOfUnreadNotifications }
            .toInt()
        val chats = allChats
            .withChatOverrides(chatOverrides)
            .filter { network == null || it.network == network || network in it.mergedNetworks }
        val shown = when {
            // Chats with a reminder, soonest first, wherever they are (archived, hidden or in a folder).
            view == OmniaView.Reminders -> chats.filter { it.omniaReminderAt != null }.sortedBy { it.omniaReminderAt }
            // Chats with messages waiting to be sent later, soonest first, wherever they are.
            view == OmniaView.SendLater -> {
                val nextSend = omniaMessageScheduler.scheduled.value
                    .groupBy { it.roomId }
                    .mapValues { (_, messages) -> messages.minOf { it.at } }
                chats
                    .mapNotNull { chat -> chat.roomIds().mapNotNull { nextSend[it.value] }.minOrNull()?.let { chat to it } }
                    .sortedBy { it.second }
                    .map { it.first }
            }
            openFolder != null -> chats.filter { chat ->
                !chat.isArchived && chat.roomId !in snoozed && chat.roomIds().any { it in openFolderRooms.orEmpty() } && chat.roomId !in codeRooms
            }
            // Hidden chats and folders only show here, archived or not.
            view == OmniaView.Hidden -> chats
                .filter { hiddenIndex.isHidden(it.roomIds()) }
                .groupedIntoFolders(folders, { it.roomIds() }, ::summarizeFolder)
            // Chats whose latest message is a verification code (they're left out of the inbox).
            view == OmniaView.Codes -> chats.filter { it.roomId in codeRooms && !it.isArchived && !hiddenIndex.isHidden(it.roomIds()) }
            // One entry per person, their chats on every network together.
            view == OmniaView.People -> chats
                .filter {
                    it.omniaIsPerson && it.displayType == RoomSummaryDisplayType.ROOM && !hiddenIndex.isHidden(it.roomIds()) &&
                        !it.isOmniaWhatsAppStatusRoom()
                }
                .groupedIntoPeople(omniaContacts.book.value)
            view == OmniaView.Requests -> chats.filter { it.displayType == RoomSummaryDisplayType.INVITE && !hiddenIndex.isHidden(it.roomIds()) }
            view == OmniaView.LowPriority -> chats.filter {
                it.isLowPriority && !it.isArchived && it.roomId !in snoozed && !hiddenIndex.isHidden(it.roomIds()) && !it.isTuckedGroup() &&
                    !it.isOmniaWhatsAppStatusRoom() && it.roomId !in codeRooms
            }
            else -> chats
                // The WhatsApp status chat shows as Stories in the WhatsApp space instead (still found by search).
                .filter { chat ->
                    chat.isArchived == archivedOnly && chat.roomId !in snoozed && !hiddenIndex.isHidden(chat.roomIds()) && !chat.isTuckedGroup() &&
                        !chat.isOmniaWhatsAppStatusRoom() &&
                        // A chat in Codes is only there.
                        (view != OmniaView.Inbox || chat.roomId !in codeRooms) &&
                        // With the room window on, a chat older than its last one waits for its page (pinned, unread and invites stay).
                        (
                            window == null || view != OmniaView.Inbox || network != null || chat.isFavorite || chat.hasNewContent ||
                                chat.displayType == RoomSummaryDisplayType.INVITE || (chat.latestEventTimestamp ?: Long.MIN_VALUE) >= window.cutoff
                            )
                }
                .let {
                    // Filtered lists show every matching chat, in a folder or not.
                    if (network != null || archivedOnly) it else it.groupedIntoFolders(folders, { chat -> chat.roomIds() }, ::summarizeFolder)
                }
        }
        val sorted = if (view == OmniaView.Reminders || view == OmniaView.SendLater || view == OmniaView.People) {
            shown
        } else {
            shown.sortedByPriorityThenLatestMessage(
                priority = {
                    when {
                        it.isFavorite -> 0
                        it.isLowPriority -> 2
                        else -> 1
                    }
                },
                timestamp = { it.latestEventTimestamp },
            )
        }
        // In the inbox, pinned (favourite) chats and pinned folders are shown as circles above the list, like Beeper.
        val showPinned = openFolder == null && view == OmniaView.Inbox && network == null
        val (pinned, rest) = if (showPinned) sorted.partition { it.isFavorite } else emptyList<RoomListRoomSummary>() to sorted
        val expandedRest = flattenExpandedFolders(rest, pinned)
        _pinnedSummaries.value = pinned.map { it.withTranslatedPreview() }.toImmutableList()
        shownCount = expandedRest.size
        return expandedRest.map { it.withTranslatedPreview() }.toImmutableList()
    }

    // Snoozes being brought back or ended, so each is only acted on once per change.
    private val snoozesActedOn = LinkedHashSet<OmniaReminder>()

    /**
     * A snooze that's due is brought back (marked unread); one that came back and has been read, or that a new message
     * ended early, is removed. Every device does this; the store's writes are idempotent.
     */
    private fun handleSnooze(chat: RoomListRoomSummary, reminder: OmniaReminder, now: Long) {
        val since = reminder.snoozedAt ?: return
        val action: (suspend () -> Result<Unit>)? = when {
            !reminder.returned && (chat.latestEventTimestamp ?: 0L) > since && reminder.at > now -> suspend {
                omniaReminders.remove(reminder.roomId, reminder)
            }
            !reminder.returned && reminder.at <= now -> suspend { omniaReminders.returnSnoozed(reminder.roomId) }
            // The unread mark takes a moment to come back from the server.
            reminder.returned && !chat.hasNewContent && now - reminder.at > SNOOZE_READ_GRACE_MS -> suspend {
                omniaReminders.remove(reminder.roomId, reminder)
            }
            else -> null
        }
        if (action == null) return
        synchronized(snoozesActedOn) {
            if (!snoozesActedOn.add(reminder)) return
            if (snoozesActedOn.size > 100) {
                snoozesActedOn.iterator().let {
                it.next()
                it.remove()
            }
            }
        }
        sessionCoroutineScope.launch {
            val result = runCatching { action() }.getOrElse { Result.failure(it) }
            if (result.isFailure) {
                // Allow a retry on the next arrange after a transient failure.
                synchronized(snoozesActedOn) { snoozesActedOn.remove(reminder) }
            }
        }
    }

    /** Ticks when the next snooze comes due, so the chat comes back without waiting for another change. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private fun snoozeChanges(): Flow<Long> = omniaReminders.reminders.flatMapLatest { reminders ->
        flow {
            emit(0L)
            while (true) {
                val now = System.currentTimeMillis()
                val next = reminders.values.filter { it.isSnooze && !it.returned && it.at > now }.minOfOrNull { it.at } ?: break
                delay(next - now + 500)
                emit(next)
            }
        }
    }

    // Previews already asked to be translated, so each is only asked once (bounded to avoid unbounded growth).
    private val requestedPreviews = LinkedHashSet<String>()

    /** In a chat shown translated, its preview in the reader's language (once translated, in the background). */
    private fun RoomListRoomSummary.withTranslatedPreview(): RoomListRoomSummary {
        if (roomId.value !in omniaTranslations.translatedRooms.value) return this
        val text = latestEvent.content()?.toString()?.takeIf { it.isNotBlank() } ?: return this
        omniaTranslations.cachedTranslation(text)?.let { return copy(latestEvent = LatestEvent.Synced(it)) }
        val shouldRequest = synchronized(requestedPreviews) {
            requestedPreviews.add(text).also {
                if (requestedPreviews.size > 2000) {
                    requestedPreviews.iterator().let {
                    it.next()
                    it.remove()
                }
                }
            }
        }
        if (shouldRequest) {
            sessionCoroutineScope.launch {
                val translated = omniaTranslations.translate(listOf(text)).firstOrNull()
                if (translated != null) refreshForTranslatedPreviews()
            }
        }
        return this
    }

    // One re-arrange a second at most while previews come back translated, not one each: a folder of many translated
    // chats re-arranged the whole list again and again, and the list couldn't be scrolled meanwhile.
    @Volatile private var previewRefresh: Job? = null

    private fun refreshForTranslatedPreviews() {
        if (previewRefresh?.isActive == true) return
        previewRefresh = sessionCoroutineScope.launch {
            delay(PREVIEW_REFRESH_MS)
            rearrangeNow()
        }
    }

    private fun RoomListRoomSummary.roomIds() = mergedRoomIds + roomId

    // The code found in each preview, as every arrange asks for every chat's.
    private val codesByPreview = object : LinkedHashMap<String, String>(256, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?) = size > CODE_CACHE_SIZE
    }

    private fun RoomListRoomSummary.verificationCode(): String? {
        // A code the user sent themselves is part of a conversation.
        if (displayType != RoomSummaryDisplayType.ROOM || latestEvent !is LatestEvent.Synced || omniaLatestIsOwn) return null
        val text = latestEvent.content()?.toString() ?: return null
        return synchronized(codesByPreview) {
            codesByPreview.getOrPut(text) { OmniaVerificationCodes.codeIn(text).orEmpty() }
        }.ifEmpty { null }
    }

    /** Whether the chat's code is a business's or a service's. Not in a group, or a chat merged across networks (a person). */
    private fun RoomListRoomSummary.isCodeAutomated(): Boolean =
        omniaIsPerson && mergedNetworks.size < 2 && OmniaVerificationCodes.isAutomated(name, latestEvent.content()?.toString().orEmpty())

    /** Each chat's network as omnia's server knows it (from the bridge's own state), else the guess from its members. */
    private fun List<RoomListRoomSummary>.withServerNetworks(): List<RoomListRoomSummary> {
        val serverRooms = omniaRoomIndex.rooms.value
        if (serverRooms.isEmpty()) return this
        return map { summary ->
            val network = serverRooms[summary.roomId]?.network
            if (network == null || network == summary.network) summary else summary.copy(network = network)
        }
    }

    /**
     * The chat with [RoomListRoomSummary.latestEventTimestamp] set to its latest *message*'s time, so joins, accepted
     * invites and bridge housekeeping don't move it up the list (or bring it back from the archive).
     */
    private fun RoomListRoomSummary.withMessageTime(): RoomListRoomSummary {
        // An invite sorts by when it came, but that's no message: kept, it would put the joined chat (a bridge's new chat
        // with no messages) at the invite's time for good. Not looked up either: it isn't joined, and isn't in the room map.
        if (displayType == RoomSummaryDisplayType.INVITE) return this
        if (omniaLatestIsMessage) {
            return latestEventTimestamp?.let { copy(latestEventTimestamp = omniaMessageTimes.messageTime(roomId, it)) } ?: this
        }
        return copy(latestEventTimestamp = omniaMessageTimes.timeOf(roomId, latestEventTime = latestEventTimestamp))
    }

    /** Message-time changes, waiting for a burst to settle; the first value (the combine's initial one) passes at once. */
    @OptIn(FlowPreview::class)
    private fun debouncedMessageTimeChanges(): Flow<Int> = flow {
        var isFirst = true
        emitAll(
            omniaMessageTimes.changes.debounce {
                if (isFirst) {
                    isFirst = false
                    0L
                } else {
                    MESSAGE_TIMES_DEBOUNCE_IN_MILLIS
                }
            }
        )
    }

    /** Re-arranges the list when one of omnia's settings changes. */
    private fun observeSettings() {
        combine<Any?, Unit>(
            omniaFilter.selected,
            omniaFilter.view,
            omniaFilter.openFolder,
            omniaFilter.expandedFolders,
            omniaMessageScheduler.scheduled,
            omniaReminders.reminders,
            omniaTranslations.translatedRooms,
            omniaHidden.hidden,
            omniaContacts.book,
            omniaChatOverrides.overrides,
            omniaArchive.archived,
            omniaMergedChats.chats,
            omniaFolders.folders,
            omniaRoomIndex.rooms,
            omniaGoneRooms.gone,
            omniaTelegramExtras.linkedGroups,
            omniaChatsSentIn.changes,
            snoozeChanges(),
            // One tick per looked-up room (hundreds on a first start): wait for them to settle, filters stay instant.
            debouncedMessageTimeChanges(),
        ) { }
            .drop(1)
            .onEach { rearrangeNow() }
            .launchIn(sessionCoroutineScope)
    }
}

/**
 * An [OmniaHiddenIndex] for the last [hidden] items and [folders] it was asked for, as the arranger runs for every SDK
 * update and the index (every folder's rooms) is the same until one of them changes. Compared by identity: the stores
 * give out a new object when their data changes.
 */
internal class OmniaHiddenIndexMemo {
    private var hidden: OmniaHiddenItems? = null
    private var folders: List<OmniaFolder>? = null
    private var index: OmniaHiddenIndex? = null

    @Synchronized
    fun of(hidden: OmniaHiddenItems, folders: List<OmniaFolder>): OmniaHiddenIndex {
        index?.let { if (this.hidden === hidden && this.folders === folders) return it }
        return OmniaHiddenIndex(hidden, folders).also {
            this.hidden = hidden
            this.folders = folders
            index = it
        }
    }
}
