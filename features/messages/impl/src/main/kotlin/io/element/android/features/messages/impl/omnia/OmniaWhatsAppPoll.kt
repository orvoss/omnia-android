/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.messages.impl.omnia

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import io.element.android.features.messages.impl.timeline.model.TimelineItem
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemTextBasedContent
import io.element.android.libraries.omnia.OmniaWhatsApp
import timber.log.Timber

/** A WhatsApp poll, which can only be voted on in WhatsApp ([OmniaWhatsApp]). */
fun isOmniaWhatsAppPoll(event: TimelineItem.Event): Boolean {
    val content = event.content as? TimelineItemTextBasedContent ?: return false
    return OmniaWhatsApp.isPoll(content.body)
}

/** Opens [link] (a DM's `wa.me` link) in WhatsApp, or WhatsApp itself without one. */
internal fun openWhatsApp(context: Context, link: String?) {
    val intent = if (link != null) {
        Intent(Intent.ACTION_VIEW, Uri.parse(link))
    } else {
        listOf("com.whatsapp", "com.whatsapp.w4b").firstNotNullOfOrNull { context.packageManager.getLaunchIntentForPackage(it) }
    }
    if (intent == null) {
        Timber.w("WhatsApp isn't installed")
        return
    }
    try {
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (e: ActivityNotFoundException) {
        Timber.w(e, "No app opens WhatsApp links")
    }
}
