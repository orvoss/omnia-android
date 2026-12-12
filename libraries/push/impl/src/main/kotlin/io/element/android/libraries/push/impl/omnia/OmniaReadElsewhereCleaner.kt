/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.push.impl.omnia

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import io.element.android.libraries.matrix.api.MatrixClientProvider
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.omnia.OmniaNotificationRules
import io.element.android.libraries.omnia.OmniaReadElsewhere
import io.element.android.libraries.push.impl.notifications.ActiveNotificationsProvider
import io.element.android.libraries.push.impl.notifications.NotificationDisplayer
import io.element.android.libraries.push.impl.notifications.factories.NotificationCreator
import io.element.android.libraries.sessionstorage.api.SessionStore
import timber.log.Timber

/**
 * Omnia: removes the notifications of chats read on another device (or another app), when the server's unread-count
 * push comes (see [OmniaReadElsewhere]).
 */
fun interface OmniaReadElsewhereCleaner {
    suspend fun clearRead(sessionId: SessionId)
}

@ContributesBinding(AppScope::class)
class DefaultOmniaReadElsewhereCleaner(
    private val sessionStore: SessionStore,
    private val activeNotificationsProvider: ActiveNotificationsProvider,
    private val notificationDisplayer: NotificationDisplayer,
    private val matrixClientProvider: MatrixClientProvider,
) : OmniaReadElsewhereCleaner {
    override suspend fun clearRead(sessionId: SessionId) {
        val shown = activeNotificationsProvider.getNotificationsForSession(sessionId).mapNotNull { notification ->
            notification.tag?.let(NotificationCreator::getMessageNotificationRoomId)?.let { it to notification }
        }
        if (shown.isEmpty()) return
        val session = sessionStore.getSession(sessionId.value) ?: return
        val newestRead = OmniaReadElsewhere.newestReadState(session) ?: return
        // A merged chat's notification is under its main room, so every room of the chat counts.
        val rules = matrixClientProvider.getOrRestore(sessionId).getOrNull()?.let { OmniaNotificationRules.load(it) }
        var cleared = 0
        shown.forEach { (roomId, notification) ->
            val rooms = rules?.chatRooms(roomId) ?: listOf(roomId)
            if (OmniaReadElsewhere.isChatRead(rooms, newestRead)) {
                notificationDisplayer.cancelNotification(notification.tag, notification.id)
                cleared++
            }
        }
        Timber.d("Omnia: cleared $cleared of ${shown.size} notifications read elsewhere")
        val summary = activeNotificationsProvider.getSummaryNotification(sessionId)
        if (summary != null && activeNotificationsProvider.count(sessionId) == 1) {
            notificationDisplayer.cancelNotification(null, summary.id)
        }
    }
}
