/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.messages.impl.omnia

import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.media.FileInfo
import io.element.android.libraries.matrix.api.media.ImageInfo
import io.element.android.libraries.matrix.api.media.MatrixMediaLoader
import io.element.android.libraries.matrix.api.media.MediaSource
import io.element.android.libraries.matrix.api.media.VideoInfo
import io.element.android.libraries.matrix.api.media.toFile
import io.element.android.libraries.matrix.api.room.JoinedRoom
import io.element.android.libraries.matrix.api.timeline.MatrixTimelineItem
import io.element.android.libraries.matrix.api.timeline.Timeline
import io.element.android.libraries.matrix.api.timeline.item.EventThreadInfo
import io.element.android.libraries.matrix.api.timeline.item.event.AudioMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.EmoteMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.EventOrTransactionId
import io.element.android.libraries.matrix.api.timeline.item.event.EventTimelineItem
import io.element.android.libraries.matrix.api.timeline.item.event.FileMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.ImageMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.InReplyTo
import io.element.android.libraries.matrix.api.timeline.item.event.MessageContent
import io.element.android.libraries.matrix.api.timeline.item.event.NoticeMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.StickerContent
import io.element.android.libraries.matrix.api.timeline.item.event.StickerMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.TextMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.VideoMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.VoiceMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.getAvatarUrl
import io.element.android.libraries.matrix.api.timeline.item.event.getDisambiguatedDisplayName
import io.element.android.libraries.omnia.OmniaDisplayNames
import io.element.android.libraries.omnia.OmniaTelegramComment
import io.element.android.libraries.omnia.OmniaTelegramComments
import io.element.android.libraries.omnia.OmniaTelegramMessageExtras
import io.element.android.libraries.omnia.isBridgeNoise
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber
import java.io.File
import kotlin.math.abs
import kotlin.time.Duration.Companion.seconds

// Omnia: reads and writes a Telegram channel post's comments directly from the bridged discussion group's Matrix room
// when the group is bridged and the auto-forwarded post is present there, falling back to `telegram-reactions` otherwise.

internal const val OMNIA_MATRIX_AVATAR_PREFIX = "mxc:"

internal data class OmniaMatrixCommentMedia(
    val thumbSource: MediaSource?,
    val fileSource: MediaSource?,
    val mime: String?,
    val fileName: String?,
)

internal data class OmniaMatrixCommentsSnapshot(
    val comments: OmniaTelegramComments,
    val eventById: Map<Long, EventId>,
    val mediaById: Map<Long, OmniaMatrixCommentMedia>,
)

/** Deterministic positive Long ID for a Matrix [EventId] so LazyColumn keys and reply links stay stable across live updates. */
internal fun omniaMatrixCommentId(eventId: EventId): Long {
    var hash = -3750763034362895579L // FNV-1a 64-bit offset basis
    for (ch in eventId.value) {
        hash = (hash xor ch.code.toLong()) * 1099511628211L
    }
    val positive = hash and Long.MAX_VALUE
    return if (positive == 0L) 1L else positive
}

private fun InReplyTo.replyEventId(): EventId = when (this) {
    is InReplyTo.NotLoaded -> eventId
    is InReplyTo.Pending -> eventId
    is InReplyTo.Ready -> eventId
    is InReplyTo.Error -> eventId
}

private val WHITESPACE_RUN = Regex("\\s+")
private val PLAIN_URL = Regex("""https?://[^\s<>()\[\]"']+""")
private val HTML_ANCHOR = Regex("""<a\s+[^>]*href=["'](https?://[^"']+)["'][^>]*>(.*?)</a>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
private val HTML_TAG = Regex("<[^>]+>")

private fun normalizePostText(text: String?): String =
    text?.trim()?.replace(WHITESPACE_RUN, " ").orEmpty()

private fun EventTimelineItem.rawBodyText(): String? = when (val c = content) {
    is MessageContent -> when (val t = c.type) {
        is TextMessageType -> t.body
        is EmoteMessageType -> t.body
        is NoticeMessageType -> t.body
        is ImageMessageType -> t.caption
        is VideoMessageType -> t.caption
        is AudioMessageType -> t.caption
        is VoiceMessageType -> t.caption
        is FileMessageType -> t.caption
        is StickerMessageType -> t.caption
        else -> c.body
    }
    is StickerContent -> c.body
    else -> null
}

private fun EventTimelineItem.formattedHtml(): String? = when (val c = content) {
    is MessageContent -> when (val t = c.type) {
        is TextMessageType -> t.formatted?.body
        is EmoteMessageType -> t.formatted?.body
        is NoticeMessageType -> t.formatted?.body
        is ImageMessageType -> t.formattedCaption?.body
        is VideoMessageType -> t.formattedCaption?.body
        is AudioMessageType -> t.formattedCaption?.body
        is VoiceMessageType -> t.formattedCaption?.body
        is FileMessageType -> t.formattedCaption?.body
        is StickerMessageType -> t.formattedCaption?.body
        else -> null
    }
    else -> null
}

internal fun extractMatrixCommentLinks(text: String, html: String?): List<Pair<String, String>> {
    val result = LinkedHashMap<String, String>() // url -> label
    if (!html.isNullOrBlank()) {
        HTML_ANCHOR.findAll(html).forEach { match ->
            val url = match.groupValues[1].trim()
            val label = HTML_TAG.replace(match.groupValues[2], "").trim().ifEmpty { url }
            if (url.isNotEmpty()) result.putIfAbsent(url, label)
        }
    }
    PLAIN_URL.findAll(text).forEach { match ->
        val url = match.value.trimEnd('.', ',', ')', ';', '!', '?')
        if (url.isNotEmpty()) result.putIfAbsent(url, url)
    }
    return result.entries.map { (url, label) -> label to url }
}

/**
 * Finds the auto-forwarded copy of [channelEventId] in the discussion group's [groupEvents]:
 * 1. An [explicitEventId] provided by the server (`discussion_post.event_id`) if present.
 * 2. An event whose `channel_post.event_id` in [extras] points to [channelEventId].
 * 3. A non-redacted message sent near [postTimestamp] whose normalized text matches [postText].
 */
internal fun findDiscussionPostEventId(
    groupEvents: List<EventTimelineItem>,
    channelEventId: EventId,
    postTimestamp: Long?,
    postText: String?,
    extras: Map<EventId, OmniaTelegramMessageExtras>,
    explicitEventId: EventId? = null,
): EventId? {
    if (explicitEventId != null && groupEvents.any { it.eventId == explicitEventId }) {
        return explicitEventId
    }
    groupEvents.firstOrNull { ev ->
        ev.eventId?.let { extras[it]?.channelPost?.eventId } == channelEventId
    }?.eventId?.let { return it }

    val needle = normalizePostText(postText)
    if (postTimestamp == null || needle.isEmpty()) return null
    return groupEvents
        .filter { ev ->
            ev.eventId != null &&
                ev.content is MessageContent &&
                ev.timestamp in (postTimestamp - MATCH_BEFORE_MS)..(postTimestamp + MATCH_AFTER_MS) &&
                normalizePostText(ev.rawBodyText()) == needle
        }
        .minByOrNull { abs(it.timestamp - postTimestamp) }
        ?.eventId
}

/**
 * Collects all comments belonging to [rootEventId] from the discussion group's [groupEvents] (oldest first):
 * direct replies to [rootEventId], nested replies to those comments, and Matrix thread responses rooted at [rootEventId].
 */
internal fun collectMatrixComments(
    groupEvents: List<EventTimelineItem>,
    rootEventId: EventId,
    myUserId: UserId,
    postLink: String? = null,
): OmniaMatrixCommentsSnapshot {
    val includedIds = HashSet<EventId>()
    val comments = ArrayList<OmniaTelegramComment>()
    val eventById = LinkedHashMap<Long, EventId>()
    val mediaById = LinkedHashMap<Long, OmniaMatrixCommentMedia>()

    for (ev in groupEvents) {
        val eventId = ev.eventId ?: continue
        if (eventId == rootEventId) continue
        if (ev.content !is MessageContent && ev.content !is StickerContent) continue
        if (isBridgeNoise(ev.sender, ev.content, eventId)) continue

        val replyParent = ev.inReplyTo()?.replyEventId()
        val threadRoot = (ev.threadInfo() as? EventThreadInfo.ThreadResponse)?.threadRootId?.value
        val inTree = replyParent == rootEventId ||
            (replyParent != null && replyParent in includedIds) ||
            threadRoot == rootEventId.value
        if (!inTree) continue

        includedIds.add(eventId)
        val numericId = omniaMatrixCommentId(eventId)
        eventById[numericId] = eventId

        val replyToNumeric = if (replyParent != null && replyParent != rootEventId && replyParent in includedIds) {
            omniaMatrixCommentId(replyParent)
        } else {
            null
        }

        val sender = OmniaDisplayNames.clean(ev.senderProfile.getDisambiguatedDisplayName(ev.sender))
        val avatarUrl = ev.senderProfile.getAvatarUrl()
        val senderPeer = avatarUrl?.let { "$OMNIA_MATRIX_AVATAR_PREFIX$it" } ?: ev.sender.value
        val text = ev.rawBodyText().orEmpty()
        val links = extractMatrixCommentLinks(text, ev.formattedHtml())

        var mediaKind: String? = null
        var hasThumb = false
        var duration: Int? = null
        var mime: String? = null
        var size: Long? = null
        var fileName: String? = null
        var thumbSource: MediaSource? = null
        var fileSource: MediaSource? = null

        when (val c = ev.content) {
            is StickerContent -> {
                mediaKind = "sticker"
                hasThumb = true
                mime = c.info.mimetype
                size = c.info.size
                fileName = c.filename
                thumbSource = c.info.thumbnailSource ?: c.source
                fileSource = c.source
            }
            is MessageContent -> when (val t = c.type) {
                is ImageMessageType -> {
                    mediaKind = "photo"
                    hasThumb = true
                    mime = t.info?.mimetype
                    size = t.info?.size
                    fileName = t.filename
                    thumbSource = t.info?.thumbnailSource ?: t.source
                    fileSource = t.source
                }
                is StickerMessageType -> {
                    mediaKind = "sticker"
                    hasThumb = true
                    mime = t.info?.mimetype
                    size = t.info?.size
                    fileName = t.filename
                    thumbSource = t.info?.thumbnailSource ?: t.source
                    fileSource = t.source
                }
                is VideoMessageType -> {
                    mediaKind = "video"
                    thumbSource = t.info?.thumbnailSource
                    hasThumb = thumbSource != null
                    duration = t.info?.duration?.inWholeSeconds?.toInt()
                    mime = t.info?.mimetype
                    size = t.info?.size
                    fileName = t.filename
                    fileSource = t.source
                }
                is VoiceMessageType -> {
                    mediaKind = "voice"
                    duration = (t.details?.duration ?: t.info?.duration)?.inWholeSeconds?.toInt()
                    mime = t.info?.mimetype
                    size = t.info?.size
                    fileName = t.filename
                    fileSource = t.source
                }
                is AudioMessageType -> {
                    mediaKind = "voice"
                    duration = t.info?.duration?.inWholeSeconds?.toInt()
                    mime = t.info?.mimetype
                    size = t.info?.size
                    fileName = t.filename
                    fileSource = t.source
                }
                is FileMessageType -> {
                    mediaKind = "file"
                    mime = t.info?.mimetype
                    size = t.info?.size
                    fileName = t.filename
                    fileSource = t.source
                }
                else -> Unit
            }
            else -> Unit
        }

        if (thumbSource != null || fileSource != null) {
            mediaById[numericId] = OmniaMatrixCommentMedia(
                thumbSource = thumbSource,
                fileSource = fileSource,
                mime = mime,
                fileName = fileName,
            )
        }

        val reactions = ev.reactions
            .map { it.key to it.senders.size }
            .filter { it.second > 0 }
            .sortedByDescending { it.second }
        val chosen = ev.reactions
            .filter { r -> r.senders.any { it.senderId == myUserId } }
            .map { it.key }

        comments.add(
            OmniaTelegramComment(
                id = numericId,
                sender = sender,
                text = text,
                timestamp = ev.timestamp,
                links = links,
                media = mediaKind,
                link = postLink,
                senderPeer = senderPeer,
                replyTo = replyToNumeric,
                hasThumb = hasThumb,
                reactions = reactions,
                duration = duration,
                mime = mime,
                size = size,
                fileName = fileName,
                chosen = chosen,
            )
        )
    }

    return OmniaMatrixCommentsSnapshot(
        comments = OmniaTelegramComments(
            total = comments.size,
            link = postLink,
            comments = comments,
        ),
        eventById = eventById,
        mediaById = mediaById,
    )
}

/** Live handle to a bridged discussion group's Matrix room while a channel post's comments view is open. */
internal class OmniaMatrixDiscussionSession(
    val groupRoom: JoinedRoom,
    val rootEventId: EventId,
    val myUserId: UserId,
    val postLink: String?,
    private val mediaLoader: MatrixMediaLoader,
    initialSnapshot: OmniaMatrixCommentsSnapshot,
) : AutoCloseable {
    var snapshot: OmniaMatrixCommentsSnapshot = initialSnapshot
        private set

    fun updateFromTimeline(items: List<MatrixTimelineItem>): OmniaMatrixCommentsSnapshot {
        val events = items.filterIsInstance<MatrixTimelineItem.Event>().map { it.event }
        val updated = collectMatrixComments(events, rootEventId, myUserId, postLink)
        snapshot = updated
        return updated
    }

    suspend fun sendComment(text: String, replyTo: Long?): Result<Unit> {
        val target = replyTo?.let(snapshot.eventById::get) ?: rootEventId
        return groupRoom.liveTimeline.replyMessage(
            repliedToEventId = target,
            body = text,
            htmlBody = null,
            intentionalMentions = emptyList(),
        )
    }

    suspend fun sendCommentFile(
        data: ByteArray,
        mime: String?,
        name: String,
        caption: String,
        replyTo: Long?,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val target = replyTo?.let(snapshot.eventById::get) ?: rootEventId
            val ext = name.substringAfterLast('.', "").takeIf { it.isNotBlank() && it.length <= 8 }?.let { ".$it" }.orEmpty()
            val tempFile = File.createTempFile("omnia_comment_", ext)
            try {
                tempFile.writeBytes(data)
                val cleanCaption = caption.takeIf { it.isNotBlank() }
                val mimeType = mime ?: "application/octet-stream"
                val handler = when {
                    mimeType.startsWith("image/") -> groupRoom.liveTimeline.sendImage(
                        file = tempFile,
                        thumbnailFile = null,
                        imageInfo = ImageInfo(
                            height = null,
                            width = null,
                            mimetype = mimeType,
                            size = data.size.toLong(),
                            thumbnailInfo = null,
                            thumbnailSource = null,
                            blurhash = null,
                        ),
                        caption = cleanCaption,
                        formattedCaption = null,
                        inReplyToEventId = target,
                    )
                    mimeType.startsWith("video/") -> groupRoom.liveTimeline.sendVideo(
                        file = tempFile,
                        thumbnailFile = null,
                        videoInfo = VideoInfo(
                            duration = null,
                            height = null,
                            width = null,
                            mimetype = mimeType,
                            size = data.size.toLong(),
                            thumbnailInfo = null,
                            thumbnailSource = null,
                            blurhash = null,
                        ),
                        caption = cleanCaption,
                        formattedCaption = null,
                        inReplyToEventId = target,
                    )
                    else -> groupRoom.liveTimeline.sendFile(
                        file = tempFile,
                        fileInfo = FileInfo(
                            mimetype = mimeType,
                            size = data.size.toLong(),
                            thumbnailInfo = null,
                            thumbnailSource = null,
                        ),
                        caption = cleanCaption,
                        formattedCaption = null,
                        inReplyToEventId = target,
                    )
                }.getOrThrow()
                handler.await().getOrThrow()
            } finally {
                tempFile.delete()
            }
        }
    }

    suspend fun reactToComment(commentId: Long, emoji: String?): Result<Unit> = runCatching {
        val target = snapshot.eventById[commentId] ?: error("unknown Matrix comment $commentId")
        val targetRef = EventOrTransactionId.Event(target)
        val currentChosen = snapshot.comments.comments.firstOrNull { it.id == commentId }?.chosen.orEmpty()
        if (emoji == null) {
            currentChosen.forEach { old ->
                groupRoom.liveTimeline.toggleReaction(old, targetRef).getOrThrow()
            }
        } else {
            currentChosen.filter { it != emoji }.forEach { old ->
                groupRoom.liveTimeline.toggleReaction(old, targetRef).getOrThrow()
            }
            if (emoji !in currentChosen) {
                groupRoom.liveTimeline.toggleReaction(emoji, targetRef).getOrThrow()
            }
        }
    }

    suspend fun loadAvatar(mxcUrl: String): ByteArray? =
        mediaLoader.loadMediaThumbnail(MediaSource(mxcUrl), width = 96L, height = 96L).getOrNull()

    suspend fun loadCommentMedia(commentId: Long): ByteArray? {
        val source = snapshot.mediaById[commentId]?.thumbSource ?: return null
        return mediaLoader.loadMediaThumbnail(source, width = 800L, height = 800L).getOrNull()
            ?: mediaLoader.loadMediaContent(source).getOrNull()
    }

    suspend fun downloadCommentFile(commentId: Long, into: File): Result<String?> = withContext(Dispatchers.IO) {
        runCatching {
            val media = snapshot.mediaById[commentId] ?: error("no Matrix media for comment $commentId")
            val source = media.fileSource ?: error("no file source for comment $commentId")
            val downloaded = mediaLoader.downloadMediaFile(source, media.mime, media.fileName).getOrThrow()
            downloaded.use { mediaFile ->
                mediaFile.toFile().copyTo(into, overwrite = true)
            }
            media.mime
        }
    }

    override fun close() {
        groupRoom.close()
    }

    companion object {
        private const val MAX_GROUP_PAGES = 8
        private val FIRST_WAIT = 4.seconds
        private val PAGE_WAIT = 2.seconds

        /**
         * Tries to open [groupRoomId] and locate [channelEventId]'s forwarded post + replies. Returns null when the
         * room isn't joined, the forwarded post isn't found within recent history, or Telegram reports comments that
         * haven't been bridged into Matrix — letting the caller fall back seamlessly to `telegram-reactions`.
         */
        suspend fun open(
            client: MatrixClient,
            groupRoomId: RoomId,
            channelEventId: EventId,
            postTimestamp: Long?,
            postText: String?,
            expectedCount: Int?,
            extras: Map<EventId, OmniaTelegramMessageExtras>,
            explicitEventId: EventId?,
            postLink: String?,
        ): OmniaMatrixDiscussionSession? {
            val groupRoom = client.getJoinedRoom(groupRoomId) ?: return null
            val found = runCatching {
                loadGroupEventsUntilPost(
                    timeline = groupRoom.liveTimeline,
                    channelEventId = channelEventId,
                    postTimestamp = postTimestamp,
                    postText = postText,
                    extras = extras,
                    explicitEventId = explicitEventId,
                )
            }.onFailure { Timber.w(it, "Omnia: couldn't read comments from bridged group $groupRoomId") }.getOrNull()

            if (found == null) {
                groupRoom.close()
                return null
            }
            val (rootEventId, events) = found
            val snapshot = collectMatrixComments(events, rootEventId, client.sessionId, postLink)
            if (expectedCount != null && expectedCount > 0 && snapshot.comments.comments.isEmpty()) {
                groupRoom.close()
                return null
            }
            return OmniaMatrixDiscussionSession(
                groupRoom = groupRoom,
                rootEventId = rootEventId,
                myUserId = client.sessionId,
                postLink = postLink,
                mediaLoader = client.matrixMediaLoader,
                initialSnapshot = snapshot,
            )
        }

        private suspend fun loadGroupEventsUntilPost(
            timeline: Timeline,
            channelEventId: EventId,
            postTimestamp: Long?,
            postText: String?,
            extras: Map<EventId, OmniaTelegramMessageExtras>,
            explicitEventId: EventId?,
        ): Pair<EventId, List<EventTimelineItem>>? = coroutineScope {
            val latest = MutableStateFlow<List<EventTimelineItem>?>(null)
            val collecting = launch {
                timeline.timelineItems.collect { items ->
                    latest.value = items.filterIsInstance<MatrixTimelineItem.Event>().map { it.event }
                }
            }
            try {
                var events = withTimeoutOrNull(FIRST_WAIT) { latest.filterNotNull().first() } ?: return@coroutineScope null
                for (page in 0..MAX_GROUP_PAGES) {
                    events = latest.value ?: events
                    val found = findDiscussionPostEventId(
                        groupEvents = events,
                        channelEventId = channelEventId,
                        postTimestamp = postTimestamp,
                        postText = postText,
                        extras = extras,
                        explicitEventId = explicitEventId,
                    )
                    if (found != null) return@coroutineScope found to events
                    if (page == MAX_GROUP_PAGES) break
                    val oldestTs = events.firstOrNull()?.timestamp
                    if (postTimestamp != null && oldestTs != null && oldestTs < postTimestamp - MATCH_BEFORE_MS * 6) break
                    val status = withTimeoutOrNull(PAGE_WAIT) { timeline.backwardPaginationStatus.first { !it.isPaginating } } ?: break
                    if (!status.hasMoreToLoad) break
                    val reachedStart = timeline.paginate(Timeline.PaginationDirection.BACKWARDS).getOrNull() ?: break
                    val before = events.size
                    events = withTimeoutOrNull(PAGE_WAIT) { latest.filterNotNull().first { it.size > before } } ?: latest.value ?: events
                    if (reachedStart) {
                        val afterStart = findDiscussionPostEventId(
                            groupEvents = events,
                            channelEventId = channelEventId,
                            postTimestamp = postTimestamp,
                            postText = postText,
                            extras = extras,
                            explicitEventId = explicitEventId,
                        )
                        return@coroutineScope afterStart?.let { it to events }
                    }
                }
                null
            } finally {
                collecting.cancel()
            }
        }
    }
}

private const val MATCH_BEFORE_MS = 10_000L
private const val MATCH_AFTER_MS = 120_000L
