/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.pushproviders.firebase

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.pushproviders.api.OmniaUnreadCountPush
import org.junit.Test

class OmniaUnreadCountPushTest {
    private val parser = FirebasePushParser()

    @Test
    fun `a push with only the unread count is recognised`() {
        val data = mapOf("unread" to "2", "missed_calls" to "0", "prio" to "high", "cs" to "secret")
        assertThat(parser.parse(data)).isNull()
        assertThat(parser.parseOmniaUnreadCount(data)).isEqualTo(OmniaUnreadCountPush(2, "secret"))
        assertThat(parser.parseOmniaUnreadCount(data + ("event_id" to ""))).isEqualTo(OmniaUnreadCountPush(2, "secret"))
    }

    @Test
    fun `a message push isn't an unread count push`() {
        val data = mapOf("event_id" to "\$e", "room_id" to "!r:x", "unread" to "1", "cs" to "secret")
        assertThat(parser.parseOmniaUnreadCount(data)).isNull()
        assertThat(parser.parseOmniaUnreadCount(mapOf("cs" to "secret"))).isNull()
    }
}
