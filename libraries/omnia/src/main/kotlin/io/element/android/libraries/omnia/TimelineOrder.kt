/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import io.element.android.libraries.matrix.api.core.UniqueId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.timeline.MatrixTimelineItem
import io.element.android.libraries.matrix.api.timeline.item.event.EventContent
import io.element.android.libraries.matrix.api.timeline.item.event.LocalEventSendState
import io.element.android.libraries.matrix.api.timeline.item.event.MessageContent
import io.element.android.libraries.matrix.api.timeline.item.event.ProfileDetails
import io.element.android.libraries.matrix.api.timeline.item.virtual.VirtualTimelineItem
import java.util.TimeZone

/**
 * Arranges a chat's timeline items (oldest first, as the SDK gives them) the way Omnia shows them, like Beeper:
 *
 * - Messages are in the order they were sent (`origin_server_ts`), not the order the server stored them, so
 *   history a bridge backfills lands where it belongs instead of below newer messages. Ties keep the
 *   server's order. Messages still being sent, or that failed to send, stay at the bottom.
 * - Bridge housekeeping ([isBridgeNoise]) is hidden, unless [showHidden] (`OmniaMessageVisibility.showDeletedAndHidden`).
 * - Day dividers are rebuilt for the new order, showing the time of the day's first message; [dayOf] gives the day a
 *   timestamp falls on.
 * - Like Google Messages, a divider with just the time comes before a message sent [timeGapMillis] or more after the
 *   one before it on the same day (null for none, e.g. the pinned messages list).
 *
 * The list is always rebuilt, as the SDK's day dividers carry no time and know nothing of the gaps.
 *
 * Items before the first message (room beginning, loading indicator) stay at the top and items after the last
 * one (loading and typing indicators) stay at the bottom. Other items, like the read marker, move with the
 * message they followed.
 */
fun List<MatrixTimelineItem>.arrangedForOmnia(
    timeGapMillis: Long? = OMNIA_TIME_GAP_MILLIS,
    dayOf: (Long) -> Long = ::localDay,
    showHidden: Boolean = false,
): List<MatrixTimelineItem> {
    val firstEvent = indexOfFirst { it is MatrixTimelineItem.Event }
    if (firstEvent == -1) return this
    val lastEvent = indexOfLast { it is MatrixTimelineItem.Event }

    val sent = mutableListOf<EventWithFollowers>()
    val pending = mutableListOf<EventWithFollowers>()
    var current: EventWithFollowers? = null
    for (item in subList(firstEvent, lastEvent + 1)) {
        when {
            item is MatrixTimelineItem.Event -> {
                val block = EventWithFollowers(item)
                if (item.isPending()) pending += block else sent += block
                current = block
            }
            item.isDayDivider() -> Unit
            else -> current?.followers?.add(item)
        }
    }
    // Runs on every update of the chat: sort only when something is out of order.
    val inOrder = sent.zipWithNext().all { (a, b) -> a.event.event.timestamp <= b.event.event.timestamp }
    val ordered = (if (inOrder) sent else sent.sortedBy { it.event.event.timestamp }) + pending

    // Taken before buildList, where subList and size would mean the list being built.
    val head = subList(0, firstEvent).filterNot { it.isDayDivider() }
    val tail = subList(lastEvent + 1, size).filterNot { it.isDayDivider() }
    return buildList {
        addAll(head)
        var previousDay: Long? = null
        var previousTimestamp: Long? = null
        for (block in ordered) {
            val event = block.event.event
            if (showHidden || !block.isNoise) {
                val day = dayOf(event.timestamp)
                if (day != previousDay) {
                    add(
                        MatrixTimelineItem.Virtual(
                            UniqueId("omnia_day_divider_$day"),
                            VirtualTimelineItem.DayDivider(event.timestamp, omnia = VirtualTimelineItem.OmniaDivider.NewDay),
                        )
                    )
                    previousDay = day
                } else if (timeGapMillis != null && previousTimestamp != null && event.timestamp - previousTimestamp >= timeGapMillis) {
                    add(
                        MatrixTimelineItem.Virtual(
                            UniqueId("omnia_time_gap_${block.event.uniqueId.value}"),
                            VirtualTimelineItem.DayDivider(event.timestamp, omnia = VirtualTimelineItem.OmniaDivider.TimeGap),
                        )
                    )
                }
                previousTimestamp = event.timestamp
                add(block.event)
            }
            addAll(block.followers)
        }
        addAll(tail)
    }
}

/** The day [timestamp] falls on in the phone's time zone, as days since the epoch. */
fun localDay(timestamp: Long): Long {
    return Math.floorDiv(timestamp + TimeZone.getDefault().getOffset(timestamp), DAY_MILLIS)
}

private const val DAY_MILLIS = 24 * 60 * 60 * 1000L

/** A gap between two messages of the same day that gets a divider with the time. */
const val OMNIA_TIME_GAP_MILLIS = 60 * 60 * 1000L

private class EventWithFollowers(val event: MatrixTimelineItem.Event) {
    val followers = mutableListOf<MatrixTimelineItem>()
    val isNoise = OmniaNoiseCache.isNoise(event)
}

/**
 * [isBridgeNoise] per timeline item, kept while the item's sender and content are unchanged, so a long chat's messages
 * (a Telegram post's ad check reads all its text) aren't checked again on every update.
 */
private object OmniaNoiseCache {
    private const val MAX_ENTRIES = 5_000

    private class Entry(val sender: UserId, val content: EventContent, val ads: OmniaAdFilter.Matcher, val isNoise: Boolean)

    private val entries = object : LinkedHashMap<UniqueId, Entry>(256, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<UniqueId, Entry>) = size > MAX_ENTRIES
    }

    @Synchronized
    fun isNoise(item: MatrixTimelineItem.Event): Boolean {
        val sender = item.event.sender
        val content = item.event.content
        // Checked again when the user reports an ad.
        val ads = OmniaAdFilter.current.value
        entries[item.uniqueId]?.let { if (it.content === content && it.sender == sender && it.ads === ads) return it.isNoise }
        val eventId = item.event.eventId
        val adReason = (content as? MessageContent)?.let { OmniaAdFilter.reasonFor(sender, it, eventId) }
        if (adReason != null) {
            val name = (item.event.senderProfile as? ProfileDetails.Ready)?.displayName ?: sender.value
            OmniaAdFilter.noteHidden(eventId, name, content, adReason)
        }
        return (adReason != null || isBridgeHousekeeping(sender, content)).also { entries[item.uniqueId] = Entry(sender, content, ads, it) }
    }
}

private fun MatrixTimelineItem.Event.isPending(): Boolean {
    val state = event.localSendState
    return state != null && state !is LocalEventSendState.Sent
}

private fun MatrixTimelineItem.isDayDivider(): Boolean {
    return this is MatrixTimelineItem.Virtual && virtual is VirtualTimelineItem.DayDivider
}
