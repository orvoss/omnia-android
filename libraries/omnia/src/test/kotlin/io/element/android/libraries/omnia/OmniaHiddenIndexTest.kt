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

class OmniaHiddenIndexTest {
    private fun room(n: Int) = RoomId("!room$n:server")

    // Room 1 is in both "a" and "b"; room 2 only in "b"; room 3 in "c"; rooms 4 and 5 are in no folder.
    private val folders = listOf(
        OmniaFolder("a", "A", listOf(room(1))),
        OmniaFolder("b", "B", listOf(room(2), room(1))),
        OmniaFolder("c", "C", listOf(room(3))),
    )

    private val chats: List<List<RoomId>> = listOf(
        listOf(room(1)),
        listOf(room(2)),
        listOf(room(3)),
        listOf(room(4)),
        listOf(room(5)),
        listOf(room(1), room(2)),
        listOf(room(2), room(1)),
        listOf(room(4), room(2)),
        listOf(room(4), room(3), room(2)),
        listOf(room(4), room(5)),
        emptyList(),
    )

    private val hiddenCases = listOf(
        OmniaHiddenItems(),
        OmniaHiddenItems(folders = setOf("a")),
        OmniaHiddenItems(folders = setOf("b")),
        OmniaHiddenItems(folders = setOf("c")),
        OmniaHiddenItems(folders = setOf("a", "c")),
        OmniaHiddenItems(rooms = setOf(room(4))),
        OmniaHiddenItems(rooms = setOf(room(2)), folders = setOf("c")),
        OmniaHiddenItems(rooms = setOf(room(5)), folders = setOf("b")),
        OmniaHiddenItems(folders = setOf("missing")),
    )

    @Test
    fun `gives the same answer as OmniaHidden isHidden`() {
        for (hidden in hiddenCases) {
            val index = OmniaHiddenIndex(hidden, folders)
            for (chat in chats) {
                assertThat(index.isHidden(chat)).isEqualTo(OmniaHidden.isHidden(hidden, folders, chat))
            }
        }
    }

    @Test
    fun `a room in two folders belongs to the first one`() {
        assertThat(OmniaHiddenIndex(OmniaHiddenItems(folders = setOf("b")), folders).isHidden(listOf(room(1)))).isFalse()
        assertThat(OmniaHiddenIndex(OmniaHiddenItems(folders = setOf("a")), folders).isHidden(listOf(room(1)))).isTrue()
    }

    @Test
    fun `a merged chat is hidden by its first room's folder in list order`() {
        val index = OmniaHiddenIndex(OmniaHiddenItems(folders = setOf("b")), folders)
        assertThat(index.isHidden(listOf(room(2), room(3)))).isTrue()
        assertThat(index.isHidden(listOf(room(3), room(4)))).isFalse()
    }

    @Test
    fun `a hidden room hides its chat`() {
        val index = OmniaHiddenIndex(OmniaHiddenItems(rooms = setOf(room(4))), folders)
        assertThat(index.isHidden(listOf(room(5), room(4)))).isTrue()
        assertThat(index.isHidden(listOf(room(5)))).isFalse()
    }
}
