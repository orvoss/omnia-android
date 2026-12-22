/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2024, 2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.home.impl.datasource

import app.cash.turbine.test
import com.google.common.truth.Truth.assertThat
import io.element.android.features.home.impl.FakeDateTimeObserver
import io.element.android.features.home.impl.model.LatestEvent
import io.element.android.features.home.impl.model.aRoomListRoomSummary
import io.element.android.features.home.impl.omnia.InMemoryOmniaMessageTimes
import io.element.android.features.home.impl.omnia.NoOmniaTranslations
import io.element.android.features.home.impl.omnia.OMNIA_ROOM_PAGE
import io.element.android.features.home.impl.omnia.OmniaChatListTyping
import io.element.android.features.home.impl.omnia.OmniaChatsSentIn
import io.element.android.features.home.impl.omnia.OmniaMessageTimes
import io.element.android.features.home.impl.omnia.OmniaRoomListArranger
import io.element.android.features.home.impl.omnia.OmniaRoomListFilter
import io.element.android.features.home.impl.omnia.OmniaView
import io.element.android.features.home.impl.omnia.anOmniaArchive
import io.element.android.features.home.impl.omnia.anOmniaChatOverrides
import io.element.android.features.home.impl.omnia.anOmniaContacts
import io.element.android.features.home.impl.omnia.anOmniaFolders
import io.element.android.features.home.impl.omnia.anOmniaHidden
import io.element.android.features.home.impl.omnia.anOmniaMergedChats
import io.element.android.features.home.impl.omnia.anOmniaReminders
import io.element.android.libraries.androidutils.system.DateTimeObserver
import io.element.android.libraries.dateformatter.test.FakeDateFormatter
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.room.CurrentUserMembership
import io.element.android.libraries.matrix.api.roomlist.LatestEventValue
import io.element.android.libraries.matrix.api.roomlist.RoomListFilter
import io.element.android.libraries.matrix.api.roomlist.RoomListService
import io.element.android.libraries.matrix.test.A_ROOM_ID
import io.element.android.libraries.matrix.test.A_ROOM_ID_2
import io.element.android.libraries.matrix.test.A_ROOM_ID_3
import io.element.android.libraries.matrix.test.notificationsettings.FakeNotificationSettingsService
import io.element.android.libraries.matrix.test.room.aRoomInfo
import io.element.android.libraries.matrix.test.room.aRoomSummary
import io.element.android.libraries.matrix.test.roomlist.FakeDynamicRoomList
import io.element.android.libraries.matrix.test.roomlist.FakeRoomListService
import io.element.android.libraries.matrix.test.timeline.aProfileDetails
import io.element.android.libraries.omnia.NoOmniaMessageScheduler
import io.element.android.libraries.omnia.OmniaGoneRooms
import io.element.android.libraries.omnia.OmniaReminders
import io.element.android.libraries.omnia.OmniaRoomFacts
import io.element.android.libraries.omnia.OmniaRoomIndex
import io.element.android.libraries.omnia.OmniaTelegramExtras
import io.element.android.services.analytics.test.FakeAnalyticsService
import io.element.android.tests.testutils.testCoroutineDispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test
import java.time.Instant

class RoomListDataSourceTest {
    @Test
    fun `when DateTimeObserver gets a date change, the room summaries are refreshed`() = runTest {
        val roomList = FakeDynamicRoomList().apply {
            summaries.emit(listOf(aRoomSummary()))
        }
        val roomListService = FakeRoomListService(
            createRoomListLambda = { roomList }
        ).apply {
            postState(RoomListService.State.Running)
        }
        val dateTimeObserver = FakeDateTimeObserver()
        var dateFormatterResult = "Today"
        val dateFormatter = FakeDateFormatter { _, _, _ -> dateFormatterResult }
        val roomListDataSource = createRoomListDataSource(
            roomListService = roomListService,
            roomListRoomSummaryFactory = aRoomListRoomSummaryFactory(
                dateFormatter = dateFormatter,
            ),
            dateTimeObserver = dateTimeObserver,
        )

        roomListDataSource.roomSummariesFlow.test {
            // Observe room list items changes
            roomListDataSource.launchIn(backgroundScope)
            // Get the initial room list
            val initialRoomList = awaitItem()
            assertThat(initialRoomList).isNotEmpty()
            assertThat(initialRoomList.first().timestamp).isEqualTo("Today")
            dateFormatterResult = "Yesterday"
            // Trigger a date change
            dateTimeObserver.given(DateTimeObserver.Event.DateChanged(Instant.MIN, Instant.now()))
            // Check there is a new list and it's not the same as the previous one
            val newRoomList = awaitItem()
            assertThat(newRoomList).isNotSameInstanceAs(initialRoomList)
            assertThat(newRoomList.first().timestamp).isEqualTo("Yesterday")
        }
    }

    @Test
    fun `when DateTimeObserver gets a time zone change, the room summaries are refreshed`() = runTest {
        val roomList = FakeDynamicRoomList(summaries = MutableStateFlow(listOf(aRoomSummary())))
        val roomListService = FakeRoomListService(
            createRoomListLambda = { roomList }
        ).apply {
            postState(RoomListService.State.Running)
        }
        val dateTimeObserver = FakeDateTimeObserver()
        var dateFormatterResult = "Today"
        val dateFormatter = FakeDateFormatter { _, _, _ -> dateFormatterResult }
        val roomListDataSource = createRoomListDataSource(
            roomListService = roomListService,
            roomListRoomSummaryFactory = aRoomListRoomSummaryFactory(
                dateFormatter = dateFormatter,
            ),
            dateTimeObserver = dateTimeObserver,
        )
        roomListDataSource.roomSummariesFlow.test {
            // Observe room list items changes
            roomListDataSource.launchIn(backgroundScope)
            // Get the initial room list
            val initialRoomList = awaitItem()
            assertThat(initialRoomList).isNotEmpty()
            assertThat(initialRoomList.first().timestamp).isEqualTo("Today")
            dateFormatterResult = "Yesterday"
            // Trigger a timezone change
            dateTimeObserver.given(DateTimeObserver.Event.TimeZoneChanged)
            // Check there is a new list and it's not the same as the previous one
            val newRoomList = awaitItem()
            assertThat(newRoomList).isNotSameInstanceAs(initialRoomList)
            assertThat(newRoomList.first().timestamp).isEqualTo("Yesterday")
        }
    }

    /**
     * Tracking issue #4182: rooms duplicated in the room list around midnight.
     *
     * If the SDK ever leaks a list containing the same roomId twice (the suspected cause of #4182),
     * the UI mapper's `distinctBy` safety net in [RoomListDataSource.buildAndEmitAllRooms] must
     * remove the duplicate AND `analyticsService.trackError` must fire so the team can root-cause
     * it via Sentry.
     */
    @Test
    fun `when SDK summaries source contains duplicate roomIds, UI layer dedupes and reports trackError`() = runTest {
        val analyticsService = FakeAnalyticsService()
        val duplicatedSummaries = listOf(
            aRoomSummary(roomId = A_ROOM_ID),
            aRoomSummary(roomId = A_ROOM_ID),
            aRoomSummary(roomId = A_ROOM_ID_2),
        )
        val roomList = FakeDynamicRoomList(summaries = MutableStateFlow(duplicatedSummaries))
        val roomListService = FakeRoomListService(
            createRoomListLambda = { roomList }
        ).apply {
            postState(RoomListService.State.Running)
        }
        val roomListDataSource = createRoomListDataSource(
            roomListService = roomListService,
            analyticsService = analyticsService,
        )

        roomListDataSource.roomSummariesFlow.test {
            roomListDataSource.launchIn(backgroundScope)
            val list = awaitItem()
            assertThat(list.map { it.roomId }).containsExactly(A_ROOM_ID, A_ROOM_ID_2).inOrder()
            assertThat(analyticsService.trackedErrors).hasSize(1)
        }
    }

    /**
     * Tracking issue #4182.
     *
     * Targeted scenario: a `DateChanged` tick fires after an initial SDK emit, then a follow-up
     * SDK emit lands (mimicking "midnight, then a new message arrives"). Even though the diffCache
     * is bypassed during the rebuild (`useCache = false`), the final state must contain each
     * roomId exactly once and trackError must not fire on a happy path.
     */
    @Test
    fun `interleaved date change and SDK update with overlapping content does not produce duplicates`() = runTest {
        val analyticsService = FakeAnalyticsService()
        val summariesFlow = MutableStateFlow(
            listOf(
                aRoomSummary(roomId = A_ROOM_ID),
                aRoomSummary(roomId = A_ROOM_ID_2),
            )
        )
        val roomList = FakeDynamicRoomList(summaries = summariesFlow)
        val roomListService = FakeRoomListService(
            createRoomListLambda = { roomList }
        ).apply {
            postState(RoomListService.State.Running)
        }
        val dateTimeObserver = FakeDateTimeObserver()
        val roomListDataSource = createRoomListDataSource(
            roomListService = roomListService,
            dateTimeObserver = dateTimeObserver,
            analyticsService = analyticsService,
        )

        roomListDataSource.roomSummariesFlow.test {
            roomListDataSource.launchIn(backgroundScope)
            val initial = awaitItem()
            assertThat(initial.map { it.roomId }).containsExactly(A_ROOM_ID, A_ROOM_ID_2).inOrder()

            // Midnight ticks while the cache holds [A_ROOM_ID, A_ROOM_ID_2]
            dateTimeObserver.given(DateTimeObserver.Event.DateChanged(Instant.MIN, Instant.now()))
            val afterMidnight = awaitItem()
            assertThat(afterMidnight.map { it.roomId }).containsExactly(A_ROOM_ID, A_ROOM_ID_2).inOrder()

            // A new message bumps A_ROOM_ID — different unread count makes the StateFlow see this
            // as a new value
            summariesFlow.value = listOf(
                aRoomSummary(roomId = A_ROOM_ID, numUnreadMessages = 1),
                aRoomSummary(roomId = A_ROOM_ID_2),
            )
            val afterMessage = awaitItem()
            assertThat(afterMessage.map { it.roomId }).containsExactly(A_ROOM_ID, A_ROOM_ID_2).inOrder()
            assertThat(afterMessage.map { it.roomId }.toSet()).hasSize(afterMessage.size)

            // Second midnight rebuild after the new message
            dateTimeObserver.given(DateTimeObserver.Event.DateChanged(Instant.MIN, Instant.now()))
            val afterSecondMidnight = awaitItem()
            assertThat(afterSecondMidnight.map { it.roomId }).containsExactly(A_ROOM_ID, A_ROOM_ID_2).inOrder()
            assertThat(afterSecondMidnight.map { it.roomId }.toSet()).hasSize(afterSecondMidnight.size)

            assertThat(analyticsService.trackedErrors).isEmpty()
        }
    }

    @Test
    fun `regression test for race with DateTimeObserver and new items`() = runTest {
        val roomList = FakeDynamicRoomList(summaries = MutableStateFlow(listOf(aRoomSummary(), aRoomSummary(A_ROOM_ID_2))))
        val roomListService = FakeRoomListService(
            createRoomListLambda = { roomList }
        ).apply {
            postState(RoomListService.State.Running)
        }
        val dateTimeObserver = FakeDateTimeObserver()
        var dateFormatterResult = "Today"
        val dateFormatter = FakeDateFormatter { _, _, _ -> dateFormatterResult }
        val roomListDataSource = createRoomListDataSource(
            roomListService = roomListService,
            roomListRoomSummaryFactory = aRoomListRoomSummaryFactory(
                dateFormatter = dateFormatter,
            ),
            dateTimeObserver = dateTimeObserver,
        )
        roomListDataSource.roomSummariesFlow.test {
            // Observe room list items changes
            val job = roomListDataSource.launchIn(backgroundScope)
            // Get the initial room list
            val initialRoomList = awaitItem()
            assertThat(initialRoomList).hasSize(2)
            assertThat(initialRoomList[0].roomId).isEqualTo(A_ROOM_ID)
            assertThat(initialRoomList[0].timestamp).isEqualTo(dateFormatterResult)
            assertThat(initialRoomList[1].roomId).isEqualTo(A_ROOM_ID_2)
            assertThat(initialRoomList[1].timestamp).isEqualTo(dateFormatterResult)

            // Stop processing room list updates so we can force a race condition with the date time observer updates
            job.cancel()

            // Trigger a date change and a new item at the same time
            dateFormatterResult = "Yesterday"
            roomList.summaries.tryEmit(listOf(aRoomSummary(roomId = A_ROOM_ID), aRoomSummary(roomId = A_ROOM_ID_3), aRoomSummary(roomId = A_ROOM_ID_2)))
            dateTimeObserver.given(DateTimeObserver.Event.DateChanged(Instant.MIN, Instant.now()))

            // The race condition would have caused the cache indices to be corrupted and only 2 items would be emitted
            val rebuiltRoomList = awaitItem()
            assertThat(rebuiltRoomList).hasSize(3)
            assertThat(rebuiltRoomList[0].roomId).isEqualTo(A_ROOM_ID)
            assertThat(rebuiltRoomList[0].timestamp).isEqualTo(dateFormatterResult)
            assertThat(rebuiltRoomList[1].roomId).isEqualTo(A_ROOM_ID_3)
            assertThat(rebuiltRoomList[1].timestamp).isEqualTo(dateFormatterResult)
            assertThat(rebuiltRoomList[2].roomId).isEqualTo(A_ROOM_ID_2)
            assertThat(rebuiltRoomList[2].timestamp).isEqualTo(dateFormatterResult)

            // Restart processing room list updates
            roomListDataSource.launchIn(backgroundScope)

            // Check there is a new list and it's not the same as the previous one
            val newRoomList = awaitItem()
            assertThat(newRoomList).hasSize(3)
            assertThat(newRoomList[0].roomId).isEqualTo(A_ROOM_ID)
            assertThat(newRoomList[0].timestamp).isEqualTo(dateFormatterResult)
            assertThat(newRoomList[1].roomId).isEqualTo(A_ROOM_ID_3)
            assertThat(newRoomList[1].timestamp).isEqualTo(dateFormatterResult)
            assertThat(newRoomList[2].roomId).isEqualTo(A_ROOM_ID_2)
            assertThat(newRoomList[2].timestamp).isEqualTo(dateFormatterResult)
        }
    }

    @Test
    fun `with a big room map the inbox loads the newest chats a page at a time, other views load every chat`() = runTest {
        val roomList = FakeDynamicRoomList(summaries = MutableStateFlow(listOf(aRoomSummary())))
        val roomListService = FakeRoomListService(createRoomListLambda = { roomList })
        val now = 1_000_000_000L
        val map = (0 until 400).associate { RoomId("!r$it:example.com") to OmniaRoomFacts(null, now - it * 60_000L) }
        val roomIndex = object : OmniaRoomIndex {
            override val rooms = MutableStateFlow(map)
            override suspend fun refresh() = Unit
        }
        val omniaFilter = OmniaRoomListFilter()
        val roomListDataSource = createRoomListDataSource(roomListService = roomListService, omniaFilter = omniaFilter, omniaRoomIndex = roomIndex)
        roomListDataSource.launchIn(backgroundScope)
        runCurrent()
        val windowed = roomList.currentFilter.value
        val ids = ((windowed as RoomListFilter.All).filters[1] as RoomListFilter.Any).filters[0] as RoomListFilter.Identifiers
        // The newest page of the room map.
        assertThat(ids.values).containsAtLeastElementsIn((0 until OMNIA_ROOM_PAGE).map { RoomId("!r$it:example.com") })
        assertThat(ids.values).doesNotContain(RoomId("!r${OMNIA_ROOM_PAGE}:example.com"))

        // While the window's chats are still coming in (a first sync), the list's end is near but no page is asked for.
        roomListDataSource.updateVisibleRange(0..0)
        runCurrent()
        assertThat(roomList.currentFilter.value).isEqualTo(windowed)

        // Once they're loaded, scrolling near the end of the shown list asks for the next page.
        roomList.summaries.emit((0 until OMNIA_ROOM_PAGE).map { aRoomSummary(roomId = RoomId("!r$it:example.com")) })
        advanceTimeBy(1_000)
        runCurrent()
        roomListDataSource.updateVisibleRange(0..0)
        runCurrent()
        val nextIds = (((roomList.currentFilter.value as RoomListFilter.All).filters[1] as RoomListFilter.Any).filters[0] as RoomListFilter.Identifiers)
        assertThat(nextIds.values).contains(RoomId("!r${OMNIA_ROOM_PAGE}:example.com"))

        // The archive needs every chat.
        omniaFilter.showView(OmniaView.Archive)
        runCurrent()
        assertThat(roomList.currentFilter.value).isEqualTo(RoomListFilter.all())

        // So does a screen that asks.
        omniaFilter.showView(OmniaView.Inbox)
        runCurrent()
        assertThat(roomList.currentFilter.value).isNotEqualTo(RoomListFilter.all())
        val release = roomListDataSource.omnia.loadAllRooms()
        runCurrent()
        assertThat(roomList.currentFilter.value).isEqualTo(RoomListFilter.all())
        release()
        runCurrent()
        assertThat(roomList.currentFilter.value).isNotEqualTo(RoomListFilter.all())
    }

    @Test
    fun `an invite's time isn't kept as the chat's last message, so the joined chat with none sorts last`() = runTest {
        val invited = aRoomSummary(
            info = aRoomInfo(currentUserMembership = CurrentUserMembership.INVITED),
            latestEventValue = LatestEventValue.RoomInvite(timestamp = 1_000L, inviterId = null, invitedProfile = aProfileDetails()),
        )
        val roomList = FakeDynamicRoomList(summaries = MutableStateFlow(listOf(invited)))
        val roomListService = FakeRoomListService(createRoomListLambda = { roomList }).apply {
            postState(RoomListService.State.Running)
        }
        val messageTimes = InMemoryOmniaMessageTimes()
        val roomListDataSource = createRoomListDataSource(roomListService = roomListService, omniaMessageTimes = messageTimes)
        roomListDataSource.roomSummariesFlow.test {
            roomListDataSource.launchIn(backgroundScope)
            assertThat(awaitItem().single().latestEventTimestamp).isEqualTo(1_000L)
            cancelAndIgnoreRemainingEvents()
        }
        assertThat(messageTimes.timeOf(A_ROOM_ID)).isNull()
    }

    @Test
    fun `a business's code is only in Codes, a real person's chat stays in the inbox`() = runTest {
        val sentIn = object : OmniaChatsSentIn {
            override val changes = MutableStateFlow(0)
            override fun hasSent(roomId: RoomId, latestEventTime: Long?) = roomId.value != "!new:s"
        }
        val omniaFilter = OmniaRoomListFilter()
        val omnia = createRoomListDataSource(omniaFilter = omniaFilter, omniaChatsSentIn = sentIn).omnia
        val otp = "Your Uber code is 482913. Never share it."
        fun chat(id: String, name: String, text: String) = aRoomListRoomSummary(id = "!$id:s", name = name, latestEvent = LatestEvent.Synced(text))
            .copy(omniaIsPerson = true, numberOfUnreadNotifications = 1)
        val chats = listOf(
            chat("wrote", "Uber", otp).copy(isLowPriority = true),
            chat("pinned", "Uber", otp).copy(isFavorite = true),
            chat("new", "Shop", "Your code is 4821"),
            chat("friend", "Alice", "The door code is 4821"),
            chat("friend-pinned", "Bob", "The door code is 4821").copy(isFavorite = true),
            chat("group", "Uber", otp).copy(omniaIsPerson = false),
            chat("own", "Uber", otp).copy(omniaLatestIsOwn = true),
        )
        fun shown(view: OmniaView): List<String> {
            omniaFilter.showView(view)
            return omnia.arrange(chats).map { it.roomId.value }
        }
        assertThat(shown(OmniaView.Inbox)).containsExactly("!friend:s", "!group:s", "!own:s")
        assertThat(omnia.pinnedSummaries.value.map { it.roomId.value }).containsExactly("!friend-pinned:s")
        assertThat(omnia.unreadCount.value).isEqualTo(4)
        assertThat(shown(OmniaView.Codes)).containsExactly("!wrote:s", "!pinned:s", "!new:s")
        assertThat(shown(OmniaView.LowPriority)).isEmpty()
    }

    @Test
    fun `gone rooms are left out of the chat list and invites are not queried as gone`() = runTest {
        val joinedA = aRoomSummary(info = aRoomInfo(id = A_ROOM_ID, name = "A"))
        val joinedB = aRoomSummary(info = aRoomInfo(id = A_ROOM_ID_2, name = "B"))
        val inviteC = aRoomSummary(
            info = aRoomInfo(id = A_ROOM_ID_3, name = "C", currentUserMembership = CurrentUserMembership.INVITED),
        )
        val roomList = FakeDynamicRoomList(summaries = MutableStateFlow(listOf(joinedA, joinedB, inviteC)))
        val roomListService = FakeRoomListService(createRoomListLambda = { roomList }).apply {
            postState(RoomListService.State.Running)
        }
        val asked = mutableListOf<RoomId>()
        val goneState = MutableStateFlow<Set<RoomId>>(emptySet())
        val goneRooms = object : OmniaGoneRooms {
            override val gone = goneState
            override fun askAbout(roomIds: Collection<RoomId>, roomMap: Map<RoomId, OmniaRoomFacts>) {
                asked += roomIds
            }
        }
        val roomListDataSource = createRoomListDataSource(
            roomListService = roomListService,
            omniaGoneRooms = goneRooms,
        )
        roomListDataSource.roomSummariesFlow.test {
            roomListDataSource.launchIn(backgroundScope)
            val initial = awaitItem()
            assertThat(initial.map { it.roomId }).containsExactly(A_ROOM_ID, A_ROOM_ID_2, A_ROOM_ID_3)
            assertThat(asked).containsExactly(A_ROOM_ID, A_ROOM_ID_2)

            goneState.value = setOf(A_ROOM_ID_2)
            val updated = awaitItem()
            assertThat(updated.map { it.roomId }).containsExactly(A_ROOM_ID, A_ROOM_ID_3)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `snoozing a chat redoes the room window`() = runTest {
        val roomList = FakeDynamicRoomList(summaries = MutableStateFlow(listOf(aRoomSummary())))
        val roomListService = FakeRoomListService(createRoomListLambda = { roomList })
        val now = 1_000_000_000L
        val map = (0 until 400).associate { RoomId("!r$it:example.com") to OmniaRoomFacts(null, now - it * 60_000L) }
        val roomIndex = object : OmniaRoomIndex {
            override val rooms = MutableStateFlow(map)
            override suspend fun refresh() = Unit
        }
        val reminders = anOmniaReminders()
        val roomListDataSource = createRoomListDataSource(
            roomListService = roomListService,
            omniaRoomIndex = roomIndex,
            omniaReminders = reminders,
        )
        roomListDataSource.launchIn(backgroundScope)
        runCurrent()
        fun windowIds(): List<RoomId> {
            val inbox = (roomList.currentFilter.value as RoomListFilter.All).filters[1] as RoomListFilter.Any
            return (inbox.filters[0] as RoomListFilter.Identifiers).values
        }
        val newest = RoomId("!r0:example.com")
        val nextOut = RoomId("!r${OMNIA_ROOM_PAGE}:example.com")
        assertThat(windowIds()).contains(newest)
        assertThat(windowIds()).doesNotContain(nextOut)

        // Snoozed until tomorrow: it leaves the window, and the next chat takes its place.
        val snoozedAt = System.currentTimeMillis()
        assertThat(reminders.set(newest, name = null, at = snoozedAt + 86_400_000L, snooze = true, now = snoozedAt).isSuccess).isTrue()
        runCurrent()
        assertThat(windowIds()).doesNotContain(newest)
        assertThat(windowIds()).contains(nextOut)

        // Unsnoozed: back in the window.
        assertThat(reminders.set(newest, name = null, at = null).isSuccess).isTrue()
        runCurrent()
        assertThat(windowIds()).contains(newest)
        assertThat(windowIds()).doesNotContain(nextOut)
    }

    private fun TestScope.createRoomListDataSource(
        roomListService: FakeRoomListService = FakeRoomListService(),
        roomListRoomSummaryFactory: RoomListRoomSummaryFactory = aRoomListRoomSummaryFactory(),
        notificationSettingsService: FakeNotificationSettingsService = FakeNotificationSettingsService(),
        dateTimeObserver: FakeDateTimeObserver = FakeDateTimeObserver(),
        analyticsService: FakeAnalyticsService = FakeAnalyticsService(),
        omniaFilter: OmniaRoomListFilter = OmniaRoomListFilter(),
        omniaRoomIndex: OmniaRoomIndex = OmniaRoomIndex.None,
        omniaGoneRooms: OmniaGoneRooms = OmniaGoneRooms.None,
        omniaMessageTimes: OmniaMessageTimes = InMemoryOmniaMessageTimes(),
        omniaReminders: OmniaReminders = anOmniaReminders(),
        omniaChatsSentIn: OmniaChatsSentIn = OmniaChatsSentIn.None,
    ) = RoomListDataSource(
        roomListService = roomListService,
        roomListRoomSummaryFactory = roomListRoomSummaryFactory,
        coroutineDispatchers = testCoroutineDispatchers(),
        notificationSettingsService = notificationSettingsService,
        sessionCoroutineScope = backgroundScope,
        dateTimeObserver = dateTimeObserver,
        analyticsService = analyticsService,
        omnia = OmniaRoomListArranger(
            roomListService = roomListService,
            coroutineDispatchers = testCoroutineDispatchers(),
            sessionCoroutineScope = backgroundScope,
            omniaFilter = omniaFilter,
            omniaArchive = anOmniaArchive(),
            omniaMergedChats = anOmniaMergedChats(),
            omniaFolders = anOmniaFolders(),
            omniaHidden = anOmniaHidden(),
            omniaContacts = anOmniaContacts(),
            omniaChatOverrides = anOmniaChatOverrides(),
            omniaReminders = omniaReminders,
            omniaTranslations = NoOmniaTranslations,
            omniaMessageTimes = omniaMessageTimes,
            omniaMessageScheduler = NoOmniaMessageScheduler,
            omniaRoomIndex = omniaRoomIndex,
            omniaGoneRooms = omniaGoneRooms,
            omniaTelegramExtras = OmniaTelegramExtras.None,
            omniaChatsSentIn = omniaChatsSentIn,
            omniaTyping = OmniaChatListTyping.None,
        ),
    )
}
