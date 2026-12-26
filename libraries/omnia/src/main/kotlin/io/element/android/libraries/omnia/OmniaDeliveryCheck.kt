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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.edit
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.libraries.designsystem.utils.OnLifecycleEvent
import io.element.android.libraries.sessionstorage.api.SessionData
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import timber.log.Timber
import kotlin.math.abs

/**
 * Omnia: checks the bridges against the networks' own apps (owner, 2026-11-09: Messenger's bridge said it was connected
 * but had stopped delivering, until a restart brought every missing message). With notification access, omnia sees the
 * notifications of the networks' apps on the phone (`push/impl/omnia/OmniaDeliveryWatcher`); for each new incoming
 * message it tells the server the network and the message's time — never its content or sender.
 *
 * When a bridge delivers the message (confirmed locally or by the server's `/watchdog`), omnia silently clears the other
 * app's notification so the shade stays clutter-free. If the message still hasn't reached omnia after a short wait,
 * omnia shows a local backup notification with the message (staying strictly on-device) while the server restarts the
 * bridge.
 */
object OmniaDeliveryCheck {
    /**
     * An incoming message extracted locally from a network app's notification.
     * [sender], [text], and [conversationTitle] stay strictly on-device and are never logged or sent to the server.
     */
    data class IncomingMessage(
        val time: Long,
        val sender: String?,
        val text: String?,
        val conversationTitle: String?,
    )

    enum class WatchdogResult {
        Delivered,
        Watching,
        Ignored,
        Unreachable,
    }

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

    /** Timestamp tolerance when matching an app's notification against a bridged message delivered locally. */
    const val LOCAL_DELIVERY_SLACK_MS = 2 * 60 * 1000L

    private const val PREFERENCES = "omnia_delivery_check"
    private const val KEY_BACKUP_ENABLED = "backup_enabled"
    private const val KEY_AUTO_DISMISS_ENABLED = "auto_dismiss_enabled"
    private const val MAX_RECENT_LOCAL = 64

    private val _localDeliveries = MutableSharedFlow<Pair<OmniaNetwork, Long>>(extraBufferCapacity = 32)
    val localDeliveries: SharedFlow<Pair<OmniaNetwork, Long>> = _localDeliveries
    private val recentLocalDeliveries = ArrayDeque<Pair<OmniaNetwork, Long>>()

    /** Records that omnia itself just received a bridged message from [network] stamped at [timeMs]. */
    fun noteLocalDelivery(network: OmniaNetwork, timeMs: Long) {
        if (timeMs <= 0L) return
        synchronized(recentLocalDeliveries) {
            recentLocalDeliveries.addLast(network to timeMs)
            while (recentLocalDeliveries.size > MAX_RECENT_LOCAL) {
                recentLocalDeliveries.removeFirst()
            }
        }
        _localDeliveries.tryEmit(network to timeMs)
    }

    fun wasDeliveredLocally(network: OmniaNetwork, timeMs: Long, slackMs: Long = LOCAL_DELIVERY_SLACK_MS): Boolean =
        synchronized(recentLocalDeliveries) {
            recentLocalDeliveries.any { (n, t) -> n == network && abs(t - timeMs) <= slackMs }
        }

    internal fun clearLocalDeliveriesForTest() {
        synchronized(recentLocalDeliveries) {
            recentLocalDeliveries.clear()
        }
    }

    fun isBackupEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).getBoolean(KEY_BACKUP_ENABLED, true)

    fun setBackupEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).edit {
            putBoolean(KEY_BACKUP_ENABLED, enabled)
        }
    }

    fun isAutoDismissEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).getBoolean(KEY_AUTO_DISMISS_ENABLED, true)

    fun setAutoDismissEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).edit {
            putBoolean(KEY_AUTO_DISMISS_ENABLED, enabled)
        }
    }

    /**
     * Extracts the newest incoming message from [notification], or null if it isn't a message notification.
     * A group's summary is skipped (it repeats its chats' notifications), and so are the user's own messages (a reply
     * sent from the notification).
     */
    fun extractIncomingMessage(notification: Notification): IncomingMessage? {
        if (notification.flags and Notification.FLAG_GROUP_SUMMARY != 0) return null
        val style = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(notification)
        if (style != null) {
            val me = style.user
            val latest = style.messages
                .filter { message ->
                    val person = message.person ?: return@filter false
                    !(person.key != null && person.key == me.key) && !(person.key == null && person.name == me.name)
                }
                .maxByOrNull { it.timestamp }
                ?.takeIf { it.timestamp > 0 }
                ?: return null
            return IncomingMessage(
                time = latest.timestamp,
                sender = latest.person?.name?.toString()?.trim()?.takeIf { it.isNotEmpty() },
                text = latest.text?.toString()?.trim()?.takeIf { it.isNotEmpty() },
                conversationTitle = style.conversationTitle?.toString()?.trim()?.takeIf { it.isNotEmpty() },
            )
        }
        val time = notification.`when`.takeIf { notification.category == Notification.CATEGORY_MESSAGE && it > 0 } ?: return null
        val extras = notification.extras
        val title = extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim()?.takeIf { it.isNotEmpty() }
        val text = (extras?.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: extras?.getCharSequence(Notification.EXTRA_TEXT))
            ?.toString()?.trim()?.takeIf { it.isNotEmpty() }
        return IncomingMessage(
            time = time,
            sender = title,
            text = text,
            conversationTitle = null,
        )
    }

    /** When the newest incoming message in [notification] was sent, or null if it isn't a message notification. */
    fun incomingMessageTime(notification: Notification): Long? = extractIncomingMessage(notification)?.time

    /** Parses the server's `/watchdog` JSON `result` field. */
    fun parseWatchdogResult(result: String?): WatchdogResult = when (result) {
        "delivered" -> WatchdogResult.Delivered
        "watching" -> WatchdogResult.Watching
        "ignored" -> WatchdogResult.Ignored
        else -> WatchdogResult.Unreachable
    }

    /** Tells the server [network]'s app showed a message sent at [time] (never content or sender). */
    suspend fun reportWithResult(session: SessionData, network: OmniaNetwork, time: Long): WatchdogResult {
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
            return WatchdogResult.Unreachable
        }
        val rawResult = response.body?.get("result")?.jsonPrimitive?.contentOrNull
        Timber.d("Omnia delivery check: ${network.bridge} -> ${response.code} $rawResult")
        return if (response.isSuccess) parseWatchdogResult(rawResult) else WatchdogResult.Unreachable
    }

    /** Tells the server [network]'s app showed a message sent at [time]. Returns true when accepted. */
    suspend fun report(session: SessionData, network: OmniaNetwork, time: Long): Boolean =
        reportWithResult(session, network, time) != WatchdogResult.Unreachable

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

/** Settings → App settings: turns the check on (notification access) and configures backup / auto-dismiss. */
@Composable
fun OmniaDeliveryCheckItem() {
    val context = LocalContext.current
    var hasAccess by remember { mutableStateOf(OmniaDeliveryCheck.hasAccess(context)) }
    var backupEnabled by remember { mutableStateOf(OmniaDeliveryCheck.isBackupEnabled(context)) }
    var autoDismissEnabled by remember { mutableStateOf(OmniaDeliveryCheck.isAutoDismissEnabled(context)) }
    var showDialog by remember { mutableStateOf(false) }

    OnLifecycleEvent { _, _ ->
        hasAccess = OmniaDeliveryCheck.hasAccess(context)
        backupEnabled = OmniaDeliveryCheck.isBackupEnabled(context)
        autoDismissEnabled = OmniaDeliveryCheck.isAutoDismissEnabled(context)
    }

    fun openAccessSettings() {
        runCatching { context.startActivity(OmniaDeliveryCheck.accessSettingsIntent(context)) }
            .recoverCatching { context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    OmniaSettingsRow(
        title = stringResource(R.string.omnia_delivery_check_title),
        summary = stringResource(if (hasAccess) R.string.omnia_delivery_check_on else R.string.omnia_delivery_check_off),
        icon = CompoundIcons.CheckCircle(),
        color = OmniaSettingsStyle.Teal,
        onClick = {
            if (hasAccess) {
                showDialog = true
            } else {
                openAccessSettings()
            }
        },
    )

    if (showDialog) {
        AlertDialog(
            onDismissRequest = { showDialog = false },
            title = { Text(stringResource(R.string.omnia_delivery_check_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text(
                                text = stringResource(R.string.omnia_delivery_backup_title),
                                style = ElementTheme.typography.fontBodyLgMedium,
                            )
                            Text(
                                text = stringResource(R.string.omnia_delivery_backup_summary),
                                style = ElementTheme.typography.fontBodySmRegular,
                                color = ElementTheme.colors.textSecondary,
                            )
                        }
                        Switch(
                            checked = backupEnabled,
                            onCheckedChange = {
                                backupEnabled = it
                                OmniaDeliveryCheck.setBackupEnabled(context, it)
                            },
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text(
                                text = stringResource(R.string.omnia_delivery_auto_dismiss_title),
                                style = ElementTheme.typography.fontBodyLgMedium,
                            )
                            Text(
                                text = stringResource(R.string.omnia_delivery_auto_dismiss_summary),
                                style = ElementTheme.typography.fontBodySmRegular,
                                color = ElementTheme.colors.textSecondary,
                            )
                        }
                        Switch(
                            checked = autoDismissEnabled,
                            onCheckedChange = {
                                autoDismissEnabled = it
                                OmniaDeliveryCheck.setAutoDismissEnabled(context, it)
                            },
                        )
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    showDialog = false
                    openAccessSettings()
                }) {
                    Text(stringResource(R.string.omnia_delivery_notification_access))
                }
            },
            confirmButton = {
                TextButton(onClick = { showDialog = false }) {
                    Text(stringResource(R.string.omnia_reported_ads_done))
                }
            },
        )
    }
}
