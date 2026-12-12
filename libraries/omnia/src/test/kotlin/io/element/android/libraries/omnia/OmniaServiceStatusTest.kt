/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class OmniaServiceStatusTest {
    private val content = """
        {"networks": {
            "whatsapp": {"state": "CONNECTED", "account": "+61400000000", "since": 5},
            "instagram": {"state": "BAD_CREDENTIALS", "message": "Session expired"},
            "telegram": {"state": "TRANSIENT_DISCONNECT"},
            "linkedin": {"state": "NO_LOGIN"},
            "signal": {"state": "CONNECTED"}
         },
         "bridges": {"signal": {"up": false}, "whatsapp": {"up": true}},
         "checked": 1000}
    """.trimIndent()

    @Test
    fun `each network's state is read, a stopped bridge first`() {
        val status = OmniaServiceStatus.parse(content)!!
        assertThat(status.networks[OmniaNetwork.WhatsApp]).isEqualTo(OmniaNetworkHealth(OmniaLinkState.Connected, account = "+61400000000", since = 5))
        assertThat(status.networks[OmniaNetwork.Instagram]).isEqualTo(OmniaNetworkHealth(OmniaLinkState.NeedsLogin, message = "Session expired"))
        assertThat(status.networks[OmniaNetwork.Telegram]?.state).isEqualTo(OmniaLinkState.Reconnecting)
        assertThat(status.networks[OmniaNetwork.LinkedIn]?.state).isEqualTo(OmniaLinkState.NotLoggedIn)
        assertThat(status.networks[OmniaNetwork.Signal]?.state).isEqualTo(OmniaLinkState.BridgeDown)
        assertThat(status.networks).doesNotContainKey(OmniaNetwork.Discord)
        assertThat(status.checkedAt).isEqualTo(1000)
    }

    @Test
    fun `an old report is stale`() {
        val status = OmniaServiceStatus.parse(content)!!
        assertThat(status.isStale(now = 1000 + 60_000)).isFalse()
        assertThat(status.isStale(now = 1000 + 60 * 60_000)).isTrue()
        assertThat(OmniaServiceStatus.parse("not json")).isNull()
    }

    @Test
    fun `a connected network that has gone quiet is Quiet, with its last message`() {
        val status = OmniaServiceStatus.parse(
            """{"networks": {"gmessages": {"state": "CONNECTED", "since": 5, "last_message": 100, "quiet_since": 200, "usual_gap": 50},
               "whatsapp": {"state": "CONNECTED", "last_message": 300}}, "checked": 1000}"""
        )!!
        assertThat(status.networks[OmniaNetwork.GoogleMessages])
            .isEqualTo(OmniaNetworkHealth(OmniaLinkState.Quiet, since = 200, lastMessageAt = 100, usualGapMs = 50))
        assertThat(status.networks[OmniaNetwork.WhatsApp]?.state).isEqualTo(OmniaLinkState.Connected)
        assertThat(status.networks[OmniaNetwork.WhatsApp]?.lastMessageAt).isEqualTo(300)
        assertThat(status.overall(now = 1000)).isEqualTo(OmniaHealth.Warning)
    }

    @Test
    fun `overall health is the worst of the networks and the server`() {
        fun overall(json: String, now: Long = 1000) = OmniaServiceStatus.parse("""{"networks": $json, "checked": 1000}""")!!.overall(now)
        assertThat(overall("""{"whatsapp": {"state": "CONNECTED"}, "linkedin": {"state": "NO_LOGIN"}}""")).isEqualTo(OmniaHealth.Good)
        assertThat(overall("""{"whatsapp": {"state": "CONNECTED"}, "telegram": {"state": "TRANSIENT_DISCONNECT"}}""")).isEqualTo(OmniaHealth.Warning)
        assertThat(overall("""{"telegram": {"state": "TRANSIENT_DISCONNECT"}, "meta": {"state": "LOGGED_OUT"}}""")).isEqualTo(OmniaHealth.Problem)
        assertThat(overall("""{"whatsapp": {"state": "CONNECTED"}}""", now = 1000 + 60 * 60_000)).isEqualTo(OmniaHealth.Problem)
    }

    @Test
    fun `a phone that needs the user soon is PhoneNeeded, with the bridge's message`() {
        val status = OmniaServiceStatus.parse(
            """{"networks": {"whatsapp": {"state": "TRANSIENT_DISCONNECT", "error": "wa-phone-offline", "message": "Your phone hasn't been seen"},
               "gmessages": {"state": "CONNECTED", "error": "gm-not-default-sms-app"},
               "telegram": {"state": "TRANSIENT_DISCONNECT", "error": "tg-disconnected"},
               "signal": {"state": "BAD_CREDENTIALS", "error": "wa-phone-offline"}}, "checked": 1000}"""
        )!!
        assertThat(status.networks[OmniaNetwork.WhatsApp]).isEqualTo(OmniaNetworkHealth(OmniaLinkState.PhoneNeeded, message = "Your phone hasn't been seen"))
        assertThat(status.networks[OmniaNetwork.GoogleMessages]?.state).isEqualTo(OmniaLinkState.PhoneNeeded)
        assertThat(status.networks[OmniaNetwork.Telegram]?.state).isEqualTo(OmniaLinkState.Reconnecting)
        // A logout is a logout, whatever the error says.
        assertThat(status.networks[OmniaNetwork.Signal]?.state).isEqualTo(OmniaLinkState.NeedsLogin)
        assertThat(OmniaLinkState.PhoneNeeded.needsAttention).isTrue()
    }
}
