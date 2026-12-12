/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.home.impl.omnia

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.UniqueId
import io.element.android.libraries.matrix.api.timeline.MatrixTimelineItem
import io.element.android.libraries.matrix.api.timeline.Timeline
import io.element.android.libraries.matrix.api.timeline.TimelineException
import io.element.android.libraries.matrix.api.timeline.item.event.MessageContent
import io.element.android.libraries.matrix.test.A_USER_ID_2
import io.element.android.libraries.matrix.test.timeline.FakeTimeline
import io.element.android.libraries.matrix.test.timeline.aMessageContent
import io.element.android.libraries.matrix.test.timeline.aProfileChangeMessageContent
import io.element.android.libraries.matrix.test.timeline.anEventTimelineItem
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Test

class OmniaTimelinePagingTest {
    private fun roomChange(time: Long) = MatrixTimelineItem.Event(
        UniqueId("change$time"),
        anEventTimelineItem(sender = A_USER_ID_2, timestamp = time, content = aProfileChangeMessageContent(displayName = "Peter")),
    )

    private fun message(time: Long) = MatrixTimelineItem.Event(
        UniqueId("message$time"),
        anEventTimelineItem(sender = A_USER_ID_2, timestamp = time, content = aMessageContent()),
    )

    private fun status(hasMoreToLoad: Boolean) = Timeline.PaginationStatus(isPaginating = false, hasMoreToLoad = hasMoreToLoad)

    private suspend fun Timeline.untilAMessage() = omniaPageBack(maxPages = 5) { events -> events.none { it.content is MessageContent } }

    @Test
    fun `a timeline already at the room's start has reached it, though the SDK refuses to paginate`() = runTest {
        val timeline = FakeTimeline(
            timelineItems = MutableStateFlow(listOf(roomChange(1_000), roomChange(2_000))),
            backwardPaginationStatus = MutableStateFlow(status(hasMoreToLoad = false)),
        )
        timeline.paginateLambda = { Result.failure(TimelineException.CannotPaginate) }
        val paged = timeline.untilAMessage()!!
        assertThat(paged.reachedStart).isTrue()
        assertThat(paged.events).hasSize(2)
    }

    @Test
    fun `a pagination refused because the start just came in has reached it`() = runTest {
        val paginationStatus = MutableStateFlow(status(hasMoreToLoad = true))
        val timeline = FakeTimeline(timelineItems = MutableStateFlow(listOf(roomChange(1_000))), backwardPaginationStatus = paginationStatus)
        timeline.paginateLambda = {
            paginationStatus.value = status(hasMoreToLoad = false)
            Result.failure(TimelineException.CannotPaginate)
        }
        assertThat(timeline.untilAMessage()!!.reachedStart).isTrue()
    }

    @Test
    fun `a failed pagination while more can load hasn't reached the start`() = runTest {
        val timeline = FakeTimeline(timelineItems = MutableStateFlow(listOf(roomChange(1_000))))
        timeline.paginateLambda = { Result.failure(IllegalStateException("network")) }
        assertThat(timeline.untilAMessage()!!.reachedStart).isFalse()
    }

    @Test
    fun `the page that reaches the start is read`() = runTest {
        val items = MutableStateFlow(listOf(roomChange(5_000)))
        val timeline = FakeTimeline(timelineItems = items)
        timeline.paginateLambda = {
            items.value = listOf(message(3_000), roomChange(5_000))
            Result.success(true)
        }
        val paged = timeline.untilAMessage()!!
        assertThat(paged.reachedStart).isTrue()
        assertThat(paged.events.map { it.timestamp }).containsExactly(3_000L, 5_000L).inOrder()
    }
}
