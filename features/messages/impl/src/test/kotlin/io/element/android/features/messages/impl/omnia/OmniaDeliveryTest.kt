/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.messages.impl.omnia

import com.google.common.truth.Truth.assertThat
import io.element.android.features.messages.impl.timeline.aTimelineItemEvent
import io.element.android.features.messages.impl.timeline.model.TimelineItem
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.UniqueId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.timeline.MatrixTimelineItem
import io.element.android.libraries.matrix.api.timeline.item.event.InReplyTo
import io.element.android.libraries.matrix.api.timeline.item.event.NoticeMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.Receipt
import io.element.android.libraries.matrix.test.timeline.aMessageContent
import io.element.android.libraries.matrix.test.timeline.anEventTimelineItem
import kotlinx.collections.immutable.persistentListOf
import org.junit.Test

class OmniaDeliveryTest {
    private val bot = UserId("@whatsappbot:example.com")

    private fun matrixEvent(id: String, time: Long, isOwn: Boolean = true, botReceipt: Boolean = false, uniqueId: String = id) = MatrixTimelineItem.Event(
        UniqueId(uniqueId),
        anEventTimelineItem(
            eventId = EventId(id),
            isOwn = isOwn,
            timestamp = time,
            content = aMessageContent(),
            receipts = if (botReceipt) persistentListOf(Receipt(bot, time)) else persistentListOf(),
        ),
    )

    private fun item(id: String, time: Long, uniqueId: String = id) =
        aTimelineItemEvent(eventId = EventId(id), isMine = true).copy(id = UniqueId(uniqueId), sentTimeMillis = time)

    @Test
    fun `messages up to the bridge bot's receipt are delivered, a refused one failed`() {
        val errorNotice = MatrixTimelineItem.Event(
            UniqueId("\$err"),
            anEventTimelineItem(
                eventId = EventId("\$err"),
                sender = bot,
                timestamp = 4,
                content = aMessageContent(
                    messageType = NoticeMessageType("⚠️ Your message was not bridged: too large", null),
                    inReplyTo = InReplyTo.NotLoaded(EventId("\$c")),
                ),
            ),
        )
        val matrix = listOf(matrixEvent("\$a", 1), matrixEvent("\$b", 2, botReceipt = true), matrixEvent("\$c", 3), errorNotice)
        val items = listOf(item("\$a", 1), item("\$b", 2), item("\$c", 3)).withOmniaDelivery(matrix)
        assertThat(items.map { (it as TimelineItem.Event).readReceiptState.omniaDelivery })
            .containsExactly(OmniaDelivery.Delivered, OmniaDelivery.Delivered, OmniaDelivery.Failed).inOrder()
    }

    @Test
    fun `merged chat bridge receipt in one room does not mark another room's messages delivered`() {
        // Main room has no prefix; secondary room items are prefixed with "!other:s/".
        val matrix = listOf(
            matrixEvent("\$main", 1, botReceipt = false, uniqueId = "\$main"),
            matrixEvent("\$other", 2, botReceipt = true, uniqueId = "!other:s/\$other"),
        )
        val items = listOf(
            item("\$main", 1, uniqueId = "\$main"),
            item("\$other", 2, uniqueId = "!other:s/\$other"),
        ).withOmniaDelivery(matrix)
        assertThat(items.map { (it as TimelineItem.Event).readReceiptState.omniaDelivery })
            .containsExactly(null, OmniaDelivery.Delivered).inOrder()
    }
}
