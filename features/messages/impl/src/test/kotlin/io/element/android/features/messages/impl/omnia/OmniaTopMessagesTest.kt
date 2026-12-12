/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.messages.impl.omnia

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.timeline.item.event.EventReaction
import io.element.android.libraries.matrix.api.timeline.item.event.ReactionSender
import io.element.android.libraries.matrix.test.timeline.aMessageContent
import io.element.android.libraries.matrix.test.timeline.anEventTimelineItem
import io.element.android.libraries.omnia.OmniaTelegramTop
import io.element.android.libraries.omnia.OmniaTelegramTopMessage
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import org.junit.Test

class OmniaTopMessagesTest {
    private fun reaction(key: String, count: Int) = EventReaction(
        key = key,
        senders = List(count) { ReactionSender(UserId("@u$it:server"), 0L) }.toImmutableList(),
    )

    private fun message(id: String, timestamp: Long, vararg reactions: EventReaction) = anEventTimelineItem(
        eventId = EventId("\$$id"),
        timestamp = timestamp,
        content = aMessageContent(body = "message $id"),
        reactions = reactions.toList().toImmutableList(),
    )

    @Test
    fun `messages are ranked by their number of reactions, newest first on a tie`() {
        val ranked = rankedByReactions(
            listOf(
                message("a", 10, reaction("👍", 2)),
                message("b", 20, reaction("😂", 3), reaction("👍", 2)),
                message("c", 30),
                message("d", 40, reaction("❤️", 2)),
            ),
            since = 0,
        )
        assertThat(ranked.map { it.eventId?.value }).containsExactly("\$b", "\$d", "\$a").inOrder()
        assertThat(ranked.first().total).isEqualTo(5)
        assertThat(ranked.first().reactions).containsExactly("😂" to 3, "👍" to 2).inOrder()
        assertThat(ranked.first().preview).isEqualTo("message b")
    }

    @Test
    fun `messages before the period are left out`() {
        val ranked = rankedByReactions(listOf(message("old", 5, reaction("👍", 9)), message("new", 50, reaction("👍", 1))), since = 10)
        assertThat(ranked.map { it.eventId?.value }).containsExactly("\$new")
        assertThat(rankedByReactions(emptyList(), since = 0)).isEqualTo(persistentListOf<OmniaTopMessage>())
    }

    private fun telegramMessage(id: Long, eventId: String?, total: Int) = OmniaTelegramTopMessage(
        roomId = RoomId("!tg:server"),
        telegramId = id,
        eventId = eventId?.let { EventId("\$$it") },
        sender = "Channel",
        text = "post $id",
        hasMedia = false,
        timestamp = id,
        reactions = listOf("👍" to total),
        total = total,
    )

    @Test
    fun `Telegram's counts replace the bridged reactions and add messages that weren't imported`() {
        val ranked = rankedByReactions(listOf(message("a", 10, reaction("👍", 2)), message("b", 20, reaction("👍", 1))), since = 0)
        val top = OmniaTelegramTop(
            telegramRooms = setOf(RoomId("!tg:server")),
            messages = listOf(telegramMessage(1, "a", 50), telegramMessage(2, null, 7)),
        )
        val merged = withTelegramCounts(ranked, top)
        assertThat(merged.map { it.eventId?.value }).containsExactly("\$a", null, "\$b").inOrder()
        assertThat(merged.first().total).isEqualTo(50)
        assertThat(merged[1].key).isEqualTo("telegram:!tg:server:2")
        assertThat(withTelegramCounts(ranked, null)).isEqualTo(ranked)
    }
}
