/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.home.impl.omnia

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.omnia.OmniaRoomFacts
import org.junit.Test

class OmniaRoomWindowTest {
    private fun room(i: Int) = RoomId("!r$i:example.com")

    // Room i's latest message is i minutes old, so room 0 is the newest.
    private val map = (0 until 10).associate { room(it) to OmniaRoomFacts(null, 1_000_000L - it * 60_000) }

    @Test
    fun `the newest chats of the room map, with the time of the last as the cutoff`() {
        val window = omniaRoomWindow(map, limit = 3)!!
        assertThat(window.ids).containsExactly(room(0), room(1), room(2)).inOrder()
        assertThat(window.cutoff).isEqualTo(1_000_000L - 2 * 60_000)
    }

    @Test
    fun `no room map, or every chat fits, loads everything`() {
        assertThat(omniaRoomWindow(emptyMap(), limit = 3)).isNull()
        assertThat(omniaRoomWindow(map, limit = 10)).isNull()
    }

    @Test
    fun `chats without a message are loaded once every chat with one fits`() {
        val withEmpty = map + (room(99) to OmniaRoomFacts(null, null))
        assertThat(omniaRoomWindow(withEmpty, limit = 9)!!.ids).doesNotContain(room(99))
        assertThat(omniaRoomWindow(withEmpty, limit = 10)).isNull()
    }

    @Test
    fun `chats the inbox doesn't show don't take a place, and merged chats' rooms are always loaded`() {
        val window = omniaRoomWindow(map, limit = 2, alwaysLoad = setOf(room(9)), excluded = { id, _ -> id == room(0) })!!
        assertThat(window.ids).containsExactly(room(1), room(2), room(9)).inOrder()
    }

    @Test
    fun `only the SDK's recent chats newer than the cutoff join the window, so older ones don't change it`() {
        val cutoff = 1_000_000L - 2 * 60_000
        val window = omniaRoomWindow(
            map,
            limit = 3,
            recent = mapOf(
                // Not in the room map yet, newer than the cutoff: loaded.
                room(50) to cutoff + 1,
                // Older than the cutoff (a first sync bringing old chats): the inbox wouldn't show it, so not loaded.
                room(51) to cutoff - 1,
                room(7) to cutoff - 5 * 60_000,
                // No latest event: not loaded.
                room(52) to null,
                // Already in the window.
                room(0) to 1_000_000L,
            ),
        )!!
        assertThat(window.ids).containsExactly(room(0), room(1), room(2), room(50)).inOrder()
        // The same chats in another order make the same window.
        val reordered = omniaRoomWindow(map, limit = 3, recent = mapOf(room(51) to cutoff - 1, room(50) to cutoff + 1))!!
        assertThat(reordered).isEqualTo(window)
    }

    @Test
    fun `the next page is asked for near the end of the list, once most of the window has loaded`() {
        // Scrolled near the end, window loaded.
        assertThat(omniaWantsNextPage(lastVisible = 120, shown = 150, loaded = 150, windowSize = 150)).isTrue()
        // A few of the window's chats missing (left since the room map was written) don't stop it.
        assertThat(omniaWantsNextPage(lastVisible = 120, shown = 140, loaded = 140, windowSize = 150)).isTrue()
        // Not near the end.
        assertThat(omniaWantsNextPage(lastVisible = 20, shown = 150, loaded = 150, windowSize = 150)).isFalse()
        // A first sync still bringing the window's chats in: few shown, but no paging.
        assertThat(omniaWantsNextPage(lastVisible = 8, shown = 10, loaded = 12, windowSize = 150)).isFalse()
    }
}
