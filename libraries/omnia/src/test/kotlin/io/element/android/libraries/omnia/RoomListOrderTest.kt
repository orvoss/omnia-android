/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class RoomListOrderTest {
    private data class Chat(val name: String, val ts: Long?, val priority: Int = 1)

    @Test
    fun `chats are ordered by their latest message, newest first`() {
        // Server order: "old" was bumped to the top by a bridge backfill.
        val chats = listOf(Chat("old", 100), Chat("new", 300), Chat("middle", 200))
        assertThat(chats.sortedByLatestMessage { it.ts }.map { it.name }).containsExactly("new", "middle", "old").inOrder()
    }

    @Test
    fun `a chat without a latest message stays under the chat above it`() {
        val chats = listOf(Chat("a", 100), Chat("unknown", null), Chat("b", 300))
        assertThat(chats.sortedByLatestMessage { it.ts }.map { it.name }).containsExactly("b", "a", "unknown").inOrder()
        val first = listOf(Chat("unknown", null), Chat("a", 100))
        assertThat(first.sortedByLatestMessage { it.ts }.map { it.name }).containsExactly("unknown", "a").inOrder()
    }

    @Test
    fun `ties keep the server order`() {
        val chats = listOf(Chat("x", 5), Chat("y", 5), Chat("z", 5))
        assertThat(chats.sortedByLatestMessage { it.ts }.map { it.name }).containsExactly("x", "y", "z").inOrder()
    }

    @Test
    fun `sorting by priority then latest message in one pass matches the two sorts`() {
        val random = java.util.Random(42)
        repeat(200) {
            val chats = List(random.nextInt(30)) {
                Chat("c$it", if (random.nextInt(4) == 0) null else random.nextInt(6).toLong(), random.nextInt(3))
            }
            val twoPasses = chats.sortedByLatestMessage { it.ts }.sortedBy { it.priority }
            val onePass = chats.sortedByPriorityThenLatestMessage({ it.priority }, { it.ts })
            assertThat(onePass).containsExactlyElementsIn(twoPasses).inOrder()
        }
    }

    @Test
    fun `priority comes first, then latest message, with ties in server order`() {
        val chats = listOf(Chat("low", 900, 2), Chat("n1", 5, 1), Chat("unknown", null, 1), Chat("fav", 1, 0), Chat("n2", 5, 1))
        assertThat(chats.sortedByPriorityThenLatestMessage({ it.priority }, { it.ts }).map { it.name })
            .containsExactly("fav", "n1", "unknown", "n2", "low").inOrder()
    }
}
