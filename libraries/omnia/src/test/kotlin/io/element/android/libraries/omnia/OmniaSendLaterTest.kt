/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import com.google.common.truth.Truth.assertThat
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Test

class OmniaSendLaterTest {
    private val me = "@me:example.com"
    private val other = "@other:example.com"

    @Test
    fun `the server's list gives its plain messages, due at their start plus their delay`() {
        val answer = Json.parseToJsonElement(
            """
            {"delayed_events": [
              {"delay_id": "d1", "room_id": "!a:x", "type": "m.room.message", "delay": 3600000, "running_since": 1000,
               "content": {"msgtype": "m.text", "body": "hi",
                           "m.relates_to": {"m.in_reply_to": {"event_id": "${'$'}e"}}}},
              {"delay_id": "d2", "room_id": "!a:x", "type": "m.room.message", "delay_ms": 10, "delayed_since_ts": 5,
               "content": {"body": "old field names"}},
              {"delay_id": "d3", "room_id": "!a:x", "type": "org.matrix.msc3401.call.member", "delay": 1, "running_since": 1,
               "content": {}},
              {"room_id": "!a:x", "type": "m.room.message", "delay": 1, "running_since": 1, "content": {"body": "no id"}}
            ]}
            """.trimIndent()
        ).jsonObject
        val parsed = parseServerScheduled(answer, me)!!
        assertThat(parsed.map { it.delayId }).containsExactly("d1", "d2").inOrder()
        assertThat(parsed[0]).isEqualTo(
            OmniaScheduledMessage(id = "server-d1", sessionId = me, roomId = "!a:x", body = "hi", at = 3601000, replyTo = "\$e", delayId = "d1")
        )
        assertThat(parsed[1].at).isEqualTo(15)
    }

    @Test
    fun `an answer without a list isn't a list`() {
        assertThat(parseServerScheduled(Json.parseToJsonElement("""{"errcode": "M_UNRECOGNIZED"}""").jsonObject, me)).isNull()
    }

    @Test
    fun `merging keeps the server's messages and the phone's own, and drops what the server no longer holds`() {
        val phoneOnly = message("phone", me, at = 1, delayId = null)
        val stillHeld = message("held", me, at = 2, delayId = "d1")
        val sentElsewhere = message("gone", me, at = 3, delayId = "d2")
        val otherAccount = message("other", other, at = 4, delayId = "d9")
        val fromServer = listOf(
            message("server-d1", me, at = 2, delayId = "d1"),
            message("server-d3", me, at = 0, delayId = "d3"),
        )
        val merged = mergeServerScheduled(listOf(phoneOnly, stillHeld, sentElsewhere, otherAccount), me, fromServer)
        assertThat(merged.map { it.id }).containsExactly("server-d3", "phone", "held", "other").inOrder()
    }

    private fun message(id: String, session: String, at: Long, delayId: String?) =
        OmniaScheduledMessage(id = id, sessionId = session, roomId = "!a:x", body = id, at = at, delayId = delayId)
}
