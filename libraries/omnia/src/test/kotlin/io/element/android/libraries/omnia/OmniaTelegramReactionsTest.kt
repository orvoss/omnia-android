/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.RoomId
import org.junit.Test

class OmniaTelegramReactionsTest {
    @Test
    fun `the server's answer is read, skipping malformed messages`() {
        val top = OmniaServerTelegramReactions.parse(
            """
            {"rooms": ["!tg:server"], "messages": [
              {"room": "!tg:server", "message_id": 12, "event_id": "${'$'}e1", "link": "tg://privatepost?channel=5&post=12", "sender": "News", "text": "hello", "media": true,
               "timestamp": 1000, "reactions": [["👍", 30], ["❤", 4]], "total": 34},
              {"room": "!tg:server", "message_id": 13, "event_id": null, "sender": "", "text": "", "media": false,
               "timestamp": 900, "reactions": [["🔥", 2]], "total": 2},
              {"room": "!tg:server", "text": "no id or time"}
            ]}
            """.trimIndent()
        )
        assertThat(top.telegramRooms).containsExactly(RoomId("!tg:server"))
        assertThat(top.messages).hasSize(2)
        val first = top.messages.first()
        assertThat(first.eventId).isEqualTo(EventId("${'$'}e1"))
        assertThat(first.telegramId).isEqualTo(12)
        assertThat(first.hasMedia).isTrue()
        assertThat(first.reactions).containsExactly("👍" to 30, "❤" to 4).inOrder()
        assertThat(first.total).isEqualTo(34)
        assertThat(first.link).isEqualTo("tg://privatepost?channel=5&post=12")
        assertThat(top.messages[1].eventId).isNull()
        assertThat(top.messages[1].link).isNull()
    }
}
