/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.UniqueId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.core.toRoomIdOrAlias
import io.element.android.libraries.matrix.api.room.CreateTimelineParams
import io.element.android.libraries.matrix.api.room.RoomMembersState
import io.element.android.libraries.matrix.api.timeline.MatrixTimelineItem
import io.element.android.libraries.matrix.api.timeline.Timeline
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.matrix.test.room.FakeBaseRoom
import io.element.android.libraries.matrix.test.room.FakeJoinedRoom
import io.element.android.libraries.matrix.test.room.aRoomInfo
import io.element.android.libraries.matrix.test.room.aRoomMember
import io.element.android.libraries.matrix.test.timeline.FakeTimeline
import io.element.android.libraries.matrix.test.timeline.aMessageContent
import io.element.android.libraries.matrix.test.timeline.anEventTimelineItem
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

class OmniaMergedRoomTest {
    private val me = aRoomMember(userId = UserId("@alice:example.com"))
    private val alexDiscord = aRoomMember(userId = UserId("@discord_1:example.com"), displayName = "alex")
    private val alexFacebook = aRoomMember(userId = UserId("@facebook_1:example.com"), displayName = "Alex Smith")

    @Test
    fun `a merged chat's members are the main room's then the other rooms', each once`() {
        val main = RoomMembersState.Ready(persistentListOf(me, alexDiscord))
        val other = RoomMembersState.Ready(persistentListOf(me, alexFacebook))
        val merged = main.withMembersOf(listOf(other, RoomMembersState.Unknown))
        assertThat((merged as RoomMembersState.Ready).roomMembers).containsExactly(me, alexDiscord, alexFacebook).inOrder()
    }

    @Test
    fun `the main room's loading state is kept`() {
        val other = RoomMembersState.Ready(persistentListOf(alexFacebook))
        assertThat(RoomMembersState.Unknown.withMembersOf(listOf(other))).isEqualTo(RoomMembersState.Unknown)
        assertThat(RoomMembersState.Pending(null).withMembersOf(listOf(other))).isEqualTo(RoomMembersState.Pending(null))
        assertThat(RoomMembersState.Pending(persistentListOf(me)).withMembersOf(listOf(other)))
            .isEqualTo(RoomMembersState.Pending(persistentListOf(me, alexFacebook)))
    }

    @Test
    fun `pinned messages, media gallery, and pinnedEventIds merge across all rooms and close cleanly`() = runTest {
        val mainId = RoomId("!main:example.com")
        val otherId = RoomId("!other:example.com")
        val pinA = EventId("\$pinA:example.com")
        val pinB = EventId("\$pinB:example.com")
        val noMore = MutableStateFlow(Timeline.PaginationStatus(isPaginating = false, hasMoreToLoad = false))
        val mainPinned = FakeTimeline(
            timelineItems = MutableStateFlow(
                listOf(MatrixTimelineItem.Event(UniqueId("a"), anEventTimelineItem(eventId = pinA, timestamp = 10, content = aMessageContent("A"))))
            ),
            backwardPaginationStatus = noMore,
        )
        val otherPinned = FakeTimeline(
            timelineItems = MutableStateFlow(
                listOf(MatrixTimelineItem.Event(UniqueId("b"), anEventTimelineItem(eventId = pinB, timestamp = 20, content = aMessageContent("B"))))
            ),
            backwardPaginationStatus = noMore,
        )
        val mainRoom = FakeJoinedRoom(
            baseRoom = FakeBaseRoom(
                roomId = mainId,
                initialRoomInfo = aRoomInfo(id = mainId, pinnedEventIds = persistentListOf(pinA)),
                roomCoroutineScope = backgroundScope,
                subscribeToSyncLambda = {},
                updateMembersResult = {},
            ),
            roomCoroutineScope = backgroundScope,
            createTimelineResult = { Result.success(mainPinned) },
        )
        val otherRoom = FakeJoinedRoom(
            baseRoom = FakeBaseRoom(
                roomId = otherId,
                initialRoomInfo = aRoomInfo(id = otherId, pinnedEventIds = persistentListOf(pinB)),
                roomCoroutineScope = backgroundScope,
                subscribeToSyncLambda = {},
                updateMembersResult = {},
            ),
            roomCoroutineScope = backgroundScope,
            createTimelineResult = { Result.success(otherPinned) },
        )
        val client = FakeMatrixClient(
            getAccountDataLambda = { Result.success("""{"chats":[{"rooms":["${mainId.value}","${otherId.value}"]}]}""") },
        ).apply {
            givenGetRoomResult(otherId, otherRoom)
        }
        val mergedChats = OmniaMergedChats(client, backgroundScope)
        runCurrent()

        val mergedRoom = mergedChats.mergedRoom(mainRoom, client)
        runCurrent()

        assertThat(mergedRoom.roomInfoFlow.first { it.pinnedEventIds.size == 2 }.pinnedEventIds)
            .containsExactly(pinA, pinB).inOrder()

        val pinnedTimeline = mergedRoom.createTimeline(CreateTimelineParams.PinnedOnly).getOrThrow()
        val items = pinnedTimeline.timelineItems.first { list -> list.filterIsInstance<MatrixTimelineItem.Event>().size == 2 }
        assertThat(items.filterIsInstance<MatrixTimelineItem.Event>().map { it.eventId }).containsExactly(pinA, pinB).inOrder()

        pinnedTimeline.close()
        assertThat(mainPinned.closeCounter).isEqualTo(1)
        assertThat(otherPinned.closeCounter).isEqualTo(1)
    }

    @Test
    fun `mergedRoom deduplicates across screen recreation and destroys secondary rooms once on close`() = runTest {
        val mainId = RoomId("!main-rot:example.com")
        val otherId = RoomId("!other-rot:example.com")
        val roomScope = CoroutineScope(coroutineContext + Job())
        var subscribeCount = 0
        val mainRoom = FakeJoinedRoom(
            baseRoom = FakeBaseRoom(
                roomId = mainId,
                initialRoomInfo = aRoomInfo(id = mainId),
                roomCoroutineScope = roomScope,
                subscribeToSyncLambda = {},
                updateMembersResult = {},
            ),
            roomCoroutineScope = roomScope,
        )
        val otherBaseRoom = FakeBaseRoom(
            roomId = otherId,
            initialRoomInfo = aRoomInfo(id = otherId),
            roomCoroutineScope = roomScope,
            subscribeToSyncLambda = { subscribeCount++ },
            updateMembersResult = {},
        )
        val otherRoom = FakeJoinedRoom(
            baseRoom = otherBaseRoom,
            roomCoroutineScope = roomScope,
        )
        val client = FakeMatrixClient(
            getAccountDataLambda = { Result.success("""{"chats":[{"rooms":["${mainId.value}","${otherId.value}"]}]}""") },
        ).apply {
            givenGetRoomResult(otherId, otherRoom)
        }
        val mergedChats = OmniaMergedChats(client, backgroundScope)
        runCurrent()

        val first = mergedChats.mergedRoom(mainRoom, client)
        // Secondary room matches immediately (even before secondary rooms finish loading, and under wrappers).
        assertThat(first.omniaMatches(otherId.toRoomIdOrAlias())).isTrue()
        val second = mergedChats.mergedRoom(mainRoom, client)
        runCurrent()

        assertThat(second).isSameInstanceAs(first)
        assertThat(subscribeCount).isEqualTo(1)
        val wrapped = omniaOverriddenRoom(
            omniaTranslatingRoom(first, OmniaTranslations.None),
            OmniaChatOverrides(client, backgroundScope),
        )
        assertThat(wrapped.omniaMatches(mainId.toRoomIdOrAlias())).isTrue()
        assertThat(wrapped.omniaMatches(otherId.toRoomIdOrAlias())).isTrue()
        assertThat(wrapped.omniaMatches(RoomId("!unrelated:example.com").toRoomIdOrAlias())).isFalse()

        // If activity recreation creates a new main JoinedRoom without destroying the old one first,
        // the stale secondary room is destroyed immediately instead of leaking alongside the replacement.
        val replacementScope = CoroutineScope(coroutineContext + Job())
        val replacementMain = FakeJoinedRoom(
            baseRoom = FakeBaseRoom(
                roomId = mainId,
                initialRoomInfo = aRoomInfo(id = mainId),
                roomCoroutineScope = replacementScope,
                subscribeToSyncLambda = {},
                updateMembersResult = {},
            ),
            roomCoroutineScope = replacementScope,
        )
        val replacementOtherBase = FakeBaseRoom(
            roomId = otherId,
            initialRoomInfo = aRoomInfo(id = otherId),
            roomCoroutineScope = replacementScope,
            subscribeToSyncLambda = {},
            updateMembersResult = {},
        )
        client.givenGetRoomResult(otherId, FakeJoinedRoom(baseRoom = replacementOtherBase, roomCoroutineScope = replacementScope))

        mergedChats.mergedRoom(replacementMain, client)
        runCurrent()
        otherBaseRoom.assertDestroyed()

        replacementScope.cancel()
        roomScope.cancel()
        runCurrent()
        replacementOtherBase.assertDestroyed()
    }
}
