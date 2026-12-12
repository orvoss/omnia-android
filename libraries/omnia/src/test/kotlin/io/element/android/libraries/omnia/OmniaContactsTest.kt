/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.omnia.OmniaContacts.Companion.withLink
import io.element.android.libraries.omnia.OmniaContacts.Companion.withRename
import io.element.android.libraries.omnia.OmniaContacts.Companion.withSeparated
import org.junit.Test

class OmniaContactsTest {
    private val wa = RoomId("!wa:s")
    private val tg = RoomId("!tg:s")
    private val sig = RoomId("!sig:s")
    private val bob = RoomId("!bob:s")

    private fun chat(room: RoomId, name: String?, vararg users: String) = OmniaPersonCandidate(listOf(room), name, users.toList())

    private fun groups(book: OmniaContactBook, vararg chats: OmniaPersonCandidate): Set<Set<RoomId>> =
        omniaPeopleGroups(chats.toList(), book).map { group -> group.flatMap { chats[it].roomIds }.toSet() }.toSet()

    @Test
    fun `the stored format reads back`() {
        val book = OmniaContactBook(
            contacts = listOf(OmniaContact("c1", "Mum", listOf(wa, tg))),
            apart = setOf(apartPair(sig, wa)),
        )
        assertThat(OmniaContacts.parse(OmniaContacts.serialize(book))).isEqualTo(book)
        assertThat(OmniaContacts.parse("not json")).isEqualTo(OmniaContactBook())
        // A room is in one contact only; a pair needs two different rooms.
        val odd = """{"contacts":[{"id":"a","rooms":["!wa:s"]},{"id":"b","rooms":["!wa:s","!tg:s"]},{"rooms":["!sig:s"]}],"apart":[["!a:s","!a:s"],["!b:s"]]}"""
        assertThat(OmniaContacts.parse(odd)).isEqualTo(
            OmniaContactBook(contacts = listOf(OmniaContact("a", null, listOf(wa)), OmniaContact("b", null, listOf(tg))))
        )
    }

    @Test
    fun `a shared phone number joins chats, different numbers keep the same name apart`() {
        val book = OmniaContactBook()
        assertThat(
            groups(
                book,
                chat(wa, "Alice", "@whatsapp_61400000001:s"),
                chat(sig, "+61 400 000 001"),
                chat(tg, "Alice", "@telegram_99:s"),
                chat(bob, "Alice", "@whatsapp_61400000002:s"),
            )
        ).isEqualTo(
            // Two numbered Alices: the Telegram one could be either, so it stays on its own.
            setOf(setOf(wa, sig), setOf(tg), setOf(bob))
        )
    }

    @Test
    fun `a name joins chats when only one person has it`() {
        assertThat(
            groups(OmniaContactBook(), chat(wa, "Alice", "@whatsapp_61400000001:s"), chat(tg, "alice"), chat(bob, "Bob"))
        ).isEqualTo(setOf(setOf(wa, tg), setOf(bob)))
    }

    @Test
    fun `the user's contacts and apart pairs win over guesses`() {
        val book = OmniaContactBook()
            .withLink(listOf(wa), listOf(bob))
            .withSeparated(listOf(tg), listOf(wa))
        assertThat(groups(book, chat(wa, "Alice"), chat(tg, "Alice"), chat(bob, "Bobby"))).isEqualTo(setOf(setOf(wa, bob), setOf(tg)))
        // Adding the chat back undoes "not this person".
        val again = book.withLink(listOf(wa, bob), listOf(tg))
        assertThat(again.apart).isEmpty()
        assertThat(groups(again, chat(wa, "Alice"), chat(tg, "Alice"), chat(bob, "Bobby"))).isEqualTo(setOf(setOf(wa, bob, tg)))
    }

    @Test
    fun `renaming keeps the person's chats together, and a blank name keeps them but drops the name`() {
        val named = OmniaContactBook().withRename(listOf(wa, tg), " Mum ")
        assertThat(named.contacts.single().name).isEqualTo("Mum")
        assertThat(named.contacts.single().rooms).containsExactly(wa, tg)
        val cleared = named.withRename(listOf(wa, tg), "")
        assertThat(cleared.contacts.single().name).isNull()
        assertThat(cleared.contacts.single().rooms).containsExactly(wa, tg)
        // Nothing to store for an unnamed person who isn't a contact yet.
        assertThat(OmniaContactBook().withRename(listOf(wa), " ")).isEqualTo(OmniaContactBook())
    }

    @Test
    fun `separating the last other chat leaves no empty contact`() {
        val book = OmniaContactBook().withLink(listOf(wa), listOf(tg)).withSeparated(listOf(tg), listOf(wa))
        assertThat(book.contacts).isEmpty()
        assertThat(book.apart).containsExactly(apartPair(tg, wa))
    }
}
