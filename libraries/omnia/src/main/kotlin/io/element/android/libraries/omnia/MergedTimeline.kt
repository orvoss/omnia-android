/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.UniqueId
import io.element.android.libraries.matrix.api.media.AudioInfo
import io.element.android.libraries.matrix.api.media.FileInfo
import io.element.android.libraries.matrix.api.media.GalleryItemInfo
import io.element.android.libraries.matrix.api.media.ImageInfo
import io.element.android.libraries.matrix.api.media.MediaUploadHandler
import io.element.android.libraries.matrix.api.media.VideoInfo
import io.element.android.libraries.matrix.api.poll.PollKind
import io.element.android.libraries.matrix.api.room.IntentionalMention
import io.element.android.libraries.matrix.api.room.location.AssetType
import io.element.android.libraries.matrix.api.timeline.MatrixTimelineItem
import io.element.android.libraries.matrix.api.timeline.MsgType
import io.element.android.libraries.matrix.api.timeline.ReceiptType
import io.element.android.libraries.matrix.api.timeline.Timeline
import io.element.android.libraries.matrix.api.timeline.item.SendTarget
import io.element.android.libraries.matrix.api.timeline.item.event.EventOrTransactionId
import io.element.android.libraries.matrix.api.timeline.item.event.EventTimelineItem
import io.element.android.libraries.matrix.api.timeline.item.event.InReplyTo
import io.element.android.libraries.matrix.api.timeline.item.event.LocalEventSendState
import io.element.android.libraries.matrix.api.timeline.item.event.MessageContent
import io.element.android.libraries.matrix.api.timeline.item.event.StickerContent
import io.element.android.libraries.matrix.api.timeline.item.virtual.VirtualTimelineItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import java.io.File

/**
 * The live timeline of a merged chat ([OmniaMergedChats]): the timelines of all its rooms, interleaved by when each
 * message was sent.
 *
 * Actions on a message (reply, react, edit, delete…) go to the room the message is in. New messages go to the
 * room picked with [selectSendRoom], or else the room of the latest message, like Beeper.
 *
 * Starts with [main] (the room that was opened); the other rooms are added with [addMember] once loaded.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class MergedTimeline(
    private val main: Member,
    coroutineScope: CoroutineScope,
    private val now: () -> Long = System::currentTimeMillis,
    private val onClose: () -> Unit = {},
    /** All room IDs in this merged chat (including secondary rooms still loading). */
    val allRoomIds: Set<RoomId> = setOf(main.roomId),
) : Timeline by main.timeline {
    /** One room of the merged chat. */
    data class Member(
        val roomId: RoomId,
        val network: OmniaNetwork?,
        val name: String?,
        val timeline: Timeline,
    )

    private val members = MutableStateFlow(listOf(main))

    /** The rooms a new message can be sent to. */
    val sendOptions: StateFlow<List<Member>> = members

    private val chosenSendRoom = MutableStateFlow<RoomId?>(null)
    private val latestMessageRoom = MutableStateFlow(main.roomId)
    private val latestIncoming = MutableStateFlow<RoomId?>(null)

    /**
     * The room of the newest loaded message the other person sent (not yours, not the bridge's), or null before one has
     * loaded. Sending on another network warns first (messages impl's `OmniaSendViaState.warning`).
     */
    val latestIncomingRoom: StateFlow<RoomId?> = latestIncoming

    /** The room new messages are sent to. */
    val sendRoomId: StateFlow<RoomId> = combine(chosenSendRoom, latestMessageRoom) { chosen, latest -> chosen ?: latest }
        .stateIn(coroutineScope, SharingStarted.Eagerly, main.roomId)

    // Which room each loaded message (by event or transaction id) is in.
    @Volatile
    private var owners: Map<String, Member> = emptyMap()

    @Volatile
    private var loadedItems: List<MemberItems> = emptyList()

    fun addMember(member: Member) {
        members.update { current -> if (current.any { it.roomId == member.roomId }) current else current + member }
    }

    fun selectSendRoom(roomId: RoomId) {
        chosenSendRoom.value = roomId
    }

    override val timelineItems: Flow<List<MatrixTimelineItem>> = members.flatMapLatest { members ->
        combine(
            members.map { member ->
                val items = if (member == main) member.timeline.timelineItems else member.timeline.timelineItems.onStart { emit(emptyList()) }
                combine(items, member.timeline.backwardPaginationStatus) { memberItems, status ->
                    MemberItems(member, memberItems, status.hasMoreToLoad)
                }
            }
        ) { it.toList() }
    }.combine(OmniaMessageVisibility.showDeletedAndHidden) { all, showHidden ->
        loadedItems = all
        owners = buildMap {
            all.forEach { memberItems ->
                memberItems.items.filterIsInstance<MatrixTimelineItem.Event>().forEach { item ->
                    item.eventId?.let { put(it.value, memberItems.member) }
                    item.transactionId?.let { put(it.value, memberItems.member) }
                }
            }
        }
        all.latestMessageRoom()?.let { latestMessageRoom.value = it }
        all.latestIncomingRoom()?.let { latestIncoming.value = it }
        mergeTimelineItems(all.first(), all.drop(1), now, showHidden)
    }

    override val backwardPaginationStatus: StateFlow<Timeline.PaginationStatus> = members.flatMapLatest { members ->
        combine(members.map { it.timeline.backwardPaginationStatus }) { statuses ->
            Timeline.PaginationStatus(
                isPaginating = statuses.any { it.isPaginating },
                hasMoreToLoad = statuses.any { it.hasMoreToLoad },
            )
        }
    }.stateIn(coroutineScope, SharingStarted.Eagerly, main.timeline.backwardPaginationStatus.value)

    override suspend fun paginate(direction: Timeline.PaginationDirection): Result<Boolean> {
        if (direction == Timeline.PaginationDirection.FORWARDS) return main.timeline.paginate(direction)
        val results = coroutineScope {
            members.value
                .filter { it.timeline.backwardPaginationStatus.value.canPaginate }
                .map { async { it.timeline.paginate(direction) } }
                .awaitAll()
        }
        results.firstOrNull { it.isFailure }?.let { return it }
        return Result.success(members.value.none { it.timeline.backwardPaginationStatus.value.hasMoreToLoad })
    }

    /** The network of the room a loaded message is in, to mark each message of the merged chat with it. */
    fun networkOf(id: EventOrTransactionId): OmniaNetwork? = ownerOf(id).network

    /** The room a loaded message is in. */
    fun roomOf(id: EventOrTransactionId): RoomId = ownerOf(id).roomId

    private fun ownerOf(id: String?): Member = id?.let { owners[it] } ?: main
    private fun ownerOf(eventId: EventId): Member = ownerOf(eventId.value)
    private fun ownerOf(id: EventOrTransactionId): Member = when (id) {
        is EventOrTransactionId.Event -> ownerOf(id.id.value)
        is EventOrTransactionId.Transaction -> ownerOf(id.id.value)
    }

    // Replies go to the room of the message replied to, which also becomes the chosen room, so the conversation
    // carries on on that network; anything else goes to the chosen room.
    private fun sendTimeline(inReplyTo: EventId? = null): Timeline {
        if (inReplyTo != null) {
            val owner = ownerOf(inReplyTo)
            chosenSendRoom.value = owner.roomId
            return owner.timeline
        }
        // Not sendRoomId, which is updated a moment later: a room chosen just before sending must be used.
        val roomId = chosenSendRoom.value ?: latestMessageRoom.value
        return (members.value.firstOrNull { it.roomId == roomId } ?: main).timeline
    }

    /** Reading a message in one room also reads the other rooms' messages sent before it. */
    override suspend fun sendReadReceipt(eventId: EventId, receiptType: ReceiptType): Result<Unit> {
        val owner = ownerOf(eventId)
        val result = owner.timeline.sendReadReceipt(eventId, receiptType)
        val timestamp = loadedItems.firstNotNullOfOrNull { memberItems ->
            memberItems.items.firstNotNullOfOrNull { (it as? MatrixTimelineItem.Event)?.takeIf { item -> item.eventId == eventId }?.event?.timestamp }
        } ?: return result
        loadedItems.filter { it.member != owner }.forEach { memberItems ->
            // Raw SDK items aren't guaranteed to be in timestamp order (e.g. backfilled history), so pick by max timestamp.
            val latestRead = memberItems.items
                .filterIsInstance<MatrixTimelineItem.Event>()
                .filter { it.eventId != null && it.event.timestamp <= timestamp }
                .maxByOrNull { it.event.timestamp }
                ?.eventId
            latestRead?.let { memberItems.member.timeline.sendReadReceipt(it, receiptType) }
        }
        return result
    }

    override suspend fun markAsRead(receiptType: ReceiptType): Result<Unit> {
        members.value.filter { it != main }.forEach { it.timeline.markAsRead(receiptType) }
        return main.timeline.markAsRead(receiptType)
    }

    override suspend fun sendMessage(
        body: String,
        htmlBody: String?,
        intentionalMentions: List<IntentionalMention>,
        msgType: MsgType,
        asPlainText: Boolean,
    ): Result<Unit> = sendTimeline().sendMessage(body, htmlBody, intentionalMentions, msgType, asPlainText)

    override suspend fun editMessage(
        eventOrTransactionId: EventOrTransactionId,
        body: String,
        htmlBody: String?,
        intentionalMentions: List<IntentionalMention>,
    ): Result<Unit> = ownerOf(eventOrTransactionId).timeline.editMessage(eventOrTransactionId, body, htmlBody, intentionalMentions)

    override suspend fun editCaption(
        eventOrTransactionId: EventOrTransactionId,
        caption: String?,
        formattedCaption: String?,
    ): Result<Unit> = ownerOf(eventOrTransactionId).timeline.editCaption(eventOrTransactionId, caption, formattedCaption)

    override suspend fun replyMessage(
        repliedToEventId: EventId,
        body: String,
        htmlBody: String?,
        intentionalMentions: List<IntentionalMention>,
        fromNotification: Boolean,
        msgType: MsgType,
    ): Result<Unit> = sendTimeline(repliedToEventId).replyMessage(repliedToEventId, body, htmlBody, intentionalMentions, fromNotification, msgType)

    override suspend fun sendImage(
        file: File,
        thumbnailFile: File?,
        imageInfo: ImageInfo,
        caption: String?,
        formattedCaption: String?,
        inReplyToEventId: EventId?,
    ): Result<MediaUploadHandler> = sendTimeline(inReplyToEventId).sendImage(file, thumbnailFile, imageInfo, caption, formattedCaption, inReplyToEventId)

    override suspend fun sendVideo(
        file: File,
        thumbnailFile: File?,
        videoInfo: VideoInfo,
        caption: String?,
        formattedCaption: String?,
        inReplyToEventId: EventId?,
    ): Result<MediaUploadHandler> = sendTimeline(inReplyToEventId).sendVideo(file, thumbnailFile, videoInfo, caption, formattedCaption, inReplyToEventId)

    override suspend fun sendAudio(
        file: File,
        audioInfo: AudioInfo,
        caption: String?,
        formattedCaption: String?,
        inReplyToEventId: EventId?,
    ): Result<MediaUploadHandler> = sendTimeline(inReplyToEventId).sendAudio(file, audioInfo, caption, formattedCaption, inReplyToEventId)

    override suspend fun sendFile(
        file: File,
        fileInfo: FileInfo,
        caption: String?,
        formattedCaption: String?,
        inReplyToEventId: EventId?,
    ): Result<MediaUploadHandler> = sendTimeline(inReplyToEventId).sendFile(file, fileInfo, caption, formattedCaption, inReplyToEventId)

    override suspend fun sendLocation(
        body: String,
        geoUri: String,
        description: String?,
        zoomLevel: Int?,
        assetType: AssetType?,
        inReplyToEventId: EventId?,
    ): Result<Unit> = sendTimeline(inReplyToEventId).sendLocation(body, geoUri, description, zoomLevel, assetType, inReplyToEventId)

    override suspend fun sendVoiceMessage(
        file: File,
        audioInfo: AudioInfo,
        waveform: List<Float>,
        inReplyToEventId: EventId?,
    ): Result<MediaUploadHandler> = sendTimeline(inReplyToEventId).sendVoiceMessage(file, audioInfo, waveform, inReplyToEventId)

    override suspend fun sendGallery(
        items: List<GalleryItemInfo>,
        caption: String?,
        formattedCaption: String?,
        inReplyToEventId: EventId?,
    ): Result<MediaUploadHandler> = sendTimeline(inReplyToEventId).sendGallery(items, caption, formattedCaption, inReplyToEventId)

    override suspend fun redactEvent(eventOrTransactionId: EventOrTransactionId, reason: String?): Result<Unit> =
        ownerOf(eventOrTransactionId).timeline.redactEvent(eventOrTransactionId, reason)

    override suspend fun toggleReaction(emoji: String, eventOrTransactionId: EventOrTransactionId): Result<Boolean> =
        ownerOf(eventOrTransactionId).timeline.toggleReaction(emoji, eventOrTransactionId)

    override suspend fun forwardEvents(eventIds: List<EventId>, roomIds: List<RoomId>): Result<Unit> {
        return eventIds.groupBy { ownerOf(it) }
            .map { (owner, ids) -> owner.timeline.forwardEvents(ids, roomIds) }
            .firstOrNull { it.isFailure } ?: Result.success(Unit)
    }

    override suspend fun createPoll(
        question: String,
        answers: List<String>,
        maxSelections: Int,
        pollKind: PollKind,
    ): Result<Unit> = sendTimeline().createPoll(question, answers, maxSelections, pollKind)

    override suspend fun editPoll(
        pollStartId: EventId,
        question: String,
        answers: List<String>,
        maxSelections: Int,
        pollKind: PollKind,
    ): Result<Unit> = ownerOf(pollStartId).timeline.editPoll(pollStartId, question, answers, maxSelections, pollKind)

    override suspend fun sendPollResponse(pollStartId: EventId, answers: List<String>): Result<Unit> =
        ownerOf(pollStartId).timeline.sendPollResponse(pollStartId, answers)

    override suspend fun endPoll(pollStartId: EventId, text: String): Result<Unit> =
        ownerOf(pollStartId).timeline.endPoll(pollStartId, text)

    /** A reply's original is in the same room as the reply, but only the original's id is known here, so try each room. */
    override suspend fun loadReplyDetails(eventId: EventId): InReplyTo {
        owners[eventId.value]?.let { return it.timeline.loadReplyDetails(eventId) }
        var result: InReplyTo = InReplyTo.NotLoaded(eventId)
        for (member in members.value) {
            result = member.timeline.loadReplyDetails(eventId)
            if (result is InReplyTo.Ready) return result
        }
        return result
    }

    override suspend fun isEventLoaded(eventId: EventId): Boolean = members.value.any { it.timeline.isEventLoaded(eventId) }

    override suspend fun pinEvent(eventId: EventId): Result<Boolean> = ownerOf(eventId).timeline.pinEvent(eventId)

    override suspend fun unpinEvent(eventId: EventId): Result<Boolean> = ownerOf(eventId).timeline.unpinEvent(eventId)

    override suspend fun retrySend(eventOrTransactionId: EventOrTransactionId, sendTarget: SendTarget): Result<Boolean> =
        ownerOf(eventOrTransactionId).timeline.retrySend(eventOrTransactionId, sendTarget)

    override suspend fun abortSend(eventOrTransactionId: EventOrTransactionId, sendTarget: SendTarget): Result<Boolean> =
        ownerOf(eventOrTransactionId).timeline.abortSend(eventOrTransactionId, sendTarget)

    /** Live timelines are owned by their [io.element.android.libraries.matrix.api.room.JoinedRoom]s; derived ones pass [onClose]. */
    override fun close() = onClose()
}

/** One member room's loaded timeline items. */
internal data class MemberItems(
    val member: MergedTimeline.Member,
    val items: List<MatrixTimelineItem>,
    val hasMoreToLoad: Boolean,
)

private fun List<MemberItems>.latestMessageRoom(): RoomId? {
    val realMessage = flatMap { memberItems ->
        memberItems.items.filterIsInstance<MatrixTimelineItem.Event>()
            .filter { it.event.isRealMessage() }
            .map { memberItems.member.roomId to it.event.timestamp }
    }.maxByOrNull { it.second }?.first
    return realMessage ?: flatMap { memberItems ->
        memberItems.items.filterIsInstance<MatrixTimelineItem.Event>().map { memberItems.member.roomId to it.event.timestamp }
    }.maxByOrNull { it.second }?.first
}

private fun EventTimelineItem.isRealMessage(): Boolean {
    return (content is MessageContent || content is StickerContent) &&
        !OmniaNetwork.isBridgeBot(sender) &&
        !isBridgeNoise(sender, content, eventId)
}

private fun List<MemberItems>.latestIncomingRoom(): RoomId? {
    return flatMap { memberItems ->
        memberItems.items.filterIsInstance<MatrixTimelineItem.Event>()
            .filter { it.event.isIncomingMessage() }
            .map { memberItems.member.roomId to it.event.timestamp }
    }.maxByOrNull { it.second }?.first
}

private fun EventTimelineItem.isIncomingMessage(): Boolean {
    return !isOwn &&
        (content is MessageContent || content is StickerContent) &&
        !OmniaNetwork.isBridgeBot(sender) &&
        !isBridgeNoise(sender, content, eventId)
}

/**
 * Interleaves the [others]' messages into [main]'s timeline, sorted by when they were sent, with [main]'s other items
 * (read marker, indicators…) kept.
 *
 * A room with more history to load could still have messages older than its oldest loaded one, so messages before
 * that are held back until it has loaded more; otherwise they would show without the messages around them.
 */
internal fun mergeTimelineItems(main: MemberItems, others: List<MemberItems>, now: () -> Long, showHidden: Boolean = false): List<MatrixTimelineItem> {
    if (others.isEmpty()) return main.items
    val all = listOf(main) + others
    val cutoff = all
        .filter { it.hasMoreToLoad }
        .mapNotNull { memberItems -> memberItems.items.firstNotNullOfOrNull { (it as? MatrixTimelineItem.Event)?.event?.timestamp } }
        .maxOrNull()
    fun MatrixTimelineItem.Event.isShown() = cutoff == null || event.timestamp >= cutoff || event.localSendState.isUnsent()

    val firstEvent = main.items.indexOfFirst { it is MatrixTimelineItem.Event }
    val lastEvent = main.items.indexOfLast { it is MatrixTimelineItem.Event }
    val head: List<MatrixTimelineItem>
    val middle: List<MatrixTimelineItem>
    val tail: List<MatrixTimelineItem>
    if (firstEvent == -1) {
        head = main.items.filterNot { it.isTailItem() }
        middle = emptyList()
        tail = main.items.filter { it.isTailItem() }
    } else {
        head = main.items.subList(0, firstEvent)
        middle = main.items.subList(firstEvent, lastEvent + 1)
        tail = main.items.subList(lastEvent + 1, main.items.size)
    }

    // While any room has more to load, keep a loading indicator at the top, so scrolling up loads it.
    val hasMoreToLoad = all.any { it.hasMoreToLoad }
    val hasLoadingIndicator = head.any { it.isBackwardLoadingIndicator() }
    val mergedHead = when {
        hasMoreToLoad && !hasLoadingIndicator -> listOf(
            MatrixTimelineItem.Virtual(
                uniqueId = UniqueId("BackwardLoadingIndicator"),
                virtual = VirtualTimelineItem.LoadingIndicator(Timeline.PaginationDirection.BACKWARDS, now()),
            )
        ) + head.filterNot { it is MatrixTimelineItem.Virtual && it.virtual is VirtualTimelineItem.RoomBeginning }
        else -> head
    }

    val merged = buildList {
        addAll(mergedHead)
        middle.forEach { item -> if (item !is MatrixTimelineItem.Event || item.isShown()) add(item) }
        others.forEach { memberItems ->
            memberItems.items.forEach { item ->
                if (item is MatrixTimelineItem.Event && item.isShown()) {
                    // Each room numbers its items itself, so make the ids unique across rooms.
                    add(item.copy(uniqueId = UniqueId("${memberItems.member.roomId.value}/${item.uniqueId.value}")))
                }
            }
        }
        addAll(tail)
    }
    return merged.arrangedForOmnia(showHidden = showHidden)
}

private fun LocalEventSendState?.isUnsent() = this != null && this !is LocalEventSendState.Sent

private fun MatrixTimelineItem.isBackwardLoadingIndicator(): Boolean {
    val virtual = (this as? MatrixTimelineItem.Virtual)?.virtual
    return virtual is VirtualTimelineItem.LoadingIndicator && virtual.direction == Timeline.PaginationDirection.BACKWARDS
}

private fun MatrixTimelineItem.isTailItem(): Boolean {
    val virtual = (this as? MatrixTimelineItem.Virtual)?.virtual ?: return false
    return virtual is VirtualTimelineItem.TypingNotification ||
        virtual is VirtualTimelineItem.LastForwardIndicator ||
        (virtual is VirtualTimelineItem.LoadingIndicator && virtual.direction == Timeline.PaginationDirection.FORWARDS)
}
