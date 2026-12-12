/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.home.impl.omnia

import io.element.android.libraries.matrix.api.timeline.MatrixTimelineItem
import io.element.android.libraries.matrix.api.timeline.Timeline
import io.element.android.libraries.matrix.api.timeline.item.event.EventTimelineItem
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.seconds

/** The events a timeline holds after [omniaPageBack], oldest first; [reachedStart]: there are no older ones. */
internal data class OmniaPagedEvents(val events: List<EventTimelineItem>, val reachedStart: Boolean)

/**
 * Omnia: pages a room's timeline back, up to [maxPages] pages, while [wantsMore] says the events so far aren't enough;
 * null if the timeline gave nothing at all. It collects the timeline once for the whole read: the timeline only follows
 * the SDK's changes while it's collected, so reading it afresh after each page (`timelineItems.first()`) kept giving
 * the first, cached events.
 */
internal suspend fun Timeline.omniaPageBack(maxPages: Int, wantsMore: (List<EventTimelineItem>) -> Boolean): OmniaPagedEvents? = coroutineScope {
    val latest = MutableStateFlow<List<EventTimelineItem>?>(null)
    val collecting = launch {
        timelineItems.collect { items -> latest.value = items.filterIsInstance<MatrixTimelineItem.Event>().map { it.event } }
    }
    try {
        var events = withTimeoutOrNull(FIRST_WAIT) { latest.filterNotNull().first() } ?: return@coroutineScope null
        var reachedStart = false
        for (page in 0 until maxPages) {
            // The newest list: a page can come in more than one batch, after the wait below has seen the first.
            events = latest.value ?: events
            if (!wantsMore(events)) break
            // The SDK refuses a pagination (CannotPaginate) while it runs one itself, and once the timeline holds the
            // room's start, as in a chat a bridge just made with only its room changes: that's the start, not a failure.
            val status = withTimeoutOrNull(PAGE_WAIT) { backwardPaginationStatus.first { !it.isPaginating } } ?: break
            if (!status.hasMoreToLoad) {
                reachedStart = true
                break
            }
            reachedStart = paginate(Timeline.PaginationDirection.BACKWARDS).getOrNull() ?: run {
                // Refused because the start came in meanwhile (the status can lag the pagination that loaded it)?
                val now = backwardPaginationStatus.value
                if (now.isPaginating || now.hasMoreToLoad) null else true
            } ?: break
            // The page's events come through the collection shortly after paginate returns.
            val before = events.size
            events = withTimeoutOrNull(PAGE_WAIT) { latest.filterNotNull().first { it.size > before } } ?: latest.value ?: events
            if (reachedStart) break
        }
        OmniaPagedEvents(latest.value ?: events, reachedStart)
    } finally {
        collecting.cancel()
    }
}

private val FIRST_WAIT = 10.seconds
private val PAGE_WAIT = 3.seconds
