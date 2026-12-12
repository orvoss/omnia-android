/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.core.coroutine.CoroutineDispatchers
import io.element.android.libraries.matrix.api.core.RoomId
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class OmniaGoneRoomsTest {
    private fun parseJson(text: String) = Json.parseToJsonElement(text).jsonObject

    @Test
    fun `membership parsing treats join as In, other states or 403 as NotIn, and missing or 5xx as Unknown`() {
        assertThat(DefaultOmniaGoneRooms.membershipOf(parseJson("""{"membership":"join"}"""))).isEqualTo(OmniaRoomMembership.In)
        assertThat(DefaultOmniaGoneRooms.membershipOf(parseJson("""{"membership":"leave"}"""))).isEqualTo(OmniaRoomMembership.NotIn)
        assertThat(DefaultOmniaGoneRooms.membershipOf(parseJson("""{"content":{"membership":"ban"}}"""))).isEqualTo(OmniaRoomMembership.NotIn)
        assertThat(DefaultOmniaGoneRooms.membershipOf(parseJson("""{}"""))).isEqualTo(OmniaRoomMembership.Unknown)
        assertThat(DefaultOmniaGoneRooms.membershipFromResponse(403, null)).isEqualTo(OmniaRoomMembership.NotIn)
        assertThat(DefaultOmniaGoneRooms.membershipFromResponse(502, null)).isEqualTo(OmniaRoomMembership.Unknown)
    }

    @Test
    fun `only rooms missing from a non-empty room map are checked once, and gone rooms are hidden until rejoined`() = runTest {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val dispatchers = CoroutineDispatchers(io = dispatcher, computation = dispatcher, main = dispatcher)
        val checked = mutableListOf<RoomId>()
        val roomA = RoomId("!a:example.com")
        val roomB = RoomId("!b:example.com")
        val roomC = RoomId("!c:example.com")

        val goneRooms = DefaultOmniaGoneRooms(
            sessionCoroutineScope = backgroundScope,
            coroutineDispatchers = dispatchers,
            checkMembership = { roomId ->
                checked += roomId
                if (roomId == roomB) OmniaRoomMembership.NotIn else OmniaRoomMembership.In
            },
        )

        // Empty room map must not trigger checks.
        goneRooms.askAbout(listOf(roomA, roomB), emptyMap())
        runCurrent()
        assertThat(checked).isEmpty()
        assertThat(goneRooms.gone.value).isEmpty()

        // Loaded room map checks only missing rooms, once each.
        val mapWithA = mapOf(roomA to OmniaRoomFacts(OmniaNetwork.WhatsApp, 100L))
        goneRooms.askAbout(listOf(roomA, roomB, roomC), mapWithA)
        goneRooms.askAbout(listOf(roomA, roomB, roomC), mapWithA)
        runCurrent()

        assertThat(checked).containsExactly(roomB, roomC)
        assertThat(goneRooms.gone.value).containsExactly(roomB)

        // If roomB reappears in the room map later, it is unhidden.
        val mapWithAB = mapWithA + (roomB to OmniaRoomFacts(OmniaNetwork.WhatsApp, 200L))
        goneRooms.askAbout(listOf(roomA, roomB), mapWithAB)
        runCurrent()
        assertThat(goneRooms.gone.value).isEmpty()
    }
}
