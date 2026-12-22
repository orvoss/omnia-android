/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.home.impl.omnia

import io.element.android.features.home.impl.model.RoomListRoomSummary
import kotlinx.collections.immutable.toImmutableList

/**
 * Omnia: this (main) room's chat list entry for a merged chat made of [rooms]: its name and avatar, with the latest
 * message (and its network's badge) and the unread counts of all the rooms.
 */
internal fun RoomListRoomSummary.mergedWith(rooms: List<RoomListRoomSummary>): RoomListRoomSummary {
    val latest = rooms.maxBy { it.latestEventTimestamp ?: Long.MIN_VALUE }
    return copy(
        numberOfUnreadMessages = rooms.sumOf { it.numberOfUnreadMessages },
        numberOfUnreadMentions = rooms.sumOf { it.numberOfUnreadMentions },
        numberOfUnreadNotifications = rooms.sumOf { it.numberOfUnreadNotifications },
        isMarkedUnread = rooms.any { it.isMarkedUnread },
        timestamp = latest.timestamp,
        latestEvent = latest.latestEvent,
        omniaLatestIsOwn = latest.omniaLatestIsOwn,
        latestEventTimestamp = latest.latestEventTimestamp,
        network = latest.network ?: network,
        mergedRoomIds = rooms.map { it.roomId }.filter { it != roomId }.toImmutableList(),
        mergedNetworks = rooms.mapNotNull { it.network }.distinct().toImmutableList(),
    )
}
