/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.UserId
import org.junit.Test

class OmniaNetworkTest {
    @Test
    fun `bridge bots and ghosts are recognised`() {
        assertThat(OmniaNetwork.ofUser(UserId("@whatsappbot:example.com"))).isEqualTo(OmniaNetwork.WhatsApp)
        assertThat(OmniaNetwork.ofUser(UserId("@whatsapp_61400000000:example.com"))).isEqualTo(OmniaNetwork.WhatsApp)
        assertThat(OmniaNetwork.ofUser(UserId("@gmessages_1.42:example.com"))).isEqualTo(OmniaNetwork.GoogleMessages)
        assertThat(OmniaNetwork.ofUser(UserId("@linkedinbot:example.com"))).isEqualTo(OmniaNetwork.LinkedIn)
        assertThat(OmniaNetwork.ofUser(UserId("@facebook_100000000000001:example.com"))).isEqualTo(OmniaNetwork.Meta)
    }

    @Test
    fun `ordinary users are not a network`() {
        assertThat(OmniaNetwork.ofUser(UserId("@alice:example.com"))).isNull()
        assertThat(OmniaNetwork.ofUser(UserId("@signalfan:matrix.org"))).isNull()
    }

    @Test
    fun `room creator wins over heroes`() {
        val network = OmniaNetwork.ofRoom(
            creators = listOf(UserId("@telegrambot:example.com")),
            heroes = listOf(UserId("@signal_abc:example.com")),
        )
        assertThat(network).isEqualTo(OmniaNetwork.Telegram)
    }

    @Test
    fun `heroes are used when a person created the room`() {
        val network = OmniaNetwork.ofRoom(
            creators = listOf(UserId("@alice:example.com")),
            heroes = listOf(UserId("@alice:example.com"), UserId("@discord_123:example.com")),
        )
        assertThat(network).isEqualTo(OmniaNetwork.Discord)
        assertThat(OmniaNetwork.ofRoom(emptyList(), emptyList())).isNull()
    }
}
