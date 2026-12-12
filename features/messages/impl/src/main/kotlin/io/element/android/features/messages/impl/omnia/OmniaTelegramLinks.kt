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
import android.os.Build
import io.element.android.libraries.omnia.OmniaTelegramResolvedLink
import io.element.android.libraries.omnia.omniaTelegramLinkNamesMessage
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber

/** How long a tapped Telegram link waits for the server to say which chat it is, before opening Telegram instead. */
private const val RESOLVE_TIMEOUT_MS = 6_000L

/**
 * Omnia: opens a tapped Telegram link (t.me...): in omnia when its chat is bridged ([openInOmnia] gets a matrix.to
 * permalink to the chat, or to the post; a link to a post omnia doesn't have goes to Telegram first), else straight in a Telegram app rather than the browser; [otherwise] when the
 * phone has none (the usual handling, a browser tab).
 */
internal suspend fun openOmniaTelegramLink(
    context: Context,
    url: String,
    resolve: suspend (String) -> OmniaTelegramResolvedLink?,
    openInOmnia: (String) -> Unit,
    otherwise: () -> Unit,
) {
    val resolved = withTimeoutOrNull(RESOLVE_TIMEOUT_MS) { resolve(url) }
    val roomId = resolved?.roomId
    val permalink = roomId?.let {
        buildString {
            append("https://matrix.to/#/").append(roomId.value)
            resolved.eventId?.let { append('/').append(it.value) }
        }
    }
    // A link to a message omnia doesn't have (a discussion group's comment, which the bridge doesn't bring over, or
    // older history) would only open its chat, or nothing when that's the chat on screen: Telegram shows the message.
    val missingMessage = resolved?.eventId == null && omniaTelegramLinkNamesMessage(url)
    when {
        permalink != null && !missingMessage -> openInOmnia(permalink)
        openInTelegramApp(context, url) -> Unit
        permalink != null -> openInOmnia(permalink)
        else -> otherwise()
    }
}

/** Telegram and its well-known forks, tried in turn on phones too old to ask for "any app but a browser". */
private val TELEGRAM_PACKAGES = listOf(
    "org.telegram.messenger",
    "org.telegram.messenger.web",
    "org.telegram.plus",
    "org.thunderdog.challegram",
    "nekox.messenger",
    "xyz.nextalone.nagram",
    "com.exteragram.messenger",
)

/** Opens [url] in an app that handles it and isn't a browser (Telegram's). False if there's none. */
private fun openInTelegramApp(context: Context, url: String): Boolean {
    val uri = Uri.parse(if (url.contains("://")) url else "https://$url")
    val intent = Intent(Intent.ACTION_VIEW, uri)
        .addCategory(Intent.CATEGORY_BROWSABLE)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        return try {
            context.startActivity(Intent(intent).addFlags(Intent.FLAG_ACTIVITY_REQUIRE_NON_BROWSER))
            true
        } catch (e: ActivityNotFoundException) {
            Timber.d("No app but a browser opens Telegram links")
            false
        }
    }
    // tg:// links have no browser handler, so any app that takes them is Telegram's.
    if (uri.scheme == "tg") {
        return runCatching { context.startActivity(intent) }.isSuccess
    }
    return TELEGRAM_PACKAGES.any { pkg -> runCatching { context.startActivity(Intent(intent).setPackage(pkg)) }.isSuccess }
}
