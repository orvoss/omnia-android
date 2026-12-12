/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.notification.LoadedRoomEvent
import io.element.android.libraries.matrix.api.notification.NotificationContent
import io.element.android.libraries.matrix.api.timeline.item.event.TextMessageType
import io.element.android.libraries.omnia.OmniaReactionNotifications.Kind
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Test

class OmniaReactionNotificationsTest {
    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    private val reaction = json(
        """{"type": "m.reaction", "sender": "@instagram_1:s", "content": {"m.relates_to": {"rel_type": "m.annotation", "event_id": "${'$'}a", "key": "❤️"}}}"""
    )

    @Test
    fun `a reaction to a text message gives its key, senders and text`() {
        val reacted = json("""{"type": "m.room.message", "sender": "@me:s", "content": {"msgtype": "m.text", "body": "see you\n at 5"}}""")
        val result = OmniaReactionNotifications.parse(reaction, reacted)!!
        assertThat(result.key).isEqualTo("❤️")
        assertThat(result.sender).isEqualTo("@instagram_1:s")
        assertThat(result.reactedSender).isEqualTo("@me:s")
        assertThat(result.reactedKind).isEqualTo(Kind.Text)
        assertThat(result.reactedText).isEqualTo("see you at 5")
    }

    @Test
    fun `media and voice messages are named by kind`() {
        val photo = json("""{"type": "m.room.message", "sender": "@me:s", "content": {"msgtype": "m.image", "body": "a.jpg"}}""")
        val voice = json("""{"type": "m.room.message", "sender": "@me:s", "content": {"msgtype": "m.audio", "body": "v", "org.matrix.msc3245.voice": {}}}""")
        assertThat(OmniaReactionNotifications.parse(reaction, photo)!!.reactedKind).isEqualTo(Kind.Image)
        assertThat(OmniaReactionNotifications.parse(reaction, photo)!!.reactedText).isNull()
        assertThat(OmniaReactionNotifications.parse(reaction, voice)!!.reactedKind).isEqualTo(Kind.Voice)
    }

    @Test
    fun `not a reaction gives null`() {
        val message = json("""{"type": "m.room.message", "sender": "@a:s", "content": {"msgtype": "m.text", "body": "hi"}}""")
        assertThat(OmniaReactionNotifications.parse(message, message)).isNull()
    }

    @Test
    fun `shortened drops the reply fallback and cuts long text`() {
        assertThat(OmniaReactionNotifications.shortened("> <@a:s> earlier\n\nmy answer")).isEqualTo("my answer")
        val long = "word ".repeat(30)
        assertThat(OmniaReactionNotifications.shortened(long).length).isAtMost(60)
        assertThat(OmniaReactionNotifications.shortened(long)).endsWith("…")
    }

    @Test
    fun `parseContent extracts target event id and emoji key`() {
        val parsed = OmniaReactionNotifications.parseContent(
            """{"m.relates_to":{"rel_type":"m.annotation","event_id":"${'$'}target","key":"🔥"}}"""
        )
        assertThat(parsed).isEqualTo(OmniaReactionNotifications.ReactionContent("${'$'}target", "🔥"))
        assertThat(OmniaReactionNotifications.parseContent("""{"m.relates_to":{"rel_type":"m.replace","event_id":"${'$'}t","key":"🔥"}}""")).isNull()
        assertThat(OmniaReactionNotifications.parseContent("""{"m.relates_to":{"event_id":"${'$'}t","key":"   "}}""")).isNull()
    }

    @Test
    fun `fromLoadedEvent maps text and sticker events`() {
        val text = LoadedRoomEvent(
            senderId = UserId("@me:s"),
            content = NotificationContent.MessageLike.RoomMessage(
                senderId = UserId("@me:s"),
                messageType = TextMessageType(body = "> <@a:s> quote\n\nhello world", formatted = null),
            ),
        )
        val textReaction = OmniaReactionNotifications.fromLoadedEvent("❤️", UserId("@alice:s"), text)
        assertThat(textReaction.key).isEqualTo("❤️")
        assertThat(textReaction.sender).isEqualTo("@alice:s")
        assertThat(textReaction.reactedSender).isEqualTo("@me:s")
        assertThat(textReaction.reactedKind).isEqualTo(Kind.Text)
        assertThat(textReaction.reactedText).isEqualTo("hello world")

        val sticker = LoadedRoomEvent(
            senderId = UserId("@me:s"),
            content = NotificationContent.MessageLike.Sticker,
        )
        val stickerReaction = OmniaReactionNotifications.fromLoadedEvent("😂", UserId("@alice:s"), sticker)
        assertThat(stickerReaction.reactedKind).isEqualTo(Kind.Sticker)
        assertThat(stickerReaction.reactedText).isNull()
    }
}
