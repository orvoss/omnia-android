/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.messages.impl.omnia

import dev.zacsweers.metro.Inject
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.room.JoinedRoom
import io.element.android.libraries.matrix.api.timeline.MatrixTimelineItem
import io.element.android.libraries.matrix.api.timeline.item.event.EventOrTransactionId
import io.element.android.libraries.matrix.api.timeline.item.event.RedactedContent
import io.element.android.libraries.omnia.OmniaAdFilter
import io.element.android.libraries.omnia.OmniaMessageVisibility
import io.element.android.libraries.omnia.OmniaServerDeletedMessages
import io.element.android.libraries.omnia.OmniaTelegramExtras
import io.element.android.libraries.omnia.OmniaTelegramMessageExtras
import io.element.android.libraries.omnia.arrangedForOmnia
import io.element.android.libraries.omnia.messageRoomId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.onEach

/** The SDK's timeline [items], [arranged] for omnia, and what omnia adds to them. */
data class OmniaTimelineInput(
    val items: List<MatrixTimelineItem>,
    val arranged: List<MatrixTimelineItem>,
    val telegram: Map<EventId, OmniaTelegramMessageExtras>,
    /** Changes when the deleted messages should be built again. */
    val deletedChanges: Int,
)

/**
 * What omnia adds to a chat's timeline, for `TimelinePresenter`'s one hook: Telegram messages' albums and buttons, and
 * others' deleted messages read back from the server (which keeps them, `OmniaServerDeletedMessages`).
 */
@Inject
class OmniaTimelineInputs(
    private val telegramExtras: OmniaTelegramExtras,
    private val serverDeleted: OmniaServerDeletedMessages,
) {
    /**
     * [items] in send order without bridge housekeeping, with Telegram's extras and deleted messages; again when those
     * come, the user reports an ad (which hides it and messages like it) or changes [OmniaMessageVisibility]. Asks omnia's
     * server for them in the background.
     */
    fun of(room: JoinedRoom, items: Flow<List<MatrixTimelineItem>>): Flow<OmniaTimelineInput> = combine(
        // Only the extras of this timeline's messages: another chat's arriving doesn't redo the open timeline.
        omniaTimelineWithExtras(
            items = items.onEach {
                telegramExtras.loadFor(room, it)
                requestDeleted(room, it)
            },
            extras = telegramExtras.extras,
        ),
        serverDeleted.changes,
        OmniaAdFilter.current,
        OmniaMessageVisibility.showDeletedAndHidden,
    ) { (timelineItems, telegram), deletedChanges, _, showAll ->
        // The deleted messages are built again when they come back from the server or are turned on or off.
        val deletedVersion = deletedChanges * 2 + if (showAll) 1 else 0
        OmniaTimelineInput(timelineItems, timelineItems.arrangedForOmnia(showHidden = showAll), telegram, deletedVersion)
    }

    private fun requestDeleted(room: JoinedRoom, items: List<MatrixTimelineItem>) {
        for (item in items) {
            val event = (item as? MatrixTimelineItem.Event)?.event ?: continue
            val eventId = event.eventId ?: continue
            if (event.content is RedactedContent && !event.isOwn) {
                serverDeleted.request(messageRoomId(room, EventOrTransactionId.Event(eventId)), eventId)
            }
        }
    }
}

/**
 * [items] with the part of [extras] (which holds the Telegram extras of every chat the app has asked about, by event) that
 * belongs to their messages. Emits again when the items change or those extras do, not when other chats' extras change.
 */
internal fun omniaTimelineWithExtras(
    items: Flow<List<MatrixTimelineItem>>,
    extras: Flow<Map<EventId, OmniaTelegramMessageExtras>>,
): Flow<Pair<List<MatrixTimelineItem>, Map<EventId, OmniaTelegramMessageExtras>>> = combine(items, extras) { timelineItems, all ->
    timelineItems to omniaExtrasOfItems(all, timelineItems)
}.distinctUntilChanged { old, new -> old.first === new.first && old.second == new.second }

internal fun omniaExtrasOfItems(
    extras: Map<EventId, OmniaTelegramMessageExtras>,
    items: List<MatrixTimelineItem>,
): Map<EventId, OmniaTelegramMessageExtras> {
    if (extras.isEmpty()) return extras
    val eventIds = HashSet<EventId>()
    for (item in items) (item as? MatrixTimelineItem.Event)?.event?.eventId?.let(eventIds::add)
    return extras.filterKeys { it in eventIds }
}
