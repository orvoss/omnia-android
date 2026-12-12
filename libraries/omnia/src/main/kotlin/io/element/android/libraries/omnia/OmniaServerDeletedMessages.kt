/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import io.element.android.libraries.core.coroutine.CoroutineDispatchers
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.di.annotations.SessionCoroutineScope
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.sessionstorage.api.SessionStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.jsonObject
import timber.log.Timber
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap

/**
 * Omnia: deleted messages read back from omnia's server. Synapse keeps a deleted message's content (omnia-server's
 * `redaction_retention_period: null`) and lets a server admin read it (MSC2815), so a message deleted before this phone
 * saw it, or deleted in a chat it never opened, can still be shown. Messages in end-to-end encrypted chats come back
 * encrypted, so for those only the phone's own copies ([OmniaKeptMessages]) work.
 */
interface OmniaServerDeletedMessages {
    /** Changes when a deleted message's content arrives and is kept, so the chat redraws it. */
    val changes: StateFlow<Int>

    /** Asks the server, in the background, for [eventId] in [roomId] (once per event), keeping what it answers. */
    fun request(roomId: RoomId, eventId: EventId)

    object None : OmniaServerDeletedMessages {
        override val changes: StateFlow<Int> = MutableStateFlow(0)
        override fun request(roomId: RoomId, eventId: EventId) = Unit
    }
}

@SingleIn(SessionScope::class)
@ContributesBinding(SessionScope::class)
class DefaultOmniaServerDeletedMessages(
    private val client: MatrixClient,
    private val sessionStore: SessionStore,
    private val keptMessages: OmniaKeptMessages,
    @SessionCoroutineScope
    sessionCoroutineScope: CoroutineScope,
    coroutineDispatchers: CoroutineDispatchers,
) : OmniaServerDeletedMessages {
    private val _changes = MutableStateFlow(0)
    override val changes: StateFlow<Int> = _changes

    private val requested = ConcurrentHashMap.newKeySet<EventId>()
    private val forbiddenRooms = ConcurrentHashMap.newKeySet<RoomId>()
    private val queue = Channel<Pair<RoomId, EventId>>(Channel.UNLIMITED)

    init {
        sessionCoroutineScope.launch(coroutineDispatchers.io) {
            for ((roomId, eventId) in queue) {
                if (roomId in forbiddenRooms) continue
                runCatching { fetch(roomId, eventId) }
                    .onFailure {
                        // Allow retry later when connectivity returns instead of permanently dropping the event.
                        requested.remove(eventId)
                        Timber.w(it, "Could not read deleted message %s from the server", eventId)
                    }
            }
        }
    }

    override fun request(roomId: RoomId, eventId: EventId) {
        if (roomId !in forbiddenRooms && requested.add(eventId)) queue.trySend(roomId to eventId)
    }

    private suspend fun fetch(roomId: RoomId, eventId: EventId) {
        if (keptMessages.kept(eventId) != null) return
        val session = sessionStore.getSession(client.sessionId.value)
        if (session == null) {
            requested.remove(eventId)
            return
        }
        val path = "/_matrix/client/v3/rooms/${roomId.value.urlEncoded()}/event/${eventId.value.urlEncoded()}" +
            "?fi.mau.msc2815.include_unredacted_content=true"
        val response = OmniaHomeserverApi.request(session, "GET", path)
        when {
            // Room-level 403 shouldn't permanently disable deleted-message recovery for all other rooms.
            response.code == 403 -> forbiddenRooms.add(roomId)
            response.code == 0 || response.code == 429 || response.code >= 500 -> requested.remove(eventId)
            response.isSuccess -> {
                val event = response.body ?: return
                if (event["type"]?.toString()?.trim('"') != "m.room.message") return
                val content = runCatching { event["content"]?.jsonObject }.getOrNull() ?: return
                val type = OmniaMatrixContent.messageType(content) ?: return
                // Kept from now (not from when it was sent), so an old message read back now isn't dropped at once.
                keptMessages.keep(eventId, System.currentTimeMillis(), type, fetchMedia = false)
                _changes.update { it + 1 }
            }
        }
    }
}

private fun String.urlEncoded(): String = URLEncoder.encode(this, "UTF-8").replace("+", "%20")
