/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.matrix.test.room.FakeBaseRoom
import io.element.android.libraries.matrix.test.room.FakeJoinedRoom
import kotlinx.coroutines.test.runTest
import org.junit.Test

class OmniaNoteToSelfTest {
    private val room = RoomId("!notes:example.com")

    @Test
    fun `makes the room once and stores it`() = runTest {
        var stored: String? = null
        var created = 0
        val client = FakeMatrixClient(
            getAccountDataLambda = { Result.success(stored) },
            setAccountDataLambda = { _, content ->
                stored = content
                Result.success(Unit)
            },
        ).apply {
            createRoomResult = {
                created++
                Result.success(room)
            }
        }
        val noteToSelf = OmniaNoteToSelf(client)
        noteToSelf.ensure()
        noteToSelf.ensure()
        assertThat(created).isEqualTo(1)
        assertThat(OmniaNoteToSelf.parse(stored)).isEqualTo(room)
    }

    @Test
    fun `nothing is made when the stored one exists or account data can't be read`() = runTest {
        var created = 0
        listOf(Result.success(OmniaNoteToSelf.serialize(room)), Result.failure(Exception("offline"))).forEach { read ->
            val client = FakeMatrixClient(getAccountDataLambda = { read }).apply {
                createRoomResult = {
                    created++
                    Result.success(room)
                }
            }
            OmniaNoteToSelf(client).ensure()
        }
        assertThat(created).isEqualTo(0)
    }

    @Test
    fun `a synced room is pinned once`() = runTest {
        var stored: String? = OmniaNoteToSelf.serialize(room)
        val pinned = mutableListOf<Boolean>()
        val client = FakeMatrixClient(
            getAccountDataLambda = { Result.success(stored) },
            setAccountDataLambda = { _, content ->
                stored = content
                Result.success(Unit)
            },
        ).apply {
            // It already has a picture, so none is drawn.
            givenGetRoomResult(room, FakeJoinedRoom(baseRoom = FakeBaseRoom(setIsFavoriteResult = {
                pinned += it
                Result.success(Unit)
            })))
        }
        val noteToSelf = OmniaNoteToSelf(client)
        noteToSelf.ensure()
        noteToSelf.ensure()
        OmniaNoteToSelf(client).ensure()
        assertThat(pinned).containsExactly(true)
        assertThat(OmniaNoteToSelf.isSetUp(stored)).isTrue()
        assertThat(OmniaNoteToSelf.parse(stored)).isEqualTo(room)
    }

    @Test
    fun `bad stored data reads as none`() {
        assertThat(OmniaNoteToSelf.parse(null)).isNull()
        assertThat(OmniaNoteToSelf.parse("not json")).isNull()
        assertThat(OmniaNoteToSelf.parse("""{"room":"not a room"}""")).isNull()
    }
}
