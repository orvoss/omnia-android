/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.messages.impl.omnia

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.unit.dp
import com.google.common.truth.Truth.assertThat
import io.element.android.features.messages.impl.timeline.aTimelineItemEvent
import io.element.android.features.messages.impl.timeline.model.AggregatedReaction
import io.element.android.features.messages.impl.timeline.model.AggregatedReactionSender
import io.element.android.features.messages.impl.timeline.model.TimelineItem
import io.element.android.features.messages.impl.timeline.model.TimelineItemReactions
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.tests.testutils.robolectric.RobolectricTest
import kotlinx.collections.immutable.persistentListOf
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class OmniaReactionBurstPlayTest : RobolectricTest() {
    private val me = UserId("@me:example.org")

    private fun reactions(sender: UserId, timestamp: Long?) = TimelineItemReactions(
        if (timestamp == null) {
            persistentListOf()
        } else {
            persistentListOf(
                AggregatedReaction(
                    currentUserId = me,
                    key = "❤️",
                    senders = persistentListOf(AggregatedReactionSender(senderId = sender, timestamp = timestamp, sentTime = "")),
                )
            )
        }
    )

    private fun runBurst(eventId: String, steps: List<Pair<Long, Long?>>, sender: UserId): Boolean {
        var played = false
        runAndroidComposeUiTest<ComponentActivity> { played = playBurst(eventId, steps, sender) }
        return played
    }

    private fun ComposeUiTest.playBurst(eventId: String, steps: List<Pair<Long, Long?>>, sender: UserId): Boolean {
        var event by mutableStateOf(aTimelineItemEvent(eventId = EventId(eventId), timelineItemReactions = reactions(sender, null)))
        var played = false
        mainClock.autoAdvance = false
        setContent {
            var placed by remember { mutableStateOf(false) }
            val burst = rememberOmniaReactionBurst(event as TimelineItem.Event, isPlaced = placed, enabled = true)
            if (burst != null) played = true
            Box(Modifier.size(10.dp).onPlaced { placed = true })
        }
        mainClock.advanceTimeBy(100)
        for ((afterMillis, timestamp) in steps) {
            runOnUiThread { event = event.copy(reactionsState = reactions(sender, timestamp)) }
            Snapshot.sendApplyNotifications()
            mainClock.advanceTimeBy(afterMillis)
        }
        mainClock.advanceTimeBy(500)
        return played
    }

    @Test
    fun `a reaction from someone else plays`() {
        val now = System.currentTimeMillis()
        assertThat(runBurst("\$burst-play-1", listOf(0L to now), UserId("@alice:example.org"))).isTrue()
    }

    @Test
    fun `the server's copy of my reaction doesn't stop its animation`() {
        val now = System.currentTimeMillis()
        // The local echo, then 100 ms later the server's copy with its own timestamp.
        assertThat(runBurst("\$burst-play-2", listOf(100L to now, 0L to now + 80), me)).isTrue()
    }
}
