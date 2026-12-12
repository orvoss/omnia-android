/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

/**
 * Orders chats by when their latest message was sent (its `origin_server_ts`), newest first, like Beeper.
 *
 * The server orders rooms by when their latest event was *stored*, so a bridge backfilling old messages
 * bumps a chat to the top. A chat with no known latest message keeps its place under the chat above it
 * in the server's order. The sort is stable, so ties keep the server's order.
 */
fun <T> List<T>.sortedByLatestMessage(timestamp: (T) -> Long?): List<T> {
    var previousKey = Long.MAX_VALUE
    return map { item ->
        val key = timestamp(item) ?: previousKey
        previousKey = key
        item to key
    }
        .sortedByDescending { it.second }
        .map { it.first }
}

/**
 * [sortedByLatestMessage] after a stable sort by [priority] (lower first), in a single sort: the result is identical to
 * `sortedByLatestMessage(timestamp).sortedBy(priority)`.
 */
fun <T> List<T>.sortedByPriorityThenLatestMessage(priority: (T) -> Int, timestamp: (T) -> Long?): List<T> {
    var previousKey = Long.MAX_VALUE
    return map { item ->
        val key = timestamp(item) ?: previousKey
        previousKey = key
        Triple(item, priority(item), key)
    }
        .sortedWith(compareBy<Triple<T, Int, Long>> { it.second }.thenByDescending { it.third })
        .map { it.first }
}
