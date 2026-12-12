/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.matrix.impl.room

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.room.join.JoinRule
import io.element.android.libraries.matrix.impl.fixtures.fakes.FakeFfiTimeline
import io.element.android.services.toolbox.test.systemclock.FakeSystemClock
import org.junit.Test

class OmniaWarmTimelineCacheTest {
    private val defaultConfig = OmniaWarmTimelineCache.ConfigKey(
        hideThreadedEvents = false,
        isEncrypted = true,
        joinRule = JoinRule.Invite,
    )

    @Test
    fun `take returns matching timeline once and removes it for exclusive ownership`() {
        val clock = FakeSystemClock(epochMillisResult = 1_000L)
        val cache = OmniaWarmTimelineCache(clock, maxEntries = 4, ttlMillis = 60_000L)
        val roomId = RoomId("!a:example.org")
        val timeline = FakeFfiTimeline()

        cache.put(roomId, defaultConfig, timeline)
        assertThat(cache.take(roomId, defaultConfig)).isSameInstanceAs(timeline)
        assertThat(cache.take(roomId, defaultConfig)).isNull()
        assertThat(timeline.closeCount).isEqualTo(0)
    }

    @Test
    fun `take closes and rejects timeline when config key changed`() {
        val clock = FakeSystemClock(epochMillisResult = 1_000L)
        val cache = OmniaWarmTimelineCache(clock, maxEntries = 4, ttlMillis = 60_000L)
        val roomId = RoomId("!a:example.org")
        val timeline = FakeFfiTimeline()

        cache.put(roomId, defaultConfig, timeline)
        val differentConfig = defaultConfig.copy(isEncrypted = false)
        assertThat(cache.take(roomId, differentConfig)).isNull()
        assertThat(timeline.closeCount).isEqualTo(1)
    }

    @Test
    fun `expired timelines are closed on take`() {
        val clock = FakeSystemClock(epochMillisResult = 1_000L)
        val cache = OmniaWarmTimelineCache(clock, maxEntries = 4, ttlMillis = 60_000L)
        val roomId = RoomId("!a:example.org")
        val timeline = FakeFfiTimeline()

        cache.put(roomId, defaultConfig, timeline)
        clock.epochMillisResult = 61_000L

        assertThat(cache.take(roomId, defaultConfig)).isNull()
        assertThat(timeline.closeCount).isEqualTo(1)
    }

    @Test
    fun `overflow evicts and closes least recently stored entry`() {
        val clock = FakeSystemClock(epochMillisResult = 1_000L)
        val cache = OmniaWarmTimelineCache(clock, maxEntries = 2, ttlMillis = 60_000L)
        val roomA = RoomId("!a:example.org")
        val roomB = RoomId("!b:example.org")
        val roomC = RoomId("!c:example.org")
        val timelineA = FakeFfiTimeline()
        val timelineB = FakeFfiTimeline()
        val timelineC = FakeFfiTimeline()

        cache.put(roomA, defaultConfig, timelineA)
        cache.put(roomB, defaultConfig, timelineB)
        cache.put(roomC, defaultConfig, timelineC)

        assertThat(timelineA.closeCount).isEqualTo(1)
        assertThat(timelineB.closeCount).isEqualTo(0)
        assertThat(timelineC.closeCount).isEqualTo(0)
        assertThat(cache.take(roomA, defaultConfig)).isNull()
        assertThat(cache.take(roomB, defaultConfig)).isSameInstanceAs(timelineB)
        assertThat(cache.take(roomC, defaultConfig)).isSameInstanceAs(timelineC)
    }

    @Test
    fun `evict and destroy close cached timelines and reject future puts`() {
        val clock = FakeSystemClock(epochMillisResult = 1_000L)
        val cache = OmniaWarmTimelineCache(clock, maxEntries = 4, ttlMillis = 60_000L)
        val roomA = RoomId("!a:example.org")
        val roomB = RoomId("!b:example.org")
        val timelineA = FakeFfiTimeline()
        val timelineB = FakeFfiTimeline()
        val timelineAfterDestroy = FakeFfiTimeline()

        cache.put(roomA, defaultConfig, timelineA)
        cache.put(roomB, defaultConfig, timelineB)

        cache.evict(roomA)
        assertThat(timelineA.closeCount).isEqualTo(1)
        assertThat(timelineB.closeCount).isEqualTo(0)

        cache.destroy()
        assertThat(timelineB.closeCount).isEqualTo(1)
        assertThat(cache.size()).isEqualTo(0)

        cache.put(roomA, defaultConfig, timelineAfterDestroy)
        assertThat(timelineAfterDestroy.closeCount).isEqualTo(1)
        assertThat(cache.size()).isEqualTo(0)
    }
}
