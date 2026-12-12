/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.RoomId
import org.junit.Test

class OmniaMergedChatsTest {
    private val a = RoomId("!a:example.com")
    private val b = RoomId("!b:example.com")
    private val c = RoomId("!c:example.com")
    private val d = RoomId("!d:example.com")

    @Test
    fun `merging two chats makes one, with the first as main room`() {
        assertThat(OmniaMergedChats.merged(emptyList(), a, b)).containsExactly(listOf(a, b))
    }

    @Test
    fun `merging into a merged chat adds to it, and merging two merged chats joins them`() {
        val merged = OmniaMergedChats.merged(listOf(listOf(a, b)), a, c)
        assertThat(merged).containsExactly(listOf(a, b, c))
        assertThat(OmniaMergedChats.merged(listOf(listOf(a, b), listOf(c, d)), b, d)).containsExactly(listOf(a, b, c, d))
    }

    @Test
    fun `merging a chat with itself changes nothing`() {
        val chats = listOf(listOf(a, b))
        assertThat(OmniaMergedChats.merged(chats, a, a)).isEqualTo(chats)
        assertThat(OmniaMergedChats.merged(chats, a, b)).isEqualTo(chats)
    }

    @Test
    fun `unmerging splits the whole chat`() {
        assertThat(OmniaMergedChats.unmerged(listOf(listOf(a, b, c), listOf(d, RoomId("!e:x.y"))), b)).containsExactly(listOf(d, RoomId("!e:x.y")))
    }

    @Test
    fun `taking one room out leaves the rest merged, or splits a pair`() {
        assertThat(OmniaMergedChats.takenOut(listOf(listOf(a, b, c), listOf(d, b)), b)).isEqualTo(listOf(listOf(a, c)))
        assertThat(OmniaMergedChats.takenOut(listOf(listOf(a, b)), a)).isEmpty()
    }

    @Test
    fun `merges survive being stored`() {
        val chats = listOf(listOf(a, b), listOf(c, d))
        assertThat(OmniaMergedChats.parse(OmniaMergedChats.serialize(chats))).isEqualTo(chats)
    }

    @Test
    fun `bad stored data is ignored`() {
        assertThat(OmniaMergedChats.parse("not json")).isEmpty()
        assertThat(OmniaMergedChats.parse("""{"chats":[{"rooms":["!a:example.com"]}, {"rooms":"x"}]}""")).isEmpty()
        // A room in two merged chats only counts in the first.
        val twice = """{"chats":[{"rooms":["${a.value}","${b.value}"]},{"rooms":["${b.value}","${c.value}","${d.value}"]}]}"""
        assertThat(OmniaMergedChats.parse(twice)).containsExactly(listOf(a, b), listOf(c, d)).inOrder()
    }

    @Test
    fun `merged chats replace their rooms in a list, in the main room's place`() {
        data class Chat(val roomId: RoomId, val rooms: List<RoomId> = listOf(roomId))
        val list = listOf(Chat(c), Chat(b), Chat(d), Chat(a))
        val combined = list.combinedByMergedChats(listOf(listOf(a, b)), { it.roomId }) { main, rooms -> main.copy(rooms = rooms.map { it.roomId }) }
        // b comes first in the list, but a is the main room.
        assertThat(combined).containsExactly(Chat(c), Chat(d), Chat(a, listOf(a, b))).inOrder()
    }

    @Test
    fun `a merged chat with only one room in the list stays as it is`() {
        val list = listOf(a, c)
        assertThat(list.combinedByMergedChats(listOf(listOf(a, b)), { it }) { _, _ -> error("not combined") }).isEqualTo(list)
    }
}
