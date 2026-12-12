/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.RoomId
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

/** What the server knows about a chat: its network, and when its latest real message was sent (null: none). */
data class OmniaRoomFacts(val network: OmniaNetwork?, val lastMessage: Long?)

/**
 * Omnia: each chat's network and latest message time, worked out by omnia's server (omnia-server
 * `scripts/omnia-status.py`) from the bridges' `m.bridge` state and every message's type, sender and time, so the
 * chat list needn't guess the network from members or page back through a timeline to find the last message.
 */
interface OmniaRoomIndex {
    /** Every chat the server knows; empty until it has been read (or on a server without the room map). */
    val rooms: StateFlow<Map<RoomId, OmniaRoomFacts>>

    suspend fun refresh()

    object None : OmniaRoomIndex {
        override val rooms: StateFlow<Map<RoomId, OmniaRoomFacts>> = MutableStateFlow(emptyMap())
        override suspend fun refresh() = Unit
    }
}

/** Account data `app.omnia.rooms`: `{"version": 1, "rooms": {"<room>": {"n": "<bridge>", "t": <ms>}}}`. */
@SingleIn(SessionScope::class)
@ContributesBinding(SessionScope::class)
class AccountDataOmniaRoomIndex(
    private val client: MatrixClient,
) : OmniaRoomIndex {
    private val _rooms = MutableStateFlow<Map<RoomId, OmniaRoomFacts>>(emptyMap())
    override val rooms: StateFlow<Map<RoomId, OmniaRoomFacts>> = _rooms

    private var lastContent: String? = null

    /** Reads the map from the server when reachable (the local sync cache can lag its writes), else the cache. */
    override suspend fun refresh() {
        client.getLatestOmniaAccountData(EVENT_TYPE, writeSettleActive = false).onSuccess { content ->
            if (content != null && content != lastContent) {
                lastContent = content
                _rooms.value = parse(content)
            }
        }
    }

    companion object {
        val EVENT_TYPE: String get() = OmniaNamespace.type("rooms")

        fun parse(content: String): Map<RoomId, OmniaRoomFacts> {
            val json = runCatching { Json.parseToJsonElement(content).jsonObject }.getOrNull() ?: return emptyMap()
            val rooms = runCatching { json["rooms"]?.jsonObject }.getOrNull() ?: return emptyMap()
            val networks = OmniaNetwork.entries.associateBy { it.bridge }
            return rooms.mapNotNull { (roomId, value) ->
                val room = runCatching { RoomId(roomId) }.getOrNull() ?: return@mapNotNull null
                val facts = value as? JsonObject ?: return@mapNotNull null
                val network = runCatching { facts["n"]?.jsonPrimitive?.contentOrNull }.getOrNull()?.let { networks[it] }
                val time = runCatching { facts["t"]?.jsonPrimitive?.longOrNull }.getOrNull()
                room to OmniaRoomFacts(network, time)
            }.toMap()
        }
    }
}
