/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.home.impl.omnia

import com.google.common.truth.Truth.assertThat
import io.element.android.features.home.impl.omnia.DefaultOmniaMessageTimes.Companion.wasNotAMessage
import io.element.android.libraries.matrix.api.core.RoomId
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

class OmniaMessageTimesTest {
    @Test
    fun `an edit the server has seen past keeps the chat at its last message`() {
        // An old image edited at 15:16; the server still has December's message and a newer one from another chat.
        assertThat(wasNotAMessage(server = 1_000L, newestOnServer = 9_000L, latestMessage = 5_000L)).isTrue()
    }

    @Test
    fun `a new message the server hasn't caught up with yet counts`() {
        assertThat(wasNotAMessage(server = 1_000L, newestOnServer = 4_000L, latestMessage = 5_000L)).isFalse()
        assertThat(wasNotAMessage(server = 1_000L, newestOnServer = 5_000L, latestMessage = 5_000L)).isFalse()
    }

    @Test
    fun `a message the server has counts`() {
        assertThat(wasNotAMessage(server = 5_000L, newestOnServer = 9_000L, latestMessage = 5_000L)).isFalse()
    }

    @Test
    fun `a chat the server doesn't know keeps the SDK's time`() {
        assertThat(wasNotAMessage(server = null, newestOnServer = 9_000L, latestMessage = 5_000L)).isFalse()
    }

    private val room = RoomId("!a:example.com")

    @Test
    fun `failed look-ups back off exponentially, then stop`() {
        val retries = OmniaLookUpRetries()
        val waits = (1..OmniaLookUpRetries.MAX_RETRIES).map { retries.failed(room, latestEventTime = 10L)?.after }
        assertThat(waits).containsExactly(1.minutes, 2.minutes, 4.minutes, 8.minutes, 16.minutes).inOrder()
        assertThat(retries.failed(room, latestEventTime = 10L)).isNull()
        assertThat(retries.failures(room)).isEqualTo(OmniaLookUpRetries.MAX_RETRIES + 1)
    }

    @Test
    fun `a newer failure, success or reset cancels a pending retry`() {
        val retries = OmniaLookUpRetries()
        val first = retries.failed(room, latestEventTime = 10L)!!
        assertThat(retries.isCurrent(room, first.token)).isTrue()
        val second = retries.failed(room, latestEventTime = 10L)!!
        assertThat(retries.isCurrent(room, first.token)).isFalse()
        assertThat(retries.isCurrent(room, second.token)).isTrue()
        retries.succeeded(room)
        assertThat(retries.isCurrent(room, second.token)).isFalse()
        assertThat(retries.failures(room)).isEqualTo(0)
    }

    @Test
    fun `a moved latest event starts again from the first wait`() {
        val retries = OmniaLookUpRetries()
        repeat(OmniaLookUpRetries.MAX_RETRIES + 1) { retries.failed(room, latestEventTime = 10L) }
        // Same event, or no time given: still given up.
        assertThat(retries.latestEventChanged(room, latestEventTime = 10L)).isFalse()
        assertThat(retries.latestEventChanged(room, latestEventTime = null)).isFalse()
        assertThat(retries.latestEventChanged(room, latestEventTime = 20L)).isTrue()
        assertThat(retries.failures(room)).isEqualTo(0)
        assertThat(retries.failed(room, latestEventTime = 20L)?.after).isEqualTo(1.minutes)
        // A room that never failed has nothing to reset.
        assertThat(retries.latestEventChanged(RoomId("!b:example.com"), latestEventTime = 1L)).isFalse()
    }

    private class FakeTimesDisk(private val stored: Map<String, Long> = emptyMap()) : OmniaTimesDisk {
        var loads = 0
        val writes = mutableListOf<Map<String, Long>>()

        override fun load(): Map<String, Long> {
            loads++
            return stored
        }

        override fun write(times: Map<String, Long>) {
            writes += times
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun TestScope.storedTimes(disk: FakeTimesDisk, onLoaded: () -> Unit = {}) =
        OmniaStoredTimes(disk, backgroundScope, StandardTestDispatcher(testScheduler), flushDelay = 2.seconds, onLoaded = onLoaded)

    @Test
    fun `the kept times are read in the background, not by the constructor`() = runTest {
        val disk = FakeTimesDisk(mapOf("!a:s" to 5L))
        var loaded = 0
        val times = storedTimes(disk) { loaded++ }

        assertThat(disk.loads).isEqualTo(0)
        assertThat(times.isLoaded).isFalse()
        assertThat(times["!a:s"]).isNull()

        runCurrent()

        assertThat(disk.loads).isEqualTo(1)
        assertThat(times.isLoaded).isTrue()
        assertThat(loaded).isEqualTo(1)
        assertThat(times["!a:s"]).isEqualTo(5L)
    }

    @Test
    fun `a time recorded before the load finishes is newer than the one on disk`() = runTest {
        val disk = FakeTimesDisk(mapOf("!a:s" to 5L, "!b:s" to 7L))
        val times = storedTimes(disk)
        times.put("!a:s", 9L)
        runCurrent()
        assertThat(times["!a:s"]).isEqualTo(9L)
        assertThat(times["!b:s"]).isEqualTo(7L)
    }

    @Test
    fun `changes made together are written as one batch`() = runTest {
        val disk = FakeTimesDisk()
        val times = storedTimes(disk)
        runCurrent()

        repeat(100) { times.put("!room$it:s", it + 1L) }
        // Nothing is written while the pass is still going.
        runCurrent()
        assertThat(disk.writes).isEmpty()

        advanceTimeBy(2.seconds)
        runCurrent()
        assertThat(disk.writes).hasSize(1)
        assertThat(disk.writes.single()).hasSize(100)

        // The same time again isn't a change; a new one is a batch of its own.
        times.put("!room1:s", 2L)
        times.put("!room2:s", 99L)
        advanceTimeBy(2.seconds)
        runCurrent()
        assertThat(disk.writes).hasSize(2)
        assertThat(disk.writes.last()).containsExactly("!room2:s", 99L)
    }

    @Test
    fun `nothing is written before the load has finished`() = runTest {
        val disk = FakeTimesDisk(mapOf("!old:s" to 1L))
        val times = storedTimes(disk)
        times.put("!new:s", 2L)
        runCurrent()
        assertThat(disk.loads).isEqualTo(1)
        advanceTimeBy(2.seconds)
        runCurrent()
        assertThat(disk.writes.single()).containsExactly("!new:s", 2L)
        // What was read isn't written back.
        assertThat(times["!old:s"]).isEqualTo(1L)
    }
}
