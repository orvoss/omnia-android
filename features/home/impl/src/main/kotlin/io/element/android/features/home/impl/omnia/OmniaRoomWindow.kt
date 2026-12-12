/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.home.impl.omnia

import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.omnia.OmniaRoomFacts

/**
 * Omnia: the chats the inbox loads, a page at a time in the order of omnia's room map (each chat's latest real message),
 * instead of every chat the account has. [ids] are the room map's newest [limit] chats; [cutoff] is the latest message
 * time of the last of them: a chat older than that may not be loaded yet, so the inbox doesn't show one (it would sit
 * at the bottom, out of place, until the chats between were loaded).
 */
internal data class OmniaRoomWindow(val ids: List<RoomId>, val cutoff: Long)

/**
 * The window for the newest [limit] chats of [roomMap] that the inbox would show (not [excluded]: archived or hidden),
 * plus [alwaysLoad] (every room of a merged chat) and the [recent] chats (the SDK's most recent, with their latest
 * event's time) that are newer than the window's cutoff: ones the room map doesn't know about yet. Null when there is no
 * room map or every chat fits: then everything is loaded, as before paging.
 *
 * Older [recent] chats are left out, as the inbox wouldn't show them anyway: during a first sync the SDK's most recent
 * chats change with every batch of rooms, and each change to the window restarts the SDK's list (630 times in the
 * benchmark's first minute with 1000 chats).
 */
internal fun omniaRoomWindow(
    roomMap: Map<RoomId, OmniaRoomFacts>,
    limit: Int,
    alwaysLoad: Set<RoomId> = emptySet(),
    recent: Map<RoomId, Long?> = emptyMap(),
    excluded: (RoomId, Long) -> Boolean = { _, _ -> false },
): OmniaRoomWindow? {
    if (roomMap.isEmpty()) return null
    val candidates = roomMap.entries
        .mapNotNull { (roomId, facts) -> facts.lastMessage?.let { roomId to it } }
        .filterNot { (roomId, time) -> excluded(roomId, time) }
    // Chats without a message sort last: once every chat with one fits, everything is loaded.
    if (candidates.size <= limit) return null
    val newest = candidates.sortedByDescending { it.second }.take(limit)
    val cutoff = newest.last().second
    val newestIds = newest.map { it.first }
    val inWindow = newestIds.toHashSet()
    // Sorted, so the same chats always make the same window.
    val newerThanMap = recent
        .filter { (roomId, time) -> time != null && time >= cutoff && roomId !in inWindow }
        .keys
        .sortedBy { it.value }
    return OmniaRoomWindow(
        ids = (newestIds + alwaysLoad + newerThanMap).distinct(),
        cutoff = cutoff,
    )
}

/**
 * Whether to ask for the room window's next page: the list, showing [shown] chats, is scrolled to [lastVisible], near
 * its end, and most of the window's [windowSize] chats are [loaded]. While a first sync is still bringing the window's
 * chats in, few are shown and the end is always near; paging then would load every chat (600 of the benchmark's 1000).
 * A few of the window's chats may never load (left since the room map was written), so most is enough.
 */
internal fun omniaWantsNextPage(lastVisible: Int, shown: Int, loaded: Int, windowSize: Int): Boolean {
    return lastVisible >= shown - OMNIA_ROOM_PAGE_THRESHOLD && loaded * 10 >= windowSize * 9
}

/** Chats loaded per page, and how close to the end of the shown list the next page is asked for. */
internal const val OMNIA_ROOM_PAGE = 150
internal const val OMNIA_ROOM_PAGE_THRESHOLD = 40
