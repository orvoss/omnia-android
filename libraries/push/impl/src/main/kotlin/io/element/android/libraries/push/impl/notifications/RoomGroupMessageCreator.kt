/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2021-2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.push.impl.notifications

import android.app.Notification
import android.graphics.Bitmap
import coil3.ImageLoader
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import io.element.android.libraries.designsystem.components.avatar.AvatarData
import io.element.android.libraries.designsystem.components.avatar.AvatarSize
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.ThreadId
import io.element.android.libraries.push.api.notifications.NotificationBitmapLoader
import io.element.android.libraries.push.impl.R
import io.element.android.libraries.push.impl.notifications.factories.NotificationAccountParams
import io.element.android.libraries.push.impl.notifications.factories.NotificationCreator
import io.element.android.libraries.push.impl.notifications.factories.isSmartReplyError
import io.element.android.libraries.push.impl.notifications.model.NotifiableMessageEvent
import io.element.android.libraries.push.impl.omnia.OmniaConversationShortcuts
import io.element.android.services.toolbox.api.strings.StringProvider

interface RoomGroupMessageCreator {
    suspend fun createRoomMessage(
        notificationAccountParams: NotificationAccountParams,
        events: List<NotifiableMessageEvent>,
        roomId: RoomId,
        threadId: ThreadId?,
        imageLoader: ImageLoader,
        existingNotification: Notification?,
    ): Notification
}

@ContributesBinding(AppScope::class)
class DefaultRoomGroupMessageCreator(
    private val bitmapLoader: NotificationBitmapLoader,
    private val stringProvider: StringProvider,
    private val notificationCreator: NotificationCreator,
    private val roomSharedWithOtherAccountChecker: RoomSharedWithOtherAccountChecker,
    private val omniaConversationShortcuts: OmniaConversationShortcuts,
) : RoomGroupMessageCreator {
    override suspend fun createRoomMessage(
        notificationAccountParams: NotificationAccountParams,
        events: List<NotifiableMessageEvent>,
        roomId: RoomId,
        threadId: ThreadId?,
        imageLoader: ImageLoader,
        existingNotification: Notification?,
    ): Notification {
        val lastKnownRoomEvent = events.last()
        val roomName = lastKnownRoomEvent.roomName ?: lastKnownRoomEvent.senderDisambiguatedDisplayName ?: "Room name (${roomId.value.take(8)}…)"
        val roomIsGroup = !lastKnownRoomEvent.roomIsDm

        val tickerText = if (roomIsGroup) {
            stringProvider.getString(R.string.notification_ticker_text_group, roomName, events.last().senderDisambiguatedDisplayName, events.last().description)
        } else {
            stringProvider.getString(R.string.notification_ticker_text_dm, events.last().senderDisambiguatedDisplayName, events.last().description)
        }

        val largeBitmap = getRoomBitmap(events, imageLoader)
        val omniaIconKey = omniaRoomIconKey(events)

        val lastMessageTimestamp = events.last().timestamp
        val smartReplyErrors = events.filter { it.isSmartReplyError() }
        val roomIsDm = !roomIsGroup
        val sessionId = notificationAccountParams.user.userId
        val showSessionId = roomSharedWithOtherAccountChecker.isJoinedByOtherAccount(sessionId, roomId)
        // Omnia: the chat's shortcut must exist for Android to draw the notification as a conversation.
        if (threadId == null && !showSessionId) {
            omniaConversationShortcuts.ensure(sessionId, roomId, roomName, roomIsDm, largeBitmap, omniaIconKey)
        }
        return notificationCreator.createMessagesListNotification(
            notificationAccountParams = notificationAccountParams,
            roomInfo = RoomEventGroupInfo(
                sessionId = sessionId,
                roomId = roomId,
                roomDisplayName = roomName,
                isDm = roomIsDm,
                hasSmartReplyError = smartReplyErrors.isNotEmpty(),
                shouldBing = events.any { it.noisy },
                customSound = events.last().soundName,
                isUpdated = events.last().let { it.isUpdated || it.outGoingMessage },
                showSessionId = showSessionId,
            ),
            threadId = threadId,
            largeIcon = largeBitmap,
            lastMessageTimestamp = lastMessageTimestamp,
            tickerText = tickerText,
            existingNotification = existingNotification,
            imageLoader = imageLoader,
            events = events,
        )
    }

    private suspend fun getRoomBitmap(
        events: List<NotifiableMessageEvent>,
        imageLoader: ImageLoader,
    ): Bitmap? {
        // Use the last event (most recent?)
        val event = events.reversed().firstOrNull { it.roomAvatarPath != null }
            ?: events.reversed().firstOrNull()
        // Omnia: a chat with no photo shows the picture of whoever wrote the latest message.
        val senderPhoto = if (event?.roomAvatarPath == null) omniaLatestSender(events) else null
        return event?.let { event ->
            bitmapLoader.getRoomBitmap(
                avatarData = AvatarData(
                    id = senderPhoto?.senderId?.value ?: event.roomId.value,
                    name = senderPhoto?.senderDisambiguatedDisplayName ?: event.roomName,
                    url = event.roomAvatarPath ?: senderPhoto?.senderAvatarPath,
                    size = AvatarSize.RoomDetailsHeader,
                ),
                imageLoader = imageLoader,
            )
        }
    }

    // Omnia: the latest message's sender with a picture, not the user's own messages (a reply sent from the notification).
    private fun omniaLatestSender(events: List<NotifiableMessageEvent>): NotifiableMessageEvent? =
        events.lastOrNull { !it.outGoingMessage && it.senderAvatarPath != null }

    // Omnia: what the chat's picture was made from, so the shortcut is updated when it changes.
    private fun omniaRoomIconKey(events: List<NotifiableMessageEvent>): String? =
        events.lastOrNull { it.roomAvatarPath != null }?.roomAvatarPath ?: omniaLatestSender(events)?.senderAvatarPath
}
