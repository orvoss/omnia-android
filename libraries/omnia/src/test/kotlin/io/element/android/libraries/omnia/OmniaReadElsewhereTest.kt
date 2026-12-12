/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.RoomId
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Test

class OmniaReadElsewhereTest {
    private val a = RoomId("!a:x")
    private val b = RoomId("!b:x")
    private val c = RoomId("!c:x")

    private val newest = OmniaReadElsewhere.newestReadState(
        Json.parseToJsonElement(
            """
            {"notifications": [
                {"room_id": "!a:x", "read": true, "event": {}},
                {"room_id": "!b:x", "read": false, "event": {}},
                {"room_id": "!a:x", "read": false, "event": {}},
                {"room_id": "!b:x", "read": true, "event": {}}
            ], "next_token": "1"}
            """.trimIndent()
        ).jsonObject
    )!!

    @Test
    fun `the newest notification of each room decides`() {
        assertThat(newest).containsExactly("!a:x", true, "!b:x", false)
    }

    @Test
    fun `a chat is read when its rooms' newest notifications are read`() {
        assertThat(OmniaReadElsewhere.isChatRead(listOf(a), newest)).isTrue()
        assertThat(OmniaReadElsewhere.isChatRead(listOf(b), newest)).isFalse()
    }

    @Test
    fun `a merged chat needs every listed room read`() {
        assertThat(OmniaReadElsewhere.isChatRead(listOf(a, b), newest)).isFalse()
        assertThat(OmniaReadElsewhere.isChatRead(listOf(a, c), newest)).isTrue()
    }

    @Test
    fun `a chat missing from the list is left alone`() {
        assertThat(OmniaReadElsewhere.isChatRead(listOf(c), newest)).isFalse()
    }
}
