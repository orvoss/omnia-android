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
import kotlinx.coroutines.test.runTest
import org.junit.Test

/** The stores that only read omnia's account data read the server first, and the local sync cache when it can't be reached. */
class OmniaServerFirstReadersTest {
    private val room = RoomId("!a:example.com")
    private val stale = RoomId("!stale:example.com")

    private fun roomsJson(roomId: RoomId, network: String) = """{"version": 1, "rooms": {"${roomId.value}": {"n": "$network", "t": 5}}}"""

    private fun featuresJson(roomId: RoomId, maxLength: Int) =
        """{"features": {"f": {"max_text_length": $maxLength}}, "rooms": {"${roomId.value}": "f"}}"""

    @Test
    fun `the room map is read from the server first`() = runTest {
        val client = FakeMatrixClient(getAccountDataLambda = { Result.success(roomsJson(stale, "signal")) })
        val index = AccountDataOmniaRoomIndex(client)
        withServerAccountData({ type ->
            assertThat(type).isEqualTo(AccountDataOmniaRoomIndex.EVENT_TYPE)
            Result.success(roomsJson(room, "whatsapp"))
        }) { index.refresh() }
        assertThat(index.rooms.value.keys).containsExactly(room)
        assertThat(index.rooms.value[room]?.network).isEqualTo(OmniaNetwork.WhatsApp)
    }

    @Test
    fun `the room map falls back to the local cache offline`() = runTest {
        val client = FakeMatrixClient(getAccountDataLambda = { Result.success(roomsJson(stale, "signal")) })
        val index = AccountDataOmniaRoomIndex(client)
        withServerAccountData({ Result.failure(Exception("offline")) }) { index.refresh() }
        assertThat(index.rooms.value.keys).containsExactly(stale)
    }

    @Test
    fun `chat features are read from the server first, and the local cache offline`() = runTest {
        val client = FakeMatrixClient(getAccountDataLambda = { Result.success(featuresJson(stale, 10)) })
        val features = AccountDataOmniaChatFeatures(client)
        withServerAccountData({ Result.success(featuresJson(room, 20)) }) { features.refresh() }
        assertThat(features.featuresOf(room)?.maxTextLength).isEqualTo(20)
        assertThat(features.featuresOf(stale)).isNull()

        withServerAccountData({ Result.failure(Exception("offline")) }) { features.refresh() }
        assertThat(features.featuresOf(stale)?.maxTextLength).isEqualTo(10)
    }

    @Test
    fun `note to self uses the room another client stored even when the local cache hasn't synced it`() = runTest {
        var created = 0
        val client = FakeMatrixClient(
            // Stale local cache: no note to self yet.
            getAccountDataLambda = { Result.success(null) },
            setAccountDataLambda = { _, _ -> Result.success(Unit) },
        ).apply {
            createRoomResult = {
                created++
                Result.success(stale)
            }
        }
        withServerAccountData({ Result.success(OmniaNoteToSelf.serialize(room, setUp = true)) }) {
            OmniaNoteToSelf(client).ensure()
        }
        assertThat(created).isEqualTo(0)
    }

    @Test
    fun `notification rules read the server first, so a chat hidden on another device stays quiet`() = runTest {
        val client = FakeMatrixClient(getAccountDataLambda = { Result.success(null) })
        OmniaNotificationRules.invalidate()
        try {
            val rules = withServerAccountData({ type ->
                Result.success(if (type == OmniaHidden.EVENT_TYPE) """{"rooms": ["${room.value}"]}""" else null)
            }) { OmniaNotificationRules.load(client) }
            assertThat(rules.isHidden(room)).isTrue()
        } finally {
            OmniaNotificationRules.invalidate()
        }
    }

    @Test
    fun `notification rules fall back to the local cache offline`() = runTest {
        val client = FakeMatrixClient(
            getAccountDataLambda = { type -> Result.success(if (type == OmniaHidden.EVENT_TYPE) """{"rooms": ["${stale.value}"]}""" else null) },
        )
        OmniaNotificationRules.invalidate()
        try {
            val rules = withServerAccountData({ Result.failure(Exception("offline")) }) { OmniaNotificationRules.load(client) }
            assertThat(rules.isHidden(stale)).isTrue()
        } finally {
            OmniaNotificationRules.invalidate()
        }
    }
}
