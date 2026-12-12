/*
 * Copyright (c) 2026 omnia.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.messages.impl.timeline.groups

import io.element.android.features.messages.impl.timeline.model.AggregatedReaction
import io.element.android.features.messages.impl.timeline.model.TimelineItem
import io.element.android.features.messages.impl.timeline.model.TimelineItemGroupPosition
import io.element.android.features.messages.impl.timeline.model.TimelineItemReactions
import io.element.android.features.messages.impl.timeline.model.event.GalleryItem
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemEventContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemGalleryContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemImageContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemVideoContent
import io.element.android.libraries.core.mimetype.MimeTypes.isMimeTypeAnimatedImage
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.omnia.OmniaTelegramMessageExtras
import kotlinx.collections.immutable.toImmutableList

// Omnia: bridges (Telegram's above all) send an album as one message per photo or video, with nothing linking them.
// Photos and videos sent together by the same sender are shown as one grid, like Telegram does. For Telegram messages
// omnia's server gives each one's real album (OmniaTelegramExtras); otherwise albums are guessed.

/** Longest gap between two items of an album. Bridges send an album's items within a second or two. */
internal const val OMNIA_ALBUM_MAX_GAP_MS = 5_000L

/** Telegram's album limit. */
internal const val OMNIA_ALBUM_MAX_ITEMS = 10

/**
 * Joins runs of photos and videos from the same sender into one [TimelineItemGalleryContent] event. [items] are newest
 * first, as the timeline builds them. The album keeps its oldest item's id (so it stays put as items arrive), and so
 * long presses, replies and reactions go to that item; its reactions are all the items' together. Two messages whose
 * [telegram] extras are both known are joined only if Telegram put them in the same album.
 */
internal fun List<TimelineItem>.omniaAlbums(telegram: Map<EventId, OmniaTelegramMessageExtras> = emptyMap()): List<TimelineItem> {
    val result = ArrayList<TimelineItem>(size)
    // Newest first, like the list.
    val run = mutableListOf<TimelineItem.Event>()

    fun flush() {
        if (run.size < 2) {
            result.addAll(run)
        } else {
            result.add(albumOf(run.reversed()))
        }
        run.clear()
    }

    for (item in this) {
        val event = item as? TimelineItem.Event
        if (event == null || !event.canBeInOmniaAlbum()) {
            flush()
            result.add(item)
            continue
        }
        val newer = run.lastOrNull()
        val newerAlbum = newer?.eventId?.let(telegram::get)
        val olderAlbum = event.eventId?.let(telegram::get)
        val joins = if (newerAlbum != null && olderAlbum != null) {
            run.size < OMNIA_ALBUM_MAX_ITEMS && newerAlbum.album != null && newerAlbum.album == olderAlbum.album
        } else {
            newer != null &&
                run.size < OMNIA_ALBUM_MAX_ITEMS &&
                newer.senderId == event.senderId &&
                newer.sentTimeMillis - event.sentTimeMillis in 0..OMNIA_ALBUM_MAX_GAP_MS &&
                // Only the album's oldest item may be a reply (Telegram puts it there).
                newer.inReplyTo == null &&
                // At most one caption.
                (event.caption() == null || run.none { it.caption() != null })
        }
        if (!joins) flush()
        run.add(event)
    }
    flush()
    return result
}

private fun TimelineItem.Event.canBeInOmniaAlbum(): Boolean {
    if (eventId == null || threadInfo != null || failedToSend) return false
    return when (val content = content) {
        is TimelineItemImageContent -> !content.mimeType.isMimeTypeAnimatedImage()
        is TimelineItemVideoContent -> true
        else -> false
    }
}

private fun TimelineItem.Event.caption(): String? = when (val content = content) {
    is TimelineItemImageContent -> content.caption
    is TimelineItemVideoContent -> content.caption
    else -> null
}

/** [events] oldest first. */
private fun albumOf(events: List<TimelineItem.Event>): TimelineItem.Event {
    val oldest = events.first()
    val newest = events.last()
    val captioned = events.firstOrNull { it.caption() != null }
    val captionContent = captioned?.content
    val items = events.map { it.content.toGalleryItem() }
    val content = TimelineItemGalleryContent(
        body = captioned?.caption() ?: items.first().filename,
        caption = captioned?.caption(),
        formattedCaption = when (captionContent) {
            is TimelineItemImageContent -> captionContent.formattedCaption
            is TimelineItemVideoContent -> captionContent.formattedCaption
            else -> null
        },
        htmlCaption = when (captionContent) {
            is TimelineItemImageContent -> captionContent.htmlCaption
            is TimelineItemVideoContent -> captionContent.htmlCaption
            else -> null
        },
        isEdited = events.any {
            when (val c = it.content) {
                is TimelineItemImageContent -> c.isEdited
                is TimelineItemVideoContent -> c.isEdited
                else -> false
            }
        },
        items = items.toImmutableList(),
    )
    return oldest.copy(
        content = content,
        sentTimeMillis = newest.sentTimeMillis,
        sentTime = newest.sentTime,
        groupPosition = albumPosition(oldest.groupPosition, newest.groupPosition),
        reactionsState = TimelineItemReactions(events.combinedReactions()),
        readReceiptState = newest.readReceiptState,
    )
}

/** The album starts where its oldest item does and ends where its newest does. */
private fun albumPosition(oldest: TimelineItemGroupPosition, newest: TimelineItemGroupPosition): TimelineItemGroupPosition {
    val startsGroup = oldest.isNew()
    val endsGroup = newest == TimelineItemGroupPosition.Last || newest == TimelineItemGroupPosition.None
    return when {
        startsGroup && endsGroup -> TimelineItemGroupPosition.None
        startsGroup -> TimelineItemGroupPosition.First
        endsGroup -> TimelineItemGroupPosition.Last
        else -> TimelineItemGroupPosition.Middle
    }
}

private fun List<TimelineItem.Event>.combinedReactions() =
    flatMap { it.reactionsState.reactions }
        .groupBy { it.key }
        .map { (key, reactions) ->
            AggregatedReaction(
                currentUserId = reactions.first().currentUserId,
                key = key,
                senders = reactions.flatMap { it.senders }.distinctBy { it.senderId }.sortedByDescending { it.timestamp }.toImmutableList(),
                // Telegram's counts are per photo: the grid shows their sum.
                omniaCount = if (reactions.any { it.omniaCount != null }) reactions.sumOf { it.count } else null,
            )
        }
        .toImmutableList()

private fun TimelineItemEventContent.toGalleryItem(): GalleryItem = when (this) {
    is TimelineItemImageContent -> GalleryItem(
        filename = filename,
        mimeType = mimeType,
        mediaSource = mediaSource,
        type = GalleryItem.Type.Image,
        thumbnailSource = thumbnailSource,
        width = width,
        height = height,
        thumbnailWidth = thumbnailWidth,
        thumbnailHeight = thumbnailHeight,
        blurhash = blurhash,
    )
    is TimelineItemVideoContent -> GalleryItem(
        filename = filename,
        mimeType = mimeType,
        mediaSource = mediaSource,
        type = GalleryItem.Type.Video,
        thumbnailSource = thumbnailSource,
        width = width,
        height = height,
        thumbnailWidth = thumbnailWidth,
        thumbnailHeight = thumbnailHeight,
        blurhash = blurHash,
        duration = duration,
    )
    else -> error("Not an album item: $type")
}
