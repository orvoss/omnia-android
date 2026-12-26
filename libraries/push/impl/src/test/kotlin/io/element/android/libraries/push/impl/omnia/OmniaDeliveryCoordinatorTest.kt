/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.push.impl.omnia

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.omnia.OmniaDeliveryCheck
import io.element.android.libraries.omnia.OmniaNetwork
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class OmniaDeliveryCoordinatorTest {
    private val msg = OmniaDeliveryCheck.IncomingMessage(
        time = 1_800_000_000_000L,
        sender = "Alex",
        text = "Are you coming?",
        conversationTitle = null,
    )

    @Test
    fun `auto-dismisses immediately without backup when server already delivered`() = runTest {
        val dismissed = mutableListOf<String>()
        val backups = mutableListOf<String>()
        val coordinator = OmniaDeliveryCoordinator(
            scope = this,
            localDeliveries = MutableSharedFlow(),
            wasDeliveredLocally = { _, _ -> false },
            isBackupEnabled = { true },
            isAutoDismissEnabled = { true },
            reportWatchdog = { _, _ -> OmniaDeliveryCheck.WatchdogResult.Delivered },
            showBackupNotification = { key, _, _, _, _ ->
                backups += key
                true
            },
            dismissAppNotification = { dismissed += it },
            fallbackWaitMs = 60_000L,
        )

        coordinator.onAppMessagePosted("chat-1", OmniaNetwork.Meta, msg, "com.facebook.orca", null)
        runCurrent()

        assertThat(dismissed).containsExactly("chat-1")
        assertThat(backups).isEmpty()
    }

    @Test
    fun `auto-dismisses immediately when omnia delivers locally during wait`() = runTest {
        val localFlow = MutableSharedFlow<Pair<OmniaNetwork, Long>>(extraBufferCapacity = 4)
        val dismissed = mutableListOf<String>()
        val backups = mutableListOf<String>()
        val coordinator = OmniaDeliveryCoordinator(
            scope = this,
            localDeliveries = localFlow,
            wasDeliveredLocally = { _, _ -> false },
            isBackupEnabled = { true },
            isAutoDismissEnabled = { true },
            reportWatchdog = { _, _ -> OmniaDeliveryCheck.WatchdogResult.Watching },
            showBackupNotification = { key, _, _, _, _ ->
                backups += key
                true
            },
            dismissAppNotification = { dismissed += it },
            fallbackWaitMs = 60_000L,
        )

        coordinator.onAppMessagePosted("chat-1", OmniaNetwork.Meta, msg, "com.facebook.orca", null)
        advanceTimeBy(5_000L)
        runCurrent()
        assertThat(dismissed).isEmpty()
        assertThat(backups).isEmpty()

        localFlow.emit(OmniaNetwork.Meta to (msg.time + 1_000L))
        runCurrent()

        assertThat(dismissed).containsExactly("chat-1")
        assertThat(backups).isEmpty()
    }

    @Test
    fun `posts backup notification and dismisses app notification when bridge still has not delivered after wait`() = runTest {
        val dismissed = mutableListOf<String>()
        val backups = mutableListOf<String>()
        var serverCalls = 0
        val coordinator = OmniaDeliveryCoordinator(
            scope = this,
            localDeliveries = MutableSharedFlow(),
            wasDeliveredLocally = { _, _ -> false },
            isBackupEnabled = { true },
            isAutoDismissEnabled = { true },
            reportWatchdog = { _, _ ->
                serverCalls++
                OmniaDeliveryCheck.WatchdogResult.Watching
            },
            showBackupNotification = { key, _, _, _, _ ->
                backups += key
                true
            },
            dismissAppNotification = { dismissed += it },
            fallbackWaitMs = 60_000L,
        )

        coordinator.onAppMessagePosted("chat-1", OmniaNetwork.Meta, msg, "com.facebook.orca", null)
        advanceTimeBy(59_000L)
        runCurrent()
        assertThat(backups).isEmpty()
        assertThat(dismissed).isEmpty()

        advanceTimeBy(2_000L)
        runCurrent()
        assertThat(serverCalls).isEqualTo(2)
        assertThat(backups).containsExactly("chat-1")
        assertThat(dismissed).containsExactly("chat-1")
    }

    @Test
    fun `posts backup notification when bridge is down and server returns Ignored`() = runTest {
        val dismissed = mutableListOf<String>()
        val backups = mutableListOf<String>()
        val coordinator = OmniaDeliveryCoordinator(
            scope = this,
            localDeliveries = MutableSharedFlow(),
            wasDeliveredLocally = { _, _ -> false },
            isBackupEnabled = { true },
            isAutoDismissEnabled = { true },
            reportWatchdog = { _, _ -> OmniaDeliveryCheck.WatchdogResult.Ignored },
            showBackupNotification = { key, _, _, _, _ ->
                backups += key
                true
            },
            dismissAppNotification = { dismissed += it },
            fallbackWaitMs = 60_000L,
        )

        coordinator.onAppMessagePosted("chat-1", OmniaNetwork.Meta, msg, "com.facebook.orca", null)
        advanceTimeBy(61_000L)
        runCurrent()

        assertThat(backups).containsExactly("chat-1")
        assertThat(dismissed).containsExactly("chat-1")
    }

    @Test
    fun `does not dismiss app notification if posting backup notification fails`() = runTest {
        val dismissed = mutableListOf<String>()
        val coordinator = OmniaDeliveryCoordinator(
            scope = this,
            localDeliveries = MutableSharedFlow(),
            wasDeliveredLocally = { _, _ -> false },
            isBackupEnabled = { true },
            isAutoDismissEnabled = { true },
            reportWatchdog = { _, _ -> OmniaDeliveryCheck.WatchdogResult.Watching },
            showBackupNotification = { _, _, _, _, _ -> false },
            dismissAppNotification = { dismissed += it },
            fallbackWaitMs = 60_000L,
        )

        coordinator.onAppMessagePosted("chat-1", OmniaNetwork.Meta, msg, "com.facebook.orca", null)
        advanceTimeBy(61_000L)
        runCurrent()

        assertThat(dismissed).isEmpty()
    }

    @Test
    fun `does not post backup notification for muted chat that server confirmed delivered on re-check`() = runTest {
        val dismissed = mutableListOf<String>()
        val backups = mutableListOf<String>()
        var serverCalls = 0
        val coordinator = OmniaDeliveryCoordinator(
            scope = this,
            localDeliveries = MutableSharedFlow(),
            wasDeliveredLocally = { _, _ -> false },
            isBackupEnabled = { true },
            isAutoDismissEnabled = { true },
            reportWatchdog = { _, _ ->
                serverCalls++
                if (serverCalls == 1) OmniaDeliveryCheck.WatchdogResult.Watching else OmniaDeliveryCheck.WatchdogResult.Delivered
            },
            showBackupNotification = { key, _, _, _, _ ->
                backups += key
                true
            },
            dismissAppNotification = { dismissed += it },
            fallbackWaitMs = 60_000L,
        )

        coordinator.onAppMessagePosted("chat-1", OmniaNetwork.Meta, msg, "com.facebook.orca", null)
        advanceTimeBy(61_000L)
        runCurrent()

        assertThat(backups).isEmpty()
        assertThat(dismissed).containsExactly("chat-1")
    }

    @Test
    fun `cancels pending backup if user reads or removes notification before wait elapses`() = runTest {
        val dismissed = mutableListOf<String>()
        val backups = mutableListOf<String>()
        val coordinator = OmniaDeliveryCoordinator(
            scope = this,
            localDeliveries = MutableSharedFlow(),
            wasDeliveredLocally = { _, _ -> false },
            isBackupEnabled = { true },
            isAutoDismissEnabled = { true },
            reportWatchdog = { _, _ -> OmniaDeliveryCheck.WatchdogResult.Watching },
            showBackupNotification = { key, _, _, _, _ ->
                backups += key
                true
            },
            dismissAppNotification = { dismissed += it },
            fallbackWaitMs = 60_000L,
        )

        coordinator.onAppMessagePosted("chat-1", OmniaNetwork.Meta, msg, "com.facebook.orca", null)
        advanceTimeBy(10_000L)
        runCurrent()
        coordinator.onAppNotificationRemoved("chat-1")
        advanceTimeBy(60_000L)
        runCurrent()

        assertThat(backups).isEmpty()
        assertThat(dismissed).isEmpty()
    }
}
