/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.element.android.libraries.core.coroutine.CoroutineDispatchers
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.di.annotations.SessionCoroutineScope
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.sessionstorage.api.SessionStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import timber.log.Timber
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap

/**
 * Omnia: rooms the local SDK store still lists as joined that the user is no longer in on the server.
 *
 * A room removed on the server side (purged, or the user removed by an admin) sends no leave through sync, so the
 * SDK keeps it as joined forever. The server's room map ([OmniaRoomIndex]) lists every room the user is actually in,
 * so any joined room missing from a loaded map is checked once per session via its `m.room.member` state event; rooms
 * the server says the user isn't in are left out of the chat list and search (parity with omnia-windows `gone_rooms`).
 */
interface OmniaGoneRooms {
    val gone: StateFlow<Set<RoomId>>

    /** Queues any rooms in [roomIds] missing from [roomMap] for a server membership check (no-op while [roomMap] is empty). */
    fun askAbout(roomIds: Collection<RoomId>, roomMap: Map<RoomId, OmniaRoomFacts>)

    object None : OmniaGoneRooms {
        override val gone: StateFlow<Set<RoomId>> = MutableStateFlow(emptySet())
        override fun askAbout(roomIds: Collection<RoomId>, roomMap: Map<RoomId, OmniaRoomFacts>) = Unit
    }
}

/** What the server says about the user's membership in a room. */
internal enum class OmniaRoomMembership {
    In,
    NotIn,
    Unknown,
}

@SingleIn(SessionScope::class)
@ContributesBinding(SessionScope::class)
class DefaultOmniaGoneRooms internal constructor(
    @SessionCoroutineScope
    sessionCoroutineScope: CoroutineScope,
    coroutineDispatchers: CoroutineDispatchers,
    private val checkMembership: suspend (RoomId) -> OmniaRoomMembership,
) : OmniaGoneRooms {
    @Inject
    constructor(
        client: MatrixClient,
        sessionStore: SessionStore,
        @SessionCoroutineScope
        sessionCoroutineScope: CoroutineScope,
        coroutineDispatchers: CoroutineDispatchers,
    ) : this(
        sessionCoroutineScope = sessionCoroutineScope,
        coroutineDispatchers = coroutineDispatchers,
        checkMembership = { roomId -> fetchMembership(client, sessionStore, roomId) },
    )

    private val _gone = MutableStateFlow<Set<RoomId>>(emptySet())
    override val gone: StateFlow<Set<RoomId>> = _gone

    private val asked = ConcurrentHashMap.newKeySet<RoomId>()
    private val queue = Channel<RoomId>(Channel.UNLIMITED)

    init {
        sessionCoroutineScope.launch(coroutineDispatchers.io) {
            for (roomId in queue) {
                val membership = runCatching { checkMembership(roomId) }
                    .onFailure { Timber.w(it, "Couldn't ask whether the user is still in %s", roomId) }
                    .getOrDefault(OmniaRoomMembership.Unknown)
                if (membership == OmniaRoomMembership.NotIn) {
                    Timber.i("Not in %s any more (the server says so): left out of the chat list", roomId)
                    _gone.update { it + roomId }
                }
            }
        }
    }

    override fun askAbout(roomIds: Collection<RoomId>, roomMap: Map<RoomId, OmniaRoomFacts>) {
        if (roomMap.isEmpty()) return
        // If a previously gone room shows back up in the server's room map (e.g. user re-joined), unhide it.
        val currentGone = _gone.value
        if (currentGone.isNotEmpty()) {
            val rejoined = currentGone.filter { it in roomMap }
            if (rejoined.isNotEmpty()) {
                rejoined.forEach { asked.remove(it) }
                _gone.update { it - rejoined.toSet() }
            }
        }
        for (roomId in roomIds) {
            if (roomId !in roomMap && asked.add(roomId)) {
                queue.trySend(roomId)
            }
        }
    }

    internal companion object {
        private suspend fun fetchMembership(
            client: MatrixClient,
            sessionStore: SessionStore,
            roomId: RoomId,
        ): OmniaRoomMembership {
            val session = sessionStore.getSession(client.sessionId.value) ?: return OmniaRoomMembership.Unknown
            val path = "/_matrix/client/v3/rooms/${roomId.value.urlEncoded()}/state/m.room.member/${client.sessionId.value.urlEncoded()}"
            val response = OmniaHomeserverApi.request(session, "GET", path)
            return membershipFromResponse(response.code, response.body)
        }

        internal fun membershipFromResponse(code: Int, body: JsonObject?): OmniaRoomMembership = when {
            code == 403 -> OmniaRoomMembership.NotIn
            code in 200..299 -> membershipOf(body)
            else -> OmniaRoomMembership.Unknown
        }

        internal fun membershipOf(content: JsonObject?): OmniaRoomMembership {
            if (content == null) return OmniaRoomMembership.Unknown
            val membership = content["membership"]?.jsonPrimitive?.contentOrNull
                ?: runCatching { content["content"]?.jsonObject?.get("membership")?.jsonPrimitive?.contentOrNull }.getOrNull()
            return when (membership) {
                "join" -> OmniaRoomMembership.In
                null -> OmniaRoomMembership.Unknown
                else -> OmniaRoomMembership.NotIn
            }
        }

        private fun String.urlEncoded(): String = URLEncoder.encode(this, "UTF-8").replace("+", "%20")
    }
}
