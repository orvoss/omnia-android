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

class OmniaHiddenTest {
    private val a = RoomId("!a:example.com")
    private val b = RoomId("!b:example.com")
    private val c = RoomId("!c:example.com")
    private val folder = OmniaFolder(id = "secret", name = "Secret", rooms = listOf(c))

    @Test
    fun `a chat is hidden by any of its rooms or by its folder`() {
        val hidden = OmniaHiddenItems(rooms = setOf(a), folders = setOf("secret"))
        assertThat(OmniaHidden.isHidden(hidden, listOf(folder), listOf(b, a))).isTrue()
        assertThat(OmniaHidden.isHidden(hidden, listOf(folder), listOf(c))).isTrue()
        assertThat(OmniaHidden.isHidden(hidden, listOf(folder), listOf(b))).isFalse()
    }

    @Test
    fun `hidden items survive being stored`() {
        val hidden = OmniaHiddenItems(rooms = setOf(a, b), folders = setOf("secret"))
        assertThat(OmniaHidden.parse(OmniaHidden.serialize(hidden))).isEqualTo(hidden)
    }

    @Test
    fun `bad stored data is ignored`() {
        assertThat(OmniaHidden.parse("not json")).isEqualTo(OmniaHiddenItems())
        assertThat(OmniaHidden.parse("""{"rooms":["not a room", "${a.value}"],"folders":3}""")).isEqualTo(OmniaHiddenItems(rooms = setOf(a)))
    }
}
