/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.messages.impl.omnia

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.user.MatrixUser
import io.element.android.libraries.matrix.test.room.aRemoteLatestEvent
import io.element.android.libraries.matrix.test.room.aRoomSummary
import io.element.android.libraries.omnia.OmniaContact
import io.element.android.libraries.omnia.OmniaContactBook
import io.element.android.libraries.omnia.OmniaHiddenItems
import io.element.android.libraries.omnia.OmniaNetwork
import io.element.android.libraries.omnia.OmniaRoomFacts
import org.junit.Test

class OmniaNetworkTabsTest {
    private fun dmSummary(
        id: String,
        name: String,
        heroUserId: String,
        timestamp: Long,
    ) = aRoomSummary(
        roomId = RoomId(id),
        name = name,
        isDirect = true,
        activeMembersCount = 2,
        heroes = listOf(MatrixUser(UserId(heroUserId), displayName = name)),
        latestEvent = aRemoteLatestEvent(timestamp = timestamp),
    )

    @Test
    fun `returns tabs for a person with two or more chats and marks the open room`() {
        val wa = dmSummary("!wa:s", "Alice (WA)", "@whatsapp_61400111222:s", timestamp = 100)
        val tg = dmSummary("!tg:s", "Alice", "@telegram_12345:s", timestamp = 200)
        val bob = dmSummary("!bob:s", "Bob", "@signal_999:s", timestamp = 300)
        val roomIndex = mapOf(
            RoomId("!wa:s") to OmniaRoomFacts(OmniaNetwork.WhatsApp, 100),
            RoomId("!tg:s") to OmniaRoomFacts(OmniaNetwork.Telegram, 200),
            RoomId("!bob:s") to OmniaRoomFacts(OmniaNetwork.Signal, 300),
        )

        val tabs = omniaPersonChatTabs(
            openRoomId = RoomId("!wa:s"),
            summaries = listOf(wa, tg, bob),
            mergedChats = emptyList(),
            contacts = OmniaContactBook(),
            roomIndex = roomIndex,
        )

        assertThat(tabs.map { it.roomId }).containsExactly(RoomId("!tg:s"), RoomId("!wa:s")).inOrder()
        assertThat(tabs.map { it.label }).containsExactly("Telegram", "WhatsApp").inOrder()
        assertThat(tabs.map { it.isCurrent }).containsExactly(false, true).inOrder()

        // Single-chat person gets no tab bar.
        val bobTabs = omniaPersonChatTabs(
            openRoomId = RoomId("!bob:s"),
            summaries = listOf(wa, tg, bob),
            mergedChats = emptyList(),
            contacts = OmniaContactBook(),
            roomIndex = roomIndex,
        )
        assertThat(bobTabs).isEmpty()
    }

    @Test
    fun `counts a merged chat as one tab and excludes hidden rooms`() {
        val wa = dmSummary("!wa:s", "Alice", "@whatsapp_61400111222:s", timestamp = 100)
        val tg = dmSummary("!tg:s", "Alice", "@telegram_12345:s", timestamp = 200)
        val ig = dmSummary("!ig:s", "Alice", "@instagram_777:s", timestamp = 50)
        val roomIndex = mapOf(
            RoomId("!wa:s") to OmniaRoomFacts(OmniaNetwork.WhatsApp, 100),
            RoomId("!tg:s") to OmniaRoomFacts(OmniaNetwork.Telegram, 200),
            RoomId("!ig:s") to OmniaRoomFacts(OmniaNetwork.Instagram, 50),
        )
        val book = OmniaContactBook(
            contacts = listOf(OmniaContact("c1", "Alice", listOf(RoomId("!wa:s"), RoomId("!tg:s"), RoomId("!ig:s")))),
        )

        // Merged WA+TG plus separate IG = 2 tabs (merged tab lists both networks).
        val tabs = omniaPersonChatTabs(
            openRoomId = RoomId("!wa:s"),
            summaries = listOf(wa, tg, ig),
            mergedChats = listOf(listOf(RoomId("!tg:s"), RoomId("!wa:s"))),
            contacts = book,
            roomIndex = roomIndex,
        )
        assertThat(tabs).hasSize(2)
        assertThat(tabs[0].label).isEqualTo("Telegram + WhatsApp")
        assertThat(tabs[0].isCurrent).isTrue()
        assertThat(tabs[1].label).isEqualTo("Instagram")
        assertThat(tabs[1].isCurrent).isFalse()

        // Hiding IG leaves only the merged chat (<2 tabs) -> empty.
        val hiddenTabs = omniaPersonChatTabs(
            openRoomId = RoomId("!wa:s"),
            summaries = listOf(wa, tg, ig),
            mergedChats = listOf(listOf(RoomId("!tg:s"), RoomId("!wa:s"))),
            contacts = book,
            roomIndex = roomIndex,
            hidden = OmniaHiddenItems(rooms = setOf(RoomId("!ig:s"))),
        )
        assertThat(hiddenTabs).isEmpty()
    }
}
