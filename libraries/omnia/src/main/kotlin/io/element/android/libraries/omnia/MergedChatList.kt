/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import io.element.android.libraries.matrix.api.core.RoomId

/**
 * Replaces the rooms of each merged chat ([chats], see [OmniaMergedChats]) with a single entry, made by [combine]
 * from the chat's main room (its first room in the list) and all its rooms in the list. The entry takes the main
 * room's place; other rooms are unchanged.
 */
fun <T> List<T>.combinedByMergedChats(
    chats: List<List<RoomId>>,
    roomId: (T) -> RoomId,
    combine: (main: T, rooms: List<T>) -> T,
): List<T> {
    if (chats.isEmpty()) return this
    val byRoomId = associateBy(roomId)
    val chatOf = HashMap<RoomId, List<RoomId>>()
    chats.forEach { chat -> chat.forEach { chatOf[it] = chat } }
    return mapNotNull { item ->
        val chat = chatOf[roomId(item)] ?: return@mapNotNull item
        val rooms = chat.mapNotNull { byRoomId[it] }
        when {
            rooms.size < 2 -> item
            roomId(rooms.first()) == roomId(item) -> combine(item, rooms)
            else -> null
        }
    }
}
