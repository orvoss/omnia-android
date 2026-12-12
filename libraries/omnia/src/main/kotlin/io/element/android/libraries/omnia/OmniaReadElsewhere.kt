/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.sessionstorage.api.SessionData
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Omnia: chats read on another device. When the user reads a chat anywhere, Synapse sends every pusher a push with only
 * the new unread count; the app then asks the server's notification list (`GET /notifications`, newest first, each
 * marked `read` against the user's read receipt) which of the chats it shows a notification for are now read.
 */
object OmniaReadElsewhere {
    private const val LIMIT = 100

    /** For each room in the server's newest notifications, whether its newest one is read; null if it couldn't be asked. */
    suspend fun newestReadState(session: SessionData): Map<String, Boolean>? {
        val response = runCatching {
            OmniaHomeserverApi.request(session, "GET", "/_matrix/client/v3/notifications?limit=$LIMIT", readTimeoutMs = 10_000)
        }.getOrNull() ?: return null
        if (!response.isSuccess) return null
        return response.body?.let(::newestReadState)
    }

    fun newestReadState(body: JsonObject): Map<String, Boolean>? {
        val notifications = runCatching { body["notifications"]?.jsonArray }.getOrNull() ?: return null
        val newest = LinkedHashMap<String, Boolean>()
        for (element in notifications) {
            val item = runCatching { element.jsonObject }.getOrNull() ?: continue
            val roomId = item["room_id"]?.jsonPrimitive?.contentOrNull ?: continue
            val read = item["read"]?.jsonPrimitive?.booleanOrNull ?: continue
            // The list is newest first, so the first entry of a room is its newest.
            if (roomId !in newest) newest[roomId] = read
        }
        return newest
    }

    /**
     * A chat (every room of a merged chat) is read when its rooms' newest notifications are all read. A room missing
     * from the list has nothing newer to read; a chat none of whose rooms are listed is left alone (unknown).
     */
    fun isChatRead(rooms: List<RoomId>, newestRead: Map<String, Boolean>): Boolean =
        rooms.any { it.value in newestRead } && rooms.all { newestRead[it.value] != false }
}
