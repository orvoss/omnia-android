/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.push.impl.omnia

import android.Manifest
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.CallLog
import android.provider.ContactsContract
import android.telephony.TelephonyManager
import android.widget.Toast
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.edit
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import io.element.android.libraries.architecture.bindings
import io.element.android.libraries.designsystem.utils.CommonDrawables
import io.element.android.libraries.di.annotations.ApplicationContext
import io.element.android.libraries.omnia.OmniaCallRelay
import io.element.android.libraries.omnia.OmniaClipboardRelay
import io.element.android.libraries.omnia.OmniaRelay
import io.element.android.libraries.omnia.OmniaRelayDeduplicator
import io.element.android.libraries.omnia.OmniaRelayItem
import io.element.android.libraries.omnia.OmniaRelayReceiver
import io.element.android.libraries.omnia.OmniaRelayResult
import io.element.android.libraries.omnia.omniaFileInside
import io.element.android.libraries.pushproviders.api.PushData
import io.element.android.libraries.pushstore.api.clientsecret.PushClientSecret
import io.element.android.libraries.sessionstorage.api.SessionData
import io.element.android.libraries.sessionstorage.api.SessionStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import timber.log.Timber
import java.io.File
import java.util.UUID
import io.element.android.libraries.omnia.R as OmniaR

/**
 * Omnia: the phone with the SIM's side of the call relay ([OmniaCallRelay]). Android tells this receiver each change of
 * the phone's call state, even with omnia closed (PHONE_STATE is exempt from the background broadcast limits); a call
 * that rings is sent to the user's other devices as ringing, then answered or missed. With call log access Android
 * sends each change twice, without and with the number, so the number is sent as soon as it's known.
 * Calls of apps that use the phone's calling (Teams, WhatsApp...) come here too: once a call is over, its call log
 * entry says which app it was and the caller's name ([callLogEntry]), sent as `app` and `name`.
 * Apps that run their calls themselves (Messenger, WhatsApp, Signal...) never come here: [OmniaAppCalls] sees their call
 * notifications instead.
 */
class OmniaPhoneStateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != TelephonyManager.ACTION_PHONE_STATE_CHANGED || !OmniaCallRelay.isEnabled(context)) return
        val state = intent.getStringExtra(TelephonyManager.EXTRA_STATE) ?: return
        @Suppress("DEPRECATION")
        val number = intent.getStringExtra(TelephonyManager.EXTRA_INCOMING_NUMBER)?.takeIf { it.isNotBlank() }
        val update = OmniaCallTracker.next(context, state, number) ?: return
        val sessionStore = context.bindings<OmniaCallRelayBindings>().sessionStore()
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                // Keep well under Android's 10 s BroadcastReceiver ANR limit.
                withTimeoutOrNull(BROADCAST_TIMEOUT_MS) {
                    val session = sessionStore.getLatestSession() ?: return@withTimeoutOrNull
                    // Android only writes the call log after the call ends; querying on "answered" stalled 3.75 s on an empty log.
                    val logged = if (update.state == "missed" || update.state == "ended") callLogEntry(context, update.startedAt) else null
                    val number = logged?.let { if (it.app == null) it.number ?: update.number else it.number?.takeIf(::isDialable) } ?: update.number
                    val name = number?.let { contactName(context, it) } ?: logged?.name
                    val data = buildJsonObject {
                        put("call", update.callId)
                        put("state", update.state)
                        put(OmniaRelay.KEY_DEVICE_NAME, OmniaRelay.phoneName(context))
                        number?.let { put("number", it) }
                        name?.let { put("name", it) }
                        logged?.app?.let { put("app", it) }
                    }
                    OmniaRelay.send(session, OmniaRelay.KIND_CALL, data)
                } ?: Timber.w("Omnia relay: timed out sending call state ${update.state}")
            } catch (e: Throwable) {
                Timber.w(e, "Omnia relay: failed sending call state ${update.state}")
            } finally {
                pending.finish()
            }
        }
    }
}

/** What to tell the other devices about the call that's going on, kept across broadcasts (the process can die between). */
internal object OmniaCallTracker {
    data class Update(val callId: String, val state: String, val number: String?, val startedAt: Long)

    /** Whether a call on the phone's own calling is going on (an app's call notification for it isn't relayed twice). */
    fun isActive(context: Context, now: Long = System.currentTimeMillis()): Boolean = synchronized(this) {
        val preferences = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
        val callId = preferences.getString(KEY_CALL, null) ?: return@synchronized false
        val answered = preferences.getBoolean(KEY_ANSWERED, false)
        val startedAt = preferences.getLong(KEY_STARTED, 0L)
        if (isStale(startedAt, answered, now)) {
            clear(preferences)
            false
        } else {
            callId.isNotEmpty()
        }
    }

    fun next(context: Context, phoneState: String, number: String?, now: Long = System.currentTimeMillis()): Update? = synchronized(this) {
        val preferences = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
        var callId = preferences.getString(KEY_CALL, null)
        var answered = preferences.getBoolean(KEY_ANSWERED, false)
        var sentNumber = preferences.getString(KEY_NUMBER, null)
        val startedAt = preferences.getLong(KEY_STARTED, now)
        if (callId != null && isStale(startedAt, answered, now)) {
            // A missed IDLE broadcast (crash or reboot mid-call) must not jam the call relay permanently.
            clear(preferences)
            callId = null
            answered = false
            sentNumber = null
        }
        when (phoneState) {
            TelephonyManager.EXTRA_STATE_RINGING -> when {
                callId == null -> {
                    val id = UUID.randomUUID().toString()
                    preferences.edit {
                        putString(KEY_CALL, id).putBoolean(KEY_ANSWERED, false).putString(KEY_NUMBER, number).putLong(KEY_STARTED, now)
                    }
                    Update(id, "ringing", number, now)
                }
                // The same call again, now with its number.
                !answered && number != null && sentNumber == null -> {
                    preferences.edit { putString(KEY_NUMBER, number) }
                    Update(callId, "ringing", number, startedAt)
                }
                else -> null
            }
            TelephonyManager.EXTRA_STATE_OFFHOOK -> if (callId != null && !answered) {
                preferences.edit { putBoolean(KEY_ANSWERED, true) }
                Update(callId, "answered", sentNumber, startedAt)
            } else {
                null // a call the user is making, or one already answered
            }
            TelephonyManager.EXTRA_STATE_IDLE -> if (callId != null) {
                clear(preferences)
                Update(callId, if (answered) "ended" else "missed", sentNumber ?: number, startedAt)
            } else {
                null
            }
            else -> null
        }
    }

    private fun isStale(startedAt: Long, answered: Boolean, now: Long): Boolean {
        if (startedAt <= 0L) return true
        val maxAge = if (answered) STALE_ANSWERED_MS else STALE_RINGING_MS
        return now - startedAt > maxAge
    }

    private fun clear(preferences: android.content.SharedPreferences) {
        preferences.edit { remove(KEY_CALL).remove(KEY_ANSWERED).remove(KEY_NUMBER).remove(KEY_STARTED) }
    }

    private const val PREFERENCES = "omnia_relay"
    private const val KEY_CALL = "call_id"
    private const val KEY_ANSWERED = "call_answered"
    private const val KEY_NUMBER = "call_number"
    private const val KEY_STARTED = "call_started"
    private const val STALE_RINGING_MS = 5 * 60 * 1000L
    private const val STALE_ANSWERED_MS = 12 * 60 * 60 * 1000L
}

/** A call's call log entry: [app] is the calling app's name, null for a call on the SIM. */
private data class LoggedCall(val number: String?, val name: String?, val app: String?)

/**
 * The call log entry of the call that started ringing at [startedAt]. Android writes it just after the call ends, so it's
 * waited for a few seconds. Needs call log access.
 */
private suspend fun callLogEntry(context: Context, startedAt: Long): LoggedCall? {
    if (!OmniaCallRelay.hasPermission(context, Manifest.permission.READ_CALL_LOG)) return null
    repeat(CALL_LOG_TRIES) { attempt ->
        if (attempt > 0) delay(CALL_LOG_WAIT_MS)
        val entry = runCatching {
            context.contentResolver.query(
                CallLog.Calls.CONTENT_URI,
                arrayOf(CallLog.Calls.NUMBER, CallLog.Calls.CACHED_NAME, CallLog.Calls.PHONE_ACCOUNT_COMPONENT_NAME),
                "${CallLog.Calls.DATE} >= ?",
                arrayOf((startedAt - CALL_LOG_SLACK_MS).toString()),
                "${CallLog.Calls.DATE} DESC",
            )?.use { cursor ->
                if (!cursor.moveToFirst()) return@use null
                val app = cursor.getString(2)?.substringBefore('/')?.let { callingAppName(context, it) }
                LoggedCall(
                    number = cursor.getString(0)?.takeIf { it.isNotBlank() },
                    name = cursor.getString(1)?.takeIf { it.isNotBlank() }
                        // An app's call often has its caller's name or account where a number would be.
                        ?: cursor.getString(0)?.takeIf { app != null && it.isNotBlank() && !isDialable(it) }?.removePrefix("sip:"),
                    app = app,
                )
            }
        }.onFailure { Timber.w(it, "Omnia relay: couldn't read the call log") }.getOrNull()
        if (entry != null) return entry
    }
    return null
}

/** The calling app's name for a call log entry's phone account package, null for the phone's own (SIM) calls. */
internal fun callingAppName(context: Context, packageName: String): String? {
    if (packageName in TELEPHONY_PACKAGES) return null
    KNOWN_CALLING_APPS[packageName]?.let { return it }
    return runCatching {
        val packageManager = context.packageManager
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(packageName, 0)).toString()
    }.getOrNull() ?: packageName
}

private fun isDialable(number: String) = number.any { it.isDigit() } && number.all { it.isDigit() || it in "+ ()-#*" }

internal val TELEPHONY_PACKAGES = setOf(
    "com.android.phone",
    "com.android.server.telecom",
    "com.android.dialer",
    "com.google.android.dialer",
    "com.samsung.android.dialer",
    "com.android.incallui",
    "com.samsung.android.incallui",
)

internal val KNOWN_CALLING_APPS = mapOf(
    "com.microsoft.teams" to "Teams",
    "com.skype.raider" to "Skype",
    "com.whatsapp" to "WhatsApp",
    "com.whatsapp.w4b" to "WhatsApp Business",
    "org.telegram.messenger" to "Telegram",
    "org.thoughtcrime.securesms" to "Signal",
    "com.facebook.orca" to "Messenger",
    "com.google.android.apps.tachyon" to "Google Meet",
    "us.zoom.videomeetings" to "Zoom",
    "com.Slack" to "Slack",
    "com.discord" to "Discord",
)

private const val CALL_LOG_TRIES = 5
private const val CALL_LOG_WAIT_MS = 600L
private const val CALL_LOG_SLACK_MS = 10_000L
private const val BROADCAST_TIMEOUT_MS = 8_000L

private fun contactName(context: Context, number: String): String? {
    if (!OmniaCallRelay.hasPermission(context, Manifest.permission.READ_CONTACTS)) return null
    val uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number))
    return runCatching {
        context.contentResolver.query(uri, arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0)?.takeIf { it.isNotBlank() } else null
        }
    }.getOrNull()
}

@ContributesTo(AppScope::class)
interface OmniaCallRelayBindings {
    fun sessionStore(): SessionStore
}

/** Omnia: handles a device relay push ([OmniaRelay.isRelayRoom]) instead of fetching a Matrix event. */
fun interface OmniaRelayPushes {
    suspend fun handle(pushData: PushData): Boolean
}

/** Fetches the relayed item and shows it: another phone's call is a notification here, ringing and then missed. */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class, binding = binding<OmniaRelayPushes>())
@ContributesBinding(AppScope::class, binding = binding<OmniaRelayReceiver>())
class DefaultOmniaRelayPushes(
    @ApplicationContext private val context: Context,
    private val pushClientSecret: PushClientSecret,
    private val sessionStore: SessionStore,
) : OmniaRelayPushes, OmniaRelayReceiver {
    /** The newest state shown for each call, as its pushes can be fetched out of order. */
    private val finishedCalls = LinkedHashSet<String>()
    private val deduplicator = OmniaRelayDeduplicator()

    override suspend fun handle(pushData: PushData): Boolean {
        val userId = pushClientSecret.getUserIdFromSecret(pushData.clientSecret) ?: return false
        return handleRelayItem(userId.value, OmniaRelay.idOfEvent(pushData.eventId.value), senderDeviceId = null)
    }

    override suspend fun handleRelayItem(userId: String, itemId: String, senderDeviceId: String?): Boolean {
        if (itemId.isBlank()) return false
        val session = sessionStore.getSession(userId) ?: return false
        if (!senderDeviceId.isNullOrBlank() && senderDeviceId == session.deviceId) return false
        if (!deduplicator.tryStart(itemId)) return false
        var fetched = false
        try {
            val item = OmniaRelay.fetch(session, itemId)
            if (item == null) {
                if (OmniaClipboardRelay.isEnabled(context) && OmniaClipboardRelay.isReceiveEnabled(context)) {
                    val health = OmniaRelay.checkHealth(session)
                    if (health !is OmniaRelayResult.Ok) {
                        val reason = OmniaClipboardRelay.errorMessage(context, health)
                        OmniaClipboardRelay.markError(reason)
                        OmniaClipboardRelay.showErrorAlert(context, reason)
                    }
                }
                return false
            }
            fetched = true
            if (item.device == session.deviceId) return false // this phone's own
            return when (item.kind) {
                OmniaRelay.KIND_CALL -> showCall(item)
                OmniaRelay.KIND_CLIPBOARD -> showClipboard(session, item)
                else -> false
            }
        } finally {
            if (fetched) deduplicator.markHandled(itemId) else deduplicator.release(itemId)
        }
    }

    private suspend fun showClipboard(session: SessionData, item: OmniaRelayItem): Boolean {
        if (!OmniaClipboardRelay.isEnabled(context) || !OmniaClipboardRelay.isReceiveEnabled(context)) return false
        val contentType = item.data["content_type"]?.jsonPrimitive?.contentOrNull ?: OmniaRelay.CLIPBOARD_TYPE_TEXT
        return when (contentType) {
            OmniaRelay.CLIPBOARD_TYPE_IMAGE -> showClipboardMedia(session, item, isImage = true)
            OmniaRelay.CLIPBOARD_TYPE_FILE -> showClipboardMedia(session, item, isImage = false)
            else -> showClipboardText(item)
        }
    }

    private fun showClipboardText(item: OmniaRelayItem): Boolean {
        val text = item.data["text"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() && it.length <= OmniaRelay.MAX_CLIPBOARD_CHARS } ?: return false
        if (OmniaClipboardRelay.isAlreadySynced(text)) return false
        val deviceName = OmniaRelay.deviceNameOf(item)
        OmniaClipboardRelay.markHealthy(synced = true)
        OmniaClipboardRelay.cancelErrorAlert(context)
        val preview = OmniaClipboardRelay.previewOf(text)
        val autoCopied = OmniaClipboardRelay.isAutoCopyEnabled(context) &&
            OmniaClipboardRelay.writeTextToClipboard(context, text)
        OmniaClipboardRelay.notifyReceived(text, deviceName, autoCopied = autoCopied, context = context)
        if (autoCopied) {
            if (!OmniaClipboardRelay.isAppForeground) {
                val toastTitle = deviceName?.let { context.getString(OmniaR.string.omnia_clipboard_relay_copied_from_device, it) }
                    ?: context.getString(OmniaR.string.omnia_clipboard_relay_copied_from_other)
                val toastText = if (preview.isNotEmpty()) "$toastTitle: ${preview.take(60)}" else toastTitle
                Handler(Looper.getMainLooper()).post {
                    Toast.makeText(context, toastText, Toast.LENGTH_SHORT).show()
                }
            }
            return true
        }
        val notificationManager = NotificationManagerCompat.from(context)
        ensureClipboardChannel(notificationManager)
        val title = deviceName?.let { context.getString(OmniaR.string.omnia_clipboard_relay_from_device, it) }
            ?: context.getString(OmniaR.string.omnia_clipboard_relay_from_other)
        if (!OmniaClipboardRelay.isAppForeground) {
            val toastText = if (preview.isNotEmpty()) "$title: ${preview.take(60)}" else title
            Handler(Looper.getMainLooper()).post {
                Toast.makeText(context, toastText, Toast.LENGTH_SHORT).show()
            }
        }
        val copyIntent = Intent(context, OmniaCopyClipboardReceiver::class.java)
            .setAction(OmniaCopyClipboardReceiver.ACTION_COPY_TEXT)
            .putExtra(OmniaCopyClipboardReceiver.EXTRA_TEXT, text)
        val pendingCopy = PendingIntent.getBroadcast(
            context,
            OmniaClipboardRelay.NOTIFICATION_ID,
            copyIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val builder = NotificationCompat.Builder(context, CLIPBOARD_CHANNEL_ID)
            .setSmallIcon(OmniaR.drawable.ic_omnia_notification_clipboard)
            .setColor(OmniaClipboardRelay.COLOR_STATUS_BLUE)
            .setGroup(CLIPBOARD_RECEIVED_GROUP)
            .setContentTitle(title)
            .setContentText(preview)
            .setWhen(item.ts)
            .setShowWhen(true)
            .setAutoCancel(true)
            .setTimeoutAfter(CLIPBOARD_TIMEOUT_MS)
            .setContentIntent(pendingCopy)
            .addAction(0, context.getString(OmniaR.string.omnia_clipboard_relay_copy), pendingCopy)
        return notifyClipboard(notificationManager, builder)
    }

    private suspend fun showClipboardMedia(session: SessionData, item: OmniaRelayItem, isImage: Boolean): Boolean {
        val allowed = if (isImage) {
            OmniaClipboardRelay.isImageSyncEnabled(context)
        } else {
            OmniaClipboardRelay.isFileSyncEnabled(context)
        }
        if (!allowed) return false
        val maxBytes = OmniaClipboardRelay.maxBlobSizeBytes(context)
        val declaredSize = item.data["size"]?.jsonPrimitive?.contentOrNull?.toLongOrNull() ?: 0L
        if (declaredSize > maxBytes.toLong()) {
            val reason = context.getString(OmniaR.string.omnia_clipboard_relay_too_large_mb, OmniaClipboardRelay.maxBlobSizeMb(context))
            OmniaClipboardRelay.markError(reason)
            OmniaClipboardRelay.showErrorAlert(context, reason)
            OmniaClipboardRelay.notifyFailed(reason)
            return false
        }
        val blobId = item.data["blob_id"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return false
        val mime = item.data["mime"]?.jsonPrimitive?.contentOrNull
            ?.takeIf { it.isNotBlank() }
            ?: if (isImage) "image/png" else "application/octet-stream"
        val name = OmniaClipboardRelay.sanitizeFileName(item.data["name"]?.jsonPrimitive?.contentOrNull, mime)
        val sha256 = item.data["sha256"]?.jsonPrimitive?.contentOrNull.orEmpty()
        if (sha256.isNotBlank() && OmniaClipboardRelay.isAlreadySyncedHash(sha256)) return false

        val localFile = OmniaClipboardRelay.cacheFileFor(context, name, mime)
        if (!OmniaRelay.downloadBlob(session, blobId, localFile, maxBytes = maxBytes)) {
            val reason = context.getString(OmniaR.string.omnia_clipboard_relay_error_unreachable)
            OmniaClipboardRelay.markError(reason)
            OmniaClipboardRelay.showErrorAlert(context, reason)
            return false
        }
        val actualHash = OmniaClipboardRelay.sha256File(localFile)
        if (sha256.isNotBlank() && !sha256.equals(actualHash, ignoreCase = true)) {
            Timber.w("Relayed clipboard blob SHA-256 mismatch; discarding")
            localFile.delete()
            return false
        }
        val effectiveHash = actualHash.ifBlank { sha256 }
        if (effectiveHash.isNotBlank() && OmniaClipboardRelay.isAlreadySyncedHash(effectiveHash)) {
            localFile.delete()
            return false
        }
        val sizeText = OmniaClipboardRelay.formatSize(localFile.length())
        val preview = "$name · $sizeText"
        val deviceName = OmniaRelay.deviceNameOf(item)
        OmniaClipboardRelay.markHealthy(synced = true)
        OmniaClipboardRelay.cancelErrorAlert(context)

        val autoCopied = isImage &&
            OmniaClipboardRelay.isAutoCopyEnabled(context) &&
            OmniaClipboardRelay.writeImageToClipboard(context, localFile, mime, effectiveHash)
        if (!autoCopied && effectiveHash.isNotBlank()) {
            OmniaClipboardRelay.markReceivedHash(effectiveHash)
        }
        val contentType = if (isImage) OmniaRelay.CLIPBOARD_TYPE_IMAGE else OmniaRelay.CLIPBOARD_TYPE_FILE
        OmniaClipboardRelay.notifyReceivedMedia(
            contentType = contentType,
            preview = preview,
            deviceName = deviceName,
            autoCopied = autoCopied,
            localFilePath = localFile.absolutePath,
            mime = mime,
            fileName = name,
            sha256 = effectiveHash,
            context = context,
        )

        val title = when {
            isImage && autoCopied -> deviceName?.let { context.getString(OmniaR.string.omnia_clipboard_relay_image_copied_from_device, it) }
                ?: context.getString(OmniaR.string.omnia_clipboard_relay_image_copied_from_other)
            isImage -> deviceName?.let { context.getString(OmniaR.string.omnia_clipboard_relay_image_from_device, it) }
                ?: context.getString(OmniaR.string.omnia_clipboard_relay_image_from_other)
            else -> deviceName?.let { context.getString(OmniaR.string.omnia_clipboard_relay_file_from_device, it) }
                ?: context.getString(OmniaR.string.omnia_clipboard_relay_file_from_other)
        }
        if (!OmniaClipboardRelay.isAppForeground) {
            Handler(Looper.getMainLooper()).post {
                Toast.makeText(context, "$title: $name", Toast.LENGTH_SHORT).show()
            }
        }

        val notificationManager = NotificationManagerCompat.from(context)
        ensureClipboardChannel(notificationManager)
        val saveIntent = Intent(context, OmniaCopyClipboardReceiver::class.java)
            .setAction(OmniaCopyClipboardReceiver.ACTION_SAVE_FILE)
            .putExtra(OmniaCopyClipboardReceiver.EXTRA_FILE_PATH, localFile.absolutePath)
            .putExtra(OmniaCopyClipboardReceiver.EXTRA_FILE_NAME, name)
            .putExtra(OmniaCopyClipboardReceiver.EXTRA_MIME, mime)
        val pendingSave = PendingIntent.getBroadcast(
            context,
            OmniaClipboardRelay.NOTIFICATION_ID + 10,
            saveIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val builder = NotificationCompat.Builder(context, CLIPBOARD_CHANNEL_ID)
            .setSmallIcon(OmniaR.drawable.ic_omnia_notification_clipboard)
            .setColor(OmniaClipboardRelay.COLOR_STATUS_BLUE)
            .setGroup(CLIPBOARD_RECEIVED_GROUP)
            .setContentTitle(title)
            .setContentText(preview)
            .setWhen(item.ts)
            .setShowWhen(true)
            .setAutoCancel(true)
            .setTimeoutAfter(CLIPBOARD_TIMEOUT_MS)

        if (isImage) {
            decodeSampledBitmap(localFile)?.let { bitmap ->
                builder.setLargeIcon(bitmap)
                    .setStyle(NotificationCompat.BigPictureStyle().bigPicture(bitmap))
            }
            if (!autoCopied) {
                val copyImageIntent = Intent(context, OmniaCopyClipboardReceiver::class.java)
                    .setAction(OmniaCopyClipboardReceiver.ACTION_COPY_IMAGE)
                    .putExtra(OmniaCopyClipboardReceiver.EXTRA_FILE_PATH, localFile.absolutePath)
                    .putExtra(OmniaCopyClipboardReceiver.EXTRA_MIME, mime)
                    .putExtra(OmniaCopyClipboardReceiver.EXTRA_SHA256, effectiveHash)
                val pendingCopyImage = PendingIntent.getBroadcast(
                    context,
                    OmniaClipboardRelay.NOTIFICATION_ID + 11,
                    copyImageIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
                builder.setContentIntent(pendingCopyImage)
                    .addAction(0, context.getString(OmniaR.string.omnia_clipboard_relay_copy), pendingCopyImage)
                    .addAction(0, context.getString(OmniaR.string.omnia_clipboard_relay_save), pendingSave)
            } else {
                builder.setSilent(true)
                    .setContentIntent(pendingSave)
                    .addAction(0, context.getString(OmniaR.string.omnia_clipboard_relay_save), pendingSave)
            }
        } else {
            // Use PendingIntent.getActivity directly to avoid Android 12+ notification trampoline blocks.
            val pendingOpen = runCatching {
                val uri = OmniaClipboardRelay.fileProviderUri(context, localFile)
                val openIntent = Intent(Intent.ACTION_VIEW)
                    .setDataAndType(uri, mime)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
                PendingIntent.getActivity(
                    context,
                    OmniaClipboardRelay.NOTIFICATION_ID + 12,
                    openIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
            }.getOrNull()
            builder.setContentIntent(pendingSave)
                .addAction(0, context.getString(OmniaR.string.omnia_clipboard_relay_save), pendingSave)
            if (pendingOpen != null) {
                builder.addAction(0, context.getString(OmniaR.string.omnia_clipboard_relay_open), pendingOpen)
            }
        }
        return notifyClipboard(notificationManager, builder)
    }

    private fun ensureClipboardChannel(notificationManager: NotificationManagerCompat) {
        notificationManager.createNotificationChannel(
            NotificationChannelCompat.Builder(CLIPBOARD_CHANNEL_ID, NotificationManagerCompat.IMPORTANCE_DEFAULT)
                .setName(context.getString(OmniaR.string.omnia_clipboard_relay_channel))
                .build()
        )
    }

    private fun notifyClipboard(notificationManager: NotificationManagerCompat, builder: NotificationCompat.Builder): Boolean =
        try {
            notificationManager.notify(OmniaClipboardRelay.NOTIFICATION_TAG, OmniaClipboardRelay.NOTIFICATION_ID, builder.build())
            true
        } catch (e: SecurityException) {
            Timber.w(e, "No permission to show a relayed clipboard item")
            false
        }

    private fun decodeSampledBitmap(file: File, maxDim: Int = 1024): Bitmap? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outWidth / sample > maxDim || bounds.outHeight / sample > maxDim) {
            sample *= 2
        }
        BitmapFactory.decodeFile(file.absolutePath, BitmapFactory.Options().apply { inSampleSize = sample })
    }.getOrNull()

    private fun showCall(item: OmniaRelayItem): Boolean {
        val callId = item.data["call"]?.jsonPrimitive?.contentOrNull ?: return false
        val state = item.data["state"]?.jsonPrimitive?.contentOrNull ?: return false
        val number = item.data["number"]?.jsonPrimitive?.contentOrNull
        val caller = item.data["name"]?.jsonPrimitive?.contentOrNull ?: number
        val app = item.data["app"]?.jsonPrimitive?.contentOrNull
        val notificationManager = NotificationManagerCompat.from(context)
        synchronized(finishedCalls) {
            if (callId in finishedCalls) return false
            if (state != "ringing") {
                finishedCalls += callId
                if (finishedCalls.size > MAX_FINISHED_CALLS) {
                    val oldest = finishedCalls.iterator()
                    oldest.next()
                    oldest.remove()
                }
            }
        }
        if (state != "ringing" && state != "missed") {
            notificationManager.cancel(NOTIFICATION_TAG, callId.hashCode())
            return true
        }
        notificationManager.createNotificationChannel(
            NotificationChannelCompat.Builder(CHANNEL_ID, NotificationManagerCompat.IMPORTANCE_HIGH)
                .setName(context.getString(OmniaR.string.omnia_call_relay_channel))
                .build()
        )
        val ringing = state == "ringing"
        val title = when {
            app != null && ringing && caller != null -> context.getString(OmniaR.string.omnia_call_relay_app_ringing, app, caller)
            app != null && ringing -> context.getString(OmniaR.string.omnia_call_relay_app_ringing_unknown, app)
            app != null && caller != null -> context.getString(OmniaR.string.omnia_call_relay_app_missed, app, caller)
            app != null -> context.getString(OmniaR.string.omnia_call_relay_app_missed_unknown, app)
            ringing && caller != null -> context.getString(OmniaR.string.omnia_call_relay_ringing, caller)
            ringing -> context.getString(OmniaR.string.omnia_call_relay_ringing_unknown)
            caller != null -> context.getString(OmniaR.string.omnia_call_relay_missed, caller)
            else -> context.getString(OmniaR.string.omnia_call_relay_missed_unknown)
        }
        val where = OmniaRelay.deviceNameOf(item)?.let { context.getString(OmniaR.string.omnia_call_relay_on_device, it) }
            ?: context.getString(OmniaR.string.omnia_call_relay_on_other_phone)
        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(CommonDrawables.ic_notification)
            .setContentTitle(title)
            .setContentText(if (number != null && number != caller) "$number · $where" else where)
            .setCategory(if (ringing) NotificationCompat.CATEGORY_CALL else NotificationCompat.CATEGORY_MISSED_CALL)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setWhen(item.ts)
            .setShowWhen(true)
            .setOnlyAlertOnce(ringing)
            .setAutoCancel(true)
        if (ringing) {
            // Taken away when the call is answered or missed; this in case that never comes.
            builder.setTimeoutAfter(RINGING_TIMEOUT_MS)
        } else if (number != null && app == null) {
            val dial = Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", number, null)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val pendingDial = PendingIntent.getActivity(context, callId.hashCode(), dial, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            builder.setContentIntent(pendingDial)
                .addAction(0, context.getString(OmniaR.string.omnia_call_relay_call_back), pendingDial)
        }
        return try {
            notificationManager.notify(NOTIFICATION_TAG, callId.hashCode(), builder.build())
            true
        } catch (e: SecurityException) {
            Timber.w(e, "No permission to show a relayed call")
            false
        }
    }

    private companion object {
        const val CHANNEL_ID = "omnia_relayed_calls"
        const val NOTIFICATION_TAG = "omnia_relayed_call"
        const val RINGING_TIMEOUT_MS = 90_000L
        const val MAX_FINISHED_CALLS = 200
        const val CLIPBOARD_CHANNEL_ID = "omnia_relayed_clipboard"
        const val CLIPBOARD_RECEIVED_GROUP = "omnia_clipboard_received_group"
        const val CLIPBOARD_TIMEOUT_MS = 5 * 60_000L
    }
}

/** Omnia: handles Copy / Save / Open actions on relayed clipboard notifications (text, images, and files). */
class OmniaCopyClipboardReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            ACTION_COPY_IMAGE -> {
                val file = clipboardFileOf(context, intent) ?: return
                val mime = intent.getStringExtra(EXTRA_MIME) ?: "image/png"
                val sha256 = intent.getStringExtra(EXTRA_SHA256).orEmpty()
                if (OmniaClipboardRelay.copyReceivedImage(context, file, mime, sha256)) {
                    Toast.makeText(context, OmniaR.string.omnia_clipboard_relay_image_copied, Toast.LENGTH_SHORT).show()
                }
            }
            ACTION_SAVE_FILE -> {
                val file = clipboardFileOf(context, intent) ?: return
                val name = intent.getStringExtra(EXTRA_FILE_NAME) ?: file.name
                val mime = intent.getStringExtra(EXTRA_MIME) ?: "application/octet-stream"
                val appContext = context.applicationContext
                NotificationManagerCompat.from(appContext).cancel(OmniaClipboardRelay.NOTIFICATION_TAG, OmniaClipboardRelay.NOTIFICATION_ID)
                OmniaClipboardRelay.dismissPopup()
                val pendingResult = goAsync()
                CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                    try {
                        val saved = OmniaClipboardRelay.saveToDownloads(appContext, file, name, mime)
                        val msg = if (saved != null) {
                            OmniaClipboardRelay.savedMessage(appContext, name)
                        } else {
                            appContext.getString(OmniaR.string.omnia_clipboard_relay_save_failed)
                        }
                        Handler(Looper.getMainLooper()).post {
                            Toast.makeText(appContext, msg, Toast.LENGTH_SHORT).show()
                        }
                    } finally {
                        pendingResult?.finish()
                    }
                }
            }
            ACTION_OPEN_FILE -> {
                val file = clipboardFileOf(context, intent) ?: return
                val mime = intent.getStringExtra(EXTRA_MIME) ?: "*/*"
                NotificationManagerCompat.from(context).cancel(OmniaClipboardRelay.NOTIFICATION_TAG, OmniaClipboardRelay.NOTIFICATION_ID)
                runCatching {
                    val uri = OmniaClipboardRelay.fileProviderUri(context, file)
                    val open = Intent(Intent.ACTION_VIEW)
                        .setDataAndType(uri, mime)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    context.startActivity(open)
                }.onFailure {
                    Timber.w(it, "Could not open relayed clipboard file")
                    Toast.makeText(context, OmniaR.string.omnia_clipboard_relay_save_failed, Toast.LENGTH_SHORT).show()
                }
            }
            else -> {
                val text = intent.getStringExtra(EXTRA_TEXT)?.takeIf { it.isNotBlank() } ?: return
                OmniaClipboardRelay.copyReceived(context, text)
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                    Toast.makeText(context, OmniaR.string.omnia_clipboard_relay_copied, Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    /** The intent's [EXTRA_FILE_PATH], only when it's a file in the relayed clipboard's cache folder. */
    private fun clipboardFileOf(context: Context, intent: Intent): File? =
        clipboardFileIn(intent.getStringExtra(EXTRA_FILE_PATH), OmniaClipboardRelay.clipboardCacheDir(context))

    companion object {
        /**
         * [path] when it's a regular file strictly inside [clipboardDir] (canonical paths: no `..` or symlinks out of it,
         * no sibling folder sharing its name's prefix); else null, logged without the path.
         */
        internal fun clipboardFileIn(path: String?, clipboardDir: File): File? =
            omniaFileInside(path, clipboardDir).also {
                if (it == null && path != null) Timber.w("Refused a relayed clipboard file outside the clipboard cache")
            }

        const val ACTION_COPY_TEXT = "io.element.android.omnia.CLIPBOARD_COPY_TEXT"
        const val ACTION_COPY_IMAGE = "io.element.android.omnia.CLIPBOARD_COPY_IMAGE"
        const val ACTION_SAVE_FILE = "io.element.android.omnia.CLIPBOARD_SAVE_FILE"
        const val ACTION_OPEN_FILE = "io.element.android.omnia.CLIPBOARD_OPEN_FILE"
        const val EXTRA_TEXT = "text"
        const val EXTRA_FILE_PATH = "file_path"
        const val EXTRA_FILE_NAME = "file_name"
        const val EXTRA_MIME = "mime"
        const val EXTRA_SHA256 = "sha256"
    }
}
