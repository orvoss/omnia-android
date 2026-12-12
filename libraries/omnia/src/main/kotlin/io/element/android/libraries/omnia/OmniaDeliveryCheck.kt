/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.libraries.designsystem.utils.OnLifecycleEvent
import io.element.android.libraries.sessionstorage.api.SessionData
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import timber.log.Timber

/**
 * Omnia: checks the bridges against the networks' own apps (owner, 2026-11-09: Messenger's bridge said it was connected
 * but had stopped delivering, until a restart brought every missing message). With notification access, omnia sees the
 * notifications of the networks' apps on the phone (`push/impl/omnia/OmniaDeliveryWatcher`); for each new incoming
 * message it tells the server the network and the message's time, never its content or sender. The server (omnia-server's
 * status service, `/watchdog`) restarts a bridge that hasn't brought a message as new within a few minutes and says so in
 * the bridge bot's chat.
 */
object OmniaDeliveryCheck {
    /** The networks' apps, by package. */
    val networkOfPackage: Map<String, OmniaNetwork> = mapOf(
        "com.whatsapp" to OmniaNetwork.WhatsApp,
        "com.whatsapp.w4b" to OmniaNetwork.WhatsApp,
        "org.thoughtcrime.securesms" to OmniaNetwork.Signal,
        "org.telegram.messenger" to OmniaNetwork.Telegram,
        "org.telegram.messenger.web" to OmniaNetwork.Telegram,
        "com.google.android.apps.messaging" to OmniaNetwork.GoogleMessages,
        "com.instagram.android" to OmniaNetwork.Instagram,
        "com.facebook.orca" to OmniaNetwork.Meta,
        "com.discord" to OmniaNetwork.Discord,
        "com.linkedin.android" to OmniaNetwork.LinkedIn,
    )

    /** Messages older than this when their notification shows (a notification posted again) aren't reported. */
    const val MAX_AGE_MS = 15 * 60 * 1000L

    /**
     * When the newest incoming message in [notification] was sent, or null if it isn't a message notification. A
     * group's summary is skipped (it repeats its chats' notifications), and so are the user's own messages (a reply
     * sent from the notification).
     */
    fun incomingMessageTime(notification: Notification): Long? {
        if (notification.flags and Notification.FLAG_GROUP_SUMMARY != 0) return null
        val style = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(notification)
        if (style != null) {
            val me = style.user
            return style.messages
                .filter { message ->
                    val person = message.person ?: return@filter false
                    !(person.key != null && person.key == me.key) && !(person.key == null && person.name == me.name)
                }
                .maxOfOrNull { it.timestamp }
                ?.takeIf { it > 0 }
        }
        return notification.`when`.takeIf { notification.category == Notification.CATEGORY_MESSAGE && it > 0 }
    }

    /** Tells the server [network]'s app showed a message sent at [time]. Returns true when accepted. */
    suspend fun report(session: SessionData, network: OmniaNetwork, time: Long): Boolean {
        val response = runCatching {
            OmniaHomeserverApi.request(
                session = session,
                method = "POST",
                path = "/_omnia/provision/watchdog",
                body = buildJsonObject {
                    put("network", network.bridge)
                    put("ts", time)
                },
            )
        }.getOrElse {
            Timber.w(it, "Omnia delivery check: couldn't reach the server")
            return false
        }
        Timber.d("Omnia delivery check: ${network.bridge} -> ${response.code} ${response.body?.get("result")}")
        return response.isSuccess
    }

    fun hasAccess(context: Context): Boolean =
        context.packageName in NotificationManagerCompat.getEnabledListenerPackages(context)

    /** Android's page that grants omnia notification access (the watcher's own page where Android has one). */
    fun accessSettingsIntent(context: Context): Intent {
        val component = ComponentName(context.packageName, WATCHER_CLASS)
        return if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
            Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
                .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, component.flattenToString())
        } else {
            Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
        }.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    private const val WATCHER_CLASS = "io.element.android.libraries.push.impl.omnia.OmniaDeliveryWatcher"
}

/** Settings → App settings: turns the check on (notification access) and shows whether it's on. */
@Composable
fun OmniaDeliveryCheckItem() {
    val context = LocalContext.current
    var hasAccess by remember { mutableStateOf(OmniaDeliveryCheck.hasAccess(context)) }
    OnLifecycleEvent { _, _ -> hasAccess = OmniaDeliveryCheck.hasAccess(context) }
    OmniaSettingsRow(
        title = stringResource(R.string.omnia_delivery_check_title),
        summary = stringResource(if (hasAccess) R.string.omnia_delivery_check_on else R.string.omnia_delivery_check_off),
        icon = CompoundIcons.CheckCircle(),
        color = OmniaSettingsStyle.Teal,
        onClick = {
            runCatching { context.startActivity(OmniaDeliveryCheck.accessSettingsIntent(context)) }
                .recoverCatching { context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        },
    )
}
