/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.push.impl.omnia

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import io.element.android.libraries.core.coroutine.CoroutineDispatchers
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.notification.SyncedRoomReaction
import io.element.android.libraries.matrix.api.room.CurrentUserMembership
import io.element.android.libraries.matrix.api.room.RoomNotificationMode
import io.element.android.libraries.omnia.OmniaDisplayNames
import io.element.android.libraries.omnia.OmniaEncryptedReactionWatcher
import io.element.android.libraries.omnia.OmniaNetwork
import io.element.android.libraries.omnia.OmniaReactionNotifications
import io.element.android.libraries.push.impl.notifications.OMNIA_REACTION_EVENT_TYPE
import io.element.android.libraries.push.impl.notifications.buildNotifiableMessageEvent
import io.element.android.libraries.push.impl.push.OnNotifiableEventReceived
import io.element.android.libraries.pushstore.api.UserPushStoreFactory
import io.element.android.services.toolbox.api.strings.StringProvider
import io.element.android.services.toolbox.api.systemclock.SystemClock
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import timber.log.Timber
import java.util.LinkedHashSet
import io.element.android.libraries.omnia.R as OmniaR

/**
 * Omnia: inspects locally decrypted synced `m.reaction` events in encrypted rooms and raises notifications when
 * someone reacts to one of the user's messages (matching `omnia-windows`'s `register_reactions`).
 *
 * Synapse's MSC3664 `reaction_to_me` push rule can only evaluate unencrypted rooms; this fills the gap for E2EE rooms
 * whenever sync is running (foreground or background opportunistic sync).
 */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class DefaultOmniaEncryptedReactionWatcher(
    private val onNotifiableEventReceived: OnNotifiableEventReceived,
    private val stringProvider: StringProvider,
    private val userPushStoreFactory: UserPushStoreFactory,
    private val systemClock: SystemClock,
    private val dispatchers: CoroutineDispatchers,
) : OmniaEncryptedReactionWatcher {
    private val lock = Any()
    private val activeWatchers = mutableMapOf<SessionId, Pair<MatrixClient, Job>>()
    private val seenEventIds = LinkedHashSet<EventId>()

    override fun watch(client: MatrixClient) {
        val sessionId = client.sessionId
        val startedAt = systemClock.epochMillis()
        synchronized(lock) {
            val existing = activeWatchers[sessionId]
            if (existing != null && existing.first === client && existing.second.isActive) {
                return
            }
            existing?.second?.cancel()
            val job = client.sessionCoroutineScope.launch(dispatchers.computation) {
                val roomJobs = mutableMapOf<RoomId, Job>()
                try {
                    client.roomListService.allRooms.summaries
                        .map { summaries ->
                            summaries.asSequence()
                                .filter { it.info.isEncrypted == true && it.info.currentUserMembership == CurrentUserMembership.JOINED }
                                .map { it.roomId }
                                .toSet()
                        }
                        .distinctUntilChanged()
                        .collect { encryptedRoomIds ->
                            val removed = roomJobs.keys - encryptedRoomIds
                            for (roomId in removed) {
                                roomJobs.remove(roomId)?.cancel()
                            }
                            for (roomId in encryptedRoomIds) {
                                if (roomId in roomJobs) continue
                                roomJobs[roomId] = launch(dispatchers.io) {
                                    runCatchingExceptions {
                                        client.observeRoomReactions(roomId).collect { reaction ->
                                            runCatchingExceptions {
                                                handleReaction(client, reaction, startedAt)
                                            }.onFailure {
                                                Timber.w(it, "Omnia: failed to handle encrypted reaction ${reaction.eventId} in $roomId")
                                            }
                                        }
                                    }.onFailure {
                                        Timber.w(it, "Omnia: encrypted reaction observer stopped for $roomId")
                                    }
                                }
                            }
                        }
                } finally {
                    roomJobs.values.forEach { it.cancel() }
                    roomJobs.clear()
                }
            }
            activeWatchers[sessionId] = client to job
            job.invokeOnCompletion {
                synchronized(lock) {
                    if (activeWatchers[sessionId]?.second === job) {
                        activeWatchers.remove(sessionId)
                    }
                }
            }
        }
    }

    private suspend fun handleReaction(client: MatrixClient, reaction: SyncedRoomReaction, startedAt: Long) {
        if (reaction.senderId == client.sessionId) return
        val now = systemClock.epochMillis()
        // Ignore reactions from before this session started syncing or older than the catch-up window.
        if (reaction.timestamp < startedAt || now - reaction.timestamp > TOO_OLD_MS) return
        if (!markSeen(reaction.eventId)) return

        val notificationsEnabled = runCatchingExceptions {
            userPushStoreFactory.getOrCreate(client.sessionId).getNotificationEnabledForDevice().first()
        }.getOrDefault(true)
        if (!notificationsEnabled) return

        val roomInfo = client.getRoomInfo(reaction.roomId).getOrNull() ?: return
        // Unencrypted rooms are already pushed by Synapse's MSC3664 reaction_to_me rule.
        if (roomInfo.isEncrypted != true) return
        if (roomInfo.userDefinedNotificationMode == RoomNotificationMode.MUTE) return
        val effectiveMode = client.notificationSettingsService
            .getRoomNotificationSettings(reaction.roomId, isEncrypted = true, isOneToOne = roomInfo.isDirect)
            .getOrNull()
            ?.mode
        if (effectiveMode == RoomNotificationMode.MUTE) return

        val loaded = client.loadRoomEvent(reaction.roomId, reaction.reactedEventId).getOrNull() ?: return
        if (loaded.senderId != client.sessionId) return

        val parsed = OmniaReactionNotifications.fromLoadedEvent(reaction.key, reaction.senderId, loaded)
        val body = omniaReactionBody(stringProvider, parsed)

        val (rawSenderName, senderAvatarUrl) = client.getRoom(reaction.roomId)?.use { room ->
            room.userDisplayName(reaction.senderId).getOrNull() to room.userAvatarUrl(reaction.senderId).getOrNull()
        } ?: (null to null)
        val senderName = OmniaDisplayNames.clean(rawSenderName)?.takeIf { it.isNotBlank() } ?: reaction.senderId.value
        val roomDisplayName = OmniaDisplayNames.clean(roomInfo.name)
        val omniaDm = roomInfo.isDm || OmniaNetwork.ofUser(reaction.senderId) != null && (roomInfo.isDirect || roomDisplayName == senderName)

        val notifiableEvent = buildNotifiableMessageEvent(
            sessionId = client.sessionId,
            senderId = reaction.senderId,
            roomId = reaction.roomId,
            eventId = reaction.eventId,
            noisy = true,
            timestamp = reaction.timestamp,
            senderDisambiguatedDisplayName = senderName,
            body = body,
            roomName = roomDisplayName,
            roomIsDm = omniaDm,
            roomAvatarPath = roomInfo.avatarUrl ?: senderAvatarUrl.takeIf { omniaDm },
            senderAvatarPath = senderAvatarUrl,
            type = OMNIA_REACTION_EVENT_TYPE,
        )
        onNotifiableEventReceived.onNotifiableEventsReceived(listOf(notifiableEvent))
    }

    private fun markSeen(eventId: EventId): Boolean = synchronized(lock) {
        if (!seenEventIds.add(eventId)) return false
        if (seenEventIds.size > MAX_SEEN_EVENTS) {
            val iterator = seenEventIds.iterator()
            if (iterator.hasNext()) {
                iterator.next()
                iterator.remove()
            }
        }
        true
    }

    internal companion object {
        /** Same 10-minute catch-up window as `omnia-windows`'s `notification_rules::TOO_OLD_MS`. */
        const val TOO_OLD_MS = 10 * 60 * 1000L
        private const val MAX_SEEN_EVENTS = 512
    }
}

/** Omnia: formats the notification body for a reaction to one of the user's messages. */
internal fun omniaReactionBody(stringProvider: StringProvider, reaction: OmniaReactionNotifications.Reaction): String {
    val key = reaction.key
    return when (reaction.reactedKind) {
        OmniaReactionNotifications.Kind.Text -> stringProvider.getString(OmniaR.string.omnia_notification_reacted_text, key, reaction.reactedText)
        OmniaReactionNotifications.Kind.Image -> stringProvider.getString(OmniaR.string.omnia_notification_reacted_photo, key)
        OmniaReactionNotifications.Kind.Video -> stringProvider.getString(OmniaR.string.omnia_notification_reacted_video, key)
        OmniaReactionNotifications.Kind.Voice -> stringProvider.getString(OmniaR.string.omnia_notification_reacted_voice, key)
        OmniaReactionNotifications.Kind.Audio -> stringProvider.getString(OmniaR.string.omnia_notification_reacted_audio, key)
        OmniaReactionNotifications.Kind.File -> stringProvider.getString(OmniaR.string.omnia_notification_reacted_file, key)
        OmniaReactionNotifications.Kind.Sticker -> stringProvider.getString(OmniaR.string.omnia_notification_reacted_sticker, key)
        OmniaReactionNotifications.Kind.Location -> stringProvider.getString(OmniaR.string.omnia_notification_reacted_location, key)
        OmniaReactionNotifications.Kind.Other -> stringProvider.getString(OmniaR.string.omnia_notification_reacted_message, key)
    }
}
