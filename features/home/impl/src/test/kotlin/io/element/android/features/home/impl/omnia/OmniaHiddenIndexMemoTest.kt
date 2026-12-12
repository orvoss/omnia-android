/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.home.impl.omnia

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.omnia.OmniaFolder
import io.element.android.libraries.omnia.OmniaHiddenItems
import org.junit.Test

class OmniaHiddenIndexMemoTest {
    private val a = RoomId("!a:s")
    private val b = RoomId("!b:s")

    @Test
    fun `the same hidden items and folders give the same index`() {
        val memo = OmniaHiddenIndexMemo()
        val hidden = OmniaHiddenItems(rooms = setOf(a))
        val folders = listOf(OmniaFolder(id = "f", name = "Folder", rooms = listOf(b)))

        val first = memo.of(hidden, folders)

        assertThat(memo.of(hidden, folders)).isSameInstanceAs(first)
        assertThat(first.isHidden(listOf(a))).isTrue()
        assertThat(first.isHidden(listOf(b))).isFalse()
    }

    @Test
    fun `changed hidden items or folders give a new index with the new answers`() {
        val memo = OmniaHiddenIndexMemo()
        val folders = listOf(OmniaFolder(id = "f", name = "Folder", rooms = listOf(b)))
        val first = memo.of(OmniaHiddenItems(rooms = setOf(a)), folders)

        val second = memo.of(OmniaHiddenItems(rooms = setOf(a), folders = setOf("f")), folders)

        assertThat(second).isNotSameInstanceAs(first)
        assertThat(second.isHidden(listOf(b))).isTrue()

        val third = memo.of(OmniaHiddenItems(rooms = setOf(a), folders = setOf("f")), emptyList())
        assertThat(third).isNotSameInstanceAs(second)
        assertThat(third.isHidden(listOf(b))).isFalse()
    }
}
