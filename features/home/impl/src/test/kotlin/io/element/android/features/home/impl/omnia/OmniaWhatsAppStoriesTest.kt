/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.home.impl.omnia

import com.google.common.truth.Truth.assertThat
import io.element.android.features.home.impl.model.aRoomListRoomSummary
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.media.MediaSource
import io.element.android.libraries.matrix.api.timeline.item.event.ImageMessageType
import io.element.android.libraries.matrix.test.timeline.aMessageContent
import io.element.android.libraries.matrix.test.timeline.aProfileDetails
import io.element.android.libraries.matrix.test.timeline.anEventTimelineItem
import io.element.android.libraries.omnia.OmniaNetwork
import org.junit.Test

class OmniaWhatsAppStoriesTest {
    private val me = UserId("@me:server")
    private val alice = UserId("@whatsapp_61400:server")
    private val bob = UserId("@whatsapp_61500:server")
    private val bot = UserId("@whatsappbot:server")

    @Test
    fun `statuses of the last day are grouped by poster, oldest first`() {
        val events = listOf(
            anEventTimelineItem(eventId = EventId("\$old"), sender = alice, timestamp = 50, content = aMessageContent("too old")),
            anEventTimelineItem(eventId = EventId("\$a2"), sender = alice, timestamp = 300, content = aMessageContent("second")),
            anEventTimelineItem(
                eventId = EventId("\$a1"),
                sender = alice,
                timestamp = 200,
                senderProfile = aProfileDetails(displayName = "Alice"),
                content = aMessageContent(
                    messageType = ImageMessageType("photo.jpg", "At the beach", null, MediaSource("mxc://server/photo"), null),
                ),
            ),
            anEventTimelineItem(eventId = EventId("\$b1"), sender = bob, timestamp = 250, content = aMessageContent("hello")),
            anEventTimelineItem(eventId = EventId("\$m1"), sender = me, timestamp = 260, content = aMessageContent("mine")),
            anEventTimelineItem(eventId = EventId("\$n1"), sender = bot, timestamp = 270, content = aMessageContent("State update")),
            anEventTimelineItem(eventId = EventId("\$e1"), sender = bob, timestamp = 280, content = aMessageContent("   ")),
        )
        val people = OmniaStoriesPresenter.storiesFrom(events, since = 100, ownUserId = me).associateBy { it.userId }
        assertThat(people.keys).containsExactly(alice, bob, me)
        val aliceStories = people.getValue(alice).stories
        assertThat(aliceStories.map { it.eventId.value }).containsExactly("\$a1", "\$a2").inOrder()
        assertThat(aliceStories.first().content).isInstanceOf(OmniaStoryContent.Image::class.java)
        assertThat(aliceStories.first().caption).isEqualTo("At the beach")
        assertThat(aliceStories.last().content).isEqualTo(OmniaStoryContent.Text("second"))
        assertThat(people.getValue(me).isOwn).isTrue()
        assertThat(people.getValue(bob).stories.map { it.eventId.value }).containsExactly("\$b1")
    }

    @Test
    fun `the status chat is recognised by its network and name`() {
        val status = aRoomListRoomSummary(name = OMNIA_WHATSAPP_STATUS_ROOM_NAME).copy(network = OmniaNetwork.WhatsApp)
        assertThat(status.isOmniaWhatsAppStatusRoom()).isTrue()
        assertThat(status.copy(network = OmniaNetwork.Signal).isOmniaWhatsAppStatusRoom()).isFalse()
        assertThat(status.copy(name = "Alice").isOmniaWhatsAppStatusRoom()).isFalse()
    }

    @Test
    fun `seen statuses are remembered`() {
        val store = OmniaSeenStories.InMemory()
        assertThat(store.add("\$a")).containsExactly("\$a")
        assertThat(store.add("\$b")).containsExactly("\$a", "\$b")
        assertThat(store.read()).containsExactly("\$a", "\$b")
    }
}
