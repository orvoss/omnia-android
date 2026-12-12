/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.UniqueId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.timeline.MatrixTimelineItem
import io.element.android.libraries.matrix.api.timeline.Timeline
import io.element.android.libraries.matrix.api.timeline.item.event.LocalEventSendState
import io.element.android.libraries.matrix.api.timeline.item.event.MessageContent
import io.element.android.libraries.matrix.api.timeline.item.event.NoticeMessageType
import io.element.android.libraries.matrix.api.timeline.item.virtual.VirtualTimelineItem
import io.element.android.libraries.matrix.test.timeline.aMessageContent
import io.element.android.libraries.matrix.test.timeline.anEventTimelineItem
import org.junit.Test

class TimelineOrderTest {
    // One "day" is 100 ms here, so timestamps 0-99 are day 0, 100-199 are day 1... A gap of 50 ms gets a time divider.
    private fun List<MatrixTimelineItem>.arranged() = arrangedForOmnia(timeGapMillis = 50, dayOf = { it / 100 })

    @Test
    fun `a timeline already in send order keeps its order, with omnia's day dividers`() {
        val items = listOf(dayDivider(0), event("a", 10), event("b", 20), readMarker(), event("c", 30))
        val arranged = items.arranged()
        assertThat(arranged.describe()).containsExactly("day 0", "a", "b", "read marker", "c").inOrder()
        val divider = (arranged.first() as MatrixTimelineItem.Virtual).virtual as VirtualTimelineItem.DayDivider
        assertThat(divider.omnia).isEqualTo(VirtualTimelineItem.OmniaDivider.NewDay)
        assertThat(divider.timestamp).isEqualTo(10)
    }

    @Test
    fun `a long gap between messages of one day gets a time divider`() {
        val items = listOf(event("a", 10), event("b", 30), event("c", 80), event("d", 90))
        assertThat(items.arranged().describe()).containsExactly("day 0", "a", "b", "gap 80", "c", "d").inOrder()
    }

    @Test
    fun `a gap across days only gets the day divider`() {
        val items = listOf(event("a", 10), event("b", 150))
        assertThat(items.arranged().describe()).containsExactly("day 0", "a", "day 1", "b").inOrder()
    }

    @Test
    fun `no time dividers without a gap length`() {
        val items = listOf(event("a", 10), event("b", 80))
        assertThat(items.arrangedForOmnia(timeGapMillis = null, dayOf = { it / 100 }).describe()).containsExactly("day 0", "a", "b").inOrder()
    }

    @Test
    fun `backfilled messages move up to when they were sent, with new day dividers`() {
        // "old" was backfilled by a bridge, so the server stored it after "new".
        val items = listOf(dayDivider(250), event("new", 250), event("old", 50))
        assertThat(items.arranged().describe()).containsExactly("day 0", "old", "day 2", "new").inOrder()
    }

    @Test
    fun `items around the messages stay at the top and bottom`() {
        val items = listOf(
            loadingIndicator(Timeline.PaginationDirection.BACKWARDS),
            event("b", 20),
            event("a", 10),
            typingNotification(),
        )
        assertThat(items.arranged().describe())
            .containsExactly("loading BACKWARDS", "day 0", "a", "b", "typing").inOrder()
    }

    @Test
    fun `the read marker moves with the message it followed`() {
        val items = listOf(event("b", 20), readMarker(), event("c", 30), event("a", 10))
        assertThat(items.arranged().describe()).containsExactly("day 0", "a", "b", "read marker", "c").inOrder()
    }

    @Test
    fun `messages not sent yet stay at the bottom`() {
        val failed = event("failed", 5, localSendState = LocalEventSendState.Failed.Unknown("error"))
        val items = listOf(event("b", 20), event("a", 10), failed)
        assertThat(items.arranged().describe()).containsExactly("day 0", "a", "b", "failed").inOrder()
    }

    @Test
    fun `bridge noise is hidden`() {
        val noise = event(
            "noise",
            15,
            sender = UserId("@whatsappbot:example.com"),
            content = aMessageContent(messageType = NoticeMessageType("State update for +61400000000: CONNECTED", null)),
        )
        val items = listOf(event("a", 10), noise, event("b", 20))
        assertThat(items.arranged().describe()).containsExactly("day 0", "a", "b").inOrder()
    }

    @Test
    fun `bridge noise is shown when hidden messages are turned on`() {
        val noise = event(
            "noise",
            15,
            sender = UserId("@whatsappbot:example.com"),
            content = aMessageContent(messageType = NoticeMessageType("State update for +61400000000: CONNECTED", null)),
        )
        val items = listOf(event("a", 10), noise, event("b", 20))
        val arranged = items.arrangedForOmnia(timeGapMillis = 50, dayOf = { it / 100 }, showHidden = true)
        assertThat(arranged.describe()).containsExactly("day 0", "a", "noise", "b").inOrder()
    }

    private fun event(
        name: String,
        timestamp: Long,
        sender: UserId = UserId("@alice:example.com"),
        content: MessageContent = aMessageContent(body = name),
        localSendState: LocalEventSendState? = null,
    ) = MatrixTimelineItem.Event(
        uniqueId = UniqueId(name),
        event = anEventTimelineItem(
            eventId = EventId("\$$name:example.com"),
            sender = sender,
            timestamp = timestamp,
            content = content,
            localSendState = localSendState,
        ),
    )

    private fun dayDivider(timestamp: Long) = MatrixTimelineItem.Virtual(UniqueId("day_$timestamp"), VirtualTimelineItem.DayDivider(timestamp))

    private fun readMarker() = MatrixTimelineItem.Virtual(UniqueId("read_marker"), VirtualTimelineItem.ReadMarker)

    private fun typingNotification() = MatrixTimelineItem.Virtual(UniqueId("typing"), VirtualTimelineItem.TypingNotification)

    private fun loadingIndicator(direction: Timeline.PaginationDirection) =
        MatrixTimelineItem.Virtual(UniqueId("loading_$direction"), VirtualTimelineItem.LoadingIndicator(direction, 0))

    private fun List<MatrixTimelineItem>.describe() = map { item ->
        when (item) {
            is MatrixTimelineItem.Event -> item.uniqueId.value
            is MatrixTimelineItem.Virtual -> when (val virtual = item.virtual) {
                is VirtualTimelineItem.DayDivider -> if (virtual.omnia == VirtualTimelineItem.OmniaDivider.TimeGap) {
                    "gap ${virtual.timestamp}"
                } else {
                    "day ${virtual.timestamp / 100}"
                }
                is VirtualTimelineItem.LoadingIndicator -> "loading ${virtual.direction}"
                VirtualTimelineItem.ReadMarker -> "read marker"
                VirtualTimelineItem.TypingNotification -> "typing"
                else -> virtual.toString()
            }
            MatrixTimelineItem.Other -> "other"
        }
    }
}
