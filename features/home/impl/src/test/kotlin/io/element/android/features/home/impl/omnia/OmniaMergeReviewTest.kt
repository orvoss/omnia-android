/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.home.impl.omnia

import com.google.common.truth.Truth.assertThat
import io.element.android.features.home.impl.model.aRoomListRoomSummary
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.omnia.OmniaNetwork
import org.junit.Test

class OmniaMergeReviewTest {
    private fun room(id: String, name: String, network: OmniaNetwork?, time: Long) =
        aRoomListRoomSummary(id = id, name = name).copy(network = network, latestEventTimestamp = time)

    @Test
    fun `chats on one network are duplicates, not suggestions`() {
        val rooms = listOf(
            room("!a:s", "Taha", OmniaNetwork.GoogleMessages, 1),
            room("!b:s", "Taha", OmniaNetwork.GoogleMessages, 2),
        )
        assertThat(mergeReviewGroups(rooms, emptyList(), emptySet(), emptySet())).isEmpty()
    }

    @Test
    fun `one chat per network is offered, the newest of duplicates`() {
        val rooms = listOf(
            room("!fb:s", "Jack Ryan", OmniaNetwork.Meta, 5),
            room("!old:s", "Jack Ryan", OmniaNetwork.GoogleMessages, 1),
            room("!new:s", "jack ryan", OmniaNetwork.GoogleMessages, 3),
            room("!x:s", "Someone else", OmniaNetwork.WhatsApp, 9),
        )
        val groups = mergeReviewGroups(rooms, emptyList(), emptySet(), emptySet())
        assertThat(groups).hasSize(1)
        assertThat(groups.single().chats.map { it.room.roomId.value }).containsExactly("!fb:s", "!new:s").inOrder()
    }

    @Test
    fun `a merged chat counts as one with all its networks`() {
        val rooms = listOf(
            room("!wa:s", "Alice", OmniaNetwork.WhatsApp, 1),
            room("!sig:s", "Alice", OmniaNetwork.Signal, 2),
            room("!sig2:s", "Alice", OmniaNetwork.Signal, 3),
            room("!tg:s", "Alice", OmniaNetwork.Telegram, 0),
        )
        val merged = listOf(listOf(RoomId("!wa:s"), RoomId("!sig:s")))
        val group = mergeReviewGroups(rooms, merged, emptySet(), emptySet()).single()
        // The merged chat first; the second Signal chat adds no network, so only Telegram joins it.
        assertThat(group.chats.map { it.roomIds.map(RoomId::value) }).containsExactly(listOf("!wa:s", "!sig:s"), listOf("!tg:s")).inOrder()
    }

    @Test
    fun `skipped groups, hidden chats and finished merges are left out`() {
        val rooms = listOf(
            room("!a:s", "Bob", OmniaNetwork.WhatsApp, 1),
            room("!b:s", "Bob", OmniaNetwork.Signal, 2),
        )
        val key = mergeReviewGroups(rooms, emptyList(), emptySet(), emptySet()).single().key
        assertThat(mergeReviewGroups(rooms, emptyList(), emptySet(), setOf(key))).isEmpty()
        assertThat(mergeReviewGroups(rooms, emptyList(), setOf(RoomId("!a:s")), emptySet())).isEmpty()
        assertThat(mergeReviewGroups(rooms, listOf(listOf(RoomId("!a:s"), RoomId("!b:s"))), emptySet(), emptySet())).isEmpty()
    }
}

class FakeOmniaMergeSkips : OmniaMergeSkips {
    private val skipped = mutableSetOf<String>()
    override fun read(): Set<String> = skipped.toSet()
    override fun add(key: String) {
        skipped += key
    }
}
