/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.push.impl.omnia

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.TransactionId
import io.element.android.libraries.matrix.api.core.UniqueId
import io.element.android.libraries.matrix.api.timeline.MatrixTimelineItem
import io.element.android.libraries.matrix.api.timeline.item.event.EventOrTransactionId
import io.element.android.libraries.matrix.api.timeline.item.event.LocalEventSendState
import io.element.android.libraries.matrix.test.room.FakeJoinedRoom
import io.element.android.libraries.matrix.test.timeline.FakeTimeline
import io.element.android.libraries.matrix.test.timeline.aMessageContent
import io.element.android.libraries.matrix.test.timeline.anEventTimelineItem
import io.element.android.libraries.omnia.OMNIA_UNKNOWN_TRANSACTION
import io.element.android.libraries.omnia.OmniaScheduledMessage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Test

class OmniaScheduledSendTest {
    private val body = "**Happy** birthday"
    private val message = OmniaScheduledMessage(id = "1", sessionId = "@me:example.com", roomId = "!a:example.com", body = body, at = 0)
    private val transaction = TransactionId("txn-1")

    private fun echo(state: LocalEventSendState?, transactionId: TransactionId? = transaction, text: String = body, isRemote: Boolean = false) =
        MatrixTimelineItem.Event(
            UniqueId(transactionId?.value ?: "remote"),
            anEventTimelineItem(
                eventId = EventId("\$sent"),
                transactionId = transactionId,
                isOwn = true,
                isRemote = isRemote,
                localSendState = state,
                content = aMessageContent(body = text),
            ),
        )

    private class Sends(val items: MutableStateFlow<List<MatrixTimelineItem>> = MutableStateFlow(emptyList())) {
        val sent = mutableListOf<Pair<String, String?>>()
        val replies = mutableListOf<EventId?>()
        val retried = mutableListOf<EventOrTransactionId>()
        val queueEnabled = mutableListOf<Boolean>()
        var onSend: () -> Result<Unit> = { Result.success(Unit) }

        val room = FakeJoinedRoom(
            liveTimeline = FakeTimeline(
                timelineItems = items,
                retrySendResult = {
                    retried += it
                    Result.success(true)
                },
            ).apply {
                sendMessageLambda = { body, htmlBody, _, _, _ ->
                    sent += body to htmlBody
                    onSend()
                }
                replyMessageLambda = { replyTo, body, htmlBody, _, _, _ ->
                    replies += replyTo
                    sent += body to htmlBody
                    onSend()
                }
            },
            setSendQueueEnabledResult = { queueEnabled += it },
        )
    }

    @Test
    fun `a message is sent once, with its Markdown left for the SDK to format, and leaves the list when sent`() = runTest {
        val sends = Sends()
        sends.onSend = {
            sends.items.value = listOf(echo(LocalEventSendState.Sending.Event))
            Result.success(Unit)
        }
        val queued = mutableListOf<String>()
        val outcome = OmniaScheduledSend().send(sends.room, message) { id ->
            queued += id
            // Sent once it's queued.
            sends.items.value = listOf(echo(LocalEventSendState.Sent(EventId("\$sent"))))
        }
        assertThat(outcome).isEqualTo(OmniaSendOutcome.Sent)
        // No HTML body: the SDK renders the Markdown (messageEventContentFromMarkdown), as for the composer.
        assertThat(sends.sent).containsExactly(body to null)
        assertThat(queued).containsExactly(transaction.value)
    }

    @Test
    fun `a reply is sent as a reply`() = runTest {
        val sends = Sends()
        sends.onSend = {
            sends.items.value = listOf(echo(LocalEventSendState.Sent(EventId("\$sent"))))
            Result.success(Unit)
        }
        val outcome = OmniaScheduledSend().send(sends.room, message.copy(replyTo = "\$original")) {}
        assertThat(outcome).isEqualTo(OmniaSendOutcome.Sent)
        assertThat(sends.replies).containsExactly(EventId("\$original"))
    }

    @Test
    fun `a failed send is retried in the queue and kept, never deleted or sent twice`() = runTest {
        val sends = Sends()
        sends.onSend = {
            sends.items.value = listOf(echo(LocalEventSendState.Failed.Unknown("offline")))
            Result.success(Unit)
        }
        val queued = mutableListOf<String>()
        val outcome = OmniaScheduledSend().send(sends.room, message) { queued += it }
        assertThat(outcome).isEqualTo(OmniaSendOutcome.Failed)
        assertThat(queued).containsExactly(transaction.value)
        assertThat(sends.retried).containsExactly(EventOrTransactionId.Transaction(transaction))
        assertThat(sends.queueEnabled).containsExactly(true)
        assertThat(sends.sent).hasSize(1)
    }

    @Test
    fun `a message still sending after the wait is kept`() = runTest {
        val sends = Sends()
        sends.onSend = {
            sends.items.value = listOf(echo(LocalEventSendState.Sending.Event))
            Result.success(Unit)
        }
        assertThat(OmniaScheduledSend().send(sends.room, message) {}).isEqualTo(OmniaSendOutcome.Waiting)
    }

    @Test
    fun `a message the SDK wouldn't take is not queued`() = runTest {
        val sends = Sends()
        sends.onSend = { Result.failure(Exception("no")) }
        val queued = mutableListOf<String>()
        assertThat(OmniaScheduledSend().send(sends.room, message) { queued += it }).isEqualTo(OmniaSendOutcome.NotQueued)
        assertThat(queued).isEmpty()
    }

    @Test
    fun `a later attempt only waits for the queued one`() = runTest {
        val sends = Sends(MutableStateFlow(listOf(echo(LocalEventSendState.Sending.Event))))
        sends.onSend = { error("must not send again") }
        val handedOver = message.copy(transactionId = transaction.value)
        sends.items.value = listOf(echo(LocalEventSendState.Sent(EventId("\$sent"))))
        assertThat(OmniaScheduledSend().send(sends.room, handedOver) {}).isEqualTo(OmniaSendOutcome.Sent)
        assertThat(sends.sent).isEmpty()
    }

    @Test
    fun `a queued one the server's copy has replaced counts as sent`() = runTest {
        val sends = Sends(MutableStateFlow(listOf(echo(state = null, transactionId = null, isRemote = true))))
        sends.onSend = { error("must not send again") }
        assertThat(OmniaScheduledSend().send(sends.room, message.copy(transactionId = transaction.value)) {}).isEqualTo(OmniaSendOutcome.Sent)
        assertThat(sends.sent).isEmpty()
    }

    @Test
    fun `an echo that didn't show is found again by its text`() = runTest {
        val sends = Sends(MutableStateFlow(listOf(echo(LocalEventSendState.Failed.Unknown("offline")))))
        sends.onSend = { error("must not send again") }
        val outcome = OmniaScheduledSend().send(sends.room, message.copy(transactionId = OMNIA_UNKNOWN_TRANSACTION)) {}
        assertThat(outcome).isEqualTo(OmniaSendOutcome.Failed)
        assertThat(sends.retried).containsExactly(EventOrTransactionId.Transaction(transaction))
    }

    @Test
    fun `the new echo is the one the send made`() {
        val old = TransactionId("old")
        val items = listOf(echo(LocalEventSendState.Sending.Event, transactionId = old), echo(LocalEventSendState.Sending.Event))
        assertThat(items.newLocalEcho(before = setOf(old), body = body)?.transactionId).isEqualTo(transaction)
        assertThat(items.newLocalEcho(before = setOf(old, transaction), body = body)).isNull()
        // Its text may come back changed (formatting): then the only new echo.
        assertThat(items.newLocalEcho(before = setOf(old), body = "other")?.transactionId).isEqualTo(transaction)
    }
}
