/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.push.impl.omnia

import android.content.Context
import android.content.pm.ShortcutInfo
import android.graphics.Bitmap
import android.os.Build
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import io.element.android.features.lockscreen.api.LockScreenService
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.di.annotations.ApplicationContext
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.push.impl.intent.IntentProvider
import io.element.android.libraries.push.impl.notifications.shortcut.createShortcutId
import kotlinx.coroutines.flow.first
import timber.log.Timber

/**
 * Omnia: Android only draws a message notification as a conversation (the chat's picture with the network's badge,
 * in the Conversations section, no app logo) when a shortcut with the notification's shortcut id exists. Element only
 * makes one when you send a message from the app, so chats you'd only received in looked like an app's notification.
 * This makes (or renames) the chat's shortcut before its notification is posted.
 */
interface OmniaConversationShortcuts {
    /** [iconKey] names what [icon] was made from (the photo's URL), so the shortcut is updated when it changes. */
    suspend fun ensure(sessionId: SessionId, roomId: RoomId, name: String, isDirect: Boolean, icon: Bitmap?, iconKey: String? = null)
}

@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class DefaultOmniaConversationShortcuts(
    @ApplicationContext private val context: Context,
    private val intentProvider: IntentProvider,
    private val lockScreenService: LockScreenService,
) : OmniaConversationShortcuts {
    // The icon each shortcut was last pushed with in this process (ShortcutInfo can't give its icon back).
    private val pushedIconKeys = java.util.concurrent.ConcurrentHashMap<String, String>()

    override suspend fun ensure(sessionId: SessionId, roomId: RoomId, name: String, isDirect: Boolean, icon: Bitmap?, iconKey: String?) {
        // Like Element, no shortcuts while a PIN is set (they show chat names outside the app).
        if (lockScreenService.isPinSetup().first()) return
        val id = createShortcutId(sessionId, roomId)
        val label = name.ifBlank { roomId.value }
        runCatchingExceptions {
            val existing = ShortcutManagerCompat.getDynamicShortcuts(context).firstOrNull { it.id == id }
            val keyNow = iconKey.orEmpty()
            if (existing != null && existing.shortLabel == label && pushedIconKeys[id] == keyNow) return@runCatchingExceptions
            val categories = setOfNotNull(
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N_MR1) ShortcutInfo.SHORTCUT_CATEGORY_CONVERSATION else null,
                SHARE_TARGET_CATEGORY,
            )
            val shortcut = ShortcutInfoCompat.Builder(context, id)
                .setShortLabel(label)
                .setIcon(icon?.let(IconCompat::createWithBitmap))
                .setIntent(intentProvider.getViewRoomIntent(sessionId, roomId, threadId = null, eventId = null))
                .setCategories(categories)
                .setLongLived(true)
                .let {
                    if (isDirect) {
                        it.addCapabilityBinding("actions.intent.SEND_MESSAGE")
                    } else {
                        it.addCapabilityBinding("actions.intent.SEND_MESSAGE", "message.recipient.@type", listOf("Audience"))
                    }
                }
                .build()
            ShortcutManagerCompat.pushDynamicShortcut(context, shortcut)
            pushedIconKeys[id] = keyNow
        }.onFailure {
            Timber.e(it, "Failed to create the notification's shortcut for room $roomId")
        }
    }

    private companion object {
        // Same as DefaultNotificationConversationService's (app/src/main/res/xml/shortcuts.xml).
        const val SHARE_TARGET_CATEGORY = "io.element.android.category.SHARE_TARGET"
    }
}
