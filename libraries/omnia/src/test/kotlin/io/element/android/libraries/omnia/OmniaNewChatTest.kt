/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.io.IOException

class OmniaNewChatTest {
    private val available = setOf("whatsapp", "signal", "telegram", "discord")

    @Test
    fun `networks are the available ones the user is logged in to, without Discord`() {
        val status = OmniaServerStatus(
            networks = mapOf(
                OmniaNetwork.WhatsApp to OmniaNetworkHealth(OmniaLinkState.Connected),
                OmniaNetwork.Signal to OmniaNetworkHealth(OmniaLinkState.NotLoggedIn),
                OmniaNetwork.Telegram to OmniaNetworkHealth(OmniaLinkState.BridgeDown),
            ),
            checkedAt = 1L,
        )
        assertThat(omniaNewChatNetworks(available, status)).containsExactly(OmniaNetwork.WhatsApp, OmniaNetwork.Telegram).inOrder()
    }

    @Test
    fun `without a status every available network but Discord is offered, and without the service none`() {
        assertThat(omniaNewChatNetworks(available, null)).containsExactly(OmniaNetwork.WhatsApp, OmniaNetwork.Signal, OmniaNetwork.Telegram).inOrder()
        assertThat(omniaNewChatNetworks(null, null)).isEmpty()
    }

    @Test
    fun `phone networks get a phone keyboard`() {
        assertThat(OmniaNetwork.WhatsApp.identifierKind).isEqualTo(OmniaIdentifierKind.Phone)
        assertThat(OmniaNetwork.GoogleMessages.identifierKind).isEqualTo(OmniaIdentifierKind.Phone)
        assertThat(OmniaNetwork.Telegram.identifierKind).isEqualTo(OmniaIdentifierKind.Text)
        assertThat(OmniaNetwork.Meta.identifierKind).isEqualTo(OmniaIdentifierKind.Text)
    }

    @Test
    fun `typed identifiers are cleaned for the network`() {
        assertThat(OmniaNetwork.WhatsApp.normalizeIdentifier(" +61 (400) 111-222 ")).isEqualTo("+61400111222")
        assertThat(OmniaNetwork.Telegram.normalizeIdentifier(" @ann_lee ")).isEqualTo("ann_lee")
        assertThat(OmniaNetwork.LinkedIn.normalizeIdentifier("Ann Lee")).isEqualTo("Ann Lee")
    }

    @Test
    fun `errors are told apart`() {
        assertThat(omniaNewChatError(OmniaBridgeException("x", errcode = "M_NOT_FOUND", status = 404))).isEqualTo(OmniaNewChatError.NotFound)
        assertThat(omniaNewChatError(OmniaBridgeException("x", errcode = "FI.MAU.NOT_LOGGED_IN", status = 400))).isEqualTo(OmniaNewChatError.NotLoggedIn)
        assertThat(omniaNewChatError(OmniaBridgeException("x", status = 502))).isEqualTo(OmniaNewChatError.BridgeDown)
        assertThat(omniaNewChatError(OmniaBridgeException("couldn't reach", cause = IOException()))).isEqualTo(OmniaNewChatError.BridgeDown)
        assertThat(omniaNewChatError(OmniaBridgeException("Nope", errcode = "M_UNKNOWN", status = 500))).isEqualTo(OmniaNewChatError.Other("Nope"))
    }

    @Test
    fun `contacts are filtered by name or digits and merged without repeats`() {
        val ann = OmniaBridgeContact("1", "Ann Lee", null, listOf("+61 400 111 222"), null, null)
        val bob = OmniaBridgeContact("2", "Bob", null, listOf("bob"), null, "!r:s")
        val all = listOf(ann, bob)
        assertThat(all.matching("")).isEqualTo(all)
        assertThat(all.matching("ann")).containsExactly(ann)
        assertThat(all.matching("400 111")).containsExactly(ann)
        assertThat(all.matching("+61400111222")).containsExactly(ann)
        assertThat(mergeContacts(listOf(ann), listOf(ann.copy(name = "Ann again"), bob))).containsExactly(ann, bob).inOrder()
    }
}
