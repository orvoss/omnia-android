/*
 * Copyright (c) 2026 omnia.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.messages.impl.timeline.groups

import com.google.common.truth.Truth.assertThat
import io.element.android.features.messages.impl.fixtures.aMessageEvent
import io.element.android.features.messages.impl.timeline.model.TimelineItem
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemGalleryContent
import io.element.android.features.messages.impl.timeline.model.event.aTimelineItemImageContent
import io.element.android.features.messages.impl.timeline.model.event.aTimelineItemVideoContent
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.omnia.OmniaTelegramMessageExtras
import org.junit.Test

class OmniaAlbumsTest {
    private fun photo(n: Int, at: Long, caption: String? = null) =
        aMessageEvent(eventId = EventId("\$photo$n"), content = aTimelineItemImageContent(filename = "$n.jpg", caption = caption))
            .copy(sentTimeMillis = at)

    @Test
    fun `photos sent together become one album, oldest first, keeping the oldest's id`() {
        // Newest first, like the timeline.
        val items = listOf(photo(3, at = 2_000), photo(2, at = 1_000), photo(1, at = 1_000))
        val result = items.omniaAlbums()
        assertThat(result).hasSize(1)
        val album = result.single() as TimelineItem.Event
        assertThat(album.eventId).isEqualTo(EventId("\$photo1"))
        assertThat(album.sentTimeMillis).isEqualTo(2_000)
        val content = album.content as TimelineItemGalleryContent
        assertThat(content.items.map { it.filename }).containsExactly("1.jpg", "2.jpg", "3.jpg").inOrder()
    }

    @Test
    fun `videos join albums and the caption is kept`() {
        val video = aMessageEvent(eventId = EventId("\$video"), content = aTimelineItemVideoContent()).copy(sentTimeMillis = 1_000)
        val result = listOf(video, photo(1, at = 1_000, caption = "Holiday")).omniaAlbums()
        val content = (result.single() as TimelineItem.Event).content as TimelineItemGalleryContent
        assertThat(content.items).hasSize(2)
        assertThat(content.caption).isEqualTo("Holiday")
    }

    @Test
    fun `photos far apart, with two captions, or alone stay separate`() {
        assertThat(listOf(photo(2, at = 60_000), photo(1, at = 0)).omniaAlbums()).hasSize(2)
        assertThat(listOf(photo(2, at = 0, caption = "b"), photo(1, at = 0, caption = "a")).omniaAlbums()).hasSize(2)
        val single = listOf(photo(1, at = 0))
        assertThat(single.omniaAlbums()).isEqualTo(single)
    }

    @Test
    fun `a text message between photos splits them`() {
        val text = aMessageEvent(eventId = EventId("\$text")).copy(sentTimeMillis = 500)
        val result = listOf(photo(2, at = 1_000), text, photo(1, at = 0)).omniaAlbums()
        assertThat(result).hasSize(3)
    }

    private fun telegram(vararg albums: Pair<Int, String?>) =
        albums.associate { (n, album) -> EventId("\$photo$n") to OmniaTelegramMessageExtras(album = album, buttons = emptyList(), link = null) }

    @Test
    fun `Telegram's own albums are used when known`() {
        // Sent together, but Telegram says 3 is in another album and 1 in none.
        val items = listOf(photo(4, at = 1_000), photo(3, at = 1_000), photo(2, at = 0), photo(1, at = 0))
        val result = items.omniaAlbums(telegram(4 to "b", 3 to "b", 2 to null, 1 to null))
        assertThat(result).hasSize(3)
        val album = result.first() as TimelineItem.Event
        assertThat((album.content as TimelineItemGalleryContent).items.map { it.filename }).containsExactly("3.jpg", "4.jpg").inOrder()
    }

    @Test
    fun `a Telegram album is joined even with a long gap and two captions`() {
        val items = listOf(photo(2, at = 60_000, caption = "b"), photo(1, at = 0, caption = "a"))
        assertThat(items.omniaAlbums(telegram(2 to "x", 1 to "x"))).hasSize(1)
    }
}
