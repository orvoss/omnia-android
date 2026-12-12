/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.push.impl.omnia

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import io.element.android.libraries.designsystem.icons.CompoundDrawables
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.omnia.OmniaVerificationCodes
import io.element.android.libraries.omnia.R as OmniaR

/**
 * Omnia: a "Copy 123456" button on a message notification whose latest message is a verification code
 * ([OmniaVerificationCodes]), so the code can be pasted without opening the chat. Null when it has no code.
 */
internal fun omniaCopyCodeAction(context: Context, roomId: RoomId, latestBody: String?): NotificationCompat.Action? {
    val code = OmniaVerificationCodes.codeIn(latestBody) ?: return null
    val intent = Intent(context, OmniaCopyCodeReceiver::class.java).putExtra(EXTRA_CODE, code)
    val pendingIntent = PendingIntent.getBroadcast(
        context,
        // One per chat, replaced (FLAG_UPDATE_CURRENT) by the chat's next code.
        "omnia-copy-code/${roomId.value}".hashCode(),
        intent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
    return NotificationCompat.Action.Builder(
        CompoundDrawables.ic_compound_copy,
        context.getString(OmniaR.string.omnia_copy_code_named, code),
        pendingIntent,
    )
        .setShowsUserInterface(false)
        .build()
}

/** Copies the code from [omniaCopyCodeAction]'s button. */
class OmniaCopyCodeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val code = intent.getStringExtra(EXTRA_CODE) ?: return
        OmniaVerificationCodes.copy(context, code)
    }
}

private const val EXTRA_CODE = "omnia_code"
