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
import io.element.android.libraries.matrix.api.timeline.item.event.ImageMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.MessageContent
import io.element.android.libraries.matrix.api.timeline.item.event.ProfileDetails
import io.element.android.libraries.matrix.api.timeline.item.event.TextMessageType
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Test

class OmniaServerDataTest {
    @Test
    fun `the room map gives each room its network and last message`() {
        val rooms = AccountDataOmniaRoomIndex.parse(
            """{"version": 1, "rooms": {"!a:s": {"n": "whatsapp", "t": 123}, "!b:s": {"t": 5}, "!c:s": {"n": "nope"}, "bad": {"n": "meta"}}}"""
        )
        assertThat(rooms).containsExactly(
            RoomId("!a:s"),
            OmniaRoomFacts(OmniaNetwork.WhatsApp, 123),
            RoomId("!b:s"),
            OmniaRoomFacts(null, 5),
            RoomId("!c:s"),
            OmniaRoomFacts(null, null),
        )
    }

    @Test
    fun `message content is parsed from the server's JSON`() {
        val text = OmniaMatrixContent.messageType(json("""{"msgtype": "m.text", "body": "hi"}"""))
        assertThat(text).isEqualTo(TextMessageType("hi", null))
        val image = OmniaMatrixContent.messageType(
            json("""{"msgtype": "m.image", "body": "look", "filename": "a.jpg", "url": "mxc://s/1", "info": {"w": 10, "h": 20}}""")
        ) as ImageMessageType
        assertThat(image.filename).isEqualTo("a.jpg")
        assertThat(image.caption).isEqualTo("look")
        assertThat(image.info?.width).isEqualTo(10)
        assertThat(OmniaMatrixContent.messageType(json("""{"msgtype": "m.image", "body": "x"}"""))).isNull()
        assertThat(OmniaMatrixContent.messageType(json("""{"algorithm": "m.megolm.v1"}"""))).isNull()
    }

    @Test
    fun `server search results skip edits and keep the sender's profile`() {
        val page = SynapseOmniaServerSearch.parse(
            json(
                """
                {"search_categories": {"room_events": {"next_batch": "n2", "results": [
                  {"result": {"type": "m.room.message", "room_id": "!a:s", "event_id": "${'$'}1", "sender": "@whatsapp_1:s",
                              "origin_server_ts": 99, "content": {"msgtype": "m.text", "body": "hello"}},
                   "context": {"profile_info": {"@whatsapp_1:s": {"displayname": "Alice (WA)"}}}},
                  {"result": {"type": "m.room.message", "room_id": "!a:s", "event_id": "${'$'}2", "sender": "@b:s",
                              "content": {"msgtype": "m.text", "body": "* hello", "m.relates_to": {"rel_type": "m.replace"}}}}
                ]}}}
                """.trimIndent()
            )
        )
        assertThat(page.nextBatch).isEqualTo("n2")
        val result = page.results.single()
        assertThat(result.eventId).isEqualTo(EventId("\$1"))
        assertThat(result.timestamp).isEqualTo(99)
        assertThat((result.senderProfile as ProfileDetails.Ready).displayName).isEqualTo("Alice")
        assertThat((result.content as MessageContent).body).isEqualTo("hello")
    }

    private fun json(text: String) = Json.parseToJsonElement(text).jsonObject
}
