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
import io.element.android.libraries.matrix.api.timeline.MatrixTimelineItem
import io.element.android.libraries.matrix.api.timeline.MsgType
import io.element.android.libraries.matrix.api.timeline.ReceiptType
import io.element.android.libraries.matrix.api.timeline.Timeline
import io.element.android.libraries.matrix.api.timeline.item.event.EventOrTransactionId
import io.element.android.libraries.matrix.api.timeline.item.virtual.VirtualTimelineItem
import io.element.android.libraries.matrix.test.timeline.FakeTimeline
import io.element.android.libraries.matrix.test.timeline.aMessageContent
import io.element.android.libraries.matrix.test.timeline.anEventTimelineItem
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

class MergedTimelineTest {
    private val roomA = RoomId("!a:example.com")
    private val roomB = RoomId("!b:example.com")

    @Test
    fun `messages from both rooms are interleaved by send time`() {
        val merged = mergeTimelineItems(
            main = MemberItems(member(roomA), listOf(event("a1", 10), event("a2", 30)), hasMoreToLoad = false),
            others = listOf(MemberItems(member(roomB), listOf(event("b1", 20), event("b2", 40)), hasMoreToLoad = false)),
            now = { 0 },
        )
        assertThat(merged.eventNames()).containsExactly("a1", "b1", "a2", "b2").inOrder()
    }

    @Test
    fun `messages older than a room's loaded history wait until it has loaded more`() {
        val merged = mergeTimelineItems(
            // Room A could have more messages before 25, so b1 (at 20) isn't shown yet.
            main = MemberItems(member(roomA), listOf(event("a1", 25), event("a2", 30)), hasMoreToLoad = true),
            others = listOf(MemberItems(member(roomB), listOf(event("b1", 20), event("b2", 40)), hasMoreToLoad = false)),
            now = { 0 },
        )
        assertThat(merged.eventNames()).containsExactly("a1", "a2", "b2").inOrder()
        assertThat(merged.first().isBackwardLoadingIndicator()).isTrue()
    }

    @Test
    fun `a loading indicator replaces the main room's beginning while another room has more to load`() {
        val roomBeginning = MatrixTimelineItem.Virtual(UniqueId("beginning"), VirtualTimelineItem.RoomBeginning)
        val merged = mergeTimelineItems(
            main = MemberItems(member(roomA), listOf(roomBeginning, event("a1", 30)), hasMoreToLoad = false),
            others = listOf(MemberItems(member(roomB), listOf(event("b1", 40)), hasMoreToLoad = true)),
            now = { 0 },
        )
        assertThat(merged.first().isBackwardLoadingIndicator()).isTrue()
        assertThat(merged).doesNotContain(roomBeginning)
    }

    @Test
    fun `actions go to the message's room and new messages to the latest message's room`() = runTest {
        val timelineA = FakeTimeline(timelineItems = MutableStateFlow(listOf(event("a1", 10))), backwardPaginationStatus = noMoreToLoad())
        val timelineB = FakeTimeline(timelineItems = MutableStateFlow(listOf(event("b1", 20))), backwardPaginationStatus = noMoreToLoad())
        val reactedIn = mutableListOf<String>()
        timelineA.toggleReactionLambda = { _, _ ->
            reactedIn += "A"
            Result.success(true)
        }
        timelineB.toggleReactionLambda = { _, _ ->
            reactedIn += "B"
            Result.success(true)
        }
        val merged = createMergedTimeline(timelineA, timelineB)

        merged.timelineItems.first { it.eventNames().size == 2 }
        runCurrent()
        merged.toggleReaction("👍", EventOrTransactionId.Event(eventId("b1")))
        merged.toggleReaction("👍", EventOrTransactionId.Event(eventId("a1")))
        assertThat(reactedIn).containsExactly("B", "A").inOrder()
        assertThat(merged.sendRoomId.value).isEqualTo(roomB)

        merged.selectSendRoom(roomA)
        runCurrent()
        assertThat(merged.sendRoomId.value).isEqualTo(roomA)
    }

    @Test
    fun `replying sends to the message's room and makes it the chosen room, and messages know their network`() = runTest {
        val timelineA = FakeTimeline(timelineItems = MutableStateFlow(listOf(event("a1", 10))), backwardPaginationStatus = noMoreToLoad())
        val timelineB = FakeTimeline(timelineItems = MutableStateFlow(listOf(event("b1", 20))), backwardPaginationStatus = noMoreToLoad())
        val repliedIn = mutableListOf<String>()
        timelineA.replyMessageLambda = { _, _, _, _, _, _ ->
            repliedIn += "A"
            Result.success(Unit)
        }
        timelineB.replyMessageLambda = { _, _, _, _, _, _ ->
            repliedIn += "B"
            Result.success(Unit)
        }
        val merged = MergedTimeline(main = member(roomA, timelineA), coroutineScope = backgroundScope, now = { 0 }).apply {
            addMember(MergedTimeline.Member(roomB, OmniaNetwork.Signal, "Alice", timelineB))
        }

        merged.timelineItems.first { it.eventNames().size == 2 }
        runCurrent()
        assertThat(merged.networkOf(EventOrTransactionId.Event(eventId("b1")))).isEqualTo(OmniaNetwork.Signal)
        assertThat(merged.networkOf(EventOrTransactionId.Event(eventId("a1")))).isEqualTo(OmniaNetwork.WhatsApp)

        merged.selectSendRoom(roomB)
        merged.replyMessage(eventId("a1"), "hi", null, emptyList(), fromNotification = false, msgType = MsgType.MSG_TYPE_TEXT)
        runCurrent()
        assertThat(repliedIn).containsExactly("A")
        assertThat(merged.sendRoomId.value).isEqualTo(roomA)
    }

    @Test
    fun `the latest incoming room is where the other person last wrote, not where you did`() = runTest {
        val timelineA = FakeTimeline(timelineItems = MutableStateFlow(listOf(event("a1", 10))), backwardPaginationStatus = noMoreToLoad())
        val timelineB = FakeTimeline(timelineItems = MutableStateFlow(listOf(event("b1", 20, isOwn = true))), backwardPaginationStatus = noMoreToLoad())
        val merged = createMergedTimeline(timelineA, timelineB)

        merged.timelineItems.first { it.eventNames().size == 2 }
        runCurrent()
        assertThat(merged.latestIncomingRoom.value).isEqualTo(roomA)
        assertThat(merged.sendRoomId.value).isEqualTo(roomB)
    }

    @Test
    fun `a room chosen just before sending is used at once`() = runTest {
        val timelineA = FakeTimeline(timelineItems = MutableStateFlow(listOf(event("a1", 10))), backwardPaginationStatus = noMoreToLoad())
        val timelineB = FakeTimeline(timelineItems = MutableStateFlow(listOf(event("b1", 20))), backwardPaginationStatus = noMoreToLoad())
        val sentIn = mutableListOf<String>()
        timelineA.sendMessageLambda = { _, _, _, _, _ ->
            sentIn += "A"
            Result.success(Unit)
        }
        val merged = createMergedTimeline(timelineA, timelineB)
        merged.timelineItems.first { it.eventNames().size == 2 }
        runCurrent()

        merged.selectSendRoom(roomA)
        merged.sendMessage("hi", null, emptyList())
        assertThat(sentIn).containsExactly("A")
    }

    @Test
    fun `sendReadReceipt marks the highest-timestamp message in other rooms even when items are out of order`() = runTest {
        val timelineA = FakeTimeline(timelineItems = MutableStateFlow(listOf(event("a1", 50))), backwardPaginationStatus = noMoreToLoad())
        // Backfilled older message (t=10) appears after a newer one (t=40) in raw SDK items.
        val timelineB = FakeTimeline(
            timelineItems = MutableStateFlow(listOf(event("bNewer", 40), event("bBackfilled", 10), event("bFuture", 60))),
            backwardPaginationStatus = noMoreToLoad(),
        )
        val receiptsA = mutableListOf<EventId>()
        val receiptsB = mutableListOf<EventId>()
        timelineA.sendReadReceiptLambda = { id, _ ->
            receiptsA += id
            Result.success(Unit)
        }
        timelineB.sendReadReceiptLambda = { id, _ ->
            receiptsB += id
            Result.success(Unit)
        }
        val merged = createMergedTimeline(timelineA, timelineB)
        merged.timelineItems.first { it.eventNames().size == 4 }
        runCurrent()

        merged.sendReadReceipt(eventId("a1"), ReceiptType.READ)
        assertThat(receiptsA).containsExactly(eventId("a1"))
        assertThat(receiptsB).containsExactly(eventId("bNewer"))
    }

    @Test
    fun `default send room ignores newer bridge bot notices`() = runTest {
        val botNotice = MatrixTimelineItem.Event(
            uniqueId = UniqueId("bot"),
            event = anEventTimelineItem(
                eventId = eventId("bot"),
                sender = UserId("@whatsappbot:example.com"),
                timestamp = 99,
                content = aMessageContent(body = "bridge notice"),
                isOwn = false,
            ),
        )
        val timelineA = FakeTimeline(timelineItems = MutableStateFlow(listOf(event("a1", 20))), backwardPaginationStatus = noMoreToLoad())
        val timelineB = FakeTimeline(timelineItems = MutableStateFlow(listOf(event("b1", 10), botNotice)), backwardPaginationStatus = noMoreToLoad())
        val merged = createMergedTimeline(timelineA, timelineB)
        merged.timelineItems.first { it.eventNames().size == 3 }
        runCurrent()

        assertThat(merged.sendRoomId.value).isEqualTo(roomA)
    }

    private fun TestScope.createMergedTimeline(timelineA: Timeline, timelineB: Timeline): MergedTimeline {
        return MergedTimeline(main = member(roomA, timelineA), coroutineScope = backgroundScope, now = { 0 }).apply {
            addMember(member(roomB, timelineB))
        }
    }

    private fun member(roomId: RoomId, timeline: Timeline = FakeTimeline()) = MergedTimeline.Member(roomId, OmniaNetwork.WhatsApp, "Alice", timeline)

    private fun noMoreToLoad() = MutableStateFlow(Timeline.PaginationStatus(isPaginating = false, hasMoreToLoad = false))

    private fun eventId(name: String) = EventId("\$$name:example.com")

    private fun event(name: String, timestamp: Long, isOwn: Boolean = false) = MatrixTimelineItem.Event(
        uniqueId = UniqueId(name),
        event = anEventTimelineItem(eventId = eventId(name), timestamp = timestamp, content = aMessageContent(body = name), isOwn = isOwn),
    )

    private fun List<MatrixTimelineItem>.eventNames() = filterIsInstance<MatrixTimelineItem.Event>()
        .map { it.eventId!!.value.removePrefix("\$").substringBefore(':') }

    private fun MatrixTimelineItem.isBackwardLoadingIndicator(): Boolean {
        val virtual = (this as? MatrixTimelineItem.Virtual)?.virtual
        return virtual is VirtualTimelineItem.LoadingIndicator && virtual.direction == Timeline.PaginationDirection.BACKWARDS
    }
}
