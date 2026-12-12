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
import io.element.android.libraries.matrix.api.core.ThreadId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.media.ImageInfo
import io.element.android.libraries.matrix.api.media.MediaSource
import io.element.android.libraries.matrix.api.timeline.item.EventThreadInfo
import io.element.android.libraries.matrix.api.timeline.item.event.EventReaction
import io.element.android.libraries.matrix.api.timeline.item.event.FormattedBody
import io.element.android.libraries.matrix.api.timeline.item.event.ImageMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.InReplyTo
import io.element.android.libraries.matrix.api.timeline.item.event.MessageFormat
import io.element.android.libraries.matrix.api.timeline.item.event.ReactionSender
import io.element.android.libraries.matrix.api.timeline.item.event.RedactedContent
import io.element.android.libraries.matrix.api.timeline.item.event.TextMessageType
import io.element.android.libraries.matrix.test.timeline.aMessageContent
import io.element.android.libraries.matrix.test.timeline.aProfileDetails
import io.element.android.libraries.matrix.test.timeline.anEventTimelineItem
import io.element.android.libraries.omnia.OmniaTelegramChannelPost
import io.element.android.libraries.omnia.OmniaTelegramMessageExtras
import kotlinx.collections.immutable.persistentListOf
import org.junit.Test

class OmniaTelegramMatrixCommentsTest {
    private val me = UserId("@me:server")

    @Test
    fun `findDiscussionPostEventId prefers explicit ID, then extras channelPost, then timestamp and body match`() {
        val channelEvent = EventId("\$chan1")
        val forwarded1 = anEventTimelineItem(
            eventId = EventId("\$fwd1"),
            timestamp = 1_005_000L,
            content = aMessageContent(body = "Hello  world"),
        )
        val forwarded2 = anEventTimelineItem(
            eventId = EventId("\$fwd2"),
            timestamp = 1_002_000L,
            content = aMessageContent(body = "Different"),
        )
        val events = listOf(forwarded1, forwarded2)

        // 1. Explicit ID wins when present.
        assertThat(
            findDiscussionPostEventId(
                groupEvents = events,
                channelEventId = channelEvent,
                postTimestamp = 1_000_000L,
                postText = "Hello world",
                extras = emptyMap(),
                explicitEventId = EventId("\$fwd2"),
            )
        ).isEqualTo(EventId("\$fwd2"))

        // 2. Extras channel_post match wins over text match.
        val extras = mapOf(
            EventId("\$fwd2") to OmniaTelegramMessageExtras(
                album = null,
                buttons = emptyList(),
                link = null,
                channelPost = OmniaTelegramChannelPost(RoomId("!chan:s"), channelEvent, null),
            )
        )
        assertThat(
            findDiscussionPostEventId(
                groupEvents = events,
                channelEventId = channelEvent,
                postTimestamp = 1_000_000L,
                postText = "Hello world",
                extras = extras,
            )
        ).isEqualTo(EventId("\$fwd2"))

        // 3. Normalized body + timestamp match when no metadata is available.
        assertThat(
            findDiscussionPostEventId(
                groupEvents = events,
                channelEventId = channelEvent,
                postTimestamp = 1_000_000L,
                postText = "Hello world",
                extras = emptyMap(),
            )
        ).isEqualTo(EventId("\$fwd1"))
    }

    @Test
    fun `collectMatrixComments builds reply tree, thread replies, media, links, and reactions`() {
        val rootId = EventId("\$post")
        val c1Id = EventId("\$c1")
        val c2Id = EventId("\$c2")
        val c3Id = EventId("\$c3")
        val unrelatedId = EventId("\$other")

        val post = anEventTimelineItem(eventId = rootId, timestamp = 1000L, content = aMessageContent("Post"))
        val c1 = anEventTimelineItem(
            eventId = c1Id,
            sender = UserId("@telegram_1:server"),
            senderProfile = aProfileDetails(displayName = "Alice", avatarUrl = "mxc://s/alice"),
            timestamp = 2000L,
            content = aMessageContent(
                body = "Check https://example.com",
                inReplyTo = InReplyTo.NotLoaded(rootId),
                messageType = TextMessageType(
                    body = "Check https://example.com",
                    formatted = FormattedBody(MessageFormat.HTML, """Check <a href="https://example.com">this link</a>"""),
                ),
            ),
            reactions = persistentListOf(
                EventReaction(
                    key = "👍",
                    senders = persistentListOf(
                        ReactionSender(me, 2100L),
                        ReactionSender(UserId("@telegram_2:server"), 2200L),
                    ),
                ),
            ),
        )
        val c2 = anEventTimelineItem(
            eventId = c2Id,
            sender = UserId("@telegram_2:server"),
            senderProfile = aProfileDetails(displayName = "Bob"),
            timestamp = 3000L,
            content = aMessageContent(
                body = "photo.jpg",
                inReplyTo = InReplyTo.NotLoaded(c1Id),
                messageType = ImageMessageType(
                    filename = "photo.jpg",
                    caption = "Nice pic",
                    formattedCaption = null,
                    source = MediaSource("mxc://s/photo"),
                    info = ImageInfo(
                        height = 100,
                        width = 100,
                        mimetype = "image/jpeg",
                        size = 4096L,
                        thumbnailInfo = null,
                        thumbnailSource = MediaSource("mxc://s/thumb"),
                        blurhash = null,
                    ),
                ),
            ),
        )
        val c3 = anEventTimelineItem(
            eventId = c3Id,
            sender = UserId("@telegram_3:server"),
            senderProfile = aProfileDetails(displayName = "Cara"),
            timestamp = 4000L,
            content = aMessageContent(
                body = "Thread reply",
                threadInfo = EventThreadInfo.ThreadResponse(ThreadId(rootId.value)),
            ),
        )
        val redacted = anEventTimelineItem(
            eventId = EventId("\$red"),
            timestamp = 4500L,
            content = RedactedContent(threadInfo = EventThreadInfo.ThreadResponse(ThreadId(rootId.value))),
        )
        val unrelated = anEventTimelineItem(
            eventId = unrelatedId,
            timestamp = 5000L,
            content = aMessageContent("Unrelated chat message"),
        )

        val snapshot = collectMatrixComments(
            groupEvents = listOf(post, c1, c2, c3, redacted, unrelated),
            rootEventId = rootId,
            myUserId = me,
            postLink = "tg://privatepost?channel=1&post=2",
        )

        assertThat(snapshot.comments.total).isEqualTo(3)
        assertThat(snapshot.comments.link).isEqualTo("tg://privatepost?channel=1&post=2")
        val list = snapshot.comments.comments
        assertThat(list.map { it.sender }).containsExactly("Alice", "Bob", "Cara").inOrder()

        // First comment: direct reply to root -> replyTo == null, mxc avatar, HTML link, reactions & chosen.
        assertThat(list[0].replyTo).isNull()
        assertThat(list[0].senderPeer).isEqualTo("mxc:mxc://s/alice")
        assertThat(list[0].links).containsExactly("this link" to "https://example.com")
        assertThat(list[0].reactions).containsExactly("👍" to 2)
        assertThat(list[0].chosen).containsExactly("👍")

        // Second comment: nested reply to c1, photo media & caption.
        assertThat(list[1].replyTo).isEqualTo(list[0].id)
        assertThat(list[1].media).isEqualTo("photo")
        assertThat(list[1].hasThumb).isTrue()
        assertThat(list[1].text).isEqualTo("Nice pic")
        assertThat(snapshot.mediaById[list[1].id]?.thumbSource).isEqualTo(MediaSource("mxc://s/thumb"))
        assertThat(snapshot.mediaById[list[1].id]?.fileSource).isEqualTo(MediaSource("mxc://s/photo"))

        // Third comment: thread response rooted at post.
        assertThat(list[2].replyTo).isNull()
        assertThat(list[2].text).isEqualTo("Thread reply")

        // Event map matches all three comments.
        assertThat(snapshot.eventById[list[0].id]).isEqualTo(c1Id)
        assertThat(snapshot.eventById[list[1].id]).isEqualTo(c2Id)
        assertThat(snapshot.eventById[list[2].id]).isEqualTo(c3Id)
    }

    @Test
    fun `hasOmniaBubbleFooter reflects comments and channel post footers`() {
        val plain = OmniaTelegramMessageExtras(album = null, buttons = emptyList(), link = null)
        val withComments = plain.copy(comments = 0)
        val withChannelPost = plain.copy(channelPost = OmniaTelegramChannelPost(RoomId("!c:s"), EventId("\$p"), null))
        val emptyChannelPost = plain.copy(channelPost = OmniaTelegramChannelPost(RoomId("!c:s"), null, null))

        assertThat(plain.hasOmniaBubbleFooter).isFalse()
        assertThat(withComments.hasOmniaBubbleFooter).isTrue()
        assertThat(withChannelPost.hasOmniaBubbleFooter).isTrue()
        assertThat(emptyChannelPost.hasOmniaBubbleFooter).isFalse()
    }
}
