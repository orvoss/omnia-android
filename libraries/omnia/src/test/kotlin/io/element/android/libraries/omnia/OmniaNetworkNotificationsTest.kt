/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class OmniaNetworkNotificationsTest {
    private val levels = mapOf(OmniaNetwork.Telegram to OmniaNotifyLevel.MentionsOnly, OmniaNetwork.Discord to OmniaNotifyLevel.Off)

    @Test
    fun `settings survive being stored, and unknown ones are ignored`() {
        assertThat(OmniaNetworkNotifications.parse(OmniaNetworkNotifications.serialize(levels))).isEqualTo(levels)
        assertThat(OmniaNetworkNotifications.parse("""{"networks":{"telegram":"loud","nowhere":"off","signal":"off"}}"""))
            .isEqualTo(mapOf(OmniaNetwork.Signal to OmniaNotifyLevel.Off))
        assertThat(OmniaNetworkNotifications.parse("not json")).isEmpty()
    }

    @Test
    fun `a network notifies for everything, mentions only, or nothing`() {
        assertThat(OmniaNetworkNotifications.silences(levels, OmniaNetwork.WhatsApp, isMentionOrReply = false)).isFalse()
        assertThat(OmniaNetworkNotifications.silences(levels, OmniaNetwork.Telegram, isMentionOrReply = false)).isTrue()
        assertThat(OmniaNetworkNotifications.silences(levels, OmniaNetwork.Telegram, isMentionOrReply = true)).isFalse()
        assertThat(OmniaNetworkNotifications.silences(levels, OmniaNetwork.Discord, isMentionOrReply = true)).isTrue()
        assertThat(OmniaNetworkNotifications.silences(levels, null, isMentionOrReply = false)).isFalse()
    }
}
