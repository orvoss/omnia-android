/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.timeline.item.event.MembershipChange
import io.element.android.libraries.matrix.api.timeline.item.event.NoticeMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.OtherState
import io.element.android.libraries.matrix.api.timeline.item.event.RoomMembershipContent
import io.element.android.libraries.matrix.api.timeline.item.event.StateContent
import io.element.android.libraries.matrix.test.timeline.aMessageContent
import io.element.android.libraries.matrix.test.timeline.aProfileChangeMessageContent
import org.junit.Test

class BridgeNoiseTest {
    private val bot = UserId("@whatsappbot:example.com")
    private val ghost = UserId("@whatsapp_61400000000:example.com")
    private val person = UserId("@alice:example.com")

    private fun notice(body: String) = aMessageContent(body = body, messageType = NoticeMessageType(body, null))

    @Test
    fun `connection updates from the bridge bot are noise`() {
        assertThat(isBridgeNoise(bot, notice("State update for +61400000000: CONNECTED"))).isTrue()
        assertThat(isBridgeNoise(bot, notice("State update for +61400000000: `BACKFILLING`"))).isTrue()
    }

    @Test
    fun `problems the user has to act on are not noise`() {
        assertThat(isBridgeNoise(bot, notice("State update for +61400000000: BAD_CREDENTIALS (logged out from phone)"))).isFalse()
        assertThat(isBridgeNoise(bot, notice("State update for +61400000000: LOGGED_OUT"))).isFalse()
    }

    @Test
    fun `other bot messages and messages from people are not noise`() {
        assertThat(isBridgeNoise(bot, notice("Successfully logged in as +61400000000"))).isFalse()
        assertThat(isBridgeNoise(person, notice("State update for x: CONNECTED"))).isFalse()
        assertThat(isBridgeNoise(ghost, aMessageContent(body = "State update for x: CONNECTED"))).isFalse()
    }

    @Test
    fun `room setup by the bridge bot is noise, unlike changes made by people`() {
        assertThat(isBridgeNoise(bot, StateContent("", OtherState.RoomEncryption))).isTrue()
        assertThat(isBridgeNoise(ghost, StateContent("", OtherState.RoomName("Family")))).isFalse()
    }

    @Test
    fun `ghosts joining is noise, leaving is not`() {
        assertThat(isBridgeNoise(bot, RoomMembershipContent(ghost, "Alice", MembershipChange.JOINED, null))).isTrue()
        assertThat(isBridgeNoise(ghost, RoomMembershipContent(ghost, "Alice", MembershipChange.LEFT, null))).isFalse()
        assertThat(isBridgeNoise(person, RoomMembershipContent(person, "Dom", MembershipChange.JOINED, null))).isFalse()
    }

    @Test
    fun `the bridge inviting you and you accepting are noise`() {
        assertThat(isBridgeNoise(bot, RoomMembershipContent(person, "Dom", MembershipChange.INVITED, null))).isTrue()
        assertThat(isBridgeNoise(person, RoomMembershipContent(person, "Dom", MembershipChange.INVITATION_ACCEPTED, null))).isTrue()
        assertThat(isBridgeNoise(person, RoomMembershipContent(person, "Dom", MembershipChange.LEFT, null))).isFalse()
    }

    @Test
    fun `profile changes are noise`() {
        assertThat(isBridgeNoise(ghost, aProfileChangeMessageContent(displayName = "Alice"))).isTrue()
        assertThat(isBridgeNoise(person, aProfileChangeMessageContent(displayName = "Dom"))).isTrue()
    }

    @Test
    fun `only messages move a chat up the list`() {
        assertThat(countsForChatOrder(ghost, aMessageContent(body = "hi"), isBridgeBotChat = false)).isTrue()
        assertThat(countsForChatOrder(person, aMessageContent(body = "hi"), isBridgeBotChat = false)).isTrue()
        assertThat(countsForChatOrder(person, RoomMembershipContent(person, "Dom", MembershipChange.INVITATION_ACCEPTED, null), false)).isFalse()
        assertThat(countsForChatOrder(person, StateContent("", OtherState.RoomName("Family")), isBridgeBotChat = false)).isFalse()
        assertThat(countsForChatOrder(ghost, aProfileChangeMessageContent(), isBridgeBotChat = false)).isFalse()
    }

    @Test
    fun `the bridge bot's messages only count in its own chat`() {
        assertThat(countsForChatOrder(bot, notice("Successfully logged in"), isBridgeBotChat = false)).isFalse()
        assertThat(countsForChatOrder(bot, notice("Successfully logged in"), isBridgeBotChat = true)).isTrue()
        assertThat(countsForChatOrder(bot, notice("State update for x: CONNECTED"), isBridgeBotChat = true)).isFalse()
    }
}
