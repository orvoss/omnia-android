/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.messages.impl.omnia

import io.element.android.features.messages.impl.timeline.model.TimelineItem
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.UniqueId
import io.element.android.libraries.matrix.api.timeline.MatrixTimelineItem
import io.element.android.libraries.matrix.api.timeline.item.event.InReplyTo
import io.element.android.libraries.matrix.api.timeline.item.event.MessageContent
import io.element.android.libraries.matrix.api.timeline.item.event.NoticeMessageType
import io.element.android.libraries.omnia.OmniaNetwork

/** Omnia: whether the bridge handed one of your messages to its network, like Beeper's delivered and failed marks. */
enum class OmniaDelivery {
    /** The bridge bot sent a read receipt for it or a later event (the bridges' `delivery_receipts`). */
    Delivered,

    /** The bridge answered it with an error notice ("⚠️ Your message was not bridged: …"). */
    Failed,
}

/**
 * Sets [OmniaDelivery] on the own messages, from the SDK's [matrixItems]. A bridge bot's receipt sits on the latest
 * event it has handled, so every own message up to that event's time was delivered. Done after the items are built,
 * as the factory keeps an item until its event changes, and a receipt on a later event doesn't change it.
 */
internal fun List<TimelineItem>.withOmniaDelivery(matrixItems: List<MatrixTimelineItem>): List<TimelineItem> {
    // Partition by merged-chat room prefix ("" for the main room, "<roomId>" for secondary rooms in MergedTimeline)
    // so one network's bridge receipt doesn't mark another network's older messages as delivered.
    val deliveredUpToByRoom = HashMap<String, Long>()
    val failed = HashSet<EventId>()
    matrixItems.forEach { item ->
        val matrixEvent = item as? MatrixTimelineItem.Event ?: return@forEach
        val event = matrixEvent.event
        if (event.receipts.any { OmniaNetwork.isBridgeBot(it.userId) }) {
            val roomKey = roomKeyOf(matrixEvent.uniqueId)
            val prev = deliveredUpToByRoom[roomKey] ?: Long.MIN_VALUE
            if (event.timestamp > prev) deliveredUpToByRoom[roomKey] = event.timestamp
        }
        if (OmniaNetwork.isBridgeBot(event.sender)) {
            val content = event.content as? MessageContent
            val notice = content?.type as? NoticeMessageType
            if (notice != null && isOmniaBridgeErrorNotice(notice.body)) content.inReplyTo?.eventId()?.let(failed::add)
        }
    }
    if (deliveredUpToByRoom.isEmpty() && failed.isEmpty()) return this
    return map { item ->
        if (item !is TimelineItem.Event || !item.isMine || item.eventId == null) return@map item
        val deliveredUpTo = deliveredUpToByRoom[roomKeyOf(item.id)] ?: Long.MIN_VALUE
        val delivery = when {
            item.eventId in failed -> OmniaDelivery.Failed
            item.sentTimeMillis <= deliveredUpTo -> OmniaDelivery.Delivered
            else -> null
        }
        if (delivery == item.readReceiptState.omniaDelivery) item else item.copy(readReceiptState = item.readReceiptState.copy(omniaDelivery = delivery))
    }
}

private fun roomKeyOf(uniqueId: UniqueId): String = uniqueId.value.substringBefore('/', "")

// mautrix's "⚠️ Your message was not bridged: …" and "… may not have been bridged …".
internal fun isOmniaBridgeErrorNotice(body: String): Boolean = body.startsWith("⚠") && "bridged" in body

private fun InReplyTo.eventId(): EventId = when (this) {
    is InReplyTo.NotLoaded -> eventId
    is InReplyTo.Pending -> eventId
    is InReplyTo.Ready -> eventId
    is InReplyTo.Error -> eventId
}
