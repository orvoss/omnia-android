/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.push.impl.omnia

import android.app.NotificationManager
import android.content.Context
import android.net.Uri
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.omnia.OmniaClipboardRelay
import io.element.android.libraries.omnia.OmniaRelayResult
import io.element.android.libraries.sessionstorage.test.aSessionData
import io.element.android.tests.testutils.robolectric.RobolectricTest
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.robolectric.RuntimeEnvironment
import java.io.File

/** The clipboard relay's notification channels are set up once, and its multi-file bundles live in a temporary file. */
class OmniaClipboardChannelsAndBundlesTest : RobolectricTest() {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    @Test
    fun `the clipboard channels are set up once per version and language, not on every alert`() {
        val manager = context.getSystemService(NotificationManager::class.java)
        OmniaClipboardRelay.ensureAlertChannel(context)
        assertThat(manager.getNotificationChannel(OmniaClipboardRelay.ALERT_CHANNEL_ID)).isNotNull()

        var runs = 0
        repeat(3) { OmniaClipboardRelay.setUpChannelOnce(context, "omnia_test_channel", "Test") { runs++ } }
        assertThat(runs).isEqualTo(1)
        // A new name (another language) sets it up again.
        OmniaClipboardRelay.setUpChannelOnce(context, "omnia_test_channel", "Prueba") { runs++ }
        assertThat(runs).isEqualTo(2)
        // A failed set-up is tried again next time.
        OmniaClipboardRelay.setUpChannelOnce(context, "omnia_failing", "Test") { error("binder") }
        OmniaClipboardRelay.setUpChannelOnce(context, "omnia_failing", "Test") { runs++ }
        assertThat(runs).isEqualTo(3)

        // Already done for this version: building an alert doesn't recreate (or delete) channels.
        manager.deleteNotificationChannel(OmniaClipboardRelay.ALERT_CHANNEL_ID)
        OmniaClipboardRelay.buildErrorAlertNotification(context, "offline")
        OmniaClipboardRelay.syncService(context)
        assertThat(manager.getNotificationChannel(OmniaClipboardRelay.ALERT_CHANNEL_ID)).isNull()
    }

    @Test
    fun `shared files are bundled into the cache folder and the bundle is deleted once done with`() = runTest {
        val files = (1..2).map { i -> File(context.filesDir, "shared$i.txt").apply { writeText("file $i") } }
        OmniaClipboardRelay.setFileSyncEnabled(context, true)
        val payload = OmniaClipboardRelay.packUrisAsZip(context, files.map(Uri::fromFile), maxBytes = 1024 * 1024)!!
        val bundle = payload.file!!
        assertThat(bundle.parentFile).isEqualTo(OmniaClipboardRelay.zipCacheDir(context))
        assertThat(bundle.exists()).isTrue()

        // Sending fails (no server here): the bundle is kept to be sent again, and deleted once there's a newer clip.
        val session = aSessionData().copy(homeserverUrl = "http://127.0.0.1:1")
        val result = OmniaClipboardRelay.sendPayloadWithResult(context, session, payload)
        assertThat(result).isEqualTo(OmniaRelayResult.Unreachable)
        assertThat(bundle.exists()).isTrue()
        OmniaClipboardRelay.markReceived("something newer")
        assertThat(bundle.exists()).isFalse()
    }

    @Test
    fun `the status channels are set up once too`() {
        val manager = context.getSystemService(NotificationManager::class.java)
        OmniaClipboardNotifications.ensureStatusChannel(context)
        OmniaClipboardNotifications.ensureSilentStatusChannel(context)
        assertThat(manager.getNotificationChannel(OmniaClipboardNotifications.STATUS_CHANNEL_ID)).isNotNull()
        assertThat(manager.getNotificationChannel(OmniaClipboardNotifications.STATUS_MINIMIZED_CHANNEL_ID)).isNotNull()
        manager.deleteNotificationChannel(OmniaClipboardNotifications.STATUS_CHANNEL_ID)
        OmniaClipboardNotifications.ensureStatusChannel(context)
        assertThat(manager.getNotificationChannel(OmniaClipboardNotifications.STATUS_CHANNEL_ID)).isNull()
    }
}
