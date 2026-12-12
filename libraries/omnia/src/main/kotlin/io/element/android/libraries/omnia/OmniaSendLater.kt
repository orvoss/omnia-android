/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

/**
 * A message to send to [roomId] at [at] (ms since the epoch), as a reply to [replyTo] if set. Markdown in [body] is
 * formatted when the phone sends it. [delayId] is set when the server holds it instead (a Synapse delayed event).
 * [transactionId] is set once the phone has handed it to the SDK's send queue (its local echo's transaction, or
 * [OMNIA_UNKNOWN_TRANSACTION]): from then on it's only waited for, never sent again, so a retry can't send it twice.
 */
data class OmniaScheduledMessage(
    val id: String,
    val sessionId: String,
    val roomId: String,
    val body: String,
    val at: Long,
    val replyTo: String? = null,
    val delayId: String? = null,
    val transactionId: String? = null,
)

/** [OmniaScheduledMessage.transactionId] of a message handed to the SDK whose local echo wasn't seen: found by its body. */
const val OMNIA_UNKNOWN_TRANSACTION = "?"

/**
 * Send later: messages sent at a set time. In an unencrypted chat the server holds the message and sends it when it's
 * due, phone on or off (Synapse's delayed events, MSC4140). In an end-to-end encrypted chat it can't (the message would
 * have to be encrypted up front, which the SDK can't do yet), so the phone sends it when it's due, once it has a
 * connection. Implemented with WorkManager in `libraries/push/impl`.
 */
interface OmniaMessageScheduler {
    /** Messages waiting to be sent, soonest first. */
    val scheduled: StateFlow<List<OmniaScheduledMessage>>

    fun schedule(sessionId: SessionId, roomId: RoomId, body: String, at: Long, replyTo: EventId? = null)

    fun cancel(id: String)

    /**
     * Brings in the server's list for [sessionId]: messages the server holds (scheduled from any device) are added, and
     * those it no longer holds (sent, or cancelled on another device) are dropped.
     */
    suspend fun refresh(sessionId: SessionId) = Unit
}

/**
 * The server's held messages in a `GET /delayed_events` answer (MSC4140): plain messages only, due at their start
 * (`running_since`) plus their delay.
 */
fun parseServerScheduled(answer: JsonObject, sessionId: String): List<OmniaScheduledMessage>? {
    val events = answer["delayed_events"] as? JsonArray ?: return null
    return events.mapNotNull { element ->
        runCatching {
            val event = element.jsonObject
            if (event["type"]?.jsonPrimitive?.contentOrNull != "m.room.message") return@runCatching null
            val content = event["content"]?.jsonObject ?: return@runCatching null
            val delayId = event["delay_id"]?.jsonPrimitive?.contentOrNull ?: return@runCatching null
            val start = (event["running_since"] ?: event["delayed_since_ts"])?.jsonPrimitive?.longOrNull ?: return@runCatching null
            val delay = (event["delay"] ?: event["delay_ms"])?.jsonPrimitive?.longOrNull ?: return@runCatching null
            OmniaScheduledMessage(
                id = SERVER_SCHEDULED_PREFIX + delayId,
                sessionId = sessionId,
                roomId = event["room_id"]?.jsonPrimitive?.contentOrNull ?: return@runCatching null,
                body = content["body"]?.jsonPrimitive?.contentOrNull ?: return@runCatching null,
                at = start + delay,
                replyTo = (content["m.relates_to"] as? JsonObject)?.get("m.in_reply_to")?.jsonObject
                    ?.get("event_id")?.jsonPrimitive?.contentOrNull,
                delayId = delayId,
            )
        }.getOrNull()
    }
}

/**
 * [local] with [sessionId]'s server-held messages made to match [server]: ones the server no longer holds go, ones only
 * the server knows (scheduled on another device) come in. The phone's own (encrypted chats, or still being handed over)
 * and other sessions' stay.
 */
fun mergeServerScheduled(local: List<OmniaScheduledMessage>, sessionId: String, server: List<OmniaScheduledMessage>): List<OmniaScheduledMessage> {
    val serverIds = server.mapNotNull { it.delayId }.toSet()
    val kept = local.filter { it.sessionId != sessionId || it.delayId == null || it.delayId in serverIds }
    val known = kept.mapNotNull { it.delayId }.toSet()
    return (kept + server.filter { it.delayId !in known }).sortedBy { it.at }
}

/** The ID given to a message first seen on the server. */
const val SERVER_SCHEDULED_PREFIX = "server-"

/** No messages scheduled: for tests and previews. */
object NoOmniaMessageScheduler : OmniaMessageScheduler {
    override val scheduled: StateFlow<List<OmniaScheduledMessage>> = MutableStateFlow(emptyList())

    override fun schedule(sessionId: SessionId, roomId: RoomId, body: String, at: Long, replyTo: EventId?) = Unit

    override fun cancel(id: String) = Unit
}
