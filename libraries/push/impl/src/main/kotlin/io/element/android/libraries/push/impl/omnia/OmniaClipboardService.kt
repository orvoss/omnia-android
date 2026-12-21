/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.push.impl.omnia

import android.app.Activity
import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.net.ConnectivityManager
import android.net.Network
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.text.format.DateFormat
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Toast
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import io.element.android.libraries.architecture.bindings
import io.element.android.libraries.omnia.OmniaClipboardPayload
import io.element.android.libraries.omnia.OmniaClipboardRead
import io.element.android.libraries.omnia.OmniaClipboardRelay
import io.element.android.libraries.omnia.OmniaClipboardStatus
import io.element.android.libraries.omnia.OmniaRelay
import io.element.android.libraries.omnia.OmniaRelayResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import timber.log.Timber
import java.util.Date
import java.util.concurrent.TimeUnit
import io.element.android.libraries.omnia.R as OmniaR

/**
 * Matches Android's `ClipboardService` / Samsung `SemClipboardService` log line emitted when a background app's
 * registered `OnPrimaryClipChangedListener` is denied clipboard access upon a copy in another app (ClipCascade method).
 */
internal fun isClipboardDenialLogLine(line: String, packageName: String): Boolean {
    if (!line.contains(packageName)) return false
    return line.contains("Denying clipboard access", ignoreCase = true) ||
        (line.contains("clipboard", ignoreCase = true) && line.contains("denied", ignoreCase = true))
}

/**
 * How long to wait before capturing a copy detected at [now], or null when it was the one just captured (or received: writing
 * it is a copy too), whose log lines come in a burst. Captures are [CAPTURE_COOLDOWN_MS] apart, so a copy within that of the
 * last one is captured when it's over.
 */
internal fun clipboardCaptureDelay(now: Long, lastCaptureAt: Long, lastReceivedAt: Long): Long? {
    val since = now - maxOf(lastCaptureAt, lastReceivedAt)
    return when {
        // The phone's clock was turned back.
        since < 0 -> 0
        since < CAPTURE_BURST_MS -> null
        else -> (CAPTURE_COOLDOWN_MS - since).coerceAtLeast(0)
    }
}

private const val CAPTURE_BURST_MS = 500L
private const val CAPTURE_COOLDOWN_MS = 2_000L

/**
 * Notification builders for Clipboard Sync's channels:
 * - [STATUS_CHANNEL_ID]: optional always-on silent notification that keeps a dedicated clipboard icon in the status bar.
 * - [STATUS_MINIMIZED_CHANNEL_ID]: `IMPORTANCE_MIN` channel with no status bar icon, used only if the always-on status
 *   notification is turned off while ADB automatic background capture still requires the foreground service to stay alive.
 * - [ALERT_CHANNEL_ID]: separate alerting notification with a dedicated clipboard-error icon that pops up on errors or stops.
 */
object OmniaClipboardNotifications {
    private const val LEGACY_STATUS_CHANNEL_ID = OmniaClipboardRelay.LEGACY_STATUS_CHANNEL_ID
    const val STATUS_CHANNEL_ID = "omnia_clipboard_status_icon"
    const val STATUS_MINIMIZED_CHANNEL_ID = OmniaClipboardRelay.STATUS_MINIMIZED_CHANNEL_ID
    const val ALERT_CHANNEL_ID = OmniaClipboardRelay.ALERT_CHANNEL_ID
    const val STATUS_NOTIFICATION_ID = OmniaClipboardRelay.STATUS_NOTIFICATION_ID
    const val STATUS_SILENT_NOTIFICATION_ID = OmniaClipboardRelay.STATUS_SILENT_NOTIFICATION_ID
    const val ALERT_NOTIFICATION_ID = OmniaClipboardRelay.ALERT_NOTIFICATION_ID

    fun statusNotificationId(context: Context): Int =
        if (OmniaClipboardRelay.isStatusNotificationEnabled(context)) STATUS_NOTIFICATION_ID else STATUS_SILENT_NOTIFICATION_ID

    // Once per channels version and language, not on every status update (OmniaClipboardRelay.setUpChannelOnce).
    fun ensureStatusChannel(context: Context) {
        val name = context.getString(OmniaR.string.omnia_clipboard_relay_status_channel)
        OmniaClipboardRelay.setUpChannelOnce(context, STATUS_CHANNEL_ID, name) { manager ->
            manager.deleteNotificationChannel(LEGACY_STATUS_CHANNEL_ID)
            manager.createNotificationChannel(
                NotificationChannelCompat.Builder(STATUS_CHANNEL_ID, NotificationManagerCompat.IMPORTANCE_DEFAULT)
                    .setName(name)
                    .setShowBadge(false)
                    .setVibrationEnabled(false)
                    .setSound(null, null)
                    .build()
            )
        }
    }

    fun ensureSilentStatusChannel(context: Context) {
        val name = context.getString(OmniaR.string.omnia_clipboard_relay_status_silent_channel)
        OmniaClipboardRelay.setUpChannelOnce(context, STATUS_MINIMIZED_CHANNEL_ID, name) { manager ->
            manager.deleteNotificationChannel(LEGACY_STATUS_CHANNEL_ID)
            manager.createNotificationChannel(
                NotificationChannelCompat.Builder(STATUS_MINIMIZED_CHANNEL_ID, NotificationManagerCompat.IMPORTANCE_MIN)
                    .setName(name)
                    .setShowBadge(false)
                    .setVibrationEnabled(false)
                    .setSound(null, null)
                    .build()
            )
        }
    }

    fun ensureAlertChannel(context: Context) {
        OmniaClipboardRelay.ensureAlertChannel(context)
    }

    fun buildStatusNotification(context: Context, status: OmniaClipboardStatus): Notification {
        val showStatusIcon = OmniaClipboardRelay.isStatusNotificationEnabled(context)
        val channelId = if (showStatusIcon) {
            ensureStatusChannel(context)
            STATUS_CHANNEL_ID
        } else {
            ensureSilentStatusChannel(context)
            STATUS_MINIMIZED_CHANNEL_ID
        }
        val canSend = OmniaClipboardRelay.isSendEnabled(context)
        val canReceive = OmniaClipboardRelay.isReceiveEnabled(context)
        val body = when (status) {
            is OmniaClipboardStatus.Error -> context.getString(OmniaR.string.omnia_clipboard_relay_status_error, status.reason)
            is OmniaClipboardStatus.Healthy -> when {
                !canSend && !canReceive -> context.getString(OmniaR.string.omnia_clipboard_relay_status_paused)
                !canSend -> context.getString(OmniaR.string.omnia_clipboard_relay_status_receive_only)
                else -> status.lastSyncedAt?.let { ts ->
                    val formatted = DateFormat.getTimeFormat(context).format(Date(ts))
                    context.getString(OmniaR.string.omnia_clipboard_relay_status_last_synced, formatted)
                } ?: context.getString(
                    if (OmniaClipboardRelay.hasAutomaticBackgroundSync(context)) {
                        OmniaR.string.omnia_clipboard_relay_status_auto
                    } else {
                        OmniaR.string.omnia_clipboard_relay_status_ready
                    }
                )
            }
        }
        val builder = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(OmniaR.drawable.ic_omnia_notification_clipboard)
            .setColor(OmniaClipboardRelay.COLOR_STATUS_BLUE)
            .setContentTitle(context.getString(OmniaR.string.omnia_clipboard_relay_status_title))
            .setContentText(body)
            .setGroup(OmniaClipboardRelay.STATUS_NOTIFICATION_GROUP)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setVisibility(NotificationCompat.VISIBILITY_SECRET)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
        if (showStatusIcon) {
            val dismissedIntent = Intent(context, OmniaClipboardEventReceiver::class.java)
                .setAction(OmniaClipboardRelay.ACTION_STATUS_DISMISSED)
            val pendingDismissed = PendingIntent.getBroadcast(
                context,
                STATUS_NOTIFICATION_ID + 200,
                dismissedIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            builder.setDeleteIntent(pendingDismissed)
        } else {
            builder.setSilent(true)
                .setPriority(NotificationCompat.PRIORITY_MIN)
        }
        if (canSend) {
            val syncNowIntent = Intent(context, OmniaClipboardSyncActivity::class.java)
                .setAction(OmniaClipboardSyncActivity.ACTION_SYNC_NOW)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
            val pendingSyncNow = PendingIntent.getActivity(
                context,
                STATUS_NOTIFICATION_ID,
                syncNowIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            builder.addAction(0, context.getString(OmniaR.string.omnia_clipboard_relay_sync_now), pendingSyncNow)
        }
        context.packageManager.getLaunchIntentForPackage(context.packageName)?.let { launchIntent ->
            val settingsIntent = Intent(launchIntent)
                .putExtra(OmniaClipboardRelay.EXTRA_OPEN_CLIPBOARD_SETTINGS, true)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            val pendingOpen = PendingIntent.getActivity(
                context,
                STATUS_NOTIFICATION_ID + 100,
                settingsIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            builder.setContentIntent(pendingOpen)
        }
        return builder.build()
    }

    fun buildStoppedAlertNotification(context: Context): Notification {
        ensureAlertChannel(context)
        val restartIntent = Intent(context, OmniaClipboardSyncActivity::class.java)
            .setAction(OmniaClipboardSyncActivity.ACTION_RESTART)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
        val pendingRestart = PendingIntent.getActivity(
            context,
            ALERT_NOTIFICATION_ID,
            restartIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(context, ALERT_CHANNEL_ID)
            .setSmallIcon(OmniaR.drawable.ic_omnia_notification_clipboard_error)
            .setColor(OmniaClipboardRelay.COLOR_ERROR_RED)
            .setContentTitle(context.getString(OmniaR.string.omnia_clipboard_relay_alert_stopped_title))
            .setContentText(context.getString(OmniaR.string.omnia_clipboard_relay_alert_stopped_body))
            .setGroup(OmniaClipboardRelay.ALERT_NOTIFICATION_GROUP)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_ERROR)
            .setAutoCancel(true)
            .setContentIntent(pendingRestart)
            .addAction(0, context.getString(OmniaR.string.omnia_clipboard_relay_alert_restart), pendingRestart)
            .build()
    }

    fun showStoppedAlert(context: Context) {
        val notification = buildStoppedAlertNotification(context)
        try {
            NotificationManagerCompat.from(context).notify(ALERT_NOTIFICATION_ID, notification)
        } catch (e: SecurityException) {
            Timber.w(e, "No permission to post clipboard stopped alert")
        }
    }

    fun buildErrorAlertNotification(context: Context, reason: String): Notification =
        OmniaClipboardRelay.buildErrorAlertNotification(context, reason)

    fun showErrorAlert(context: Context, reason: String) {
        OmniaClipboardRelay.showErrorAlert(context, reason)
    }

    fun cancelAlert(context: Context) {
        OmniaClipboardRelay.cancelErrorAlert(context)
    }
}

/**
 * Persistent foreground service keeping Clipboard Sync active, exposing a silent ongoing status notification
 * (with a 1-tap "Sync now" action), optionally monitoring background copies automatically via `READ_LOGS` +
 * `SYSTEM_ALERT_WINDOW` (ClipCascade's ADB method), periodically checking relay reachability, recovering automatically
 * when connectivity returns, and posting a separate alert notification if syncing fails or the service stops.
 */
class OmniaClipboardService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mainHandler = Handler(Looper.getMainLooper())
    private var isForeground = false
    private var activeStatusNotificationId: Int? = null
    private var activeStatusChannelId: String? = null
    private var intentionalStop = false
    private var consecutiveFailures = 0
    private var hadBackgroundMonitor = false
    private var consecutiveLogcatFailures = 0
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var clipboardListenerRegistered = false
    private var logcatJob: Job? = null
    @Volatile
    private var logcatProcess: Process? = null
    @Volatile
    private var lastOverlayCaptureAtMs: Long = 0L
    private var activeOverlayView: View? = null
    private var pendingClipJob: Job? = null

    private val overlayCapture = Runnable {
        // With omnia open, MainActivity reads the clipboard.
        if (!OmniaClipboardRelay.isAppForeground) {
            lastOverlayCaptureAtMs = System.currentTimeMillis()
            captureClipboardViaOverlay()
        }
    }

    private val backgroundClipListener = ClipboardManager.OnPrimaryClipChangedListener {
        // Capture ClipData immediately, then read/zip/hash off the main thread.
        val clip = OmniaClipboardRelay.capturePrimaryClip(this) ?: return@OnPrimaryClipChangedListener
        val appContext = applicationContext
        serviceScope.launch {
            relayClipInBackground(appContext, clip)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val notification = OmniaClipboardNotifications.buildStatusNotification(this, OmniaClipboardRelay.status.value)
        val notificationId = OmniaClipboardNotifications.statusNotificationId(this)
        val serviceType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        } else {
            0
        }
        runCatching {
            ServiceCompat.startForeground(this, notificationId, notification, serviceType)
        }.onSuccess {
            isForeground = true
            activeStatusNotificationId = notificationId
            activeStatusChannelId = NotificationCompat.getChannelId(notification)
            OmniaClipboardRelay.isServiceRunning = true
            if (OmniaClipboardRelay.status.value !is OmniaClipboardStatus.Error) {
                OmniaClipboardNotifications.cancelAlert(this)
            }
            OmniaClipboardWatchdogWorker.schedule(this)
            observeStatus()
            registerNetworkRecovery()
            startHealthMonitor()
            ensureBackgroundMonitorStarted()
        }.onFailure {
            Timber.w(it, "Could not start OmniaClipboardService in foreground")
            isForeground = false
            if (OmniaClipboardRelay.shouldRunService(this)) {
                OmniaClipboardNotifications.showStoppedAlert(this)
            }
            stopSelf()
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!OmniaClipboardRelay.shouldRunService(this) || intent?.action == OmniaClipboardRelay.ACTION_STOP_SERVICE) {
            intentionalStop = true
            if (!OmniaClipboardRelay.isEnabled(this)) {
                OmniaClipboardWatchdogWorker.cancel(this)
                OmniaClipboardRecoveryWorker.cancel(this)
                OmniaClipboardNotifications.cancelAlert(this)
            } else {
                OmniaClipboardWatchdogWorker.schedule(this)
            }
            stopSelf()
            return START_NOT_STICKY
        }
        if (!isForeground) {
            stopSelf()
            return START_NOT_STICKY
        }
        ensureBackgroundMonitorStarted()
        updateStatusNotification(OmniaClipboardRelay.status.value)
        if (intent?.action == OmniaClipboardRelay.ACTION_CHECK_HEALTH) {
            serviceScope.launch { runHealthCheck(alertImmediately = true) }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        stopBackgroundMonitor()
        unregisterNetworkRecovery()
        serviceScope.cancel()
        OmniaClipboardRelay.isServiceRunning = false
        if (!intentionalStop && OmniaClipboardRelay.shouldRunService(this)) {
            OmniaClipboardNotifications.showStoppedAlert(this)
        } else if (!OmniaClipboardRelay.isEnabled(this)) {
            OmniaClipboardWatchdogWorker.cancel(this)
            OmniaClipboardRecoveryWorker.cancel(this)
            OmniaClipboardNotifications.cancelAlert(this)
        }
        super.onDestroy()
    }

    /**
     * Starts ClipCascade-style automatic background clipboard monitoring when both `READ_LOGS` and
     * `SYSTEM_ALERT_WINDOW` have been granted (via ADB or system settings).
     */
    private fun ensureBackgroundMonitorStarted() {
        if (!OmniaClipboardRelay.isSendEnabled(this) || !OmniaClipboardRelay.hasAutomaticBackgroundSync(this)) {
            val permissionsRevoked = hadBackgroundMonitor &&
                OmniaClipboardRelay.isSendEnabled(this) &&
                !OmniaClipboardRelay.hasAutomaticBackgroundSync(this)
            hadBackgroundMonitor = false
            stopBackgroundMonitor()
            if (permissionsRevoked) {
                OmniaClipboardRelay.markError(getString(OmniaR.string.omnia_clipboard_relay_error_background_monitor))
            }
            updateStatusNotification(OmniaClipboardRelay.status.value)
            return
        }
        if (!clipboardListenerRegistered) {
            runCatching {
                getSystemService(ClipboardManager::class.java)?.addPrimaryClipChangedListener(backgroundClipListener)
                clipboardListenerRegistered = true
            }.onFailure {
                Timber.w(it, "Could not register background clipboard listener")
            }
        }
        if (logcatJob?.isActive == true) return
        hadBackgroundMonitor = true
        consecutiveLogcatFailures = 0
        OmniaClipboardRelay.isBackgroundMonitorActive = true
        updateStatusNotification(OmniaClipboardRelay.status.value)
        logcatJob = serviceScope.launch {
            while (isActive && OmniaClipboardRelay.isEnabled(this@OmniaClipboardService) &&
                OmniaClipboardRelay.hasAutomaticBackgroundSync(this@OmniaClipboardService)
            ) {
                try {
                    val process = ProcessBuilder(
                        "logcat",
                        "-v",
                        "brief",
                        "-T",
                        "1",
                        "ClipboardService:W",
                        "SemClipboardService:W",
                        "*:S",
                    ).redirectErrorStream(true).start()
                    logcatProcess = process
                    process.inputStream.bufferedReader().useLines { lines ->
                        for (line in lines) {
                            if (!isActive) break
                            consecutiveLogcatFailures = 0
                            if (isClipboardDenialLogLine(line, packageName)) {
                                onBackgroundCopyDetected()
                            }
                        }
                    }
                    process.waitFor()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (isActive) {
                        Timber.w(e, "Clipboard logcat monitor stopped")
                        consecutiveLogcatFailures++
                        if (consecutiveLogcatFailures >= LOGCAT_FAILURES_BEFORE_ALERT) {
                            OmniaClipboardRelay.markError(getString(OmniaR.string.omnia_clipboard_relay_error_background_monitor))
                        }
                    }
                } finally {
                    logcatProcess?.destroyForcibly()
                    logcatProcess = null
                }
                if (isActive) delay(LOGCAT_RESTART_BACKOFF_MS)
            }
            OmniaClipboardRelay.isBackgroundMonitorActive = false
        }
    }

    private fun stopBackgroundMonitor() {
        OmniaClipboardRelay.isBackgroundMonitorActive = false
        logcatJob?.cancel()
        logcatJob = null
        logcatProcess?.destroyForcibly()
        logcatProcess = null
        if (clipboardListenerRegistered) {
            runCatching {
                getSystemService(ClipboardManager::class.java)?.removePrimaryClipChangedListener(backgroundClipListener)
            }
            clipboardListenerRegistered = false
        }
        mainHandler.removeCallbacks(overlayCapture)
        mainHandler.post { removeActiveOverlay() }
    }

    private fun onBackgroundCopyDetected() {
        if (OmniaClipboardRelay.isAppForeground) return
        val wait = clipboardCaptureDelay(
            now = System.currentTimeMillis(),
            lastCaptureAt = lastOverlayCaptureAtMs,
            lastReceivedAt = OmniaClipboardRelay.lastReceivedAtMs,
        ) ?: return
        // One capture for all the copies made meanwhile: it reads the newest.
        mainHandler.removeCallbacks(overlayCapture)
        mainHandler.postDelayed(overlayCapture, wait)
    }

    /**
     * Attaches an invisible 1x1 focusable overlay window for a few milliseconds so Android's `ClipboardService`
     * grants focus-based clipboard read access without leaving the user's current app.
     */
    private fun captureClipboardViaOverlay() {
        if (!OmniaClipboardRelay.hasOverlayPermission(this) || activeOverlayView != null) return
        val windowManager = getSystemService(WindowManager::class.java) ?: return
        var finished = false
        lateinit var timeoutRunnable: Runnable
        val focusView = object : View(this) {
            override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
                super.onWindowFocusChanged(hasWindowFocus)
                if (!hasWindowFocus || finished) return
                finished = true
                mainHandler.removeCallbacks(timeoutRunnable)
                val clip = OmniaClipboardRelay.capturePrimaryClip(this@OmniaClipboardService)
                removeActiveOverlay()
                if (clip != null) {
                    val appContext = applicationContext
                    serviceScope.launch {
                        relayClipInBackground(appContext, clip)
                    }
                }
            }
        }.apply {
            isFocusable = true
            isFocusableInTouchMode = true
        }
        timeoutRunnable = Runnable {
            if (!finished) {
                finished = true
                removeActiveOverlay()
            }
        }
        val params = WindowManager.LayoutParams(
            1,
            1,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
        }
        runCatching {
            activeOverlayView = focusView
            windowManager.addView(focusView, params)
            focusView.requestFocus()
            mainHandler.postDelayed(timeoutRunnable, OVERLAY_FOCUS_TIMEOUT_MS)
        }.onFailure {
            Timber.w(it, "Could not attach clipboard capture overlay")
            activeOverlayView = null
        }
    }

    private fun removeActiveOverlay() {
        val view = activeOverlayView ?: return
        activeOverlayView = null
        runCatching {
            getSystemService(WindowManager::class.java)?.removeViewImmediate(view)
        }
    }

    private fun relayClipInBackground(context: Context, clip: ClipData) {
        when (val read = OmniaClipboardRelay.readClip(context, clip)) {
            is OmniaClipboardRead.Ready -> if (!OmniaClipboardRelay.isAlreadySynced(read.payload)) relayPayloadInBackground(read.payload)
            is OmniaClipboardRead.TooLarge -> if (OmniaClipboardRelay.isSendEnabled(context) && OmniaClipboardRelay.shouldReportTooLarge(read.key)) {
                val reason = OmniaClipboardRelay.errorMessage(context, read.result)
                if (OmniaClipboardRelay.isAppForeground) {
                    OmniaClipboardRelay.notifyFailed(reason)
                } else {
                    val toastText = "${context.getString(OmniaR.string.omnia_clipboard_relay_failed_title)}: $reason"
                    mainHandler.post { Toast.makeText(context, toastText, Toast.LENGTH_SHORT).show() }
                }
            }
            OmniaClipboardRead.Nothing -> Unit
        }
    }

    private fun relayPayloadInBackground(payload: OmniaClipboardPayload) {
        val appContext = applicationContext
        if (!OmniaClipboardRelay.isSendEnabled(appContext)) return
        serviceScope.launch {
            val session = runCatching { appContext.bindings<OmniaCallRelayBindings>().sessionStore().getLatestSession() }.getOrNull()
            if (session == null) {
                val reason = appContext.getString(OmniaR.string.omnia_clipboard_relay_error_no_session)
                OmniaClipboardRelay.markError(reason)
                OmniaClipboardRelay.showErrorAlert(appContext, reason)
                if (!OmniaClipboardRelay.isAppForeground) {
                    val toastText = "${appContext.getString(OmniaR.string.omnia_clipboard_relay_failed_title)}: $reason"
                    mainHandler.post { Toast.makeText(appContext, toastText, Toast.LENGTH_SHORT).show() }
                }
                return@launch
            }
            val result = OmniaClipboardRelay.sendPayloadWithResult(appContext, session, payload)
            if (!OmniaClipboardRelay.isAppForeground) {
                val toastText = when (result) {
                    OmniaRelayResult.Ok -> when (payload) {
                        is OmniaClipboardPayload.Image -> appContext.getString(OmniaR.string.omnia_clipboard_relay_image_synced)
                        is OmniaClipboardPayload.FilePayload -> appContext.getString(OmniaR.string.omnia_clipboard_relay_file_synced)
                        is OmniaClipboardPayload.Text -> appContext.getString(OmniaR.string.omnia_clipboard_relay_synced)
                    }
                    else -> "${appContext.getString(OmniaR.string.omnia_clipboard_relay_failed_title)}: ${OmniaClipboardRelay.errorMessage(appContext, result)}"
                }
                mainHandler.post { Toast.makeText(appContext, toastText, Toast.LENGTH_SHORT).show() }
            }
        }
    }

    private fun registerNetworkRecovery() {
        val connectivity = getSystemService(ConnectivityManager::class.java) ?: return
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                if (OmniaClipboardRelay.status.value is OmniaClipboardStatus.Error) {
                    serviceScope.launch { runHealthCheck(alertImmediately = false) }
                }
            }
        }
        runCatching {
            connectivity.registerDefaultNetworkCallback(callback)
            networkCallback = callback
        }.onFailure {
            Timber.w(it, "Could not register network callback for clipboard sync")
        }
    }

    private fun unregisterNetworkRecovery() {
        val callback = networkCallback ?: return
        networkCallback = null
        runCatching {
            getSystemService(ConnectivityManager::class.java)?.unregisterNetworkCallback(callback)
        }
    }

    private fun updateStatusNotification(status: OmniaClipboardStatus) {
        val notification = OmniaClipboardNotifications.buildStatusNotification(this, status)
        val targetId = OmniaClipboardNotifications.statusNotificationId(this)
        val newChannelId = NotificationCompat.getChannelId(notification)
        val previousId = activeStatusNotificationId
        if ((previousId != null && previousId != targetId) ||
            (activeStatusChannelId != null && activeStatusChannelId != newChannelId)
        ) {
            val serviceType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            } else {
                0
            }
            val switched = runCatching {
                ServiceCompat.startForeground(this, targetId, notification, serviceType)
                true
            }.onFailure {
                Timber.w(it, "Could not switch clipboard status notification channel")
            }.getOrDefault(false)
            if (switched) {
                if (previousId != null && previousId != targetId) {
                    NotificationManagerCompat.from(this).cancel(previousId)
                }
                activeStatusNotificationId = targetId
                activeStatusChannelId = newChannelId
                return
            }
        }
        activeStatusNotificationId = targetId
        activeStatusChannelId = newChannelId
        try {
            NotificationManagerCompat.from(this)
                .notify(targetId, notification)
        } catch (e: SecurityException) {
            Timber.w(e, "No permission to update clipboard status notification")
        }
    }

    private fun observeStatus() {
        serviceScope.launch {
            OmniaClipboardRelay.status.collect { status ->
                updateStatusNotification(status)
                when (status) {
                    is OmniaClipboardStatus.Error -> {
                        OmniaClipboardNotifications.showErrorAlert(this@OmniaClipboardService, status.reason)
                        retryPendingClip()
                    }
                    is OmniaClipboardStatus.Healthy -> {
                        consecutiveFailures = 0
                        OmniaClipboardNotifications.cancelAlert(this@OmniaClipboardService)
                    }
                }
            }
        }
    }

    /** Tries a clip that couldn't be sent again after a while, without waiting for the network to change or the next health check. */
    private fun retryPendingClip() {
        if (pendingClipJob?.isActive == true) return
        pendingClipJob = serviceScope.launch {
            for (wait in PENDING_CLIP_RETRY_DELAYS_MS) {
                delay(wait)
                if (!OmniaClipboardRelay.hasPendingClip()) break
                runHealthCheck(alertImmediately = false)
            }
        }
    }

    private fun startHealthMonitor() {
        serviceScope.launch {
            while (true) {
                delay(HEALTH_CHECK_INTERVAL_MS)
                if (!OmniaClipboardRelay.shouldRunService(this@OmniaClipboardService)) break
                runHealthCheck(alertImmediately = false)
            }
        }
    }

    private suspend fun runHealthCheck(alertImmediately: Boolean) {
        val session = runCatching { applicationContext.bindings<OmniaCallRelayBindings>().sessionStore().getLatestSession() }.getOrNull()
        if (session == null) {
            OmniaClipboardRelay.markError(getString(OmniaR.string.omnia_clipboard_relay_error_no_session))
            return
        }
        when (val result = OmniaRelay.checkHealth(session)) {
            OmniaRelayResult.Ok -> {
                consecutiveFailures = 0
                OmniaClipboardRelay.recover(this, session)
            }
            else -> {
                consecutiveFailures++
                if (alertImmediately || consecutiveFailures >= FAILURES_BEFORE_ALERT) {
                    OmniaClipboardRelay.markError(OmniaClipboardRelay.errorMessage(this, result))
                }
            }
        }
    }

    companion object {
        private const val HEALTH_CHECK_INTERVAL_MS = 10 * 60_000L
        private const val FAILURES_BEFORE_ALERT = 2
        private const val LOGCAT_FAILURES_BEFORE_ALERT = 3
        private val PENDING_CLIP_RETRY_DELAYS_MS = listOf(15_000L, 60_000L, 3 * 60_000L, 5 * 60_000L)
        private const val OVERLAY_FOCUS_TIMEOUT_MS = 500L
        private const val LOGCAT_RESTART_BACKOFF_MS = 15_000L
    }
}

/**
 * Periodic WorkManager watchdog (every 15 min):
 * - When [OmniaClipboardRelay.shouldRunService] is true, catches silent OS process kills (`SIGKILL`) where
 *   [OmniaClipboardService.onDestroy] never ran and restarts the service (or alerts if Android blocks background FGS start).
 * - When the always-on status notification is off and no FGS is running, checks relay health directly so server/network
 *   outages still pop up the clipboard-error icon and auto-clear once healthy again.
 */
class OmniaClipboardWatchdogWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        if (!OmniaClipboardRelay.isEnabled(applicationContext)) {
            cancel(applicationContext)
            OmniaClipboardRecoveryWorker.cancel(applicationContext)
            return Result.success()
        }
        if (OmniaClipboardRelay.shouldRunService(applicationContext)) {
            if (!OmniaClipboardRelay.isServiceRunning) {
                if (!OmniaClipboardRelay.syncService(applicationContext)) {
                    OmniaClipboardNotifications.showStoppedAlert(applicationContext)
                }
            }
            return Result.success()
        }
        val session = runCatching { applicationContext.bindings<OmniaCallRelayBindings>().sessionStore().getLatestSession() }.getOrNull()
        if (session == null) {
            val reason = applicationContext.getString(OmniaR.string.omnia_clipboard_relay_error_no_session)
            OmniaClipboardRelay.markError(reason)
            OmniaClipboardRelay.showErrorAlert(applicationContext, reason)
            return Result.success()
        }
        when (val result = OmniaRelay.checkHealth(session)) {
            OmniaRelayResult.Ok -> {
                OmniaClipboardRelay.recover(applicationContext, session)
                if (!OmniaClipboardRelay.hasPendingClip()) OmniaClipboardRecoveryWorker.cancel(applicationContext)
            }
            else -> {
                val reason = OmniaClipboardRelay.errorMessage(applicationContext, result)
                OmniaClipboardRelay.markError(reason)
                OmniaClipboardRelay.showErrorAlert(applicationContext, reason)
            }
        }
        return Result.success()
    }

    companion object {
        private const val WORK_NAME = "omnia_clipboard_watchdog"

        fun schedule(context: Context) {
            runCatching {
                val request = PeriodicWorkRequestBuilder<OmniaClipboardWatchdogWorker>(15, TimeUnit.MINUTES).build()
                WorkManager.getInstance(context).enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, request)
            }.onFailure {
                Timber.w(it, "Could not schedule clipboard watchdog")
            }
        }

        fun cancel(context: Context) {
            runCatching {
                WorkManager.getInstance(context).cancelUniqueWork(WORK_NAME)
            }.onFailure {
                Timber.w(it, "Could not cancel clipboard watchdog")
            }
        }
    }
}

/**
 * One-shot connectivity-constrained WorkManager job scheduled when an error occurs while [OmniaClipboardService] is not
 * running (always-on notification turned off), so the error icon auto-clears, and a clip that couldn't be sent
 * is sent, as soon as the network returns and the server answers.
 */
class OmniaClipboardRecoveryWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        if (!OmniaClipboardRelay.isEnabled(applicationContext)) {
            return Result.success()
        }
        val session = runCatching { applicationContext.bindings<OmniaCallRelayBindings>().sessionStore().getLatestSession() }.getOrNull()
            ?: return Result.success()
        if (OmniaRelay.checkHealth(session) is OmniaRelayResult.Ok) {
            OmniaClipboardRelay.recover(applicationContext, session)
        }
        // Again, with WorkManager's growing delays, while a clip still waits (at most OmniaPendingClip.MAX_AGE_MS).
        return if (OmniaClipboardRelay.hasPendingClip()) Result.retry() else Result.success()
    }

    companion object {
        private const val WORK_NAME = "omnia_clipboard_recovery"

        fun schedule(context: Context) {
            runCatching {
                val constraints = Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()
                val request = OneTimeWorkRequestBuilder<OmniaClipboardRecoveryWorker>()
                    .setConstraints(constraints)
                    .build()
                WorkManager.getInstance(context).enqueueUniqueWork(WORK_NAME, ExistingWorkPolicy.REPLACE, request)
            }.onFailure {
                Timber.w(it, "Could not schedule clipboard recovery worker")
            }
        }

        fun cancel(context: Context) {
            runCatching {
                WorkManager.getInstance(context).cancelUniqueWork(WORK_NAME)
            }.onFailure {
                Timber.w(it, "Could not cancel clipboard recovery worker")
            }
        }
    }
}

/**
 * Internal receiver bridging [OmniaClipboardRelay] events to WorkManager and restoring the always-on status bar
 * notification if it is swiped away on Android 14+.
 */
class OmniaClipboardEventReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            OmniaClipboardRelay.ACTION_STATUS_DISMISSED -> {
                if (OmniaClipboardRelay.shouldRunService(context) && OmniaClipboardRelay.isStatusNotificationEnabled(context)) {
                    val notification = OmniaClipboardNotifications.buildStatusNotification(context, OmniaClipboardRelay.status.value)
                    try {
                        NotificationManagerCompat.from(context)
                            .notify(OmniaClipboardNotifications.STATUS_NOTIFICATION_ID, notification)
                    } catch (e: SecurityException) {
                        Timber.w(e, "No permission to restore dismissed clipboard status notification")
                    }
                }
            }
            OmniaClipboardRelay.ACTION_SYNC_WATCHDOG -> {
                if (OmniaClipboardRelay.isEnabled(context)) {
                    OmniaClipboardWatchdogWorker.schedule(context)
                } else {
                    OmniaClipboardWatchdogWorker.cancel(context)
                    OmniaClipboardRecoveryWorker.cancel(context)
                }
            }
            OmniaClipboardRelay.ACTION_SCHEDULE_RECOVERY -> {
                if (OmniaClipboardRelay.isEnabled(context) && !OmniaClipboardRelay.isServiceRunning) {
                    OmniaClipboardRecoveryWorker.schedule(context)
                }
            }
        }
    }
}

/** Restarts [OmniaClipboardService] / health watchdog after device reboot or app update, or alerts if Android blocks FGS start. */
class OmniaClipboardBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        if (!OmniaClipboardRelay.isEnabled(context)) return
        if (intent.action == Intent.ACTION_BOOT_COMPLETED && !OmniaClipboardRelay.isStartOnBootEnabled(context)) return
        OmniaClipboardWatchdogWorker.schedule(context)
        if (OmniaClipboardRelay.shouldRunService(context) && !OmniaClipboardRelay.syncService(context)) {
            OmniaClipboardNotifications.showStoppedAlert(context)
        }
    }
}

/**
 * Tiny transparent trampoline Activity launched from the Clipboard Sync notifications:
 * - [ACTION_SYNC_NOW]: briefly gains window focus to read the clipboard on Android 10+, relays it, and exits immediately.
 * - [ACTION_RESTART]: restarts [OmniaClipboardService] from a user-initiated notification tap.
 * - [ACTION_RETRY]: restarts [OmniaClipboardService] if needed, runs an immediate health check, sends the clip that couldn't be sent, and shows feedback.
 */
class OmniaClipboardSyncActivity : Activity() {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var handled = false
    private val safetyTimeout = Runnable {
        if (!handled) {
            handled = true
            finishWithoutAnimation()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        when (intent?.action) {
            ACTION_RESTART -> {
                handled = true
                OmniaClipboardRelay.syncService(this)
                OmniaClipboardNotifications.cancelAlert(this)
                Toast.makeText(this, OmniaR.string.omnia_clipboard_relay_restarted, Toast.LENGTH_SHORT).show()
                finishWithoutAnimation()
            }
            ACTION_RETRY -> {
                handled = true
                if (OmniaClipboardRelay.shouldRunService(this) && !OmniaClipboardRelay.isServiceRunning) {
                    OmniaClipboardRelay.syncService(this)
                }
                val appContext = applicationContext
                CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                    val session = runCatching { appContext.bindings<OmniaCallRelayBindings>().sessionStore().getLatestSession() }.getOrNull()
                    val toastMessage = if (session == null) {
                        val reason = appContext.getString(OmniaR.string.omnia_clipboard_relay_error_no_session)
                        OmniaClipboardRelay.markError(reason)
                        OmniaClipboardRelay.showErrorAlert(appContext, reason)
                        reason
                    } else {
                        when (val result = OmniaRelay.checkHealth(session)) {
                            OmniaRelayResult.Ok -> when (val sent = OmniaClipboardRelay.recover(appContext, session)) {
                                null -> appContext.getString(OmniaR.string.omnia_clipboard_relay_working_again)
                                OmniaRelayResult.Ok -> appContext.getString(OmniaR.string.omnia_clipboard_relay_synced)
                                else -> OmniaClipboardRelay.errorMessage(appContext, sent)
                            }
                            else -> {
                                val reason = OmniaClipboardRelay.errorMessage(appContext, result)
                                OmniaClipboardRelay.markError(reason)
                                OmniaClipboardRelay.showErrorAlert(appContext, reason)
                                reason
                            }
                        }
                    }
                    Handler(Looper.getMainLooper()).post {
                        Toast.makeText(appContext, toastMessage, Toast.LENGTH_SHORT).show()
                    }
                }
                finishWithoutAnimation()
            }
            else -> {
                // Never leave the transparent activity invisibly intercepting touches if focus doesn't arrive.
                mainHandler.postDelayed(safetyTimeout, FOCUS_SAFETY_TIMEOUT_MS)
            }
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus || handled) return
        handled = true
        mainHandler.removeCallbacks(safetyTimeout)
        if (!OmniaClipboardRelay.isEnabled(this)) {
            finishWithoutAnimation()
            return
        }
        if (!OmniaClipboardRelay.isSendEnabled(this)) {
            Toast.makeText(this, OmniaR.string.omnia_clipboard_relay_send_disabled, Toast.LENGTH_SHORT).show()
            finishWithoutAnimation()
            return
        }
        if (OmniaClipboardRelay.shouldRunService(this) && !OmniaClipboardRelay.isServiceRunning) {
            OmniaClipboardRelay.syncService(this)
        }
        val clip = OmniaClipboardRelay.capturePrimaryClip(this)
        if (clip == null) {
            Toast.makeText(this, OmniaR.string.omnia_clipboard_relay_nothing_to_sync, Toast.LENGTH_SHORT).show()
            finishWithoutAnimation()
            return
        }
        val appContext = applicationContext
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            val read = OmniaClipboardRelay.readClip(appContext, clip)
            val payload = (read as? OmniaClipboardRead.Ready)?.payload
            val toastMessage = if (read is OmniaClipboardRead.TooLarge) {
                OmniaClipboardRelay.errorMessage(appContext, read.result)
            } else if (payload == null) {
                appContext.getString(OmniaR.string.omnia_clipboard_relay_nothing_to_sync)
            } else if (OmniaClipboardRelay.isAlreadySynced(payload)) {
                appContext.getString(OmniaR.string.omnia_clipboard_relay_already_synced)
            } else {
                val session = runCatching { appContext.bindings<OmniaCallRelayBindings>().sessionStore().getLatestSession() }.getOrNull()
                if (session == null) {
                    val reason = appContext.getString(OmniaR.string.omnia_clipboard_relay_error_no_session)
                    OmniaClipboardRelay.markError(reason)
                    if (!OmniaClipboardRelay.isServiceRunning) {
                        OmniaClipboardRelay.showErrorAlert(appContext, reason)
                    }
                    reason
                } else {
                    when (val result = OmniaClipboardRelay.sendPayloadWithResult(appContext, session, payload)) {
                        OmniaRelayResult.Ok -> when (payload) {
                            is OmniaClipboardPayload.Image -> appContext.getString(OmniaR.string.omnia_clipboard_relay_image_synced)
                            is OmniaClipboardPayload.FilePayload -> appContext.getString(OmniaR.string.omnia_clipboard_relay_file_synced)
                            is OmniaClipboardPayload.Text -> appContext.getString(OmniaR.string.omnia_clipboard_relay_synced)
                        }
                        else -> {
                            val title = appContext.getString(OmniaR.string.omnia_clipboard_relay_failed_title)
                            val detail = OmniaClipboardRelay.errorMessage(appContext, result)
                            "$title: $detail"
                        }
                    }
                }
            }
            Handler(Looper.getMainLooper()).post {
                Toast.makeText(appContext, toastMessage, Toast.LENGTH_SHORT).show()
            }
        }
        finishWithoutAnimation()
    }

    override fun onDestroy() {
        mainHandler.removeCallbacks(safetyTimeout)
        super.onDestroy()
    }

    private fun finishWithoutAnimation() {
        finish()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
        } else {
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
        }
    }

    companion object {
        private const val FOCUS_SAFETY_TIMEOUT_MS = 1_500L
        const val ACTION_SYNC_NOW = "io.element.android.omnia.CLIPBOARD_SYNC_NOW"
        const val ACTION_RESTART = "io.element.android.omnia.CLIPBOARD_RESTART"
        const val ACTION_RETRY = OmniaClipboardRelay.ACTION_RETRY
    }
}

/**
 * Lightweight Android Share Sheet target ("Copy to other devices") that relays shared text, images, files, or
 * multiple files (zipped automatically) directly to the user's other omnia devices without opening the main chat UI.
 */
class OmniaClipboardShareActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val action = intent?.action
        if (action != Intent.ACTION_SEND && action != Intent.ACTION_SEND_MULTIPLE) {
            finishWithoutAnimation()
            return
        }
        if (!OmniaClipboardRelay.isEnabled(this)) {
            Toast.makeText(this, OmniaR.string.omnia_clipboard_relay_share_disabled, Toast.LENGTH_SHORT).show()
            finishWithoutAnimation()
            return
        }
        if (!OmniaClipboardRelay.isSendEnabled(this)) {
            Toast.makeText(this, OmniaR.string.omnia_clipboard_relay_send_disabled, Toast.LENGTH_SHORT).show()
            finishWithoutAnimation()
            return
        }
        val explicitMime = intent.type
        val appContext = applicationContext
        val maxMb = OmniaClipboardRelay.maxBlobSizeMb(this)
        val mainHandler = Handler(Looper.getMainLooper())
        val sharedUris: List<Uri> = if (action == Intent.ACTION_SEND_MULTIPLE) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM).orEmpty()
            }
        } else {
            val single: Uri? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(Intent.EXTRA_STREAM)
            }
            listOfNotNull(single)
        }
        val sharedText = if (action == Intent.ACTION_SEND) intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString() else null

        // Read shared streams on Dispatchers.IO while keeping this Activity alive until reading completes so
        // temporary URI read grants stay valid without blocking the main thread.
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            var earlyToast: String? = null
            val payload: OmniaClipboardPayload? = when {
                action == Intent.ACTION_SEND_MULTIPLE -> {
                    val allImages = sharedUris.isNotEmpty() && (
                        explicitMime?.startsWith("image/") == true ||
                            sharedUris.all { u -> contentResolver.getType(u)?.startsWith("image/") == true }
                        )
                    val allowed = OmniaClipboardRelay.isFileSyncEnabled(appContext) ||
                        (allImages && OmniaClipboardRelay.isImageSyncEnabled(appContext))
                    if (sharedUris.isEmpty() || !allowed) {
                        earlyToast = appContext.getString(OmniaR.string.omnia_clipboard_relay_nothing_to_sync)
                        null
                    } else {
                        OmniaClipboardRelay.readSharedUris(
                            context = this@OmniaClipboardShareActivity,
                            uris = sharedUris,
                            explicitMime = explicitMime,
                            isImageBundle = allImages,
                        ).also {
                            if (it == null) {
                                earlyToast = appContext.getString(OmniaR.string.omnia_clipboard_relay_too_large_mb, maxMb)
                            }
                        }
                    }
                }
                sharedUris.isNotEmpty() -> {
                    val streamUri = sharedUris.first()
                    val mime = contentResolver.getType(streamUri)
                        ?: explicitMime?.takeIf { it.isNotBlank() && it != "*/*" }
                        ?: "application/octet-stream"
                    val allowed = if (mime.startsWith("image/")) {
                        OmniaClipboardRelay.isImageSyncEnabled(appContext)
                    } else {
                        OmniaClipboardRelay.isFileSyncEnabled(appContext)
                    }
                    if (!allowed) {
                        earlyToast = appContext.getString(OmniaR.string.omnia_clipboard_relay_nothing_to_sync)
                        null
                    } else {
                        OmniaClipboardRelay.readSharedUri(this@OmniaClipboardShareActivity, streamUri, explicitMime).also {
                            if (it == null) {
                                earlyToast = appContext.getString(OmniaR.string.omnia_clipboard_relay_too_large_mb, maxMb)
                            }
                        }
                    }
                }
                !sharedText.isNullOrBlank() -> OmniaClipboardPayload.Text(text = sharedText, sha256 = OmniaClipboardRelay.sha256Hex(sharedText))
                else -> {
                    earlyToast = appContext.getString(OmniaR.string.omnia_clipboard_relay_nothing_to_sync)
                    null
                }
            }
            mainHandler.post {
                earlyToast?.let { Toast.makeText(appContext, it, Toast.LENGTH_SHORT).show() }
                if (!isFinishing && !isDestroyed) finishWithoutAnimation()
            }
            if (payload == null) return@launch
            val session = runCatching { appContext.bindings<OmniaCallRelayBindings>().sessionStore().getLatestSession() }.getOrNull()
            val toastMessage = if (session == null) {
                val reason = appContext.getString(OmniaR.string.omnia_clipboard_relay_error_no_session)
                OmniaClipboardRelay.markError(reason)
                if (!OmniaClipboardRelay.isServiceRunning) {
                    OmniaClipboardRelay.showErrorAlert(appContext, reason)
                }
                reason
            } else {
                when (val result = OmniaClipboardRelay.sendPayloadWithResult(appContext, session, payload)) {
                    OmniaRelayResult.Ok -> when (payload) {
                        is OmniaClipboardPayload.Image -> appContext.getString(OmniaR.string.omnia_clipboard_relay_image_synced)
                        is OmniaClipboardPayload.FilePayload -> appContext.getString(OmniaR.string.omnia_clipboard_relay_file_synced)
                        is OmniaClipboardPayload.Text -> appContext.getString(OmniaR.string.omnia_clipboard_relay_synced)
                    }
                    else -> "${appContext.getString(OmniaR.string.omnia_clipboard_relay_failed_title)}: ${OmniaClipboardRelay.errorMessage(appContext, result)}"
                }
            }
            mainHandler.post {
                Toast.makeText(appContext, toastMessage, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun finishWithoutAnimation() {
        finish()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
        } else {
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
        }
    }
}
