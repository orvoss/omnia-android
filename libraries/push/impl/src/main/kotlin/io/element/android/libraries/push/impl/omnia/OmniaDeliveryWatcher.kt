/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.push.impl.omnia

import android.app.PendingIntent
import android.content.Intent
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.compose.ui.graphics.toArgb
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import io.element.android.libraries.architecture.bindings
import io.element.android.libraries.omnia.OmniaDeliveryCheck
import io.element.android.libraries.omnia.OmniaNetwork
import io.element.android.libraries.sessionstorage.api.SessionStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber
import kotlin.math.abs
import io.element.android.libraries.omnia.R as OmniaR

/**
 * Omnia: the delivery check's eyes ([OmniaDeliveryCheck]). Sees the networks' own apps' notifications once the user
 * grants notification access, reports each new incoming message's network and time to the server (never its content or
 * sender), auto-dismisses the other app's silent notification once omnia delivers the message, and shows a local backup
 * notification if the bridge hasn't delivered it within [FALLBACK_WAIT_MS].
 * Also the call relay's eyes for apps' own calls (Messenger, WhatsApp, Teams...): see [OmniaAppCalls].
 */
class OmniaDeliveryWatcher : NotificationListenerService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val appCalls by lazy { OmniaAppCalls(applicationContext, scope) }
    private val coordinator by lazy {
        val sessionStore = applicationContext.bindings<OmniaDeliveryWatcherBindings>().sessionStore()
        OmniaDeliveryCoordinator(
            scope = scope,
            localDeliveries = OmniaDeliveryCheck.localDeliveries,
            wasDeliveredLocally = { network, time -> OmniaDeliveryCheck.wasDeliveredLocally(network, time) },
            isBackupEnabled = { OmniaDeliveryCheck.isBackupEnabled(applicationContext) },
            isAutoDismissEnabled = { OmniaDeliveryCheck.isAutoDismissEnabled(applicationContext) },
            reportWatchdog = { network, time ->
                val session = sessionStore.getLatestSession() ?: return@OmniaDeliveryCoordinator OmniaDeliveryCheck.WatchdogResult.Unreachable
                OmniaDeliveryCheck.reportWithResult(session, network, time)
            },
            showBackupNotification = { key, network, message, packageName, contentIntent ->
                showBackupNotification(key, network, message, packageName, contentIntent)
            },
            dismissAppNotification = { key ->
                runCatching { cancelNotification(key) }
                    .onFailure { Timber.w(it, "Omnia delivery check: couldn't dismiss app notification") }
            },
        )
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (sbn.packageName == applicationContext.packageName) return
        appCalls.onPosted(sbn)
        val network = OmniaDeliveryCheck.networkOfPackage[sbn.packageName] ?: return
        val message = OmniaDeliveryCheck.extractIncomingMessage(sbn.notification) ?: return
        val now = System.currentTimeMillis()
        if (message.time < now - OmniaDeliveryCheck.MAX_AGE_MS || message.time > now + FUTURE_MS) return
        coordinator.onAppMessagePosted(
            key = sbn.key,
            network = network,
            message = message,
            packageName = sbn.packageName,
            contentIntent = sbn.notification.contentIntent,
        )
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        if (sbn.packageName == applicationContext.packageName) return
        appCalls.onRemoved(sbn)
        coordinator.onAppNotificationRemoved(sbn.key)
    }

    override fun onDestroy() {
        coordinator.cancelAll()
        scope.cancel()
        super.onDestroy()
    }

    private fun showBackupNotification(
        key: String,
        network: OmniaNetwork,
        message: OmniaDeliveryCheck.IncomingMessage,
        packageName: String,
        contentIntent: PendingIntent?,
    ): Boolean {
        val notificationManager = NotificationManagerCompat.from(applicationContext)
        if (!notificationManager.areNotificationsEnabled()) return false
        notificationManager.createNotificationChannel(
            NotificationChannelCompat.Builder(BACKUP_CHANNEL_ID, NotificationManagerCompat.IMPORTANCE_HIGH)
                .setName(applicationContext.getString(OmniaR.string.omnia_delivery_backup_channel))
                .setVibrationEnabled(true)
                .setLightsEnabled(true)
                .build()
        )
        val title = when {
            message.conversationTitle != null && message.sender != null && message.conversationTitle != message.sender ->
                "${message.sender} · ${message.conversationTitle}"
            else -> message.sender ?: message.conversationTitle ?: network.displayName
        }
        val body = message.text ?: applicationContext.getString(OmniaR.string.omnia_delivery_backup_fallback_body, network.displayName)
        val tapIntent = contentIntent ?: launchAppPendingIntent(packageName, key.hashCode())
        val builder = NotificationCompat.Builder(applicationContext, BACKUP_CHANNEL_ID)
            .setSmallIcon(network.notificationIcon)
            .setColor(network.color.toArgb())
            .setContentTitle(title)
            .setSubText(applicationContext.getString(OmniaR.string.omnia_delivery_backup_subtext, network.displayName))
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setWhen(message.time)
            .setShowWhen(true)
            .setAutoCancel(true)
        if (tapIntent != null) {
            builder.setContentIntent(tapIntent)
        }
        return try {
            notificationManager.notify(BACKUP_NOTIFICATION_TAG, key.hashCode(), builder.build())
            Timber.i("Omnia delivery check: posted backup notification for ${network.bridge}")
            true
        } catch (e: SecurityException) {
            Timber.w(e, "Omnia delivery check: no permission to post backup notification")
            false
        }
    }

    private fun launchAppPendingIntent(packageName: String, requestCode: Int): PendingIntent? {
        val launch = applicationContext.packageManager.getLaunchIntentForPackage(packageName)
            ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ?: return null
        return PendingIntent.getActivity(
            applicationContext,
            requestCode,
            launch,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    companion object {
        private const val FUTURE_MS = 5 * 60 * 1000L
        const val FALLBACK_WAIT_MS = 60_000L
        private const val BACKUP_CHANNEL_ID = "omnia_delivery_backup"
        private const val BACKUP_NOTIFICATION_TAG = "omnia_delivery_backup"
    }
}

/**
 * Coordinates per-notification verification, auto-dismiss, and local backup notifications for [OmniaDeliveryWatcher].
 * Kept independent of Android's [NotificationListenerService] lifecycle so every path is unit-testable.
 */
internal class OmniaDeliveryCoordinator(
    private val scope: CoroutineScope,
    private val localDeliveries: Flow<Pair<OmniaNetwork, Long>>,
    private val wasDeliveredLocally: (OmniaNetwork, Long) -> Boolean,
    private val isBackupEnabled: () -> Boolean,
    private val isAutoDismissEnabled: () -> Boolean,
    private val reportWatchdog: suspend (OmniaNetwork, Long) -> OmniaDeliveryCheck.WatchdogResult,
    private val showBackupNotification: (String, OmniaNetwork, OmniaDeliveryCheck.IncomingMessage, String, PendingIntent?) -> Boolean,
    private val dismissAppNotification: (String) -> Unit,
    private val fallbackWaitMs: Long = OmniaDeliveryWatcher.FALLBACK_WAIT_MS,
    private val localSlackMs: Long = OmniaDeliveryCheck.LOCAL_DELIVERY_SLACK_MS,
) {
    private val lock = Any()
    private val lastSeenByKey = LinkedHashMap<String, Long>()
    private val pendingJobs = HashMap<String, Job>()

    fun onAppMessagePosted(
        key: String,
        network: OmniaNetwork,
        message: OmniaDeliveryCheck.IncomingMessage,
        packageName: String,
        contentIntent: PendingIntent?,
    ) {
        val previousJob: Job?
        synchronized(lock) {
            val prev = lastSeenByKey[key] ?: 0L
            if (message.time <= prev) return
            lastSeenByKey[key] = message.time
            if (lastSeenByKey.size > MAX_TRACKED_KEYS) {
                val oldest = lastSeenByKey.entries.iterator().next().key
                lastSeenByKey.remove(oldest)
            }
            previousJob = pendingJobs.remove(key)
        }
        previousJob?.cancel()

        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                handleMessage(key, network, message, packageName, contentIntent)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.w(e, "Omnia delivery check: verification failed for ${network.bridge}")
            } finally {
                synchronized(lock) {
                    if (pendingJobs[key] === coroutineContext[Job]) {
                        pendingJobs.remove(key)
                    }
                }
            }
        }
        synchronized(lock) {
            pendingJobs[key] = job
        }
        job.start()
    }

    fun onAppNotificationRemoved(key: String) {
        val job = synchronized(lock) {
            lastSeenByKey.remove(key)
            pendingJobs.remove(key)
        }
        job?.cancel()
    }

    fun cancelAll() {
        val jobs = synchronized(lock) {
            val list = pendingJobs.values.toList()
            pendingJobs.clear()
            lastSeenByKey.clear()
            list
        }
        jobs.forEach { it.cancel() }
    }

    private suspend fun handleMessage(
        key: String,
        network: OmniaNetwork,
        message: OmniaDeliveryCheck.IncomingMessage,
        packageName: String,
        contentIntent: PendingIntent?,
    ) {
        // Always report the timestamp to the server watchdog (never content or sender).
        val firstResult = reportWatchdog(network, message.time)
        if (firstResult == OmniaDeliveryCheck.WatchdogResult.Delivered || wasDeliveredLocally(network, message.time)) {
            if (isAutoDismissEnabled()) dismissAppNotification(key)
            return
        }

        // Wait up to fallbackWaitMs, exiting immediately if omnia delivers the message locally.
        val deliveredLocally = withTimeoutOrNull(fallbackWaitMs) {
            coroutineScope {
                val arrived = CompletableDeferred<Unit>()
                val collector = launch(start = CoroutineStart.UNDISPATCHED) {
                    localDeliveries.first { (n, t) -> n == network && abs(t - message.time) <= localSlackMs }
                    arrived.complete(Unit)
                }
                if (wasDeliveredLocally(network, message.time)) {
                    collector.cancel()
                    return@coroutineScope Unit
                }
                try {
                    arrived.await()
                } finally {
                    collector.cancel()
                }
            }
        } != null
        if (deliveredLocally || wasDeliveredLocally(network, message.time)) {
            if (isAutoDismissEnabled()) dismissAppNotification(key)
            return
        }

        // Re-check the server once after the wait: covers muted/hidden chats or messages read on desktop.
        val secondResult = reportWatchdog(network, message.time)
        if (secondResult == OmniaDeliveryCheck.WatchdogResult.Delivered || wasDeliveredLocally(network, message.time)) {
            if (isAutoDismissEnabled()) dismissAppNotification(key)
            return
        }

        if (!isBackupEnabled()) return

        // Bridge missed the message (or the server is unreachable): post a local backup notification.
        val posted = showBackupNotification(key, network, message, packageName, contentIntent)
        if (posted && isAutoDismissEnabled()) {
            dismissAppNotification(key)
        }
    }

    private companion object {
        const val MAX_TRACKED_KEYS = 200
    }
}

@ContributesTo(AppScope::class)
interface OmniaDeliveryWatcherBindings {
    fun sessionStore(): SessionStore
}
