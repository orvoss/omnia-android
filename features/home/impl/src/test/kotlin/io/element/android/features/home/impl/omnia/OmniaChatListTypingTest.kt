/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

@file:OptIn(ExperimentalCoroutinesApi::class)

package io.element.android.features.home.impl.omnia

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.tests.testutils.testCoroutineDispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

class OmniaChatListTypingTest {
    @Test
    fun `watch observes typing without opening joined rooms and cleans up when unwatched`() = runTest {
        val roomId = RoomId("!chat:example.org")
        val alice = UserId("@alice:example.org")
        val typingFlow = MutableStateFlow<List<UserId>>(emptyList())
        var cancelled = false
        var getJoinedRoomCalled = false

        val delegate = FakeMatrixClient(sessionCoroutineScope = backgroundScope).apply {
            observeRoomTypingMembersLambda = { requested ->
                assertThat(requested).isEqualTo(roomId)
                typingFlow.onCompletion { cancelled = true }
            }
            getRoomMemberDisplayNameLambda = { _, userId ->
                Result.success(if (userId == alice) "Alice (WA)" else null)
            }
        }
        val client = object : MatrixClient by delegate {
            override suspend fun getJoinedRoom(roomId: RoomId) = null.also { getJoinedRoomCalled = true }
        }

        val sut = DefaultOmniaChatListTyping(
            client = client,
            dispatchers = testCoroutineDispatchers(),
            sessionCoroutineScope = backgroundScope,
        )

        sut.watch(listOf(roomId))
        runCurrent()
        assertThat(getJoinedRoomCalled).isFalse()
        assertThat(sut.typing.value).isEmpty()

        typingFlow.value = listOf(alice)
        runCurrent()
        assertThat(sut.typing.value[roomId]).containsExactly("Alice")

        typingFlow.value = emptyList()
        runCurrent()
        assertThat(sut.typing.value).doesNotContainKey(roomId)

        typingFlow.value = listOf(alice)
        runCurrent()
        assertThat(sut.typing.value[roomId]).containsExactly("Alice")

        sut.watch(emptyList())
        runCurrent()
        assertThat(cancelled).isTrue()
        assertThat(sut.typing.value).isEmpty()
        assertThat(getJoinedRoomCalled).isFalse()
    }
}
