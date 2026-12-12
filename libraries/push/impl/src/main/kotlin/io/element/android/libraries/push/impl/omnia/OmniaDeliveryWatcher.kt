/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.push.impl.omnia

import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import io.element.android.libraries.architecture.bindings
import io.element.android.libraries.omnia.OmniaDeliveryCheck
import io.element.android.libraries.omnia.OmniaNetwork
import io.element.android.libraries.sessionstorage.api.SessionStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Omnia: the delivery check's eyes (`OmniaDeliveryCheck`). Sees the networks' own apps' notifications once the user
 * grants notification access, and reports each new incoming message's network and time to the server, which restarts
 * a bridge that hasn't delivered it. Nothing else of the notification is read or kept.
 * Also the call relay's eyes for apps' own calls (Messenger, WhatsApp, Teams...): see [OmniaAppCalls].
 */
class OmniaDeliveryWatcher : NotificationListenerService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lastReported = mutableMapOf<OmniaNetwork, Long>()
    private val appCalls by lazy { OmniaAppCalls(applicationContext, scope) }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        appCalls.onPosted(sbn)
        val network = OmniaDeliveryCheck.networkOfPackage[sbn.packageName] ?: return
        val time = OmniaDeliveryCheck.incomingMessageTime(sbn.notification) ?: return
        val now = System.currentTimeMillis()
        if (time < now - OmniaDeliveryCheck.MAX_AGE_MS || time > now + FUTURE_MS) return
        // Apps post a chat's notification again for each message (and on updates): only newer messages count.
        val previous = synchronized(lastReported) {
            val prev = lastReported[network] ?: 0L
            if (time <= prev) return
            lastReported[network] = time
            prev
        }
        val sessionStore = applicationContext.bindings<OmniaDeliveryWatcherBindings>().sessionStore()
        scope.launch {
            val session = sessionStore.getLatestSession()
            val ok = session != null && OmniaDeliveryCheck.report(session, network, time)
            if (!ok) {
                // Roll back so a reposted notification can retry once the session or network is ready.
                synchronized(lastReported) {
                    if (lastReported[network] == time) lastReported[network] = previous
                }
            }
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        appCalls.onRemoved(sbn)
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private companion object {
        const val FUTURE_MS = 5 * 60 * 1000L
    }
}

@ContributesTo(AppScope::class)
interface OmniaDeliveryWatcherBindings {
    fun sessionStore(): SessionStore
}
