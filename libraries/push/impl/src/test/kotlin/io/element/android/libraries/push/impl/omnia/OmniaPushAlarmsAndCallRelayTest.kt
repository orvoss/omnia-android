/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.push.impl.omnia

import android.app.Notification
import android.app.NotificationManager
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Intent
import android.os.PersistableBundle
import android.telephony.TelephonyManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.omnia.OmniaClipboardDirection
import io.element.android.libraries.omnia.OmniaClipboardRelay
import io.element.android.libraries.omnia.OmniaClipboardStatus
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import io.element.android.libraries.omnia.R as OmniaR

class OmniaPushAlarmsAndCallRelayTest : RobolectricTest() {
    @Test
    fun `call tracker tracks ringing, number update, answered and ended`() {
        val context = RuntimeEnvironment.getApplication()
        val t0 = 1_000_000L
        val first = OmniaCallTracker.next(context, TelephonyManager.EXTRA_STATE_RINGING, null, now = t0)!!
        assertThat(first.state).isEqualTo("ringing")
        assertThat(first.number).isNull()
        assertThat(OmniaCallTracker.isActive(context, now = t0 + 1_000)).isTrue()

        val withNumber = OmniaCallTracker.next(context, TelephonyManager.EXTRA_STATE_RINGING, "+61400111222", now = t0 + 500)!!
        assertThat(withNumber.callId).isEqualTo(first.callId)
        assertThat(withNumber.state).isEqualTo("ringing")
        assertThat(withNumber.number).isEqualTo("+61400111222")

        val answered = OmniaCallTracker.next(context, TelephonyManager.EXTRA_STATE_OFFHOOK, null, now = t0 + 2_000)!!
        assertThat(answered.callId).isEqualTo(first.callId)
        assertThat(answered.state).isEqualTo("answered")

        val ended = OmniaCallTracker.next(context, TelephonyManager.EXTRA_STATE_IDLE, null, now = t0 + 10_000)!!
        assertThat(ended.callId).isEqualTo(first.callId)
        assertThat(ended.state).isEqualTo("ended")
        assertThat(OmniaCallTracker.isActive(context, now = t0 + 11_000)).isFalse()
    }

    @Test
    fun `call tracker clears stale active call if IDLE broadcast was missed`() {
        val context = RuntimeEnvironment.getApplication()
        val t0 = 1_000_000L
        val first = OmniaCallTracker.next(context, TelephonyManager.EXTRA_STATE_RINGING, "+61400111222", now = t0)!!
        assertThat(OmniaCallTracker.isActive(context, now = t0 + 60_000L)).isTrue()

        // After 6 minutes without IDLE, the ringing state expires so future calls aren't blocked.
        val later = t0 + 6 * 60 * 1000L
        assertThat(OmniaCallTracker.isActive(context, now = later)).isFalse()
        val next = OmniaCallTracker.next(context, TelephonyManager.EXTRA_STATE_RINGING, "+61499888777", now = later + 1_000)!!
        assertThat(next.callId).isNotEqualTo(first.callId)
        assertThat(next.state).isEqualTo("ringing")
        assertThat(next.number).isEqualTo("+61499888777")
    }

    @Test
    fun `alarm URIs encode Matrix IDs cleanly and stay distinct per chat`() {
        val session = SessionId("@owner:example.com")
        val roomA = RoomId("!a#1:example.com")
        val roomB = RoomId("!b#2:example.com")

        val muteA = muteAlarmUri(session, roomA)
        val muteB = muteAlarmUri(session, roomB)
        assertThat(muteA.scheme).isEqualTo("omnia-mute")
        assertThat(muteA.pathSegments).containsExactly(session.value, roomA.value).inOrder()
        assertThat(muteA).isNotEqualTo(muteB)

        val reminderA = reminderAlarmUri(session, roomA)
        val reminderB = reminderAlarmUri(session, roomB)
        assertThat(reminderA.scheme).isEqualTo("omnia-reminder")
        assertThat(reminderA.pathSegments).containsExactly(session.value, roomA.value).inOrder()
        assertThat(reminderA).isNotEqualTo(reminderB)
    }

    @Test
    fun `clipboard relay skips sensitive clips and copy receiver avoids echo`() {
        val context = RuntimeEnvironment.getApplication()
        val sensitive = ClipDescription("password", arrayOf("text/plain")).apply {
            extras = PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) }
        }
        val plain = ClipDescription("text", arrayOf("text/plain"))
        assertThat(OmniaClipboardRelay.isSensitive(sensitive)).isTrue()
        assertThat(OmniaClipboardRelay.isSensitive(plain)).isFalse()

        val receiver = OmniaCopyClipboardReceiver()
        OmniaClipboardRelay.isAppForeground = true
        OmniaClipboardRelay.notifyReceived("hello from desktop", "Desktop")
        assertThat(OmniaClipboardRelay.popup.value?.direction).isEqualTo(OmniaClipboardDirection.Received)
        assertThat(OmniaClipboardRelay.popup.value?.deviceName).isEqualTo("Desktop")

        receiver.onReceive(
            context,
            Intent(context, OmniaCopyClipboardReceiver::class.java)
                .putExtra(OmniaCopyClipboardReceiver.EXTRA_TEXT, "hello from desktop"),
        )
        val clipboard = context.getSystemService(ClipboardManager::class.java)
        assertThat(clipboard.primaryClip?.getItemAt(0)?.text?.toString()).isEqualTo("hello from desktop")
        assertThat(OmniaClipboardRelay.isAlreadySynced("hello from desktop")).isTrue()
        assertThat(OmniaClipboardRelay.popup.value).isNull()

        OmniaClipboardRelay.notifySent("line 1\n  line 2")
        val sentPopup = OmniaClipboardRelay.popup.value!!
        assertThat(sentPopup.direction).isEqualTo(OmniaClipboardDirection.Sent)
        assertThat(sentPopup.preview).isEqualTo("line 1 line 2")
        OmniaClipboardRelay.dismissPopup(sentPopup.id)
        assertThat(OmniaClipboardRelay.popup.value).isNull()

        // Background events should not queue stale in-app popups.
        OmniaClipboardRelay.isAppForeground = false
        OmniaClipboardRelay.notifySent("background clip")
        OmniaClipboardRelay.notifyReceived("background received", "Desktop")
        assertThat(OmniaClipboardRelay.popup.value).isNull()
    }

    @Test
    fun `clipboard status notification is optional and uses distinct status and error icons`() {
        val context = RuntimeEnvironment.getApplication()
        assertThat(OmniaClipboardNotifications.STATUS_CHANNEL_ID)
            .isNotEqualTo(OmniaClipboardNotifications.ALERT_CHANNEL_ID)
        assertThat(OmniaClipboardNotifications.STATUS_CHANNEL_ID)
            .isNotEqualTo(OmniaClipboardNotifications.STATUS_MINIMIZED_CHANNEL_ID)
        assertThat(OmniaClipboardNotifications.STATUS_NOTIFICATION_ID)
            .isNotEqualTo(OmniaClipboardNotifications.ALERT_NOTIFICATION_ID)

        // Default on: service runs and status notification uses the visible status-bar icon channel + clipboard icon.
        OmniaClipboardRelay.setEnabled(context, true)
        assertThat(OmniaClipboardRelay.isStatusNotificationEnabled(context)).isTrue()
        assertThat(OmniaClipboardRelay.shouldRunService(context)).isTrue()
        assertThat(OmniaClipboardNotifications.statusNotificationId(context))
            .isEqualTo(OmniaClipboardNotifications.STATUS_NOTIFICATION_ID)

        OmniaClipboardRelay.markError("Couldn't reach the omnia server", now = 1_000L)
        assertThat(OmniaClipboardRelay.status.value).isInstanceOf(OmniaClipboardStatus.Error::class.java)
        val errorStatusNotif = OmniaClipboardNotifications.buildStatusNotification(context, OmniaClipboardRelay.status.value)
        assertThat(errorStatusNotif.channelId).isEqualTo(OmniaClipboardNotifications.STATUS_CHANNEL_ID)
        assertThat(errorStatusNotif.smallIcon.resId).isEqualTo(OmniaR.drawable.ic_omnia_notification_clipboard)
        assertThat(errorStatusNotif.group).isEqualTo(OmniaClipboardRelay.STATUS_NOTIFICATION_GROUP)
        assertThat(errorStatusNotif.visibility).isEqualTo(Notification.VISIBILITY_SECRET)
        assertThat(errorStatusNotif.deleteIntent).isNotNull()

        // Error and stopped alerts pop up on ALERT_CHANNEL_ID (IMPORTANCE_HIGH) with the distinct clipboard-error icon
        // and a separate group key so Android never collapses status + alert into a single generic app-icon autogroup.
        val errorAlertNotif = OmniaClipboardNotifications.buildErrorAlertNotification(context, "Couldn't reach the omnia server")
        assertThat(errorAlertNotif.channelId).isEqualTo(OmniaClipboardNotifications.ALERT_CHANNEL_ID)
        assertThat(errorAlertNotif.smallIcon.resId).isEqualTo(OmniaR.drawable.ic_omnia_notification_clipboard_error)
        assertThat(errorAlertNotif.smallIcon.resId).isNotEqualTo(errorStatusNotif.smallIcon.resId)
        assertThat(errorAlertNotif.group).isEqualTo(OmniaClipboardRelay.ALERT_NOTIFICATION_GROUP)
        assertThat(errorAlertNotif.group).isNotEqualTo(errorStatusNotif.group)
        val alertChannel = NotificationManagerCompat.from(context)
            .getNotificationChannelCompat(OmniaClipboardNotifications.ALERT_CHANNEL_ID)
        assertThat(alertChannel?.importance).isEqualTo(NotificationManagerCompat.IMPORTANCE_HIGH)

        val stoppedAlertNotif = OmniaClipboardNotifications.buildStoppedAlertNotification(context)
        assertThat(stoppedAlertNotif.channelId).isEqualTo(OmniaClipboardNotifications.ALERT_CHANNEL_ID)
        assertThat(stoppedAlertNotif.smallIcon.resId).isEqualTo(OmniaR.drawable.ic_omnia_notification_clipboard_error)

        OmniaClipboardRelay.markHealthy(synced = true, now = 2_000L)
        val healthy = OmniaClipboardRelay.status.value as OmniaClipboardStatus.Healthy
        assertThat(healthy.lastSyncedAt).isEqualTo(2_000L)
        val okNotif = OmniaClipboardNotifications.buildStatusNotification(context, healthy)
        assertThat(okNotif.channelId).isEqualTo(OmniaClipboardNotifications.STATUS_CHANNEL_ID)
        assertThat(okNotif.smallIcon.resId).isEqualTo(OmniaR.drawable.ic_omnia_notification_clipboard)
        assertThat(okNotif.actions?.size).isEqualTo(1)
        assertThat(NotificationCompat.getVisibility(okNotif)).isEqualTo(NotificationCompat.VISIBILITY_SECRET)

        // Android 14+ swipe-to-dismiss on the always-on notification restores it via OmniaClipboardEventReceiver.
        val systemNotificationManager = context.getSystemService(NotificationManager::class.java)
        val notificationManager = shadowOf(systemNotificationManager)
        systemNotificationManager.cancelAll()
        OmniaClipboardEventReceiver().onReceive(
            context,
            Intent(OmniaClipboardRelay.ACTION_STATUS_DISMISSED),
        )
        assertThat(notificationManager.getNotification(OmniaClipboardNotifications.STATUS_NOTIFICATION_ID)).isNotNull()

        // Turning off the optional always-on notification stops the service (when ADB capture isn't granted),
        // uses a distinct silent notification ID + IMPORTANCE_MIN channel with no deleteIntent, and does not restore on swipe.
        OmniaClipboardRelay.setStatusNotificationEnabled(context, false)
        assertThat(OmniaClipboardRelay.isStatusNotificationEnabled(context)).isFalse()
        assertThat(OmniaClipboardRelay.shouldRunService(context)).isFalse()
        assertThat(OmniaClipboardNotifications.statusNotificationId(context))
            .isEqualTo(OmniaClipboardNotifications.STATUS_SILENT_NOTIFICATION_ID)
        assertThat(OmniaClipboardNotifications.STATUS_SILENT_NOTIFICATION_ID)
            .isNotEqualTo(OmniaClipboardNotifications.STATUS_NOTIFICATION_ID)
        val silentNotif = OmniaClipboardNotifications.buildStatusNotification(context, healthy)
        assertThat(silentNotif.channelId).isEqualTo(OmniaClipboardNotifications.STATUS_MINIMIZED_CHANNEL_ID)
        assertThat(silentNotif.deleteIntent).isNull()
        systemNotificationManager.cancelAll()
        OmniaClipboardEventReceiver().onReceive(
            context,
            Intent(OmniaClipboardRelay.ACTION_STATUS_DISMISSED),
        )
        assertThat(notificationManager.getNotification(OmniaClipboardNotifications.STATUS_NOTIFICATION_ID)).isNull()

        // Tapping the notification requests opening the Clipboard Sync settings dialog directly.
        assertThat(OmniaClipboardRelay.openSettingsRequested.value).isFalse()
        OmniaClipboardRelay.requestOpenSettings()
        assertThat(OmniaClipboardRelay.openSettingsRequested.value).isTrue()
        OmniaClipboardRelay.consumeOpenSettingsRequest()
        assertThat(OmniaClipboardRelay.openSettingsRequested.value).isFalse()

        // Restore defaults for other tests.
        OmniaClipboardRelay.setStatusNotificationEnabled(context, true)
        OmniaClipboardRelay.setEnabled(context, false)
    }

    @Test
    fun `clipboard denial log matcher and ADB setup commands match package name`() {
        val pkg = "com.orvos.omnia.debug"
        assertThat(
            isClipboardDenialLogLine(
                "E/ClipboardService( 1234): Denying clipboard access to com.orvos.omnia.debug, application is not in focus nor is it a system service",
                pkg,
            )
        ).isTrue()
        assertThat(
            isClipboardDenialLogLine(
                "W/SemClipboardService( 1234): Clipboard access denied for com.orvos.omnia.debug",
                pkg,
            )
        ).isTrue()
        assertThat(
            isClipboardDenialLogLine(
                "E/ClipboardService( 1234): Denying clipboard access to com.other.app, application is not in focus",
                pkg,
            )
        ).isFalse()
        assertThat(
            isClipboardDenialLogLine("I/ActivityManager( 1234): Start proc com.orvos.omnia.debug", pkg)
        ).isFalse()

        val commands = OmniaClipboardRelay.adbSetupCommands(pkg)
        assertThat(commands).contains("adb shell pm grant $pkg android.permission.READ_LOGS")
        assertThat(commands).contains("adb shell appops set $pkg SYSTEM_ALERT_WINDOW allow")
        assertThat(commands).contains("adb shell am force-stop $pkg")
    }

    @Test
    fun `a copy soon after another is captured when the cooldown ends, not dropped`() {
        val last = 100_000L
        // The log lines of the copy just captured.
        assertThat(clipboardCaptureDelay(now = last + 100, lastCaptureAt = last, lastReceivedAt = 0)).isNull()
        assertThat(clipboardCaptureDelay(now = last + 700, lastCaptureAt = last, lastReceivedAt = 0)).isEqualTo(1_300)
        assertThat(clipboardCaptureDelay(now = last + 5_000, lastCaptureAt = last, lastReceivedAt = 0)).isEqualTo(0)
        // Text just received and written here, then a real copy.
        assertThat(clipboardCaptureDelay(now = last + 100, lastCaptureAt = 0, lastReceivedAt = last)).isNull()
        assertThat(clipboardCaptureDelay(now = last + 1_500, lastCaptureAt = 0, lastReceivedAt = last)).isEqualTo(500)
        // The clock was turned back.
        assertThat(clipboardCaptureDelay(now = last - 60_000, lastCaptureAt = last, lastReceivedAt = 0)).isEqualTo(0)
    }

    @Test
    fun `clipboard auto-copy and media sync default on, echo hash suppresses duplicates, and file names sanitize`() {
        val context = RuntimeEnvironment.getApplication()
        assertThat(OmniaClipboardRelay.isAutoCopyEnabled(context)).isTrue()
        assertThat(OmniaClipboardRelay.isMediaSyncEnabled(context)).isTrue()

        OmniaClipboardRelay.setAutoCopyEnabled(context, false)
        assertThat(OmniaClipboardRelay.isAutoCopyEnabled(context)).isFalse()
        OmniaClipboardRelay.setAutoCopyEnabled(context, true)

        assertThat(OmniaClipboardRelay.writeTextToClipboard(context, "auto-copied text")).isTrue()
        val clipboard = context.getSystemService(ClipboardManager::class.java)
        assertThat(clipboard.primaryClip?.getItemAt(0)?.text?.toString()).isEqualTo("auto-copied text")
        assertThat(OmniaClipboardRelay.isAlreadySynced("auto-copied text")).isTrue()

        val hash = OmniaClipboardRelay.sha256Hex("binary-image-bytes".toByteArray())
        OmniaClipboardRelay.markReceivedHash(hash)
        assertThat(OmniaClipboardRelay.isAlreadySyncedHash(hash)).isTrue()

        assertThat(OmniaClipboardRelay.sanitizeFileName("../secret/photo?.png", "image/png")).isEqualTo("photo_.png")
        assertThat(OmniaClipboardRelay.sanitizeFileName(null, "image/png")).isEqualTo("clipboard.png")
        assertThat(OmniaClipboardRelay.formatSize(512L)).isEqualTo("512 B")
        assertThat(OmniaClipboardRelay.formatSize(2_048L)).isEqualTo("2.0 KB")
        assertThat(OmniaClipboardRelay.formatSize(3L * 1024L * 1024L)).isEqualTo("3.0 MB")
    }

    @Test
    fun `clipboard direction, split image-file toggles, size limit, boot toggle, folder label, and zip bundling work`() {
        val context = RuntimeEnvironment.getApplication()

        // Per-device send/receive and boot defaults.
        assertThat(OmniaClipboardRelay.isSendEnabled(context)).isTrue()
        assertThat(OmniaClipboardRelay.isReceiveEnabled(context)).isTrue()
        assertThat(OmniaClipboardRelay.isStartOnBootEnabled(context)).isTrue()
        OmniaClipboardRelay.setSendEnabled(context, false)
        OmniaClipboardRelay.setReceiveEnabled(context, false)
        OmniaClipboardRelay.setStartOnBootEnabled(context, false)
        assertThat(OmniaClipboardRelay.isSendEnabled(context)).isFalse()
        assertThat(OmniaClipboardRelay.isReceiveEnabled(context)).isFalse()
        assertThat(OmniaClipboardRelay.isStartOnBootEnabled(context)).isFalse()

        // Split image/file toggles stay independent.
        OmniaClipboardRelay.setImageSyncEnabled(context, false)
        OmniaClipboardRelay.setFileSyncEnabled(context, true)
        assertThat(OmniaClipboardRelay.isImageSyncEnabled(context)).isFalse()
        assertThat(OmniaClipboardRelay.isFileSyncEnabled(context)).isTrue()
        assertThat(OmniaClipboardRelay.isMediaSyncEnabled(context)).isTrue()

        // Configurable size limit clamps to 1..20 MB.
        OmniaClipboardRelay.setMaxBlobSizeMb(context, 0)
        assertThat(OmniaClipboardRelay.maxBlobSizeMb(context)).isEqualTo(1)
        assertThat(OmniaClipboardRelay.maxBlobSizeBytes(context)).isEqualTo(1024 * 1024)
        OmniaClipboardRelay.setMaxBlobSizeMb(context, 99)
        assertThat(OmniaClipboardRelay.maxBlobSizeMb(context)).isEqualTo(20)
        OmniaClipboardRelay.setMaxBlobSizeMb(context, 5)
        assertThat(OmniaClipboardRelay.maxBlobSizeMb(context)).isEqualTo(5)

        // Receive-only status notification omits the Sync now action button.
        OmniaClipboardRelay.setSendEnabled(context, false)
        OmniaClipboardRelay.setReceiveEnabled(context, true)
        val recvNotif = OmniaClipboardNotifications.buildStatusNotification(context, OmniaClipboardStatus.Healthy())
        assertThat(recvNotif.actions).isNull()
        OmniaClipboardRelay.setSendEnabled(context, true)

        // Custom SAF folder URI preference round-trips, formats cleanly, and drives savedMessage.
        assertThat(OmniaClipboardRelay.downloadFolderUri(context)).isNull()
        assertThat(OmniaClipboardRelay.savedMessage(context, "doc.pdf")).isEqualTo("Saved to Downloads: doc.pdf")
        val treeUri = android.net.Uri.parse("content://com.android.externalstorage.documents/tree/primary%3ADocuments%2FClip")
        OmniaClipboardRelay.setDownloadFolderUri(context, treeUri)
        assertThat(OmniaClipboardRelay.downloadFolderUri(context)).isEqualTo(treeUri)
        assertThat(OmniaClipboardRelay.downloadFolderDisplayName(context)).isEqualTo("Documents/Clip")
        assertThat(OmniaClipboardRelay.savedMessage(context, "doc.pdf")).isEqualTo("Saved to Documents/Clip: doc.pdf")
        OmniaClipboardRelay.setDownloadFolderUri(context, null)
        assertThat(OmniaClipboardRelay.downloadFolderUri(context)).isNull()

        // Multi-file zip bundling deduplicates names, allows 0-byte files, and enforces maxBytes.
        val bundle = OmniaClipboardRelay.packNamedBytesAsZip(
            listOf(
                "photo.jpg" to "first".toByteArray(),
                "photo.jpg" to "second".toByteArray(),
                "empty.txt" to ByteArray(0),
            ),
            maxBytes = 1024 * 1024,
        )!!
        assertThat(bundle.mime).isEqualTo("application/zip")
        assertThat(bundle.name).isEqualTo("clipboard_3_files.zip")
        assertThat(bundle.fileCount).isEqualTo(3)
        assertThat(bundle.bytes[0]).isEqualTo('P'.code.toByte())
        assertThat(bundle.bytes[1]).isEqualTo('K'.code.toByte())
        assertThat(
            OmniaClipboardRelay.packNamedBytesAsZip(
                listOf("big.bin" to ByteArray(2048) { it.toByte() }),
                maxBytes = 32,
            )
        ).isNull()
    }
}
