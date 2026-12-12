/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.home.impl.omnia

import com.google.common.truth.Truth.assertThat
import io.element.android.features.home.impl.model.aRoomListRoomSummary
import io.element.android.libraries.designsystem.components.avatar.AvatarData
import io.element.android.libraries.designsystem.components.avatar.AvatarSize
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.omnia.OmniaContact
import io.element.android.libraries.omnia.OmniaContactBook
import io.element.android.libraries.omnia.OmniaNetwork
import kotlinx.collections.immutable.persistentListOf
import org.junit.Test

class OmniaPeopleTest {
    private fun room(id: String, name: String, network: OmniaNetwork?, time: Long, unread: Long = 0) =
        aRoomListRoomSummary(id = id, name = name).copy(network = network, latestEventTimestamp = time, numberOfUnreadNotifications = unread)

    @Test
    fun `one entry per person, sorted A to Z, with every network`() {
        val people = listOf(
            room("!wa:s", "Alice", OmniaNetwork.WhatsApp, 1, unread = 2),
            room("!tg:s", "alice", OmniaNetwork.Telegram, 5),
            room("!tg-old:s", "Alice", OmniaNetwork.Telegram, 0),
            room("!bob:s", "Bob", OmniaNetwork.Signal, 9),
        ).groupedIntoPeople()
        assertThat(people.map { it.roomId.value }).containsExactly("!tg:s", "!bob:s").inOrder()
        val alice = people[0]
        assertThat(alice.mergedNetworks).containsExactly(OmniaNetwork.Telegram, OmniaNetwork.WhatsApp).inOrder()
        // The older Telegram chat is a duplicate, not another way to reach her.
        assertThat(alice.omniaPerson!!.chats.map { it.roomId.value }).containsExactly("!tg:s", "!wa:s").inOrder()
        assertThat(alice.numberOfUnreadNotifications).isEqualTo(2)
        // Everyone has a contact card, even with one chat.
        assertThat(people[1].omniaPerson!!.chats.map { it.roomId.value }).containsExactly("!bob:s")
    }

    @Test
    fun `sorts accents case-insensitively and places non-letters under hash last`() {
        val people = listOf(
            room("!num:s", "+61 400 000 000", OmniaNetwork.WhatsApp, 10),
            room("!z:s", "Zara", OmniaNetwork.Signal, 9),
            room("!e2:s", "Émile", OmniaNetwork.Telegram, 8),
            room("!e1:s", "elena", OmniaNetwork.Telegram, 7),
            room("!a:s", "Anna", OmniaNetwork.WhatsApp, 6),
        ).groupedIntoPeople()
        assertThat(people.map { it.name }).containsExactly("Anna", "elena", "Émile", "Zara", "+61 400 000 000").inOrder()
        assertThat(people.map { omniaPersonLetter(it.name) }).containsExactly("A", "E", "E", "Z", "#").inOrder()
    }

    @Test
    fun `filter matches multi-word queries across name, accents, and networks`() {
        val people = listOf(
            room("!e:s", "Émile Dupont", OmniaNetwork.Telegram, 5),
            room("!b:s", "Bob Smith", OmniaNetwork.WhatsApp, 4),
        ).groupedIntoPeople()
        assertThat(filterOmniaPeople(people, "emile dup").map { it.roomId.value }).containsExactly("!e:s")
        assertThat(filterOmniaPeople(people, "bob whatsapp").map { it.roomId.value }).containsExactly("!b:s")
        assertThat(filterOmniaPeople(people, "bob telegram")).isEmpty()
        assertThat(filterOmniaPeople(people, "   ").map { it.roomId.value }).containsExactly("!b:s", "!e:s").inOrder()
    }

    @Test
    fun `the contact's name is shown, and their chats stay together under it`() {
        val book = OmniaContactBook(contacts = listOf(OmniaContact("c", "Mum", listOf(RoomId("!wa:s"), RoomId("!tg:s")))))
        val people = listOf(
            room("!wa:s", "Margaret", OmniaNetwork.WhatsApp, 1),
            room("!tg:s", "M", OmniaNetwork.Telegram, 5),
        ).groupedIntoPeople(book)
        assertThat(people.single().name).isEqualTo("Mum")
        assertThat(people.single().omniaPerson!!.contactName).isEqualTo("Mum")
        assertThat(people.single().omniaPerson!!.chats.map { it.roomId.value }).containsExactly("!tg:s", "!wa:s").inOrder()
    }

    @Test
    fun `same-name accounts with distinct ghost IDs on non-phone networks are both kept`() {
        val first = room("!tg1:s", "Alex", OmniaNetwork.Telegram, 5).copy(
            heroes = persistentListOf(AvatarData("@telegram_111:s", "Alex", size = AvatarSize.RoomListItem)),
        )
        val second = room("!tg2:s", "Alex", OmniaNetwork.Telegram, 2).copy(
            heroes = persistentListOf(AvatarData("@telegram_222:s", "Alex", size = AvatarSize.RoomListItem)),
        )
        val people = listOf(first, second).groupedIntoPeople()
        assertThat(people.single().omniaPerson!!.chats.map { it.roomId.value }).containsExactly("!tg1:s", "!tg2:s").inOrder()
    }
}
