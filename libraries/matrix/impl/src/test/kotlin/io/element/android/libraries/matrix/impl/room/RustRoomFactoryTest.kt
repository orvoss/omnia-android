/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

@file:OptIn(ExperimentalCoroutinesApi::class)

package io.element.android.libraries.matrix.impl.room

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.featureflag.test.FakeFeatureFlagService
import io.element.android.libraries.matrix.api.room.CurrentUserMembership
import io.element.android.libraries.matrix.api.room.RoomMembershipObserver
import io.element.android.libraries.matrix.impl.fixtures.factories.aRustRoomInfo
import io.element.android.libraries.matrix.impl.fixtures.fakes.FakeFfiRoom
import io.element.android.libraries.matrix.impl.fixtures.fakes.FakeFfiRoomListService
import io.element.android.libraries.matrix.impl.fixtures.fakes.FakeFfiTimeline
import io.element.android.libraries.matrix.test.A_DEVICE_ID
import io.element.android.libraries.matrix.test.A_ROOM_ID
import io.element.android.libraries.matrix.test.A_ROOM_ID_2
import io.element.android.libraries.matrix.test.A_SESSION_ID
import io.element.android.libraries.matrix.test.roomlist.FakeRoomListService
import io.element.android.services.analytics.test.FakeAnalyticsService
import io.element.android.services.toolbox.test.systemclock.FakeSystemClock
import io.element.android.tests.testutils.testCoroutineDispatchers
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.matrix.rustcomponents.sdk.Membership

class RustRoomFactoryTest {
    @Test
    fun `reopening a chat that subscribed to sync reuses its warm live timeline`() = runTest {
        var timelineCreations = 0
        val createdTimelines = mutableListOf<FakeFfiTimeline>()
        val roomListService = FakeFfiRoomListService(
            roomsById = mapOf(
                A_ROOM_ID.value to {
                    FakeFfiRoom(
                        roomId = A_ROOM_ID,
                        roomInfo = aRustRoomInfo(id = A_ROOM_ID.value, membership = Membership.JOINED),
                        testScope = backgroundScope,
                        timelineWithConfigurationLambda = {
                            timelineCreations++
                            FakeFfiTimeline().also(createdTimelines::add)
                        },
                    )
                }
            )
        )
        val factory = createFactory(innerRoomListService = roomListService)

        val first = (factory.getJoinedRoomOrPreview(A_ROOM_ID, emptyList()) as GetRoomResult.Joined).joinedRoom
        first.subscribeToSync()
        first.destroy()
        assertThat(timelineCreations).isEqualTo(1)
        assertThat(createdTimelines.single().closeCount).isEqualTo(0)

        // Reopening within TTL reuses the warm timeline without calling timelineWithConfiguration again.
        val second = (factory.getJoinedRoomOrPreview(A_ROOM_ID, emptyList()) as GetRoomResult.Joined).joinedRoom
        assertThat(timelineCreations).isEqualTo(1)

        // Closing again after subscribing returns it to the cache; destroying the factory closes it.
        second.subscribeToSync()
        second.destroy()
        assertThat(createdTimelines.single().closeCount).isEqualTo(0)

        factory.destroy()
        assertThat(createdTimelines.single().closeCount).isEqualTo(1)
    }

    @Test
    fun `background room opens that never subscribe to sync do not cache timelines`() = runTest {
        var timelineCreations = 0
        val createdTimelines = mutableListOf<FakeFfiTimeline>()
        val roomListService = FakeFfiRoomListService(
            roomsById = mapOf(
                A_ROOM_ID.value to {
                    FakeFfiRoom(
                        roomId = A_ROOM_ID,
                        roomInfo = aRustRoomInfo(id = A_ROOM_ID.value, membership = Membership.JOINED),
                        testScope = backgroundScope,
                        timelineWithConfigurationLambda = {
                            timelineCreations++
                            FakeFfiTimeline().also(createdTimelines::add)
                        },
                    )
                }
            )
        )
        val factory = createFactory(innerRoomListService = roomListService)

        val room = (factory.getJoinedRoomOrPreview(A_ROOM_ID, emptyList()) as GetRoomResult.Joined).joinedRoom
        room.destroy()

        assertThat(timelineCreations).isEqualTo(1)
        assertThat(createdTimelines.single().closeCount).isEqualTo(1)

        val reopened = (factory.getJoinedRoomOrPreview(A_ROOM_ID, emptyList()) as GetRoomResult.Joined).joinedRoom
        assertThat(timelineCreations).isEqualTo(2)
        reopened.destroy()
        factory.destroy()
    }

    @Test
    fun `leaving a room evicts its warm timeline`() = runTest {
        val createdTimelines = mutableListOf<FakeFfiTimeline>()
        val membershipObserver = RoomMembershipObserver()
        val roomListService = FakeFfiRoomListService(
            roomsById = mapOf(
                A_ROOM_ID.value to {
                    FakeFfiRoom(
                        roomId = A_ROOM_ID,
                        roomInfo = aRustRoomInfo(id = A_ROOM_ID.value, membership = Membership.JOINED),
                        testScope = backgroundScope,
                        timelineWithConfigurationLambda = { FakeFfiTimeline().also(createdTimelines::add) },
                    )
                }
            )
        )
        val factory = createFactory(
            innerRoomListService = roomListService,
            roomMembershipObserver = membershipObserver,
        )

        val room = (factory.getJoinedRoomOrPreview(A_ROOM_ID, emptyList()) as GetRoomResult.Joined).joinedRoom
        room.subscribeToSync()
        room.destroy()
        assertThat(createdTimelines.single().closeCount).isEqualTo(0)

        membershipObserver.notifyUserLeftRoom(A_ROOM_ID, isSpace = false, membershipBeforeLeft = CurrentUserMembership.JOINED)
        runCurrent()
        assertThat(createdTimelines.single().closeCount).isEqualTo(1)

        factory.destroy()
    }

    @Test
    fun `opening different rooms runs concurrently without blocking behind another room`() = runTest {
        val roomAStarted = CompletableDeferred<Unit>()
        val releaseRoomA = CompletableDeferred<Unit>()
        val roomListService = FakeFfiRoomListService(
            roomsById = mapOf(
                A_ROOM_ID.value to {
                    FakeFfiRoom(
                        roomId = A_ROOM_ID,
                        roomInfo = aRustRoomInfo(id = A_ROOM_ID.value, membership = Membership.JOINED),
                        testScope = backgroundScope,
                        timelineWithConfigurationLambda = {
                            roomAStarted.complete(Unit)
                            releaseRoomA.await()
                            FakeFfiTimeline()
                        },
                    )
                },
                A_ROOM_ID_2.value to {
                    FakeFfiRoom(
                        roomId = A_ROOM_ID_2,
                        roomInfo = aRustRoomInfo(id = A_ROOM_ID_2.value, membership = Membership.JOINED),
                        testScope = backgroundScope,
                        timelineWithConfigurationLambda = { FakeFfiTimeline() },
                    )
                },
            )
        )
        val factory = createFactory(innerRoomListService = roomListService)

        val deferredA = async { factory.getJoinedRoomOrPreview(A_ROOM_ID, emptyList()) }
        roomAStarted.await()

        // Room B must complete even while Room A is blocked inside timelineWithConfiguration.
        val resultB = factory.getJoinedRoomOrPreview(A_ROOM_ID_2, emptyList())
        assertThat(resultB).isInstanceOf(GetRoomResult.Joined::class.java)
        assertThat(deferredA.isCompleted).isFalse()

        releaseRoomA.complete(Unit)
        val resultA = deferredA.await()
        assertThat(resultA).isInstanceOf(GetRoomResult.Joined::class.java)

        resultA?.room?.destroy()
        resultB?.room?.destroy()
        factory.destroy()
    }

    private fun TestScope.createFactory(
        innerRoomListService: FakeFfiRoomListService,
        roomMembershipObserver: RoomMembershipObserver = RoomMembershipObserver(),
        systemClock: FakeSystemClock = FakeSystemClock(epochMillisResult = 1_000L),
    ): RustRoomFactory {
        val dispatchers = testCoroutineDispatchers()
        return RustRoomFactory(
            sessionId = A_SESSION_ID,
            deviceId = A_DEVICE_ID,
            notificationSettingsService = io.element.android.libraries.matrix.test.notificationsettings.FakeNotificationSettingsService(),
            sessionCoroutineScope = backgroundScope,
            dispatchers = dispatchers,
            systemClock = systemClock,
            roomContentForwarder = RoomContentForwarder(innerRoomListService),
            roomListService = FakeRoomListService(),
            innerRoomListService = innerRoomListService,
            roomSyncSubscriber = RoomSyncSubscriber(innerRoomListService, dispatchers),
            timelineEventFilterFactory = FakeTimelineEventFilterFactory(),
            featureFlagService = FakeFeatureFlagService(),
            roomMembershipObserver = roomMembershipObserver,
            roomInfoMapper = RoomInfoMapper(),
            analyticsService = FakeAnalyticsService(),
        )
    }
}
