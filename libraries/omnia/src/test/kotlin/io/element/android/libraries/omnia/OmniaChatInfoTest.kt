/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.room.RoomMembershipState
import io.element.android.libraries.matrix.api.user.MatrixUser
import io.element.android.libraries.matrix.test.room.aRoomInfo
import io.element.android.libraries.matrix.test.room.aRoomMember
import org.junit.Test

class OmniaChatInfoTest {
    private val whatsAppDm = aRoomInfo(
        isDirect = true,
        heroes = listOf(MatrixUser(UserId("@whatsapp_61400123456:example.com"))),
        roomCreators = listOf(UserId("@whatsappbot:example.com")),
    )

    private fun dm(vararg heroes: String) = aRoomInfo(isDirect = true, heroes = heroes.map { MatrixUser(UserId(it)) })

    @Test
    fun `the room map's network wins over the guess`() {
        val facts = OmniaRoomFacts(OmniaNetwork.Signal, null)
        assertThat(OmniaChatInfo.networkOf(facts, whatsAppDm)).isEqualTo(OmniaNetwork.Signal)
        assertThat(OmniaChatInfo.networkOf(null, whatsAppDm)).isEqualTo(OmniaNetwork.WhatsApp)
        assertThat(OmniaChatInfo.networkOf(OmniaRoomFacts(null, 5), whatsAppDm)).isEqualTo(OmniaNetwork.WhatsApp)
    }

    @Test
    fun `a plain Matrix room has no network`() {
        val plain = aRoomInfo(heroes = listOf(MatrixUser(UserId("@alice:matrix.org"))), roomCreators = listOf(UserId("@alice:matrix.org")))
        assertThat(OmniaChatInfo.networkOf(null, plain)).isNull()
        assertThat(OmniaChatInfo.networkOf(null, null)).isNull()
    }

    @Test
    fun `a merged chat lists each network once`() {
        val a = RoomId("!a:s")
        val b = RoomId("!b:s")
        val c = RoomId("!c:s")
        val index = mapOf(
            a to OmniaRoomFacts(OmniaNetwork.Telegram, null),
            b to OmniaRoomFacts(OmniaNetwork.WhatsApp, null),
            c to OmniaRoomFacts(OmniaNetwork.Telegram, null),
        )
        assertThat(OmniaChatInfo.networksOf(listOf(a, b, c), index, emptyMap()))
            .containsExactly(OmniaNetwork.Telegram, OmniaNetwork.WhatsApp).inOrder()
    }

    @Test
    fun `a WhatsApp DM is identified by its phone number`() {
        assertThat(OmniaChatInfo.identifierOf(OmniaNetwork.WhatsApp, whatsAppDm)).isEqualTo("+61400123456")
    }

    @Test
    fun `no identifier for a group, a LID or another network`() {
        assertThat(OmniaChatInfo.identifierOf(OmniaNetwork.WhatsApp, whatsAppDm.copy(isDirect = false, joinedMembersCount = 10))).isNull()
        // Not marked direct, but only the bot, me and them.
        assertThat(OmniaChatInfo.identifierOf(OmniaNetwork.WhatsApp, whatsAppDm.copy(isDirect = false, joinedMembersCount = 3)))
            .isEqualTo("+61400123456")
        val lid = dm("@whatsapp_lid-1234:example.com")
        assertThat(OmniaChatInfo.identifierOf(OmniaNetwork.WhatsApp, lid)).isNull()
        assertThat(OmniaChatInfo.identifierOf(OmniaNetwork.Telegram, whatsAppDm)).isNull()
        assertThat(OmniaChatInfo.identifierOf(null, whatsAppDm)).isNull()
        assertThat(OmniaChatInfo.identifierOf(OmniaNetwork.WhatsApp, null)).isNull()
    }

    @Test
    fun `the bot doesn't stop a ghost being the only other person`() {
        val withBot = dm("@whatsappbot:example.com", "@whatsapp_61400123456:example.com")
        assertThat(OmniaChatInfo.identifierOf(OmniaNetwork.WhatsApp, withBot)).isEqualTo("+61400123456")
    }

    @Test
    fun `the subtitle is the networks and the identifier`() {
        assertThat(OmniaChatInfo.subtitleOf(listOf(OmniaNetwork.WhatsApp), "+61400123456")).isEqualTo("WhatsApp · +61400123456")
        assertThat(OmniaChatInfo.subtitleOf(listOf(OmniaNetwork.WhatsApp), null)).isEqualTo("WhatsApp")
        assertThat(OmniaChatInfo.subtitleOf(listOf(OmniaNetwork.Meta, OmniaNetwork.Telegram), null)).isEqualTo("Messenger, Telegram")
        assertThat(OmniaChatInfo.subtitleOf(emptyList(), "+61")).isNull()
    }

    @Test
    fun `bridge bots are left out of the people`() {
        val bot = aRoomMember(userId = UserId("@telegrambot:example.com"))
        val ghost = aRoomMember(userId = UserId("@telegram_123:example.com"))
        val me = aRoomMember(userId = UserId("@alice:example.com"))
        assertThat(OmniaChatInfo.withoutBridgeBots(listOf(me, bot, ghost))).containsExactly(me, ghost).inOrder()
    }

    @Test
    fun `the people count leaves out the joined bots`() {
        val bot = aRoomMember(userId = UserId("@signalbot:example.com"))
        val me = aRoomMember(userId = UserId("@alice:example.com"))
        val ghost = aRoomMember(userId = UserId("@signal_abc:example.com"))
        assertThat(OmniaChatInfo.peopleCount(3, listOf(me, bot, ghost))).isEqualTo(2)
        // Members not loaded yet: the room's own count.
        assertThat(OmniaChatInfo.peopleCount(3, null)).isEqualTo(3)
        // A bot that has left or been invited isn't in the joined count.
        assertThat(OmniaChatInfo.peopleCount(2, listOf(me, ghost, bot.copy(membership = RoomMembershipState.LEAVE)))).isEqualTo(2)
        assertThat(OmniaChatInfo.peopleCount(0, listOf(bot))).isEqualTo(0)
    }

    @Test
    fun `knows how to open each network`() {
        assertThat(OmniaChatInfo.openInApp(OmniaNetwork.WhatsApp, whatsAppDm))
            .isEqualTo(OmniaOpenInApp(OmniaNetwork.WhatsApp, "https://wa.me/61400123456"))
        assertThat(OmniaChatInfo.openInApp(OmniaNetwork.WhatsApp, null)).isEqualTo(OmniaOpenInApp(OmniaNetwork.WhatsApp, null))
        val messenger = aRoomInfo(isDirect = true, heroes = listOf(MatrixUser(UserId("@facebook_100:example.com"))))
        assertThat(OmniaChatInfo.openInApp(OmniaNetwork.Meta, messenger)).isEqualTo(OmniaOpenInApp(OmniaNetwork.Meta, "https://m.me/100"))
        assertThat(OmniaChatInfo.openInApp(OmniaNetwork.Telegram, null)).isEqualTo(OmniaOpenInApp(OmniaNetwork.Telegram, null))
        assertThat(OmniaChatInfo.openInApp(OmniaNetwork.Signal, null)).isNull()
    }
}
