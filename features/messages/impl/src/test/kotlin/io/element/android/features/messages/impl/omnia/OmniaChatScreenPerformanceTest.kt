/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.messages.impl.omnia

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.UniqueId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.timeline.MatrixTimelineItem
import io.element.android.libraries.matrix.api.user.MatrixUser
import io.element.android.libraries.matrix.test.room.aRemoteLatestEvent
import io.element.android.libraries.matrix.test.room.aRoomSummary
import io.element.android.libraries.matrix.test.timeline.anEventTimelineItem
import io.element.android.libraries.omnia.OmniaContactBook
import io.element.android.libraries.omnia.OmniaFolder
import io.element.android.libraries.omnia.OmniaHiddenItems
import io.element.android.libraries.omnia.OmniaNetwork
import io.element.android.libraries.omnia.OmniaRoomFacts
import io.element.android.libraries.omnia.OmniaTelegramMessageExtras
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class OmniaChatScreenPerformanceTest {
    private val mine = EventId("\$mine")
    private val other = EventId("\$other-room")

    private fun extras(link: String) = OmniaTelegramMessageExtras(album = null, buttons = emptyList(), link = link)

    private fun item(eventId: EventId) = MatrixTimelineItem.Event(UniqueId(eventId.value), anEventTimelineItem(eventId = eventId))

    @Test
    fun `only the extras of the timeline's own messages are kept`() {
        val all = mapOf(mine to extras("a"), other to extras("b"))
        assertThat(omniaExtrasOfItems(all, listOf(item(mine)))).containsExactly(mine, extras("a"))
        assertThat(omniaExtrasOfItems(emptyMap(), listOf(item(mine)))).isEmpty()
    }

    @Test
    fun `another chat's extras arriving doesn't re-emit the open timeline`() = runTest(UnconfinedTestDispatcher()) {
        val items = MutableStateFlow(listOf(item(mine)))
        val extras = MutableStateFlow(mapOf(mine to extras("a")))
        val emissions = mutableListOf<Map<EventId, OmniaTelegramMessageExtras>>()
        backgroundScope.launch { omniaTimelineWithExtras(items, extras).collect { emissions += it.second } }
        assertThat(emissions).hasSize(1)

        // An extras update for another room: nothing for this timeline changed.
        extras.value = extras.value + (other to extras("b"))
        assertThat(emissions).hasSize(1)

        // This chat's extras changed.
        extras.value = extras.value + (mine to extras("a2"))
        assertThat(emissions).hasSize(2)
        assertThat(emissions.last()).containsExactly(mine, extras("a2"))

        // New items re-emit, even with the same extras.
        items.value = listOf(item(mine), item(EventId("\$new")))
        assertThat(emissions).hasSize(3)
    }

    private fun dm(id: String, name: String, hero: String, timestamp: Long) = aRoomSummary(
        roomId = RoomId(id),
        name = name,
        isDirect = true,
        activeMembersCount = 2,
        heroes = listOf(MatrixUser(UserId(hero), displayName = name)),
        latestEvent = aRemoteLatestEvent(timestamp = timestamp),
    )

    @Test
    fun `person tabs aren't emitted again for room list changes that leave them as they are`() = runTest(UnconfinedTestDispatcher()) {
        val wa = dm("!wa:s", "Alice (WA)", "@whatsapp_61400111222:s", 100)
        val tg = dm("!tg:s", "Alice", "@telegram_12345:s", 200)
        val summaries = MutableStateFlow(listOf(wa, tg))
        val roomIndex = MutableStateFlow(
            mapOf(
                RoomId("!wa:s") to OmniaRoomFacts(OmniaNetwork.WhatsApp, 100),
                RoomId("!tg:s") to OmniaRoomFacts(OmniaNetwork.Telegram, 200),
            )
        )
        val emissions = mutableListOf<List<RoomId>>()
        backgroundScope.launch {
            omniaPersonChatTabsFlow(
                openRoomId = RoomId("!wa:s"),
                summaries = summaries,
                mergedChats = MutableStateFlow(emptyList()),
                contacts = MutableStateFlow(OmniaContactBook()),
                roomIndex = roomIndex,
                hidden = MutableStateFlow(OmniaHiddenItems()),
                folders = MutableStateFlow(emptyList<OmniaFolder>()),
                dispatcher = UnconfinedTestDispatcher(testScheduler),
            ).collect { tabs -> emissions += tabs.map { it.roomId } }
        }
        assertThat(emissions).containsExactly(listOf(RoomId("!tg:s"), RoomId("!wa:s")))

        // Someone else's chat syncs, and the same list is built again: no new tabs.
        summaries.value = listOf(wa, tg, dm("!bob:s", "Bob", "@signal_999:s", 300))
        summaries.value = summaries.value.toList()
        assertThat(emissions).hasSize(1)

        // A third chat of the same person does change them.
        summaries.value = summaries.value + dm("!sig:s", "Alice", "@signal_111:s", 400)
        roomIndex.value = roomIndex.value + (RoomId("!sig:s") to OmniaRoomFacts(OmniaNetwork.Signal, 400))
        assertThat(emissions.last()).contains(RoomId("!sig:s"))
    }
}
