/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.push.impl.omnia

import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.TransactionId
import io.element.android.libraries.matrix.api.room.JoinedRoom
import io.element.android.libraries.matrix.api.timeline.MatrixTimelineItem
import io.element.android.libraries.matrix.api.timeline.Timeline
import io.element.android.libraries.matrix.api.timeline.item.SendTarget
import io.element.android.libraries.matrix.api.timeline.item.event.EventOrTransactionId
import io.element.android.libraries.matrix.api.timeline.item.event.EventTimelineItem
import io.element.android.libraries.matrix.api.timeline.item.event.LocalEventSendState
import io.element.android.libraries.matrix.api.timeline.item.event.MessageContent
import io.element.android.libraries.omnia.OMNIA_UNKNOWN_TRANSACTION
import io.element.android.libraries.omnia.OmniaScheduledMessage
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** What became of a scheduled message the phone sends ([OmniaScheduledSend]). */
internal enum class OmniaSendOutcome {
    /** Sent, or its local echo was removed from the chat (by the user): done, it can leave the list. */
    Sent,

    /** In the SDK's send queue, which couldn't send it (it was asked to try again): kept, to wait for again later. */
    Failed,

    /** In the SDK's send queue, not sent yet: kept, to wait for again later. */
    Waiting,

    /** Couldn't be handed to the SDK, so nothing was queued: kept, and safe to send again later. */
    NotQueued,
}

/**
 * Sends one scheduled message from the phone, through the SDK's send queue like the composer: [Timeline.sendMessage]
 * with no HTML body, so the SDK formats its Markdown (`messageEventContentFromMarkdown`), as for a message typed in a
 * chat. Once handed over the queue owns it (kept across restarts), so a later attempt only waits for that local echo
 * ([OmniaScheduledMessage.transactionId]) and never sends it again: a failure or a slow network can't lose the message,
 * nor send it twice.
 */
internal class OmniaScheduledSend(
    private val loadWait: Duration = 10.seconds,
    private val echoWait: Duration = 30.seconds,
    private val sendWait: Duration = 5.minutes,
) {
    /**
     * Sends [message] in [room] (or waits for it, if it was handed over before), calling [onQueued] with its
     * transaction once the SDK has queued it, to be stored before anything else can go wrong.
     */
    suspend fun send(room: JoinedRoom, message: OmniaScheduledMessage, onQueued: (String) -> Unit): OmniaSendOutcome {
        val timeline = room.liveTimeline
        val transactionId = message.transactionId ?: run {
            val before = withTimeoutOrNull(loadWait) { timeline.timelineItems.first() }.orEmpty().localEchoIds()
            val replyTo = message.replyTo?.let { runCatching { EventId(it) }.getOrNull() }
            val queued = if (replyTo != null) {
                timeline.replyMessage(repliedToEventId = replyTo, body = message.body, htmlBody = null, intentionalMentions = emptyList())
            } else {
                timeline.sendMessage(body = message.body, htmlBody = null, intentionalMentions = emptyList())
            }
            if (queued.isFailure) {
                Timber.w(queued.exceptionOrNull(), "Could not hand a scheduled message to the send queue")
                return OmniaSendOutcome.NotQueued
            }
            val echo = withTimeoutOrNull(echoWait) {
                timeline.timelineItems.mapNotNull { items -> items.newLocalEcho(before, message.body) }.first()
            }
            (echo?.transactionId?.value ?: OMNIA_UNKNOWN_TRANSACTION).also(onQueued)
        }
        return awaitSent(room, transactionId, message.body)
    }

    private suspend fun awaitSent(room: JoinedRoom, transactionId: String, body: String): OmniaSendOutcome {
        val timeline = room.liveTimeline
        val find = { items: List<MatrixTimelineItem> -> items.echoOf(transactionId, body) }
        // A queued message's local echo is in the live timeline until the server's copy replaces it: not there once the
        // timeline has loaded, it was sent (or removed from the chat).
        withTimeoutOrNull(echoWait) { timeline.timelineItems.mapNotNull(find).first() } ?: return OmniaSendOutcome.Sent
        var lastState: LocalEventSendState? = null
        var askedToRetry = false
        val sent = withTimeoutOrNull(sendWait) {
            timeline.timelineItems.first { items ->
                val echo = find(items) ?: return@first true
                lastState = echo.localSendState
                if (echo.isSent()) return@first true
                if (echo.localSendState is LocalEventSendState.Failed && !askedToRetry) {
                    askedToRetry = true
                    retry(room, echo)
                }
                false
            }
        }
        return when {
            sent != null -> OmniaSendOutcome.Sent
            lastState is LocalEventSendState.Failed -> OmniaSendOutcome.Failed
            else -> OmniaSendOutcome.Waiting
        }
    }

    /** Puts a failed local echo back in the send queue, which a failure can turn off for the room. */
    private suspend fun retry(room: JoinedRoom, echo: EventTimelineItem) {
        val id = echo.transactionId ?: return
        Timber.w("A scheduled message failed to send (${echo.localSendState?.javaClass?.simpleName}); trying again")
        runCatching { room.setSendQueueEnabled(true) }.onFailure { Timber.w(it, "Could not turn the send queue back on") }
        room.liveTimeline.retrySend(EventOrTransactionId.Transaction(id), SendTarget.Event)
            .onFailure { Timber.w(it, "Could not retry a scheduled message") }
    }
}

private fun List<MatrixTimelineItem>.events(): List<EventTimelineItem> = mapNotNull { (it as? MatrixTimelineItem.Event)?.event }

private fun EventTimelineItem.isLocalEcho(): Boolean = transactionId != null && !isRemote

private fun EventTimelineItem.bodyIs(body: String): Boolean = (content as? MessageContent)?.body == body

/** Sent: the SDK says so, or the item is the server's copy. */
private fun EventTimelineItem.isSent(): Boolean = localSendState is LocalEventSendState.Sent || (localSendState == null && isRemote)

private fun List<MatrixTimelineItem>.localEchoIds(): Set<TransactionId> = events().filter { it.isLocalEcho() }.mapNotNullTo(HashSet()) { it.transactionId }

/** The local echo the send just made: new since [before], with [body] if one has it. */
internal fun List<MatrixTimelineItem>.newLocalEcho(before: Set<TransactionId>, body: String): EventTimelineItem? {
    val new = events().filter { it.isLocalEcho() && it.transactionId !in before }
    return new.lastOrNull { it.bodyIs(body) } ?: new.lastOrNull()
}

/** The item of the message handed over as [transactionId] (by [body] among local echoes when its transaction isn't known). */
internal fun List<MatrixTimelineItem>.echoOf(transactionId: String, body: String): EventTimelineItem? {
    val events = events()
    return if (transactionId == OMNIA_UNKNOWN_TRANSACTION) {
        events.lastOrNull { it.isLocalEcho() && it.bodyIs(body) }
    } else {
        events.lastOrNull { it.transactionId?.value == transactionId }
    }
}
