/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.home.impl.omnia

import android.content.Context
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import io.element.android.libraries.core.coroutine.CoroutineDispatchers
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.di.annotations.ApplicationContext
import io.element.android.libraries.di.annotations.SessionCoroutineScope
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.omnia.OmniaHomeserverApi
import io.element.android.libraries.sessionstorage.api.SessionStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import timber.log.Timber
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap

/**
 * Omnia: whether the user has ever sent a message in a chat. A chat whose latest message is a verification code leaves
 * the inbox for the Codes list, but not a chat the user has written in: that's a real conversation (owner, 2026-11-09).
 */
interface OmniaChatsSentIn {
    /** Changes when a looked-up answer arrives, so the chat list re-arranges. */
    val changes: StateFlow<Int>

    /**
     * Whether the user has sent a message in [roomId], whose latest event is from [latestEventTime]. Unknown at first
     * (false, and looked up in the background); a "no" is looked up again once a newer event comes.
     */
    fun hasSent(roomId: RoomId, latestEventTime: Long?): Boolean

    object None : OmniaChatsSentIn {
        override val changes: StateFlow<Int> = MutableStateFlow(0)
        override fun hasSent(roomId: RoomId, latestEventTime: Long?) = false
    }
}

/**
 * Asks the homeserver for the user's latest message in the room (`/messages` filtered to the user as sender, so the
 * server searches the whole history). A "yes" is kept for good; a "no" is kept with the time of the chat's latest event
 * then, and asked again when a newer one comes (the user may have written from another device or a bridged app).
 */
@SingleIn(SessionScope::class)
@ContributesBinding(SessionScope::class)
class DefaultOmniaChatsSentIn(
    @ApplicationContext context: Context,
    private val client: MatrixClient,
    private val sessionStore: SessionStore,
    @SessionCoroutineScope
    sessionCoroutineScope: CoroutineScope,
    coroutineDispatchers: CoroutineDispatchers,
) : OmniaChatsSentIn {
    private val preferences = context.getSharedPreferences("omnia_sent_in_${client.sessionId.value.hashCode()}", Context.MODE_PRIVATE)

    // Room id to SENT, or to the latest event's time when the user hadn't sent anything.
    private val answers = ConcurrentHashMap<String, Long>().apply {
        preferences.all.forEach { (roomId, value) -> if (value is Long) put(roomId, value) }
    }

    private val _changes = MutableStateFlow(0)
    override val changes: StateFlow<Int> = _changes

    private val requested = ConcurrentHashMap.newKeySet<String>()
    private val lookUps = Channel<Pair<RoomId, Long>>(Channel.UNLIMITED)

    init {
        sessionCoroutineScope.launch(coroutineDispatchers.io) {
            for ((roomId, latestEventTime) in lookUps) {
                val sent = runCatching { userSentIn(roomId) }
                    .onFailure { Timber.w(it, "Could not find whether the user wrote in $roomId") }
                    .getOrNull()
                if (sent == null) {
                    // Asked again on a later arrangement.
                    requested.remove(roomId.value)
                    continue
                }
                val value = if (sent) SENT else latestEventTime
                answers[roomId.value] = value
                preferences.edit().putLong(roomId.value, value).apply()
                requested.remove(roomId.value)
                if (sent) _changes.update { it + 1 }
            }
        }
    }

    override fun hasSent(roomId: RoomId, latestEventTime: Long?): Boolean {
        val answer = answers[roomId.value]
        if (answer == SENT) return true
        val time = latestEventTime ?: 0L
        if ((answer == null || time > answer) && requested.add(roomId.value)) lookUps.trySend(roomId to time)
        return false
    }

    private suspend fun userSentIn(roomId: RoomId): Boolean? {
        val session = sessionStore.getSession(client.sessionId.value) ?: return null
        val filter = buildJsonObject {
            putJsonArray("senders") { add(client.sessionId.value) }
            putJsonArray("types") { MESSAGE_TYPES.forEach { add(it) } }
            put("lazy_load_members", true)
        }
        val path = "/_matrix/client/v3/rooms/${roomId.value.urlEncoded()}/messages?dir=b&limit=1&filter=${filter.toString().urlEncoded()}"
        val response = OmniaHomeserverApi.request(session, "GET", path)
        if (!response.isSuccess) return null
        return (response.body?.get("chunk") as? JsonArray)?.isNotEmpty() == true
    }

    private fun String.urlEncoded() = URLEncoder.encode(this, "UTF-8").replace("+", "%20")

    private companion object {
        const val SENT = -1L
        val MESSAGE_TYPES = listOf("m.room.message", "m.room.encrypted", "m.sticker")
    }
}
