/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.messages.impl.omnia

import io.element.android.features.messages.impl.timeline.model.AggregatedReaction
import io.element.android.features.messages.impl.timeline.model.TimelineItem
import io.element.android.features.messages.impl.timeline.model.TimelineItemReactions
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.omnia.OmniaTelegramMessageExtras
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList

/**
 * Omnia: Telegram messages' reactions as Telegram counts them (from omnia's server, [OmniaTelegramMessageExtras.reactions]).
 * The bridge can't bring over reactions it can't say who sent, which is all of a channel's, so a channel's messages
 * would show none. Each emoji shows the larger of the two counts; the people listed are still only those Matrix knows.
 */
internal fun List<TimelineItem>.withTelegramReactions(extras: Map<EventId, OmniaTelegramMessageExtras>): List<TimelineItem> {
    if (extras.values.none { it.reactions.isNotEmpty() }) return this
    return map { item ->
        if (item !is TimelineItem.Event) return@map item
        val counts = item.eventId?.let { extras[it] }?.reactions?.takeIf { it.isNotEmpty() } ?: return@map item
        val merged = item.reactionsState.reactions.withTelegramCounts(counts, item)
        if (merged == item.reactionsState.reactions) item else item.copy(reactionsState = TimelineItemReactions(merged.toImmutableList()))
    }
}

private fun List<AggregatedReaction>.withTelegramCounts(counts: List<Pair<String, Int>>, item: TimelineItem.Event): List<AggregatedReaction> {
    val result = toMutableList()
    for ((emoji, count) in counts) {
        // Telegram's "❤" is Matrix's "❤️": match without the emoji variation selector.
        val index = result.indexOfFirst { it.key.withoutVariation() == emoji.withoutVariation() }
        if (index >= 0) {
            if (count > result[index].senders.size) result[index] = result[index].copy(omniaCount = count)
        } else {
            result += AggregatedReaction(
                // Only used to find the user's own reaction, and there is none among these.
                currentUserId = firstOrNull()?.currentUserId ?: item.senderId,
                key = emoji,
                senders = persistentListOf(),
                omniaCount = count,
            )
        }
    }
    return if (result == this) this else result.sortedByDescending { it.count }
}

private fun String.withoutVariation() = replace("️", "")
