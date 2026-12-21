/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import android.Manifest
import android.app.Notification
import android.app.PendingIntent
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.provider.Settings
import android.text.format.DateFormat
import android.webkit.MimeTypeMap
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.content.edit
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.libraries.designsystem.components.dialogs.ListDialog
import io.element.android.libraries.designsystem.components.list.SwitchListItem
import io.element.android.libraries.designsystem.theme.components.ButtonSize
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.designsystem.theme.components.TextButton
import io.element.android.libraries.designsystem.utils.OnLifecycleEvent
import io.element.android.libraries.sessionstorage.api.SessionData
import io.element.android.libraries.sessionstorage.api.SessionStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import timber.log.Timber
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FilterOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Outcome of a relay network request. */
sealed interface OmniaRelayResult {
    data object Ok : OmniaRelayResult
    data object Unreachable : OmniaRelayResult
    data class ServerError(val code: Int) : OmniaRelayResult

    /** A text over [OmniaRelay.MAX_CLIPBOARD_CHARS]: nothing was sent. */
    data object TextTooLong : OmniaRelayResult

    /** The clip itself is over a limit: Clipboard Sync is fine, and sending it again can't help. */
    val isTooLarge: Boolean get() = this is TextTooLong || (this is ServerError && code == 413)

    /** Worth sending again later: the server couldn't be reached, or answered that it's busy or broken. */
    val isRetryable: Boolean get() = this is Unreachable || (this is ServerError && (code == 408 || code == 429 || code >= 500))
}

/** Uploaded binary clipboard blob metadata returned by `POST /_omnia/provision/relay/blob`. */
data class OmniaRelayBlob(
    val blobId: String,
    val size: Long,
    val mime: String,
    val sha256: String,
)

/** Outcome of uploading a binary clipboard blob. */
sealed interface OmniaRelayBlobResult {
    data class Ok(val blob: OmniaRelayBlob) : OmniaRelayBlobResult
    data class Error(val error: OmniaRelayResult) : OmniaRelayBlobResult
}

/** Something one of the user's devices passed to the others through the server, fetched with [OmniaRelay.fetch]. */
data class OmniaRelayItem(
    val id: String,
    val kind: String,
    val data: JsonObject,
    val device: String,
    val deviceName: String?,
    val ts: Long,
)

/** Announcement delivered by Matrix to-device event (`app.omnia.relay`). */
data class OmniaRelayAnnouncement(
    val id: String,
    val kind: String,
    val device: String,
)

/** Handles an announced device relay item (from push or Matrix to-device), deduplicated by item ID. */
fun interface OmniaRelayReceiver {
    suspend fun handleRelayItem(userId: String, itemId: String, senderDeviceId: String?): Boolean

    object None : OmniaRelayReceiver {
        override suspend fun handleRelayItem(userId: String, itemId: String, senderDeviceId: String?): Boolean = false
    }
}

/**
 * Thread-safe bounded deduplicator for relay item IDs arriving via both push and Matrix to-device events.
 * Items stay in-flight while being fetched so concurrent deliveries don't double-fetch, and are only
 * marked handled once fetched (releasing on transient failure so the alternate path can retry).
 */
class OmniaRelayDeduplicator(private val maxHandled: Int = 500) {
    private val inFlight = HashSet<String>()
    private val handled = LinkedHashSet<String>()

    @Synchronized
    fun tryStart(itemId: String): Boolean {
        if (itemId.isBlank() || itemId in handled || itemId in inFlight) return false
        inFlight += itemId
        return true
    }

    @Synchronized
    fun markHandled(itemId: String) {
        inFlight -= itemId
        handled -= itemId
        handled += itemId
        while (handled.size > maxHandled) {
            val iterator = handled.iterator()
            iterator.next()
            iterator.remove()
        }
    }

    @Synchronized
    fun release(itemId: String) {
        inFlight -= itemId
    }
}

/**
 * Omnia: passes things between the user's own devices (owner, 2026-11-19: a call ringing on the phone with the SIM shown
 * on the work phone). The sender posts an item to omnia-server's `provision` service (`/_omnia/provision/relay`), which
 * keeps it for a few minutes and pushes only its ID to every pusher of the user, as a push for event `$<id>:<server>` in
 * the made-up room `!omniarelay:<server>` ([isRelayRoom]) and as a to-device event [TO_DEVICE_TYPE]; the receiving phone
 * fetches it with its token. Formats in omnia-server's `docs/ACCOUNT_DATA.md` ("Device relay").
 */
object OmniaRelay {
    val TO_DEVICE_TYPE: String get() = OmniaNamespace.type("relay")
    const val KIND_CALL = "call"
    const val KIND_CLIPBOARD = "clipboard"
    const val CLIPBOARD_TYPE_TEXT = "text"
    const val CLIPBOARD_TYPE_IMAGE = "image"
    const val CLIPBOARD_TYPE_FILE = "file"
    const val MAX_CLIPBOARD_CHARS = 100_000
    const val MAX_CLIPBOARD_BLOB_BYTES = 20 * 1024 * 1024

    /** Set in each item's `data` by the sender: the phone's own name, which the receiver shows instead of the server's. */
    const val KEY_DEVICE_NAME = "device_name"

    /**
     * This phone's name as the user set it (Settings → About phone → Device name, e.g. "My Pixel"; Samsung's too), else
     * its model. The Matrix device's name is generic ("omnia Android" or upstream's "Element X Android"), so it can't tell phones apart.
     */
    fun phoneName(context: Context): String =
        runCatching { Settings.Global.getString(context.contentResolver, "device_name") }.getOrNull()?.takeIf { it.isNotBlank() }
            ?: Build.MODEL

    /** The name to show for the device that sent [item]: its own, else the server's unless that's a generic default. */
    fun deviceNameOf(item: OmniaRelayItem): String? =
        item.data[KEY_DEVICE_NAME]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            ?: item.deviceName?.takeIf { it.isNotBlank() && it !in GENERIC_DEVICE_NAMES }

    private val GENERIC_DEVICE_NAMES = setOf("Element X Android", "omnia Android")

    fun isRelayRoom(roomId: String): Boolean = roomId.startsWith("!omniarelay:")

    /** The item's ID from its push's event ID. */
    fun idOfEvent(eventId: String): String = eventId.removePrefix("$").substringBefore(':')

    /** Parses the JSON content of an `app.omnia.relay` to-device announcement. */
    fun parseAnnouncement(content: String): OmniaRelayAnnouncement? = runCatching {
        val obj = Json.parseToJsonElement(content).jsonObject
        val id = obj["id"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return null
        val kind = obj["kind"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return null
        val device = obj["device"]?.jsonPrimitive?.contentOrNull.orEmpty()
        OmniaRelayAnnouncement(id = id, kind = kind, device = device)
    }.getOrNull()

    suspend fun send(session: SessionData, kind: String, data: JsonObject): Boolean =
        sendWithResult(session, kind, data) is OmniaRelayResult.Ok

    suspend fun sendWithResult(session: SessionData, kind: String, data: JsonObject): OmniaRelayResult {
        val response = runCatching {
            OmniaHomeserverApi.request(
                session = session,
                method = "POST",
                path = "/_omnia/provision/relay",
                body = buildJsonObject {
                    put("kind", kind)
                    put("data", data)
                    put("device", session.deviceId)
                },
            )
        }.getOrElse {
            Timber.w(it, "Omnia relay: couldn't reach the server")
            return OmniaRelayResult.Unreachable
        }
        if (!response.isSuccess) {
            Timber.w("Omnia relay: the server answered ${response.code}")
            return OmniaRelayResult.ServerError(response.code)
        }
        return OmniaRelayResult.Ok
    }

    /** Lightweight reachability check against omnia-server's provision service (the same service hosting `/relay`). */
    suspend fun checkHealth(session: SessionData): OmniaRelayResult {
        val response = runCatching {
            OmniaHomeserverApi.request(
                session = session,
                method = "GET",
                path = "/_omnia/provision",
                readTimeoutMs = 5_000,
            )
        }.getOrElse {
            Timber.w(it, "Omnia relay health check: couldn't reach the server")
            return OmniaRelayResult.Unreachable
        }
        if (!response.isSuccess) {
            Timber.w("Omnia relay health check: the server answered ${response.code}")
            return OmniaRelayResult.ServerError(response.code)
        }
        return OmniaRelayResult.Ok
    }

    suspend fun fetch(session: SessionData, id: String): OmniaRelayItem? {
        if (id.isBlank()) return null
        val encodedId = URLEncoder.encode(id, "UTF-8").replace("+", "%20")
        val response = runCatching {
            OmniaHomeserverApi.request(session = session, method = "GET", path = "/_omnia/provision/relay/$encodedId")
        }.getOrElse {
            Timber.w(it, "Omnia relay: couldn't fetch an item")
            return null
        }
        val body = response.body?.takeIf { response.isSuccess } ?: return null
        return runCatching {
            OmniaRelayItem(
                id = id,
                kind = body.getValue("kind").jsonPrimitive.content,
                data = body.getValue("data").jsonObject,
                device = body.getValue("device").jsonPrimitive.content,
                deviceName = body["device_name"]?.jsonPrimitive?.contentOrNull,
                ts = body["ts"]?.jsonPrimitive?.content?.toLongOrNull() ?: System.currentTimeMillis(),
            )
        }.getOrNull()
    }

    /** Uploads raw image or file bytes for a clipboard relay item (up to [maxBytes], capped at [MAX_CLIPBOARD_BLOB_BYTES]). */
    suspend fun uploadBlob(
        session: SessionData,
        bytes: ByteArray,
        mime: String,
        maxBytes: Int = MAX_CLIPBOARD_BLOB_BYTES,
    ): OmniaRelayBlobResult = uploadBlob(bytes.size.toLong(), mime, maxBytes) { contentType ->
        OmniaHomeserverApi.uploadBinary(session = session, path = BLOB_PATH, contentType = contentType, bytes = bytes)
    }

    /** Like the other [uploadBlob], streaming [file] from the disk (a bundle packed into the cache folder). */
    suspend fun uploadBlob(
        session: SessionData,
        file: File,
        mime: String,
        maxBytes: Int = MAX_CLIPBOARD_BLOB_BYTES,
    ): OmniaRelayBlobResult = uploadBlob(file.length(), mime, maxBytes) { contentType ->
        OmniaHomeserverApi.uploadFile(session = session, path = BLOB_PATH, contentType = contentType, file = file)
    }

    private suspend fun uploadBlob(
        length: Long,
        mime: String,
        maxBytes: Int,
        upload: suspend (contentType: String) -> OmniaHomeserverResponse,
    ): OmniaRelayBlobResult {
        val limit = maxBytes.coerceIn(1, MAX_CLIPBOARD_BLOB_BYTES)
        if (length <= 0L || length > limit) {
            return OmniaRelayBlobResult.Error(OmniaRelayResult.ServerError(413))
        }
        val response = runCatching {
            upload(mime.ifBlank { "application/octet-stream" })
        }.getOrElse {
            Timber.w(it, "Omnia relay: couldn't upload clipboard blob")
            return OmniaRelayBlobResult.Error(OmniaRelayResult.Unreachable)
        }
        if (!response.isSuccess) {
            Timber.w("Omnia relay: blob upload answered ${response.code}")
            return OmniaRelayBlobResult.Error(OmniaRelayResult.ServerError(response.code))
        }
        val body = response.body ?: return OmniaRelayBlobResult.Error(OmniaRelayResult.ServerError(response.code))
        val blobId = body["blob_id"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            ?: return OmniaRelayBlobResult.Error(OmniaRelayResult.ServerError(response.code))
        val size = body["size"]?.jsonPrimitive?.content?.toLongOrNull() ?: length
        val returnedMime = body["mime"]?.jsonPrimitive?.contentOrNull ?: mime
        val sha256 = body["sha256"]?.jsonPrimitive?.contentOrNull.orEmpty()
        return OmniaRelayBlobResult.Ok(OmniaRelayBlob(blobId = blobId, size = size, mime = returnedMime, sha256 = sha256))
    }

    private const val BLOB_PATH = "/_omnia/provision/relay/blob"

    /** Downloads a clipboard image or file blob into [targetFile] (up to [maxBytes], capped at [MAX_CLIPBOARD_BLOB_BYTES]). */
    suspend fun downloadBlob(
        session: SessionData,
        blobId: String,
        targetFile: File,
        maxBytes: Int = MAX_CLIPBOARD_BLOB_BYTES,
    ): Boolean {
        if (blobId.isBlank()) return false
        val limit = maxBytes.coerceIn(1, MAX_CLIPBOARD_BLOB_BYTES)
        val encodedId = URLEncoder.encode(blobId, "UTF-8").replace("+", "%20")
        return runCatching {
            OmniaHomeserverApi.downloadBinary(
                session = session,
                path = "/_omnia/provision/relay/blob/$encodedId",
                targetFile = targetFile,
                maxBytes = limit,
            )
        }.onFailure {
            Timber.w(it, "Omnia relay: couldn't download clipboard blob")
        }.getOrDefault(false)
    }
}

/**
 * Omnia: whether this phone tells the user's other devices about its calls (ringing, answered, missed), and the
 * permissions that needs: the call's state, its number (Android gives it only with call log access) and the contact's
 * name. Set in Settings → App settings ([OmniaCallRelayItem]).
 */
object OmniaCallRelay {
    val permissions = arrayOf(Manifest.permission.READ_PHONE_STATE, Manifest.permission.READ_CALL_LOG, Manifest.permission.READ_CONTACTS)

    fun isEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).getBoolean(KEY_ENABLED, false) &&
            hasPermission(context, Manifest.permission.READ_PHONE_STATE)

    fun setEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).edit { putBoolean(KEY_ENABLED, enabled) }
    }

    fun hasPermission(context: Context, permission: String): Boolean =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    private const val PREFERENCES = "omnia_relay"
    private const val KEY_ENABLED = "calls"
}

/** Settings → App settings: turns sharing this phone's calls with the user's other devices on or off. */
@Composable
fun OmniaCallRelayItem() {
    val context = LocalContext.current
    var enabled by remember { mutableStateOf(OmniaCallRelay.isEnabled(context)) }
    var appCalls by remember { mutableStateOf(OmniaDeliveryCheck.hasAccess(context)) }
    OnLifecycleEvent { _, _ ->
        enabled = OmniaCallRelay.isEnabled(context)
        appCalls = OmniaDeliveryCheck.hasAccess(context)
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        val granted = OmniaCallRelay.hasPermission(context, Manifest.permission.READ_PHONE_STATE)
        OmniaCallRelay.setEnabled(context, granted)
        enabled = granted
        // Apps' own calls (Messenger, WhatsApp...) are seen through their notifications.
        if (granted && !OmniaDeliveryCheck.hasAccess(context)) {
            runCatching { context.startActivity(OmniaDeliveryCheck.accessSettingsIntent(context)) }
        }
    }
    OmniaSettingsRow(
        title = stringResource(R.string.omnia_call_relay_title),
        summary = stringResource(
            when {
                !enabled -> R.string.omnia_call_relay_off
                appCalls -> R.string.omnia_call_relay_on
                else -> R.string.omnia_call_relay_on_phone_only
            }
        ),
        icon = CompoundIcons.VoiceCall(),
        color = OmniaSettingsStyle.Green,
        onClick = {
            if (enabled) {
                OmniaCallRelay.setEnabled(context, false)
                enabled = false
            } else {
                launcher.launch(OmniaCallRelay.permissions)
            }
        },
    )
}

/** Clipboard item ready to send over [OmniaRelay]. */
sealed interface OmniaClipboardPayload {
    val sha256: String
    val contentType: String

    data class Text(val text: String, override val sha256: String) : OmniaClipboardPayload {
        override val contentType: String get() = OmniaRelay.CLIPBOARD_TYPE_TEXT
    }

    data class Image(val bytes: ByteArray, val mime: String, val name: String, override val sha256: String) : OmniaClipboardPayload {
        override val contentType: String get() = OmniaRelay.CLIPBOARD_TYPE_IMAGE
    }

    /**
     * A file, as [bytes] or, for a bundle packed on the disk, as [file] (a temporary file in the cache folder, deleted once
     * [OmniaClipboardRelay.sendPayloadWithResult] is done with it, so a 20 MB bundle never sits in memory).
     */
    data class FilePayload(
        val bytes: ByteArray = ByteArray(0),
        val mime: String,
        val name: String,
        override val sha256: String,
        val fileCount: Int? = null,
        val isImageBundle: Boolean = false,
        val file: File? = null,
    ) : OmniaClipboardPayload {
        override val contentType: String get() = OmniaRelay.CLIPBOARD_TYPE_FILE

        /** Its size in bytes. */
        val size: Long get() = file?.length() ?: bytes.size.toLong()
    }
}

/** What [OmniaClipboardRelay.readClip] found on the clipboard. */
sealed interface OmniaClipboardRead {
    data class Ready(val payload: OmniaClipboardPayload) : OmniaClipboardRead

    /** Over a limit; [result] says which ([OmniaClipboardRelay.errorMessage]) and [key] tells this copy from others without its content. */
    data class TooLarge(val result: OmniaRelayResult, val key: String) : OmniaClipboardRead

    /** Empty, sensitive or unreadable. */
    data object Nothing : OmniaClipboardRead
}

/** Whether a clipboard sync popup represents an item sent from this device, received from another device, or a sync error. */
enum class OmniaClipboardDirection { Sent, Received, Failed }

/** Transient popup state shown in-app when a clipboard item is synced, received, or fails to sync. */
data class OmniaClipboardPopup(
    val id: Long,
    val direction: OmniaClipboardDirection,
    val text: String,
    val preview: String,
    val deviceName: String? = null,
    val contentType: String = OmniaRelay.CLIPBOARD_TYPE_TEXT,
    val autoCopied: Boolean = false,
    val localFilePath: String? = null,
    val mime: String? = null,
    val fileName: String? = null,
    val sha256: String? = null,
)

/** Live health of clipboard sync, observed by the persistent notification and Settings row. */
sealed interface OmniaClipboardStatus {
    data class Healthy(val lastSyncedAt: Long? = null) : OmniaClipboardStatus
    data class Error(val reason: String, val at: Long = System.currentTimeMillis()) : OmniaClipboardStatus
}

/**
 * Omnia: syncs copied text, images, and files between the user's own devices via [OmniaRelay] (`kind = "clipboard"`).
 * Sensitive clips (`ClipDescription.EXTRA_IS_SENSITIVE`, e.g. password managers on Android 13+) are never synced,
 * and clipboard contents are never logged.
 */
object OmniaClipboardRelay {
    const val NOTIFICATION_TAG = "omnia_relayed_clipboard"
    const val NOTIFICATION_ID = 1
    const val STATUS_NOTIFICATION_ID = 4201
    const val ALERT_NOTIFICATION_ID = 4202
    const val STATUS_SILENT_NOTIFICATION_ID = 4203
    const val LEGACY_STATUS_CHANNEL_ID = "omnia_clipboard_status"
    const val LEGACY_ALERT_CHANNEL_ID = "omnia_clipboard_alert"
    const val STATUS_MINIMIZED_CHANNEL_ID = "omnia_clipboard_status_silent"
    const val ALERT_CHANNEL_ID = "omnia_clipboard_alert_v2"
    const val STATUS_NOTIFICATION_GROUP = "omnia_clipboard_status_group"
    const val ALERT_NOTIFICATION_GROUP = "omnia_clipboard_alert_group"
    const val COLOR_STATUS_BLUE = 0xFF3E9BF2.toInt()
    const val COLOR_ERROR_RED = 0xFFEF5350.toInt()
    const val SERVICE_CLASS = "io.element.android.libraries.push.impl.omnia.OmniaClipboardService"
    const val SYNC_ACTIVITY_CLASS = "io.element.android.libraries.push.impl.omnia.OmniaClipboardSyncActivity"
    const val EVENT_RECEIVER_CLASS = "io.element.android.libraries.push.impl.omnia.OmniaClipboardEventReceiver"
    const val ACTION_START_SERVICE = "io.element.android.omnia.CLIPBOARD_START"
    const val ACTION_STOP_SERVICE = "io.element.android.omnia.CLIPBOARD_STOP"
    const val ACTION_CHECK_HEALTH = "io.element.android.omnia.CLIPBOARD_CHECK_HEALTH"
    const val ACTION_RETRY = "io.element.android.omnia.CLIPBOARD_RETRY"
    const val ACTION_STATUS_DISMISSED = "io.element.android.omnia.CLIPBOARD_STATUS_DISMISSED"
    const val ACTION_SYNC_WATCHDOG = "io.element.android.omnia.CLIPBOARD_SYNC_WATCHDOG"
    const val ACTION_SCHEDULE_RECOVERY = "io.element.android.omnia.CLIPBOARD_SCHEDULE_RECOVERY"
    const val EXTRA_OPEN_CLIPBOARD_SETTINGS = "io.element.android.omnia.OPEN_CLIPBOARD_SETTINGS"

    private val nextPopupId = AtomicLong(0L)
    private val _popup = MutableStateFlow<OmniaClipboardPopup?>(null)
    val popup: StateFlow<OmniaClipboardPopup?> = _popup.asStateFlow()

    private val _status = MutableStateFlow<OmniaClipboardStatus>(OmniaClipboardStatus.Healthy())
    val status: StateFlow<OmniaClipboardStatus> = _status.asStateFlow()

    private val _openSettingsRequested = MutableStateFlow(false)
    val openSettingsRequested: StateFlow<Boolean> = _openSettingsRequested.asStateFlow()

    fun requestOpenSettings() {
        _openSettingsRequested.value = true
    }

    fun consumeOpenSettingsRequest() {
        _openSettingsRequested.value = false
    }

    @Volatile
    var isAppForeground: Boolean = false

    @Volatile
    var isServiceRunning: Boolean = false

    @Volatile
    var isBackgroundMonitorActive: Boolean = false

    @Volatile
    var lastReceivedAtMs: Long = 0L

    @Volatile
    private var lastSyncedText: String? = null

    @Volatile
    private var inFlightText: String? = null

    @Volatile
    private var lastSyncedHash: String? = null

    @Volatile
    private var inFlightHash: String? = null

    /** The newest clip that couldn't be sent, for [recover]. */
    private val pendingClip = OmniaPendingClip()

    /** The last clip [shouldReportTooLarge] was asked about. */
    @Volatile
    private var lastTooLargeClip: String? = null

    fun hasReadLogsPermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_LOGS) == PackageManager.PERMISSION_GRANTED

    fun hasOverlayPermission(context: Context): Boolean =
        runCatching { Settings.canDrawOverlays(context) }.getOrDefault(false)

    fun hasAutomaticBackgroundSync(context: Context): Boolean =
        hasReadLogsPermission(context) && hasOverlayPermission(context)

    fun hasNotificationPermission(context: Context): Boolean {
        val runtimeGranted = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        return runtimeGranted && runCatching { NotificationManagerCompat.from(context).areNotificationsEnabled() }.getOrDefault(true)
    }

    fun notificationSettingsIntent(context: Context): Intent =
        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun channelSettingsIntent(context: Context, channelId: String): Intent =
        Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            .putExtra(Settings.EXTRA_CHANNEL_ID, channelId)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun overlaySettingsIntent(context: Context): Intent =
        Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /** Exact ADB commands (ClipCascade method) to enable automatic background clipboard reading for [packageName]. */
    fun adbSetupCommands(packageName: String): String =
        "adb shell pm grant $packageName android.permission.READ_LOGS\n" +
            "adb shell appops set $packageName SYSTEM_ALERT_WINDOW allow\n" +
            "adb shell am force-stop $packageName"

    fun isEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).getBoolean(KEY_CLIPBOARD, false)

    fun setEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).edit { putBoolean(KEY_CLIPBOARD, enabled) }
        if (!enabled) {
            pendingClip.drop()
            _status.value = OmniaClipboardStatus.Healthy()
            dismissPopup()
            OmniaClipboardHistoryStore.clear(context)
            // Cancel any lingering "stopped" or "not working" alert even if the service wasn't running.
            NotificationManagerCompat.from(context).cancel(ALERT_NOTIFICATION_ID)
        }
        syncService(context)
    }

    /** Whether clipboard changes on this phone are sent to other devices (default on when Clipboard Sync is enabled). */
    fun isSendEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).getBoolean(KEY_CLIPBOARD_SEND, true)

    fun setSendEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).edit { putBoolean(KEY_CLIPBOARD_SEND, enabled) }
        if (!enabled) pendingClip.drop()
        if (isEnabled(context)) syncService(context)
    }

    /** Whether clipboard items from other devices are accepted on this phone (default on when Clipboard Sync is enabled). */
    fun isReceiveEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).getBoolean(KEY_CLIPBOARD_RECEIVE, true)

    fun setReceiveEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).edit { putBoolean(KEY_CLIPBOARD_RECEIVE, enabled) }
        if (isEnabled(context)) syncService(context)
    }

    /** Whether incoming clipboard text and images are written straight to this phone's clipboard (default on). */
    fun isAutoCopyEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).getBoolean(KEY_CLIPBOARD_AUTO_COPY, true)

    fun setAutoCopyEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).edit { putBoolean(KEY_CLIPBOARD_AUTO_COPY, enabled) }
    }

    /** Whether copied/shared images are synced alongside text (migrates from legacy [KEY_CLIPBOARD_MEDIA], default on). */
    fun isImageSyncEnabled(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
        return if (prefs.contains(KEY_CLIPBOARD_IMAGES)) {
            prefs.getBoolean(KEY_CLIPBOARD_IMAGES, true)
        } else {
            prefs.getBoolean(KEY_CLIPBOARD_MEDIA, true)
        }
    }

    fun setImageSyncEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).edit {
            putBoolean(KEY_CLIPBOARD_IMAGES, enabled)
            putBoolean(KEY_CLIPBOARD_MEDIA, enabled || isFileSyncEnabled(context))
        }
    }

    /** Whether copied/shared files (and zipped multi-file bundles) are synced alongside text (default on). */
    fun isFileSyncEnabled(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
        return if (prefs.contains(KEY_CLIPBOARD_FILES)) {
            prefs.getBoolean(KEY_CLIPBOARD_FILES, true)
        } else {
            prefs.getBoolean(KEY_CLIPBOARD_MEDIA, true)
        }
    }

    fun setFileSyncEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).edit {
            putBoolean(KEY_CLIPBOARD_FILES, enabled)
            putBoolean(KEY_CLIPBOARD_MEDIA, isImageSyncEnabled(context) || enabled)
        }
    }

    /** Legacy combined helper: true if either image or file sync is enabled. */
    fun isMediaSyncEnabled(context: Context): Boolean = isImageSyncEnabled(context) || isFileSyncEnabled(context)

    fun setMediaSyncEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).edit {
            putBoolean(KEY_CLIPBOARD_MEDIA, enabled)
            putBoolean(KEY_CLIPBOARD_IMAGES, enabled)
            putBoolean(KEY_CLIPBOARD_FILES, enabled)
        }
    }

    /** Per-device maximum binary item size in MiB (1..=20, default 20). */
    fun maxBlobSizeMb(context: Context): Int =
        context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
            .getInt(KEY_CLIPBOARD_MAX_MB, MAX_CLIPBOARD_BLOB_MB)
            .coerceIn(MIN_CLIPBOARD_BLOB_MB, MAX_CLIPBOARD_BLOB_MB)

    fun setMaxBlobSizeMb(context: Context, mb: Int) {
        val clamped = mb.coerceIn(MIN_CLIPBOARD_BLOB_MB, MAX_CLIPBOARD_BLOB_MB)
        context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).edit { putInt(KEY_CLIPBOARD_MAX_MB, clamped) }
    }

    fun maxBlobSizeBytes(context: Context): Int = maxBlobSizeMb(context) * 1024 * 1024

    /** Optional user-picked SAF tree URI for saving received images and files (`null` = `Downloads/omnia`). */
    fun downloadFolderUri(context: Context): Uri? =
        context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
            .getString(KEY_CLIPBOARD_DOWNLOAD_URI, null)
            ?.takeIf { it.isNotBlank() }
            ?.let(Uri::parse)

    fun setDownloadFolderUri(context: Context, uri: Uri?) {
        val previous = downloadFolderUri(context)
        if (previous != null && previous != uri) {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            runCatching { context.contentResolver.releasePersistableUriPermission(previous, flags) }
        }
        context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).edit {
            if (uri == null) remove(KEY_CLIPBOARD_DOWNLOAD_URI) else putString(KEY_CLIPBOARD_DOWNLOAD_URI, uri.toString())
        }
    }

    /** Toast message confirming a saved file or image, naming the custom SAF folder when one is configured. */
    fun savedMessage(context: Context, fileName: String): String {
        val folder = downloadFolderDisplayName(context)
        return if (folder != null) {
            context.getString(R.string.omnia_clipboard_relay_saved_to_folder, folder, fileName)
        } else {
            context.getString(R.string.omnia_clipboard_relay_saved, fileName)
        }
    }

    /** Human-readable label for a custom SAF download folder URI, or `null` when using default `Downloads/omnia`. */
    fun downloadFolderDisplayName(context: Context): String? =
        downloadFolderUri(context)?.let(::formatTreeUriLabel)

    internal fun formatTreeUriLabel(uri: Uri): String {
        val treeId = runCatching { DocumentsContract.getTreeDocumentId(uri) }.getOrNull()
            ?: uri.lastPathSegment
            ?: return uri.toString()
        val afterColon = treeId.substringAfter(':', treeId).trim('/')
        return afterColon.ifBlank { treeId }
    }

    /** Whether the optional always-on status bar notification (clipboard icon while active) is shown (default on). */
    fun isStatusNotificationEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).getBoolean(KEY_CLIPBOARD_STATUS_NOTIFICATION, true)

    fun setStatusNotificationEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).edit { putBoolean(KEY_CLIPBOARD_STATUS_NOTIFICATION, enabled) }
        if (isEnabled(context)) syncService(context)
    }

    /**
     * Whether [OmniaClipboardService] should run: whenever Clipboard Sync is enabled AND either the user wants
     * the always-on status bar notification OR automatic ADB background capture needs the foreground service alive.
     */
    fun shouldRunService(context: Context): Boolean =
        isEnabled(context) &&
            (isStatusNotificationEnabled(context) || (isSendEnabled(context) && hasAutomaticBackgroundSync(context)))

    /** Whether Clipboard Sync restarts automatically after device reboot (default on; ClipCascade notes turning off if ADB READ_LOGS misbehaves). */
    fun isStartOnBootEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).getBoolean(KEY_CLIPBOARD_START_ON_BOOT, true)

    fun setStartOnBootEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).edit { putBoolean(KEY_CLIPBOARD_START_ON_BOOT, enabled) }
    }

    /**
     * Sets up the alert channel (and drops the legacy ones) once per [CHANNELS_VERSION] and language, not on every alert
     * and every service check ([setUpChannelOnce]).
     */
    fun ensureAlertChannel(context: Context) {
        val name = context.getString(R.string.omnia_clipboard_relay_alert_channel)
        setUpChannelOnce(context, ALERT_CHANNEL_ID, name) { manager ->
            manager.deleteNotificationChannel(LEGACY_STATUS_CHANNEL_ID)
            manager.deleteNotificationChannel(LEGACY_ALERT_CHANNEL_ID)
            manager.createNotificationChannel(
                NotificationChannelCompat.Builder(ALERT_CHANNEL_ID, NotificationManagerCompat.IMPORTANCE_HIGH)
                    .setName(name)
                    .build()
            )
        }
    }

    /**
     * Runs [setup] for the channel [channelId] named [name] unless it already ran for this [CHANNELS_VERSION] and name
     * (the flag is in SharedPreferences, so it runs again after the app's data is cleared, or the language changes).
     */
    fun setUpChannelOnce(context: Context, channelId: String, name: String, setup: (NotificationManagerCompat) -> Unit) {
        val stamp = channelsStamp(name)
        val key = KEY_CHANNELS_VERSION + channelId
        val prefs = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
        if (prefs.getString(key, null) == stamp) return
        runCatching { setup(NotificationManagerCompat.from(context)) }
            .onSuccess { prefs.edit { putString(key, stamp) } }
            .onFailure { Timber.w(it, "Could not set up the notification channel %s", channelId) }
    }

    /** What [ensureAlertChannel] stores once done: the channels' version and the channel's (translated) name. */
    internal fun channelsStamp(channelName: String): String = "$CHANNELS_VERSION:$channelName"

    /** Builds the error notification that pops up a dedicated clipboard-error icon in the status bar. */
    fun buildErrorAlertNotification(context: Context, reason: String): Notification {
        ensureAlertChannel(context)
        val retryIntent = Intent(ACTION_RETRY)
            .setComponent(ComponentName(context.packageName, SYNC_ACTIVITY_CLASS))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
        val pendingRetry = PendingIntent.getActivity(
            context,
            ALERT_NOTIFICATION_ID + 1,
            retryIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(context, ALERT_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_omnia_notification_clipboard_error)
            .setColor(COLOR_ERROR_RED)
            .setContentTitle(context.getString(R.string.omnia_clipboard_relay_alert_error_title))
            .setContentText(reason)
            .setGroup(ALERT_NOTIFICATION_GROUP)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_ERROR)
            .setOnlyAlertOnce(true)
            .setAutoCancel(true)
            .setContentIntent(pendingRetry)
            .addAction(0, context.getString(R.string.omnia_clipboard_relay_alert_retry), pendingRetry)
            .build()
    }

    /** Posts the clipboard-error status bar alert notification (works even when the always-on status notification is off). */
    fun showErrorAlert(context: Context, reason: String) {
        val notification = buildErrorAlertNotification(context, reason)
        try {
            NotificationManagerCompat.from(context).notify(ALERT_NOTIFICATION_ID, notification)
        } catch (e: SecurityException) {
            Timber.w(e, "No permission to post clipboard error alert")
        }
        if (!isServiceRunning && isEnabled(context)) {
            sendEventBroadcast(context, ACTION_SCHEDULE_RECOVERY)
        }
    }

    fun cancelErrorAlert(context: Context) {
        NotificationManagerCompat.from(context).cancel(ALERT_NOTIFICATION_ID)
    }

    private fun sendEventBroadcast(context: Context, action: String) {
        runCatching {
            val intent = Intent(action).setComponent(ComponentName(context.packageName, EVENT_RECEIVER_CLASS))
            context.sendBroadcast(intent)
        }
    }

    /** Starts or stops the persistent foreground service to match [shouldRunService]. Returns true if the request was delivered. */
    fun syncService(context: Context): Boolean {
        // Drops the legacy channels, once (not on every check).
        ensureAlertChannel(context)
        sendEventBroadcast(context, ACTION_SYNC_WATCHDOG)
        val run = shouldRunService(context)
        val intent = Intent(if (run) ACTION_START_SERVICE else ACTION_STOP_SERVICE)
            .setComponent(ComponentName(context.packageName, SERVICE_CLASS))
        return runCatching {
            if (run) {
                ContextCompat.startForegroundService(context, intent)
            } else {
                context.stopService(intent)
            }
            true
        }.getOrElse {
            Timber.w(it, "Could not update OmniaClipboardService (run=$run)")
            false
        }
    }

    fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    fun sha256Hex(text: String): String = sha256Hex(text.toByteArray(Charsets.UTF_8))

    /** Streams [file] through SHA-256 without loading the entire file into memory. */
    fun sha256File(file: File): String = runCatching {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
            }
        }
        digest.digest().joinToString("") { "%02x".format(it) }
    }.getOrDefault("")

    private fun hydrateLastSyncedHash(context: Context) {
        if (lastSyncedHash == null) {
            lastSyncedHash = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
                .getString(KEY_LAST_SYNCED_HASH, null)
                ?.takeIf { it.isNotBlank() }
        }
    }

    private fun persistLastSyncedHash(context: Context, hash: String) {
        if (hash.isNotBlank()) {
            lastSyncedHash = hash
            context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
                .edit { putString(KEY_LAST_SYNCED_HASH, hash) }
        }
    }

    /** Records text received from another device so our own clipboard listener doesn't echo it back. */
    fun markReceived(text: String) {
        pendingClip.drop()
        lastSyncedText = text
        lastSyncedHash = sha256Hex(text)
        lastReceivedAtMs = System.currentTimeMillis()
    }

    /** Records a received image/file hash so our own clipboard listener doesn't echo it back. */
    fun markReceivedHash(sha256: String) {
        pendingClip.drop()
        if (sha256.isNotBlank()) {
            lastSyncedHash = sha256
        }
        lastReceivedAtMs = System.currentTimeMillis()
    }

    fun isAlreadySynced(text: String): Boolean = text == lastSyncedText || sha256Hex(text) == lastSyncedHash

    fun isAlreadySyncedHash(sha256: String): Boolean = sha256.isNotBlank() && sha256 == lastSyncedHash

    fun isAlreadySynced(payload: OmniaClipboardPayload): Boolean = when (payload) {
        is OmniaClipboardPayload.Text -> isAlreadySynced(payload.text)
        is OmniaClipboardPayload.Image,
        is OmniaClipboardPayload.FilePayload -> isAlreadySyncedHash(payload.sha256)
    }

    fun previewOf(text: String): String = text.trim().replace(WHITESPACE_REGEX, " ").take(120)

    fun formatSize(bytes: Long): String = when {
        bytes < 1024L -> "$bytes B"
        bytes < 1024L * 1024L -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
        else -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
    }

    fun markHealthy(synced: Boolean = false, now: Long = System.currentTimeMillis()) {
        val previous = (_status.value as? OmniaClipboardStatus.Healthy)?.lastSyncedAt
        _status.value = OmniaClipboardStatus.Healthy(lastSyncedAt = if (synced) now else previous)
    }

    fun markError(reason: String, now: Long = System.currentTimeMillis()) {
        _status.value = OmniaClipboardStatus.Error(reason = reason, at = now)
    }

    fun errorMessage(context: Context, result: OmniaRelayResult): String = when (result) {
        OmniaRelayResult.Ok -> ""
        OmniaRelayResult.Unreachable -> context.getString(R.string.omnia_clipboard_relay_error_unreachable)
        is OmniaRelayResult.ServerError -> if (result.code == 413) {
            context.getString(R.string.omnia_clipboard_relay_too_large_mb, maxBlobSizeMb(context))
        } else {
            context.getString(R.string.omnia_clipboard_relay_error_server, result.code)
        }
        OmniaRelayResult.TextTooLong -> context.getString(R.string.omnia_clipboard_relay_too_long, OmniaRelay.MAX_CLIPBOARD_CHARS)
    }

    fun notifySent(text: String) {
        notifySent(preview = previewOf(text), contentType = OmniaRelay.CLIPBOARD_TYPE_TEXT)
    }

    fun notifySent(preview: String, contentType: String) {
        if (!isAppForeground) return
        _popup.value = OmniaClipboardPopup(
            id = nextPopupId.incrementAndGet(),
            direction = OmniaClipboardDirection.Sent,
            text = "",
            preview = preview,
            contentType = contentType,
        )
    }

    fun notifyReceived(
        text: String,
        deviceName: String?,
        autoCopied: Boolean = false,
        context: Context? = null,
    ) {
        pendingClip.drop()
        // Recent Clipboard Items keeps every received item, whether or not the app is in the foreground to show a popup.
        OmniaClipboardHistoryStore.record(
            context = context,
            kind = OmniaClipboardHistoryKind.Text,
            preview = previewOf(text),
            senderDevice = deviceName,
            textContent = text,
        )
        if (!isAppForeground) return
        _popup.value = OmniaClipboardPopup(
            id = nextPopupId.incrementAndGet(),
            direction = OmniaClipboardDirection.Received,
            text = text,
            preview = previewOf(text),
            deviceName = deviceName,
            contentType = OmniaRelay.CLIPBOARD_TYPE_TEXT,
            autoCopied = autoCopied,
        )
    }

    fun notifyReceivedMedia(
        contentType: String,
        preview: String,
        deviceName: String?,
        autoCopied: Boolean,
        localFilePath: String,
        mime: String,
        fileName: String,
        sha256: String,
        context: Context? = null,
    ) {
        OmniaClipboardHistoryStore.record(
            context = context,
            kind = if (contentType == OmniaRelay.CLIPBOARD_TYPE_IMAGE) OmniaClipboardHistoryKind.Image else OmniaClipboardHistoryKind.File,
            preview = preview,
            senderDevice = deviceName,
            filePath = localFilePath,
            fileName = fileName,
            mimeType = mime,
            sha256 = sha256,
        )
        if (!isAppForeground) return
        _popup.value = OmniaClipboardPopup(
            id = nextPopupId.incrementAndGet(),
            direction = OmniaClipboardDirection.Received,
            text = "",
            preview = preview,
            deviceName = deviceName,
            contentType = contentType,
            autoCopied = autoCopied,
            localFilePath = localFilePath,
            mime = mime,
            fileName = fileName,
            sha256 = sha256,
        )
    }

    fun notifyFailed(reason: String) {
        if (!isAppForeground) return
        _popup.value = OmniaClipboardPopup(
            id = nextPopupId.incrementAndGet(),
            direction = OmniaClipboardDirection.Failed,
            text = "",
            preview = reason,
        )
    }

    fun dismissPopup(id: Long? = null) {
        if (id == null || _popup.value?.id == id) {
            _popup.value = null
        }
    }

    /** Writes plain [text] to Android's system clipboard with echo suppression. Returns true if written. */
    fun writeTextToClipboard(context: Context, text: String): Boolean {
        markReceived(text)
        persistLastSyncedHash(context, sha256Hex(text))
        return runCatching {
            val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return false
            clipboard.setPrimaryClip(ClipData.newPlainText("omnia clipboard", text))
            true
        }.onFailure {
            Timber.w(it, "Could not write text to clipboard")
        }.getOrDefault(false)
    }

    /** Writes a cached image [file] to Android's system clipboard via FileProvider URI with echo suppression. */
    fun writeImageToClipboard(context: Context, file: File, mime: String, sha256: String): Boolean {
        markReceivedHash(sha256)
        persistLastSyncedHash(context, sha256)
        return runCatching {
            val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return false
            val uri = fileProviderUri(context, file)
            val safeMime = mime.takeIf { it.startsWith("image/") } ?: "image/png"
            val clip = ClipData(ClipDescription("omnia clipboard", arrayOf(safeMime)), ClipData.Item(uri))
            clipboard.setPrimaryClip(clip)
            true
        }.onFailure {
            Timber.w(it, "Could not write image to clipboard")
        }.getOrDefault(false)
    }

    /** Copies received clipboard [text], suppresses echo, clears the notification, and dismisses any active popup. */
    fun copyReceived(context: Context, text: String) {
        writeTextToClipboard(context, text)
        NotificationManagerCompat.from(context).cancel(NOTIFICATION_TAG, NOTIFICATION_ID)
        dismissPopup()
    }

    /** Copies a received cached image [file] onto the clipboard, clears the notification, and dismisses any active popup. */
    fun copyReceivedImage(context: Context, file: File, mime: String, sha256: String): Boolean {
        val copied = writeImageToClipboard(context, file, mime, sha256)
        NotificationManagerCompat.from(context).cancel(NOTIFICATION_TAG, NOTIFICATION_ID)
        dismissPopup()
        return copied
    }

    fun clipboardCacheDir(context: Context): File = File(context.cacheDir, "omnia_clipboard").apply { mkdirs() }

    /** Creates a uniquely named cache file under `cacheDir/omnia_clipboard` and prunes older cached files. */
    fun cacheFileFor(context: Context, name: String?, mime: String?): File {
        val dir = clipboardCacheDir(context)
        pruneCacheDir(dir)
        val safeName = sanitizeFileName(name, mime)
        return File(dir, "${System.currentTimeMillis()}_$safeName")
    }

    private fun pruneCacheDir(dir: File) {
        val files = dir.listFiles()?.sortedByDescending { it.lastModified() } ?: return
        files.drop(MAX_CACHED_CLIPBOARD_FILES).forEach { runCatching { it.delete() } }
    }

    fun sanitizeFileName(name: String?, mime: String?): String {
        val base = name?.substringAfterLast('/')?.substringAfterLast('\\')
            ?.replace(Regex("[^A-Za-z0-9._ -]"), "_")
            ?.trim()
            ?.take(80)
            ?.takeIf { it.isNotBlank() && it != "." && it != ".." }
        if (base != null) return base
        val ext = mime?.let { MimeTypeMap.getSingleton().getExtensionFromMimeType(it) }?.takeIf { it.isNotBlank() }
        return if (ext != null) "clipboard.$ext" else "clipboard.bin"
    }

    fun fileProviderUri(context: Context, file: File): Uri =
        FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)

    /** Saves [sourceFile] to the user's custom download folder (if configured via SAF) or `Downloads/omnia`. */
    fun saveToDownloads(context: Context, sourceFile: File, displayName: String, mime: String): Uri? {
        if (!sourceFile.exists() || !sourceFile.isFile) return null
        val safeName = sanitizeFileName(displayName, mime)
        val safeMime = mime.ifBlank { "application/octet-stream" }
        downloadFolderUri(context)?.let { treeUri ->
            val savedCustom = saveToCustomTree(context, treeUri, sourceFile, safeName, safeMime)
            if (savedCustom != null) return savedCustom
        }
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, safeName)
                    put(MediaStore.Downloads.MIME_TYPE, safeMime)
                    put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/omnia")
                    put(MediaStore.Downloads.IS_PENDING, 1)
                }
                val resolver = context.contentResolver
                val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return null
                resolver.openOutputStream(uri)?.use { out ->
                    sourceFile.inputStream().use { it.copyTo(out) }
                } ?: run {
                    resolver.delete(uri, null, null)
                    return null
                }
                values.clear()
                values.put(MediaStore.Downloads.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
                uri
            } else {
                @Suppress("DEPRECATION")
                val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "omnia").apply { mkdirs() }
                val dest = uniqueFileIn(dir, safeName)
                sourceFile.copyTo(dest, overwrite = false)
                fileProviderUri(context, dest)
            }
        }.onFailure {
            Timber.w(it, "Could not save clipboard file to Downloads")
        }.getOrNull()
    }

    private fun saveToCustomTree(context: Context, treeUri: Uri, sourceFile: File, safeName: String, safeMime: String): Uri? = runCatching {
        val resolver = context.contentResolver
        val parentDocId = DocumentsContract.getTreeDocumentId(treeUri)
        val parentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, parentDocId)
        val created = DocumentsContract.createDocument(resolver, parentUri, safeMime, safeName) ?: return null
        resolver.openOutputStream(created)?.use { out ->
            sourceFile.inputStream().use { it.copyTo(out) }
        } ?: run {
            runCatching { DocumentsContract.deleteDocument(resolver, created) }
            return null
        }
        created
    }.onFailure {
        Timber.w(it, "Could not save clipboard file to custom folder; falling back to Downloads")
    }.getOrNull()

    private fun uniqueFileIn(dir: File, name: String): File {
        var candidate = File(dir, name)
        if (!candidate.exists()) return candidate
        val dot = name.lastIndexOf('.')
        val stem = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        var index = 1
        while (candidate.exists() && index < 1_000) {
            candidate = File(dir, "$stem ($index)$ext")
            index++
        }
        return candidate
    }

    fun isSensitive(description: ClipDescription?): Boolean {
        if (description == null) return false
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            description.extras?.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE, false) == true
        } else {
            description.extras?.getBoolean("android.content.extra.IS_SENSITIVE", false) == true
        }
    }

    suspend fun send(context: Context, session: SessionData, text: String): Boolean =
        sendWithResult(context, session, text) is OmniaRelayResult.Ok

    suspend fun sendWithResult(context: Context, session: SessionData, text: String): OmniaRelayResult {
        if (text.isBlank()) return OmniaRelayResult.Ok
        return sendPayloadWithResult(context, session, OmniaClipboardPayload.Text(text, sha256Hex(text)))
    }

    /**
     * Sends [payload]. One that fails because the server can't be reached is kept in memory and sent again by [recover], until
     * a newer clip is copied or received. A bundle's temporary file ([OmniaClipboardPayload.FilePayload.file]) is deleted
     * afterwards, unless the bundle is kept.
     */
    suspend fun sendPayloadWithResult(
        context: Context,
        session: SessionData,
        payload: OmniaClipboardPayload,
    ): OmniaRelayResult = sendAndCleanUp(context, session, payload, retryOf = null)

    private suspend fun sendAndCleanUp(
        context: Context,
        session: SessionData,
        payload: OmniaClipboardPayload,
        retryOf: OmniaPendingClip.Held?,
    ): OmniaRelayResult {
        var kept = false
        return try {
            sendPayload(context, session, payload, retryOf, onKept = { kept = true })
        } finally {
            if (!kept) payload.deleteTemporaryFile()
        }
    }

    /** Whether a clip that couldn't be sent is waiting for [recover]. */
    fun hasPendingClip(): Boolean = pendingClip.isHolding

    /**
     * Call once the server answers again: sends the clip that couldn't be sent, if there's still one, and clears the error.
     * Null when nothing was waiting. When it fails again the error stays, without a new alert.
     */
    suspend fun recover(context: Context, session: SessionData): OmniaRelayResult? {
        if (!isEnabled(context) || !isSendEnabled(context)) pendingClip.drop()
        val result = pendingClip.take(session.userId)?.let { held ->
            sendAndCleanUp(context, session, held.payload, retryOf = held)
        }
        if (result == null || result is OmniaRelayResult.Ok || result.isTooLarge) {
            markHealthy(synced = false)
            cancelErrorAlert(context)
        }
        return result
    }

    /** False when the clip [key] ([OmniaClipboardRead.TooLarge.key]) was already reported, as the app reads the clipboard each time it opens. */
    fun shouldReportTooLarge(key: String): Boolean {
        if (key == lastTooLargeClip) return false
        lastTooLargeClip = key
        return true
    }

    private suspend fun sendPayload(
        context: Context,
        session: SessionData,
        payload: OmniaClipboardPayload,
        retryOf: OmniaPendingClip.Held?,
        onKept: () -> Unit,
    ): OmniaRelayResult {
        hydrateLastSyncedHash(context)
        if (!isSendEnabled(context)) {
            return OmniaRelayResult.Ok
        }
        if (payload is OmniaClipboardPayload.Image && !isImageSyncEnabled(context)) {
            return OmniaRelayResult.Ok
        }
        if (payload is OmniaClipboardPayload.FilePayload &&
            !isFileSyncEnabled(context) &&
            !(payload.isImageBundle && isImageSyncEnabled(context))
        ) {
            return OmniaRelayResult.Ok
        }
        if (isAlreadySynced(payload) || payload.sha256 == inFlightHash) {
            return OmniaRelayResult.Ok
        }
        if (payload is OmniaClipboardPayload.Text) {
            if (payload.text.isBlank() || payload.text == inFlightText) return OmniaRelayResult.Ok
            if (payload.text.length > OmniaRelay.MAX_CLIPBOARD_CHARS) {
                notifyFailed(errorMessage(context, OmniaRelayResult.TextTooLong))
                return OmniaRelayResult.TextTooLong
            }
        }
        val generation = retryOf?.generation ?: pendingClip.startNew()
        inFlightHash = payload.sha256
        if (payload is OmniaClipboardPayload.Text) inFlightText = payload.text
        return try {
            val result = when (payload) {
                is OmniaClipboardPayload.Text -> {
                    val data = buildJsonObject {
                        put("text", payload.text)
                        put(OmniaRelay.KEY_DEVICE_NAME, OmniaRelay.phoneName(context))
                    }
                    OmniaRelay.sendWithResult(session, OmniaRelay.KIND_CLIPBOARD, data)
                }
                is OmniaClipboardPayload.Image -> sendBinaryPayload(
                    context = context,
                    session = session,
                    contentType = OmniaRelay.CLIPBOARD_TYPE_IMAGE,
                    upload = { maxBytes -> OmniaRelay.uploadBlob(session, payload.bytes, payload.mime, maxBytes) },
                    mime = payload.mime,
                    name = payload.name,
                    sha256 = payload.sha256,
                    fileCount = null,
                )
                is OmniaClipboardPayload.FilePayload -> sendBinaryPayload(
                    context = context,
                    session = session,
                    contentType = OmniaRelay.CLIPBOARD_TYPE_FILE,
                    upload = { maxBytes ->
                        val file = payload.file
                        if (file != null) {
                            OmniaRelay.uploadBlob(session, file, payload.mime, maxBytes)
                        } else {
                            OmniaRelay.uploadBlob(session, payload.bytes, payload.mime, maxBytes)
                        }
                    },
                    mime = payload.mime,
                    name = payload.name,
                    sha256 = payload.sha256,
                    fileCount = payload.fileCount,
                )
            }
            if (result is OmniaRelayResult.Ok) {
                persistLastSyncedHash(context, payload.sha256)
                if (payload is OmniaClipboardPayload.Text) lastSyncedText = payload.text
                markHealthy(synced = true)
                cancelErrorAlert(context)
                when (payload) {
                    is OmniaClipboardPayload.Text -> notifySent(payload.text)
                    is OmniaClipboardPayload.Image -> notifySent(
                        preview = "${payload.name} · ${formatSize(payload.bytes.size.toLong())}",
                        contentType = OmniaRelay.CLIPBOARD_TYPE_IMAGE,
                    )
                    is OmniaClipboardPayload.FilePayload -> notifySent(
                        preview = "${payload.name} · ${formatSize(payload.size)}",
                        contentType = OmniaRelay.CLIPBOARD_TYPE_FILE,
                    )
                }
            } else if (result.isTooLarge) {
                notifyFailed(errorMessage(context, result))
            } else if (retryOf != null) {
                if (result.isRetryable && pendingClip.hold(retryOf)) onKept()
                // The first failure's alert is still there.
                if (_status.value !is OmniaClipboardStatus.Error) markError(errorMessage(context, result))
            } else {
                if (result.isRetryable &&
                    pendingClip.hold(OmniaPendingClip.Held(payload, session.userId, generation, failedAt = System.currentTimeMillis()))
                ) {
                    onKept()
                }
                val reason = errorMessage(context, result)
                markError(reason)
                // When OmniaClipboardService is running, its observeStatus collector already posts the error alert.
                if (!isServiceRunning) {
                    showErrorAlert(context, reason)
                }
                notifyFailed(reason)
            }
            result
        } finally {
            if (inFlightHash == payload.sha256) inFlightHash = null
            if (payload is OmniaClipboardPayload.Text && inFlightText == payload.text) inFlightText = null
        }
    }

    private suspend fun sendBinaryPayload(
        context: Context,
        session: SessionData,
        contentType: String,
        upload: suspend (maxBytes: Int) -> OmniaRelayBlobResult,
        mime: String,
        name: String,
        sha256: String,
        fileCount: Int?,
    ): OmniaRelayResult {
        val uploaded = when (val blobResult = upload(maxBlobSizeBytes(context))) {
            is OmniaRelayBlobResult.Ok -> blobResult.blob
            is OmniaRelayBlobResult.Error -> return blobResult.error
        }
        val data = buildJsonObject {
            put("content_type", contentType)
            put("blob_id", uploaded.blobId)
            put("mime", uploaded.mime)
            put("name", name)
            put("size", uploaded.size)
            put("sha256", uploaded.sha256.ifBlank { sha256 })
            if (fileCount != null && fileCount > 0) {
                put("bundle", true)
                put("file_count", fileCount)
            }
            put(OmniaRelay.KEY_DEVICE_NAME, OmniaRelay.phoneName(context))
        }
        return OmniaRelay.sendWithResult(session, OmniaRelay.KIND_CLIPBOARD, data)
    }

    /** Reads the primary clipboard (must be called while the app has window focus on Android 10+) and returns plain non-sensitive text. */
    fun readClipboardText(context: Context): String? {
        val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return null
        val clip = runCatching { clipboard.primaryClip }.getOrNull() ?: return null
        if (clip.itemCount <= 0 || isSensitive(clip.description)) return null
        return runCatching { clip.getItemAt(0)?.coerceToText(context)?.toString() }.getOrNull()
            ?.takeIf { it.isNotBlank() && it.length <= OmniaRelay.MAX_CLIPBOARD_CHARS }
    }

    /** Captures the current non-sensitive [ClipData] handle (fast, safe on main thread while focused). */
    fun capturePrimaryClip(context: Context): ClipData? {
        val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return null
        val clip = runCatching { clipboard.primaryClip }.getOrNull() ?: return null
        if (clip.itemCount <= 0 || isSensitive(clip.description)) return null
        return clip
    }

    /**
     * Resolves and reads text, image, file, or zipped multi-URI content from [clip] (from [capturePrimaryClip], on the focused
     * UI thread). Call it on `Dispatchers.IO`.
     */
    fun readClip(context: Context, clip: ClipData): OmniaClipboardRead {
        hydrateLastSyncedHash(context)
        if (clip.itemCount <= 0 || isSensitive(clip.description)) return OmniaClipboardRead.Nothing
        val maxBytes = maxBlobSizeBytes(context)
        var tooLarge = false
        fun tooLargeClip(result: OmniaRelayResult, content: String): OmniaClipboardRead {
            // When it was copied, so copying the same thing again is a new copy.
            val copiedAt = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) clip.description?.timestamp ?: 0L else 0L
            return OmniaClipboardRead.TooLarge(result = result, key = "$copiedAt:${sha256Hex(content)}")
        }
        val uris = (0 until clip.itemCount).mapNotNull { idx -> clip.getItemAt(idx)?.uri }
        if (uris.size > 1 && isFileSyncEnabled(context)) {
            packUrisAsZip(context, uris, maxBytes, onTooLarge = { tooLarge = true })?.let { return OmniaClipboardRead.Ready(it) }
            if (tooLarge) return tooLargeClip(OmniaRelayResult.ServerError(413), uris.joinToString("\n"))
        }
        val item = clip.getItemAt(0) ?: return OmniaClipboardRead.Nothing
        val uri = item.uri
        if (uri != null) {
            val mime = resolveUriMime(context, uri, clip.description)
            if (mime != null) {
                val isImage = mime.startsWith("image/")
                val isFile = !isImage && item.text == null && !mime.startsWith("text/")
                if ((isImage && isImageSyncEnabled(context)) || (isFile && isFileSyncEnabled(context))) {
                    readUriPayload(context, uri, mime, maxBytes, onTooLarge = { tooLarge = true })?.let { return OmniaClipboardRead.Ready(it) }
                    // Not its text instead, which would be the URI.
                    if (tooLarge) return tooLargeClip(OmniaRelayResult.ServerError(413), uri.toString())
                }
            }
        }
        val text = runCatching { item.coerceToText(context)?.toString() }.getOrNull()
            ?.takeIf { it.isNotBlank() }
            ?: return OmniaClipboardRead.Nothing
        if (text.length > OmniaRelay.MAX_CLIPBOARD_CHARS) return tooLargeClip(OmniaRelayResult.TextTooLong, text)
        return OmniaClipboardRead.Ready(OmniaClipboardPayload.Text(text, sha256Hex(text)))
    }

    /** Reads a shared image or file [uri] (from Android's Share menu) into a relay payload, or null if unreadable/too large. */
    fun readSharedUri(context: Context, uri: Uri, explicitMime: String?): OmniaClipboardPayload? {
        val mime = context.contentResolver.getType(uri)
            ?: explicitMime?.takeIf { it.isNotBlank() && it != "*/*" }
            ?: "application/octet-stream"
        return readUriPayload(context, uri, mime, maxBlobSizeBytes(context))
    }

    /** Reads one or more shared URIs: a single URI uses [readSharedUri]; multiple URIs are zipped into a single bundle. */
    fun readSharedUris(
        context: Context,
        uris: List<Uri>,
        explicitMime: String?,
        isImageBundle: Boolean = false,
    ): OmniaClipboardPayload? {
        if (uris.isEmpty()) return null
        if (uris.size == 1) return readSharedUri(context, uris.first(), explicitMime)
        return packUrisAsZip(context, uris, maxBlobSizeBytes(context), isImageBundle = isImageBundle)
    }

    /**
     * Packs multiple content/file [uris] by streaming each directly into a bounded ZIP archive (`clipboard_<N>_files.zip`)
     * in a temporary file under the cache folder ([zipCacheDir]), not in memory.
     */
    fun packUrisAsZip(
        context: Context,
        uris: List<Uri>,
        maxBytes: Int = maxBlobSizeBytes(context),
        isImageBundle: Boolean = false,
        onTooLarge: () -> Unit = {},
    ): OmniaClipboardPayload.FilePayload? {
        val entries = uris.map { uri ->
            OmniaZipSource(
                name = { sanitizeFileName(queryDisplayName(context, uri), context.contentResolver.getType(uri) ?: "application/octet-stream") },
                open = { context.contentResolver.openInputStream(uri) },
            )
        }
        return packStreamsAsZipFile(zipCacheDir(context), entries, maxBytes, isImageBundle, onTooLarge = onTooLarge)
    }

    /** Where [packUrisAsZip] packs its bundles. */
    fun zipCacheDir(context: Context): File = File(context.cacheDir, "omnia_clipboard_zip")

    /**
     * [packUrisAsZip]'s work: streams [entries] into a ZIP file in [dir], at most [maxBytes] (and four times that before
     * compression). The file is deleted if anything goes wrong; on success the payload owns it. Bundles older than
     * [STALE_ZIP_MS] in [dir] (read but never sent) are deleted first.
     */
    internal fun packStreamsAsZipFile(
        dir: File,
        entries: List<OmniaZipSource>,
        maxBytes: Int,
        isImageBundle: Boolean = false,
        now: Long = System.currentTimeMillis(),
        onTooLarge: () -> Unit = {},
    ): OmniaClipboardPayload.FilePayload? {
        val limit = maxBytes.coerceIn(1, OmniaRelay.MAX_CLIPBOARD_BLOB_BYTES)
        if (entries.isEmpty()) return null
        val bounded = entries.take(MAX_ZIP_ENTRIES)
        dir.mkdirs()
        dir.listFiles()?.forEach { if (it.isFile && it.lastModified() < now - STALE_ZIP_MS) it.delete() }
        val target = runCatching { File.createTempFile("clipboard_", ".zip", dir) }.getOrElse {
            Timber.w(it, "Omnia relay: couldn't create a temporary bundle")
            return null
        }
        var keep = false
        try {
            val usedNames = HashSet<String>()
            val maxRaw = limit.toLong() * 4L
            var totalRaw = 0L
            val buffer = ByteArray(32 * 1024)
            val counted = OmniaCountingOutputStream(target.outputStream().buffered())
            val ok = runCatching {
                ZipOutputStream(counted).use { zip ->
                    for (entry in bounded) {
                        val unique = uniqueEntryName(entry.name(), usedNames)
                        val stream = entry.open() ?: return@runCatching false
                        zip.putNextEntry(ZipEntry(unique))
                        stream.use { input ->
                            while (true) {
                                val read = input.read(buffer)
                                if (read <= 0) break
                                totalRaw += read
                                if (totalRaw > maxRaw || counted.count > limit) {
                                    onTooLarge()
                                    return@runCatching false
                                }
                                zip.write(buffer, 0, read)
                            }
                        }
                        zip.closeEntry()
                        if (counted.count > limit) {
                            onTooLarge()
                            return@runCatching false
                        }
                    }
                }
                true
            }.getOrDefault(false)
            if (!ok) return null
            val length = target.length()
            if (length > limit) onTooLarge()
            if (length <= 0L || length > limit) return null
            val count = bounded.size
            keep = true
            return OmniaClipboardPayload.FilePayload(
                mime = "application/zip",
                name = "clipboard_${count}_files.zip",
                sha256 = sha256File(target),
                fileCount = count,
                isImageBundle = isImageBundle,
                file = target,
            )
        } finally {
            if (!keep) target.delete()
        }
    }

    /** Packs `(filename, bytes)` pairs into a standard ZIP archive within [maxBytes]; pure helper for tests and callers. */
    fun packNamedBytesAsZip(
        entries: List<Pair<String, ByteArray>>,
        maxBytes: Int = OmniaRelay.MAX_CLIPBOARD_BLOB_BYTES,
    ): OmniaClipboardPayload.FilePayload? {
        val limit = maxBytes.coerceIn(1, OmniaRelay.MAX_CLIPBOARD_BLOB_BYTES)
        if (entries.isEmpty()) return null
        val out = ByteArrayOutputStream()
        val used = HashSet<String>()
        val ok = runCatching {
            ZipOutputStream(out).use { zip ->
                for ((rawName, bytes) in entries.take(MAX_ZIP_ENTRIES)) {
                    val safe = uniqueEntryName(sanitizeFileName(rawName, null), used)
                    zip.putNextEntry(ZipEntry(safe))
                    zip.write(bytes)
                    zip.closeEntry()
                    if (out.size() > limit) return null
                }
            }
            true
        }.getOrDefault(false)
        if (!ok) return null
        val zipBytes = out.toByteArray()
        if (zipBytes.isEmpty() || zipBytes.size > limit) return null
        val count = entries.size.coerceAtMost(MAX_ZIP_ENTRIES)
        return OmniaClipboardPayload.FilePayload(
            bytes = zipBytes,
            mime = "application/zip",
            name = "clipboard_${count}_files.zip",
            sha256 = sha256Hex(zipBytes),
            fileCount = count,
        )
    }

    private fun uniqueEntryName(name: String, used: MutableSet<String>): String {
        if (used.add(name)) return name
        val dot = name.lastIndexOf('.')
        val stem = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        for (i in 1..9_999) {
            val candidate = "$stem ($i)$ext"
            if (used.add(candidate)) return candidate
        }
        return name
    }

    private fun resolveUriMime(context: Context, uri: Uri, description: ClipDescription?): String? {
        context.contentResolver.getType(uri)?.takeIf { it.isNotBlank() && it != "*/*" }?.let { return it }
        if (description != null) {
            for (i in 0 until description.mimeTypeCount) {
                val candidate = description.getMimeType(i)
                if (candidate.startsWith("image/")) return candidate
            }
        }
        return null
    }

    private fun readUriPayload(
        context: Context,
        uri: Uri,
        mime: String,
        maxBytes: Int,
        onTooLarge: () -> Unit = {},
    ): OmniaClipboardPayload? {
        val limit = maxBytes.coerceIn(1, OmniaRelay.MAX_CLIPBOARD_BLOB_BYTES)
        val bytes = readBoundedBytes(context, uri, limit, onTooLarge = onTooLarge) ?: return null
        val name = queryDisplayName(context, uri) ?: sanitizeFileName(null, mime)
        val sha256 = sha256Hex(bytes)
        return if (mime.startsWith("image/")) {
            OmniaClipboardPayload.Image(bytes = bytes, mime = mime, name = name, sha256 = sha256)
        } else {
            OmniaClipboardPayload.FilePayload(bytes = bytes, mime = mime, name = name, sha256 = sha256)
        }
    }

    private fun readBoundedBytes(
        context: Context,
        uri: Uri,
        maxBytes: Int,
        allowEmpty: Boolean = false,
        onTooLarge: () -> Unit = {},
    ): ByteArray? = runCatching {
        context.contentResolver.openInputStream(uri)?.use { input ->
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(32 * 1024)
            var total = 0
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                total += read
                if (total > maxBytes) {
                    onTooLarge()
                    return null
                }
                out.write(buffer, 0, read)
            }
            val result = out.toByteArray()
            if (allowEmpty || result.isNotEmpty()) result else null
        }
    }.getOrNull()

    private fun queryDisplayName(context: Context, uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0)?.takeIf { it.isNotBlank() } else null
        }
    }.getOrNull()

    /** Captures the primary clipboard while focused and reads/relays new content off the main thread. */
    fun syncFromClipboard(context: Context, sessionStore: SessionStore, scope: CoroutineScope) {
        if (!isEnabled(context) || !isSendEnabled(context)) return
        val appContext = context.applicationContext
        val clip = capturePrimaryClip(context) ?: return
        scope.launch(Dispatchers.IO) {
            val payload = when (val read = readClip(appContext, clip)) {
                is OmniaClipboardRead.Ready -> read.payload
                is OmniaClipboardRead.TooLarge -> {
                    if (shouldReportTooLarge(read.key)) notifyFailed(errorMessage(appContext, read.result))
                    return@launch
                }
                OmniaClipboardRead.Nothing -> return@launch
            }
            if (isAlreadySynced(payload) || payload.sha256 == inFlightHash) return@launch
            val session = sessionStore.getLatestSession()
            if (session == null) {
                val reason = appContext.getString(R.string.omnia_clipboard_relay_error_no_session)
                markError(reason)
                if (!isServiceRunning) showErrorAlert(appContext, reason)
                notifyFailed(reason)
                return@launch
            }
            sendPayloadWithResult(appContext, session, payload)
        }
    }

    const val MIN_CLIPBOARD_BLOB_MB = 1
    const val MAX_CLIPBOARD_BLOB_MB = 20
    val SIZE_LIMIT_PRESETS_MB = listOf(1, 5, 10, 20)
    private const val MAX_ZIP_ENTRIES = 500

    /** A packed bundle this old was never sent (its payload was dropped): [packStreamsAsZipFile] deletes it. */
    internal const val STALE_ZIP_MS = 30 * 60 * 1000L
    private val WHITESPACE_REGEX = Regex("\\s+")
    private const val PREFERENCES = "omnia_relay"
    private const val KEY_CLIPBOARD = "clipboard"
    private const val KEY_CLIPBOARD_SEND = "clipboard_send"
    private const val KEY_CLIPBOARD_RECEIVE = "clipboard_receive"
    private const val KEY_CLIPBOARD_AUTO_COPY = "clipboard_auto_copy"
    private const val KEY_CLIPBOARD_MEDIA = "clipboard_media"
    private const val KEY_CLIPBOARD_IMAGES = "clipboard_images"
    private const val KEY_CLIPBOARD_FILES = "clipboard_files"
    private const val KEY_CLIPBOARD_MAX_MB = "clipboard_max_mb"
    private const val KEY_CLIPBOARD_DOWNLOAD_URI = "clipboard_download_uri"
    private const val KEY_CLIPBOARD_STATUS_NOTIFICATION = "clipboard_status_notification"
    private const val KEY_CLIPBOARD_START_ON_BOOT = "clipboard_start_on_boot"
    private const val KEY_LAST_SYNCED_HASH = "clipboard_last_synced_hash"
    private const val KEY_CHANNELS_VERSION = "clipboard_channels_version:"

    /** Bump when the clipboard channels change, so [setUpChannelOnce] sets them up again. */
    internal const val CHANNELS_VERSION = 1
    // One fewer than the Recent Clipboard Items ring, as the file being cached is added after the older ones are pruned.
    private const val MAX_CACHED_CLIPBOARD_FILES = OmniaClipboardHistory.MAX_ITEMS - 1
}

/** Settings → App settings: configures Clipboard Sync and shows optional ADB background-sync setup. */
@Composable
fun OmniaClipboardRelayItem() {
    val context = LocalContext.current
    var enabled by remember { mutableStateOf(OmniaClipboardRelay.isEnabled(context)) }
    var sendEnabled by remember { mutableStateOf(OmniaClipboardRelay.isSendEnabled(context)) }
    var statusNotification by remember { mutableStateOf(OmniaClipboardRelay.isStatusNotificationEnabled(context)) }
    var hasReadLogs by remember { mutableStateOf(OmniaClipboardRelay.hasReadLogsPermission(context)) }
    var hasOverlay by remember { mutableStateOf(OmniaClipboardRelay.hasOverlayPermission(context)) }
    var showDialog by rememberSaveable { mutableStateOf(false) }
    val status by OmniaClipboardRelay.status.collectAsState()
    OnLifecycleEvent { _, _ ->
        enabled = OmniaClipboardRelay.isEnabled(context)
        sendEnabled = OmniaClipboardRelay.isSendEnabled(context)
        statusNotification = OmniaClipboardRelay.isStatusNotificationEnabled(context)
        hasReadLogs = OmniaClipboardRelay.hasReadLogsPermission(context)
        hasOverlay = OmniaClipboardRelay.hasOverlayPermission(context)
        val shouldRun = OmniaClipboardRelay.shouldRunService(context)
        if (shouldRun &&
            (!OmniaClipboardRelay.isServiceRunning ||
                (sendEnabled && hasReadLogs && hasOverlay && !OmniaClipboardRelay.isBackgroundMonitorActive))
        ) {
            OmniaClipboardRelay.syncService(context)
        } else if (!shouldRun && OmniaClipboardRelay.isServiceRunning) {
            OmniaClipboardRelay.syncService(context)
        }
    }
    val autoReady = sendEnabled && hasReadLogs && hasOverlay
    val summary = if (!enabled) {
        stringResource(R.string.omnia_clipboard_relay_off)
    } else {
        when (val current = status) {
            is OmniaClipboardStatus.Error -> stringResource(R.string.omnia_clipboard_relay_on_error, current.reason)
            is OmniaClipboardStatus.Healthy -> current.lastSyncedAt?.let { ts ->
                val formatted = DateFormat.getTimeFormat(context).format(Date(ts))
                stringResource(R.string.omnia_clipboard_relay_on_synced, formatted)
            } ?: stringResource(
                when {
                    autoReady -> R.string.omnia_clipboard_relay_on_auto
                    statusNotification -> R.string.omnia_clipboard_relay_on
                    else -> R.string.omnia_clipboard_relay_on_no_notif
                }
            )
        }
    }
    OmniaSettingsRow(
        title = stringResource(R.string.omnia_clipboard_relay_title),
        summary = summary,
        icon = CompoundIcons.Copy(),
        color = OmniaSettingsStyle.Blue,
        onClick = { showDialog = true },
    )
    if (showDialog) {
        OmniaClipboardSyncDialogHost(
            onDismiss = {
                showDialog = false
                enabled = OmniaClipboardRelay.isEnabled(context)
                sendEnabled = OmniaClipboardRelay.isSendEnabled(context)
                statusNotification = OmniaClipboardRelay.isStatusNotificationEnabled(context)
                hasReadLogs = OmniaClipboardRelay.hasReadLogsPermission(context)
                hasOverlay = OmniaClipboardRelay.hasOverlayPermission(context)
            },
        )
    }
}

/**
 * Self-contained Clipboard Sync settings dialog host, shared by Settings ([OmniaClipboardRelayItem]) and
 * direct opens from tapping the always-on status notification ([OmniaClipboardPopupHost]).
 */
@Composable
fun OmniaClipboardSyncDialogHost(onDismiss: () -> Unit) {
    val context = LocalContext.current
    var enabled by remember { mutableStateOf(OmniaClipboardRelay.isEnabled(context)) }
    var sendEnabled by remember { mutableStateOf(OmniaClipboardRelay.isSendEnabled(context)) }
    var receiveEnabled by remember { mutableStateOf(OmniaClipboardRelay.isReceiveEnabled(context)) }
    var autoCopy by remember { mutableStateOf(OmniaClipboardRelay.isAutoCopyEnabled(context)) }
    var imageSync by remember { mutableStateOf(OmniaClipboardRelay.isImageSyncEnabled(context)) }
    var fileSync by remember { mutableStateOf(OmniaClipboardRelay.isFileSyncEnabled(context)) }
    var maxMb by remember { mutableStateOf(OmniaClipboardRelay.maxBlobSizeMb(context)) }
    var downloadFolderLabel by remember { mutableStateOf(OmniaClipboardRelay.downloadFolderDisplayName(context)) }
    var statusNotification by remember { mutableStateOf(OmniaClipboardRelay.isStatusNotificationEnabled(context)) }
    var startOnBoot by remember { mutableStateOf(OmniaClipboardRelay.isStartOnBootEnabled(context)) }
    var hasNotifications by remember { mutableStateOf(OmniaClipboardRelay.hasNotificationPermission(context)) }
    var hasReadLogs by remember { mutableStateOf(OmniaClipboardRelay.hasReadLogsPermission(context)) }
    var hasOverlay by remember { mutableStateOf(OmniaClipboardRelay.hasOverlayPermission(context)) }
    val history by remember { OmniaClipboardHistoryStore.items(context) }.collectAsState()
    val notifPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        hasNotifications = OmniaClipboardRelay.hasNotificationPermission(context)
        if (hasNotifications && OmniaClipboardRelay.shouldRunService(context)) {
            OmniaClipboardRelay.syncService(context)
        }
    }
    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            runCatching { context.contentResolver.takePersistableUriPermission(uri, flags) }
            OmniaClipboardRelay.setDownloadFolderUri(context, uri)
            downloadFolderLabel = OmniaClipboardRelay.downloadFolderDisplayName(context)
        }
    }
    fun maybeRequestNotificationPermission() {
        if (!OmniaClipboardRelay.hasNotificationPermission(context) && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            runCatching { notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) }
        }
    }
    OnLifecycleEvent { _, _ ->
        enabled = OmniaClipboardRelay.isEnabled(context)
        sendEnabled = OmniaClipboardRelay.isSendEnabled(context)
        receiveEnabled = OmniaClipboardRelay.isReceiveEnabled(context)
        autoCopy = OmniaClipboardRelay.isAutoCopyEnabled(context)
        imageSync = OmniaClipboardRelay.isImageSyncEnabled(context)
        fileSync = OmniaClipboardRelay.isFileSyncEnabled(context)
        maxMb = OmniaClipboardRelay.maxBlobSizeMb(context)
        downloadFolderLabel = OmniaClipboardRelay.downloadFolderDisplayName(context)
        statusNotification = OmniaClipboardRelay.isStatusNotificationEnabled(context)
        startOnBoot = OmniaClipboardRelay.isStartOnBootEnabled(context)
        hasNotifications = OmniaClipboardRelay.hasNotificationPermission(context)
        hasReadLogs = OmniaClipboardRelay.hasReadLogsPermission(context)
        hasOverlay = OmniaClipboardRelay.hasOverlayPermission(context)
        val shouldRun = OmniaClipboardRelay.shouldRunService(context)
        if (shouldRun &&
            (!OmniaClipboardRelay.isServiceRunning ||
                (sendEnabled && hasReadLogs && hasOverlay && !OmniaClipboardRelay.isBackgroundMonitorActive))
        ) {
            OmniaClipboardRelay.syncService(context)
        } else if (!shouldRun && OmniaClipboardRelay.isServiceRunning) {
            OmniaClipboardRelay.syncService(context)
        }
    }
    OmniaClipboardSyncDialog(
        enabled = enabled,
        sendEnabled = sendEnabled,
        receiveEnabled = receiveEnabled,
        autoCopy = autoCopy,
        imageSync = imageSync,
        fileSync = fileSync,
        maxMb = maxMb,
        downloadFolderLabel = downloadFolderLabel,
        statusNotification = statusNotification,
        startOnBoot = startOnBoot,
        hasNotifications = hasNotifications,
        hasReadLogs = hasReadLogs,
        hasOverlay = hasOverlay,
        history = history,
        onClearHistory = { OmniaClipboardHistoryStore.clear(context) },
        onToggle = { next ->
            OmniaClipboardRelay.setEnabled(context, next)
            enabled = next
            if (next) maybeRequestNotificationPermission()
        },
        onToggleSend = { next ->
            OmniaClipboardRelay.setSendEnabled(context, next)
            sendEnabled = next
        },
        onToggleReceive = { next ->
            OmniaClipboardRelay.setReceiveEnabled(context, next)
            receiveEnabled = next
        },
        onToggleAutoCopy = { next ->
            OmniaClipboardRelay.setAutoCopyEnabled(context, next)
            autoCopy = next
        },
        onToggleImageSync = { next ->
            OmniaClipboardRelay.setImageSyncEnabled(context, next)
            imageSync = next
        },
        onToggleFileSync = { next ->
            OmniaClipboardRelay.setFileSyncEnabled(context, next)
            fileSync = next
        },
        onSelectMaxMb = { next ->
            OmniaClipboardRelay.setMaxBlobSizeMb(context, next)
            maxMb = OmniaClipboardRelay.maxBlobSizeMb(context)
        },
        onChooseDownloadFolder = {
            runCatching { folderPicker.launch(OmniaClipboardRelay.downloadFolderUri(context)) }
        },
        onResetDownloadFolder = {
            OmniaClipboardRelay.setDownloadFolderUri(context, null)
            downloadFolderLabel = null
        },
        onToggleStatusNotification = { next ->
            OmniaClipboardRelay.setStatusNotificationEnabled(context, next)
            statusNotification = next
            if (next) maybeRequestNotificationPermission()
        },
        onRequestNotificationPermission = {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) {
                runCatching { notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) }
            } else {
                runCatching { context.startActivity(OmniaClipboardRelay.notificationSettingsIntent(context)) }
            }
        },
        onToggleStartOnBoot = { next ->
            OmniaClipboardRelay.setStartOnBootEnabled(context, next)
            startOnBoot = next
        },
        onDismiss = onDismiss,
    )
}

@Composable
private fun OmniaClipboardSyncDialog(
    enabled: Boolean,
    sendEnabled: Boolean,
    receiveEnabled: Boolean,
    autoCopy: Boolean,
    imageSync: Boolean,
    fileSync: Boolean,
    maxMb: Int,
    downloadFolderLabel: String?,
    statusNotification: Boolean,
    startOnBoot: Boolean,
    hasNotifications: Boolean,
    hasReadLogs: Boolean,
    hasOverlay: Boolean,
    history: List<OmniaClipboardHistoryItem>,
    onClearHistory: () -> Unit,
    onToggle: (Boolean) -> Unit,
    onToggleSend: (Boolean) -> Unit,
    onToggleReceive: (Boolean) -> Unit,
    onToggleAutoCopy: (Boolean) -> Unit,
    onToggleImageSync: (Boolean) -> Unit,
    onToggleFileSync: (Boolean) -> Unit,
    onSelectMaxMb: (Int) -> Unit,
    onChooseDownloadFolder: () -> Unit,
    onResetDownloadFolder: () -> Unit,
    onToggleStatusNotification: (Boolean) -> Unit,
    onRequestNotificationPermission: () -> Unit,
    onToggleStartOnBoot: (Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val commands = remember(context.packageName) { OmniaClipboardRelay.adbSetupCommands(context.packageName) }
    ListDialog(
        title = stringResource(R.string.omnia_clipboard_relay_title),
        submitText = stringResource(R.string.omnia_reported_ads_done),
        onSubmit = onDismiss,
        onDismissRequest = onDismiss,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item {
            SwitchListItem(
                headline = stringResource(R.string.omnia_clipboard_relay_enable),
                supportingText = stringResource(R.string.omnia_clipboard_relay_enable_hint),
                value = enabled,
                onChange = onToggle,
            )
        }
        if (enabled) {
            item {
                SwitchListItem(
                    headline = stringResource(R.string.omnia_clipboard_relay_send),
                    supportingText = stringResource(R.string.omnia_clipboard_relay_send_hint),
                    value = sendEnabled,
                    onChange = onToggleSend,
                )
            }
            item {
                SwitchListItem(
                    headline = stringResource(R.string.omnia_clipboard_relay_receive),
                    supportingText = stringResource(R.string.omnia_clipboard_relay_receive_hint),
                    value = receiveEnabled,
                    onChange = onToggleReceive,
                )
            }
            if (receiveEnabled) {
                item {
                    SwitchListItem(
                        headline = stringResource(R.string.omnia_clipboard_relay_auto_copy),
                        supportingText = stringResource(R.string.omnia_clipboard_relay_auto_copy_hint),
                        value = autoCopy,
                        onChange = onToggleAutoCopy,
                    )
                }
            }
            item {
                SwitchListItem(
                    headline = stringResource(R.string.omnia_clipboard_relay_image_sync),
                    supportingText = stringResource(R.string.omnia_clipboard_relay_image_sync_hint),
                    value = imageSync,
                    onChange = onToggleImageSync,
                )
            }
            item {
                SwitchListItem(
                    headline = stringResource(R.string.omnia_clipboard_relay_file_sync),
                    supportingText = stringResource(R.string.omnia_clipboard_relay_file_sync_hint),
                    value = fileSync,
                    onChange = onToggleFileSync,
                )
            }
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = stringResource(R.string.omnia_clipboard_relay_max_size),
                        style = ElementTheme.typography.fontBodyMdMedium,
                        color = ElementTheme.colors.textPrimary,
                    )
                    Text(
                        text = stringResource(R.string.omnia_clipboard_relay_max_size_hint),
                        style = ElementTheme.typography.fontBodySmRegular,
                        color = ElementTheme.colors.textSecondary,
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        OmniaClipboardRelay.SIZE_LIMIT_PRESETS_MB.forEach { preset ->
                            val selected = preset == maxMb
                            TextButton(
                                text = if (selected) "✓ $preset MB" else "$preset MB",
                                size = ButtonSize.Small,
                                onClick = { onSelectMaxMb(preset) },
                            )
                        }
                    }
                }
            }
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.omnia_clipboard_relay_download_folder),
                            style = ElementTheme.typography.fontBodyMdMedium,
                            color = ElementTheme.colors.textPrimary,
                        )
                        Text(
                            text = downloadFolderLabel ?: stringResource(R.string.omnia_clipboard_relay_download_folder_default),
                            style = ElementTheme.typography.fontBodySmRegular,
                            color = ElementTheme.colors.textSecondary,
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(
                            text = stringResource(R.string.omnia_clipboard_relay_choose_folder),
                            size = ButtonSize.Small,
                            onClick = onChooseDownloadFolder,
                        )
                        if (downloadFolderLabel != null) {
                            TextButton(
                                text = stringResource(R.string.omnia_clipboard_relay_reset_folder),
                                size = ButtonSize.Small,
                                onClick = onResetDownloadFolder,
                            )
                        }
                    }
                }
            }
            item {
                SwitchListItem(
                    headline = stringResource(R.string.omnia_clipboard_relay_status_notification),
                    supportingText = stringResource(R.string.omnia_clipboard_relay_status_notification_hint),
                    value = statusNotification,
                    onChange = onToggleStatusNotification,
                )
            }
            if (!hasNotifications) {
                item {
                    PermissionStatusRow(
                        label = stringResource(R.string.omnia_clipboard_relay_perm_notifications),
                        granted = false,
                        statusOverride = stringResource(R.string.omnia_clipboard_relay_perm_notifications_blocked),
                        actionLabel = stringResource(R.string.omnia_clipboard_relay_perm_allow),
                        onAction = onRequestNotificationPermission,
                    )
                }
            } else if (!statusNotification && sendEnabled && hasReadLogs && hasOverlay) {
                item {
                    PermissionStatusRow(
                        label = stringResource(R.string.omnia_clipboard_relay_status_silent_row),
                        granted = false,
                        statusOverride = stringResource(R.string.omnia_clipboard_relay_status_notification_adb_hint),
                        actionLabel = stringResource(R.string.omnia_clipboard_relay_status_notification_channel_settings),
                        onAction = {
                            runCatching {
                                context.startActivity(
                                    OmniaClipboardRelay.channelSettingsIntent(
                                        context,
                                        OmniaClipboardRelay.STATUS_MINIMIZED_CHANNEL_ID,
                                    )
                                )
                            }
                        },
                    )
                }
            }
            item {
                SwitchListItem(
                    headline = stringResource(R.string.omnia_clipboard_relay_start_on_boot),
                    supportingText = stringResource(R.string.omnia_clipboard_relay_start_on_boot_hint),
                    value = startOnBoot,
                    onChange = onToggleStartOnBoot,
                )
            }
        }
        omniaClipboardHistorySection(history = history, onClear = onClearHistory)
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = stringResource(R.string.omnia_clipboard_relay_adb_header),
                    style = ElementTheme.typography.fontBodyMdMedium,
                    color = ElementTheme.colors.textPrimary,
                )
                Text(
                    text = stringResource(R.string.omnia_clipboard_relay_adb_hint),
                    style = ElementTheme.typography.fontBodySmRegular,
                    color = ElementTheme.colors.textSecondary,
                )
                PermissionStatusRow(
                    label = stringResource(R.string.omnia_clipboard_relay_perm_read_logs),
                    granted = hasReadLogs,
                )
                PermissionStatusRow(
                    label = stringResource(R.string.omnia_clipboard_relay_perm_overlay),
                    granted = hasOverlay,
                    actionLabel = if (!hasOverlay) stringResource(R.string.omnia_clipboard_relay_perm_open_settings) else null,
                    onAction = {
                        runCatching { context.startActivity(OmniaClipboardRelay.overlaySettingsIntent(context)) }
                    },
                )
                Text(
                    text = commands,
                    style = ElementTheme.typography.fontBodyXsRegular,
                    color = ElementTheme.colors.textPrimary,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(ElementTheme.colors.bgSubtlePrimary)
                        .padding(10.dp),
                )
                TextButton(
                    text = stringResource(R.string.omnia_clipboard_relay_copy_adb),
                    size = ButtonSize.Small,
                    onClick = {
                        OmniaClipboardRelay.markReceived(commands)
                        context.getSystemService(ClipboardManager::class.java)
                            ?.setPrimaryClip(ClipData.newPlainText("omnia adb commands", commands))
                        Toast.makeText(context, R.string.omnia_clipboard_relay_adb_copied, Toast.LENGTH_SHORT).show()
                    },
                )
            }
        }
    }
}

/** "Recent Clipboard Items": the last items received from other devices, each with Copy and (for a cached file) Save. */
private fun LazyListScope.omniaClipboardHistorySection(
    history: List<OmniaClipboardHistoryItem>,
    onClear: () -> Unit,
) {
    item(key = "clipboard_history_header") {
        Text(
            text = stringResource(R.string.omnia_clipboard_history_title),
            style = ElementTheme.typography.fontBodyMdMedium,
            color = ElementTheme.colors.textPrimary,
            modifier = Modifier.padding(top = 8.dp),
        )
    }
    if (history.isEmpty()) {
        item(key = "clipboard_history_empty") {
            Text(
                text = stringResource(R.string.omnia_clipboard_history_empty),
                style = ElementTheme.typography.fontBodySmRegular,
                color = ElementTheme.colors.textSecondary,
            )
        }
    } else {
        history.forEach { entry ->
            item(key = "clipboard_history_${entry.id}") {
                OmniaClipboardHistoryRow(entry)
            }
        }
        item(key = "clipboard_history_clear") {
            TextButton(
                text = stringResource(R.string.omnia_clipboard_history_clear),
                size = ButtonSize.Small,
                onClick = onClear,
            )
        }
    }
}

@Composable
private fun OmniaClipboardHistoryRow(entry: OmniaClipboardHistoryItem) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val cachedFile = remember(entry.filePath) { entry.filePath?.let(::File) }
    // The clipboard cache is pruned, so an older image or file may be gone: check off the main thread.
    val fileReady by produceState(initialValue = false, cachedFile) {
        value = withContext(Dispatchers.IO) { cachedFile?.isFile == true }
    }
    val time = remember(entry.timestampMs) { DateFormat.getTimeFormat(context).format(Date(entry.timestampMs)) }
    val details = listOfNotNull(entry.senderDevice?.takeIf { it.isNotBlank() }, time).joinToString(" · ")
    val canCopy = when (entry.kind) {
        OmniaClipboardHistoryKind.Text -> entry.textContent != null
        OmniaClipboardHistoryKind.Image -> fileReady
        OmniaClipboardHistoryKind.File -> false
    }
    val canSave = entry.kind != OmniaClipboardHistoryKind.Text && fileReady
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = entry.preview,
            style = ElementTheme.typography.fontBodyMdRegular,
            color = ElementTheme.colors.textPrimary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = details,
            style = ElementTheme.typography.fontBodySmRegular,
            color = ElementTheme.colors.textSecondary,
        )
        if (canCopy || canSave) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (canCopy) {
                    TextButton(
                        text = stringResource(R.string.omnia_clipboard_relay_copy),
                        size = ButtonSize.Small,
                        onClick = {
                            if (entry.kind == OmniaClipboardHistoryKind.Text) {
                                entry.textContent?.let { OmniaClipboardRelay.copyReceived(context, it) }
                                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                                    Toast.makeText(context, R.string.omnia_clipboard_relay_copied, Toast.LENGTH_SHORT).show()
                                }
                            } else if (cachedFile != null) {
                                val mime = entry.mimeType?.takeIf { it.startsWith("image/") } ?: "image/png"
                                OmniaClipboardRelay.copyReceivedImage(context, cachedFile, mime, entry.sha256)
                                Toast.makeText(context, R.string.omnia_clipboard_relay_image_copied, Toast.LENGTH_SHORT).show()
                            }
                        },
                    )
                }
                if (canSave && cachedFile != null) {
                    TextButton(
                        text = stringResource(R.string.omnia_clipboard_relay_save),
                        size = ButtonSize.Small,
                        onClick = {
                            val appContext = context.applicationContext
                            val name = entry.fileName ?: cachedFile.name
                            val mime = entry.mimeType ?: "application/octet-stream"
                            scope.launch {
                                val saved = withContext(Dispatchers.IO) {
                                    OmniaClipboardRelay.saveToDownloads(appContext, cachedFile, name, mime)
                                }
                                val message = if (saved != null) {
                                    OmniaClipboardRelay.savedMessage(appContext, name)
                                } else {
                                    appContext.getString(R.string.omnia_clipboard_relay_save_failed)
                                }
                                Toast.makeText(appContext, message, Toast.LENGTH_SHORT).show()
                            }
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun PermissionStatusRow(
    label: String,
    granted: Boolean,
    statusOverride: String? = null,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = label,
                style = ElementTheme.typography.fontBodySmMedium,
                color = ElementTheme.colors.textPrimary,
            )
            val statusText = statusOverride ?: stringResource(
                if (granted) R.string.omnia_clipboard_relay_perm_granted else R.string.omnia_clipboard_relay_perm_not_granted
            )
            Text(
                text = statusText,
                style = ElementTheme.typography.fontBodyXsRegular,
                color = when {
                    granted -> ElementTheme.colors.textSuccessPrimary
                    statusOverride != null -> ElementTheme.colors.textCriticalPrimary
                    else -> ElementTheme.colors.textSecondary
                },
            )
        }
        if (actionLabel != null && onAction != null) {
            TextButton(text = actionLabel, size = ButtonSize.Small, onClick = onAction)
        }
    }
}

/** One file for [OmniaClipboardRelay.packStreamsAsZipFile]: its name in the bundle, and its contents (null if unreadable). */
internal class OmniaZipSource(val name: () -> String, val open: () -> InputStream?)

/** Counts what's written through it: the ZIP's size so far, without asking the file. */
internal class OmniaCountingOutputStream(private val out: OutputStream) : FilterOutputStream(out) {
    var count = 0L
        private set

    override fun write(b: Int) {
        out.write(b)
        count++
    }

    override fun write(b: ByteArray, off: Int, len: Int) {
        out.write(b, off, len)
        count += len
    }
}
