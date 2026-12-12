/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

/**
 * Shared reels. The Instagram and Messenger bridges send a shared reel as a link (in the text, or as the caption of its
 * preview image), so the chat screen finds the link (its bridge fetches the video), and notifications say "sent you a reel".
 */
private val INSTAGRAM_REEL_REGEX = Regex(
    """https?://(?:www\.)?instagram\.com/(?:[A-Za-z0-9_.]+/)?(reels?|p|tv)/([A-Za-z0-9_-]+)[^\s<>"')]*""",
    RegexOption.IGNORE_CASE,
)
private val FACEBOOK_REEL_REGEX = Regex(
    """https?://(?:(?:www|m|web)\.)?facebook\.com/(?:reels?/|watch/?\?|share/[rv]/|[^\s/<>"')]+/videos/)[^\s<>"')]*""" +
        """|https?://fb\.watch/[^\s<>"')]+""",
    RegexOption.IGNORE_CASE,
)

/** The first Instagram reel or post link, or Facebook reel or video link, in [text]. */
fun reelUrlIn(text: String?): String? {
    if (text.isNullOrEmpty()) return null
    val instagram = INSTAGRAM_REEL_REGEX.find(text)
    val facebook = FACEBOOK_REEL_REGEX.find(text)
    return listOfNotNull(instagram, facebook).minByOrNull { it.range.first }?.value?.trimEnd('.', ',', ';', '!', '?')
}

/**
 * Whether [text] is nothing but reel links: then a reel's preview shows no caption (its play button opens the reel). The
 * Instagram bridge writes its link as "<link> (<link>?igsh=...)" (the HTML link's text, then its target).
 */
fun isOnlyReelLink(text: String?): Boolean {
    var rest = text?.trim() ?: return false
    if (reelUrlIn(rest) == null) return false
    while (true) {
        val url = reelUrlIn(rest) ?: break
        rest = rest.replaceFirst(url, " ")
    }
    return rest.all { it.isWhitespace() || it in "()/<>" }
}

/** Whether [reelUrl] is an Instagram link (else Facebook). */
fun isInstagramReel(reelUrl: String): Boolean = INSTAGRAM_REEL_REGEX.containsMatchIn(reelUrl)

/**
 * The `com.beeper.unresolved_media` (as JSON) of an event's JSON ([eventJson], as the SDK gives it), or null. The Instagram
 * bridge sends a reel it didn't fetch (any backfilled one) as its thumbnail with this, and fetches the video when asked
 * (`OmniaBridgeLogins.resolveMedia`), replacing the message with it.
 */
fun unresolvedMediaIn(eventJson: String?): String? {
    if (eventJson.isNullOrEmpty() || !eventJson.contains(UNRESOLVED_MEDIA_KEY)) return null
    return runCatching {
        val event = Json.parseToJsonElement(eventJson).jsonObject
        val content = event["content"] as? JsonObject
        (content?.get(UNRESOLVED_MEDIA_KEY) as? JsonObject)?.toString()
    }.getOrNull()
}

const val UNRESOLVED_MEDIA_KEY = "com.beeper.unresolved_media"

/** [body] with a reel link replaced by [template] (a "%1$s sent you a reel" string) for [senderName], else [body]. */
fun reelNotificationBody(body: String?, senderName: String?, template: (String) -> String): String? {
    if (reelUrlIn(body) == null) return body
    return template(senderName.orEmpty())
}
