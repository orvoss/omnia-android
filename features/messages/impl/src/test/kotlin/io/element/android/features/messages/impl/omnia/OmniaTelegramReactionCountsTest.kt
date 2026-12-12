/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.messages.impl.omnia

import com.google.common.truth.Truth.assertThat
import io.element.android.features.messages.impl.timeline.aTimelineItemEvent
import io.element.android.features.messages.impl.timeline.model.TimelineItem
import io.element.android.features.messages.impl.timeline.model.TimelineItemReactions
import io.element.android.features.messages.impl.timeline.model.anAggregatedReaction
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.omnia.OmniaTelegramMessageExtras
import kotlinx.collections.immutable.persistentListOf
import org.junit.Test

class OmniaTelegramReactionCountsTest {
    private val eventId = EventId("\$channel-post")

    private fun extras(vararg reactions: Pair<String, Int>) =
        mapOf(eventId to OmniaTelegramMessageExtras(album = null, buttons = emptyList(), link = null, reactions = reactions.toList()))

    @Test
    fun `a channel post with no Matrix reactions shows Telegram's counts, most first`() {
        val event = aTimelineItemEvent(eventId = eventId, timelineItemReactions = TimelineItemReactions(persistentListOf()))
        val result = listOf(event).withTelegramReactions(extras("❤" to 3, "👍" to 12)).single() as TimelineItem.Event
        assertThat(result.reactionsState.reactions.map { it.key to it.count }).containsExactly("👍" to 12, "❤" to 3).inOrder()
        assertThat(result.reactionsState.reactions.none { it.isHighlighted }).isTrue()
    }

    @Test
    fun `Matrix's reactions keep their senders and take the larger count`() {
        val mine = anAggregatedReaction(key = "❤️", count = 2, isHighlighted = true)
        val event = aTimelineItemEvent(eventId = eventId, timelineItemReactions = TimelineItemReactions(persistentListOf(mine)))
        val result = listOf(event).withTelegramReactions(extras("❤" to 5)).single() as TimelineItem.Event
        val reaction = result.reactionsState.reactions.single()
        assertThat(reaction.key).isEqualTo("❤️")
        assertThat(reaction.count).isEqualTo(5)
        assertThat(reaction.isHighlighted).isTrue()
        assertThat(reaction.senders).hasSize(2)
    }

    @Test
    fun `messages Telegram has no counts for are left as they are`() {
        val event = aTimelineItemEvent(eventId = EventId("\$other"))
        val items = listOf<TimelineItem>(event)
        assertThat(items.withTelegramReactions(extras("👍" to 1))).isEqualTo(items)
        val counted = aTimelineItemEvent(eventId = eventId, timelineItemReactions = TimelineItemReactions(persistentListOf(anAggregatedReaction(count = 4))))
        assertThat(listOf(counted).withTelegramReactions(extras("👍" to 2)).single()).isSameInstanceAs(counted)
    }
}
