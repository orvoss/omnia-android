/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.push.impl.omnia

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import io.element.android.libraries.architecture.bindings
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.pushproviders.api.PushData
import io.element.android.libraries.pushproviders.api.PushHandler
import io.element.android.libraries.pushstore.api.clientsecret.PushClientSecret
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import timber.log.Timber

/**
 * Omnia: the emulator tests' push (tools/omnia/e2e). Their local Synapse has no push gateway, so the test runner hands
 * the app a push the way Firebase would:
 * `adb shell am broadcast -n <package>/io.element.android.libraries.push.impl.omnia.OmniaE2ePushReceiver
 * --es session <user ID> --es room <room ID> --es event <event ID>`.
 * Enabled only in the test build (`@bool/omnia_e2e`), and only the shell can send it (`android.permission.DUMP`).
 */
class OmniaE2ePushReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val sessionId = intent.getStringExtra("session")?.let(::SessionId) ?: return
        val roomId = intent.getStringExtra("room")?.let(::RoomId) ?: return
        val eventId = intent.getStringExtra("event")?.let(::EventId) ?: return
        val bindings = context.bindings<OmniaE2ePushBindings>()
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val secret = bindings.pushClientSecret().getSecretForUser(sessionId)
                val handled = bindings.pushHandler().handle(PushData(eventId, roomId, unread = null, clientSecret = secret), "omnia-e2e")
                Timber.d("Omnia e2e push for $eventId handled: $handled")
            } finally {
                pending.finish()
            }
        }
    }
}

@ContributesTo(AppScope::class)
interface OmniaE2ePushBindings {
    fun pushHandler(): PushHandler
    fun pushClientSecret(): PushClientSecret
}
