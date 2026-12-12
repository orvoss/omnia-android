/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.core.UserId
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import java.util.concurrent.ConcurrentHashMap

/**
 * What Omnia changes about notifications, read from the account data the chat list uses:
 *
 * - Hidden chats and chats in hidden folders don't notify.
 * - A merged chat notifies as one chat: its main room.
 * - Nothing notifies for a room of a merged chat that is open.
 * - Each network can notify for everything, only mentions and replies, or nothing ([OmniaNetworkNotifications]).
 */
class OmniaNotificationRules(
    private val hidden: OmniaHiddenItems,
    private val folders: List<OmniaFolder>,
    private val mergedChats: List<List<RoomId>>,
    private val networkLevels: Map<OmniaNetwork, OmniaNotifyLevel> = emptyMap(),
    private val chatOverrides: Map<RoomId, OmniaChatOverride> = emptyMap(),
) {
    /** The name the owner gave [roomId]'s chat in omnia ([OmniaChatOverrides]), if any. */
    fun chatName(roomId: RoomId): String? = chatOverrides[notificationRoom(roomId)]?.name

    /** The chat's photo given in omnia (an mxc URL), if any. */
    fun chatPhoto(roomId: RoomId): String? = chatOverrides[notificationRoom(roomId)]?.avatar

    /**
     * Whether a message from [senderId] stays silent because of its network's setting. Bridge bots always notify: they
     * write when a network needs the user (logged out, an error).
     */
    fun silencedByNetwork(senderId: UserId, isMentionOrReply: Boolean): Boolean =
        !OmniaNetwork.isBridgeBot(senderId) && OmniaNetworkNotifications.silences(networkLevels, OmniaNetwork.ofUser(senderId), isMentionOrReply)

    /** The rooms of [roomId]'s chat: all of a merged chat's rooms, main room first, or just [roomId]. */
    fun chatRooms(roomId: RoomId): List<RoomId> = OmniaMergedChats.roomsMergedWith(mergedChats, roomId).ifEmpty { listOf(roomId) }

    fun isHidden(roomId: RoomId): Boolean = OmniaHidden.isHidden(hidden, folders, chatRooms(roomId))

    /** The room a notification for [roomId] is shown under: its merged chat's main room. */
    fun notificationRoom(roomId: RoomId): RoomId = chatRooms(roomId).first()

    /** Whether [roomId] is part of the chat open on screen, [openRoomId]. */
    fun isInOpenChat(roomId: RoomId, openRoomId: RoomId?): Boolean = openRoomId != null && openRoomId in chatRooms(roomId)

    companion object {
        val None = OmniaNotificationRules(OmniaHiddenItems(), emptyList(), emptyList())

        // Kept for a while, so a burst of notifications doesn't read and parse the account data again for each batch.
        // The stores call invalidate() when they change or read new account data.
        private const val CACHE_MS = 60_000L
        private val cache = ConcurrentHashMap<SessionId, Pair<Long, OmniaNotificationRules>>()

        /** Forgets the loaded rules: the account data they come from has changed. */
        fun invalidate() = cache.clear()

        /** Reads the rules from [client]'s account data; anything that can't be read counts as not set. */
        suspend fun load(client: MatrixClient): OmniaNotificationRules {
            val now = System.currentTimeMillis()
            cache[client.sessionId]?.let { (loadedAt, rules) -> if (now - loadedAt in 0 until CACHE_MS) return rules }
            return read(client).also { cache[client.sessionId] = now to it }
        }

        // Server first (in parallel, as a push waits for them): a chat hidden or a network silenced on another device
        // shouldn't notify while the local sync cache, often stale when the app was started for this push, catches up.
        private suspend fun read(client: MatrixClient): OmniaNotificationRules = coroutineScope {
            fun readAsync(type: String) = async {
                runCatching { client.getLatestOmniaAccountData(type, writeSettleActive = false).getOrNull() }.getOrNull()
            }
            val hidden = readAsync(OmniaHidden.EVENT_TYPE)
            val folders = readAsync(OmniaFolders.EVENT_TYPE)
            val mergedChats = readAsync(OmniaMergedChats.EVENT_TYPE)
            val networkLevels = readAsync(OmniaNetworkNotifications.EVENT_TYPE)
            val chatOverrides = readAsync(OmniaChatOverrides.EVENT_TYPE)
            // The app may have started just for this push, before the session's store read them.
            val reportedAds = if (OmniaAdFilter.isLoaded) null else readAsync(OmniaReportedAds.EVENT_TYPE)
            OmniaNotificationRules(
                hidden = hidden.await()?.let { OmniaHidden.parse(it) } ?: OmniaHiddenItems(),
                folders = folders.await()?.let { OmniaFolders.parse(it) }.orEmpty(),
                mergedChats = mergedChats.await()?.let { OmniaMergedChats.parse(it) }.orEmpty(),
                networkLevels = networkLevels.await()?.let { OmniaNetworkNotifications.parse(it) }.orEmpty(),
                chatOverrides = chatOverrides.await()?.let { OmniaChatOverrides.parse(it) }.orEmpty(),
            ).also {
                reportedAds?.await()?.let { OmniaAdFilter.set(OmniaReportedAds.parse(it)) }
            }
        }
    }
}

/** Whether a notification for message [eventId] from [senderId] with [body] is bridge housekeeping ([isBridgeNoise]). */
fun isBridgeNoiseNotification(senderId: UserId, body: String?, eventId: EventId? = null): Boolean {
    return body != null && OmniaNetwork.isBridgeBot(senderId) && isQuietBridgeStateUpdate(body) ||
        OmniaAdFilter.reasonForNotification(senderId, body, eventId) != null
}
