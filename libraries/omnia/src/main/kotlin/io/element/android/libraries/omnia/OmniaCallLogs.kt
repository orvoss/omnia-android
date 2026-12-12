/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import androidx.compose.runtime.Immutable
import io.element.android.libraries.matrix.api.room.RoomInfo
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonObject

/**
 * A Messenger or Instagram call, as omnia's patched Meta bridges send it (omnia-server's `docker/meta-bridge`,
 * `call-logs.patch`): a notice ("Missed audio call", "Audio call · 46 secs") whose content has `fi.mau.meta.call`.
 * [title] and [subtitle] are the texts Meta shows on the call's card.
 */
@Immutable
data class OmniaCallLog(
    val video: Boolean,
    val missed: Boolean,
    val group: Boolean,
    val ongoing: Boolean,
    val title: String,
    val subtitle: String,
)

const val OMNIA_CALL_LOG_KEY = "fi.mau.meta.call"

/** The call in an event's JSON ([eventJson], as the SDK gives it), or null when it isn't one. */
fun omniaCallLogIn(eventJson: String?): OmniaCallLog? {
    if (eventJson.isNullOrEmpty() || !eventJson.contains(OMNIA_CALL_LOG_KEY)) return null
    return runCatching {
        val content = Json.parseToJsonElement(eventJson).jsonObject["content"] as? JsonObject
        val call = content?.get(OMNIA_CALL_LOG_KEY) as? JsonObject ?: return null
        fun text(key: String) = (call[key] as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty()
        fun flag(key: String) = (call[key] as? JsonPrimitive)?.booleanOrNull == true
        OmniaCallLog(
            video = text("media") == "video",
            missed = flag("missed"),
            group = flag("group"),
            // The bridge guesses "started" means ongoing, but Instagram keeps "x started an audio call" after it ends.
            ongoing = flag("ongoing") && !text("title").contains("started", ignoreCase = true),
            title = text("title").ifBlank { (content["body"] as? JsonPrimitive)?.content.orEmpty() },
            subtitle = text("subtitle"),
        )
    }.getOrNull()
}

/**
 * The call in a Messenger or Instagram message's [text] when the bridge didn't mark it (Instagram's own call texts,
 * "alex started an audio call", "Audio call ended", "You missed a video chat"), or null when it isn't one.
 */
fun omniaCallLogFromText(text: String): OmniaCallLog? {
    val line = text.trim()
    if (line.length > 80 || '\n' in line) return null
    val kind = CALL_KIND.find(line) ?: return null
    val lower = line.lowercase()
    if (CALL_EVENTS.none { it in lower }) return null
    return OmniaCallLog(
        video = kind.groupValues[1].equals("video", ignoreCase = true),
        missed = "missed" in lower,
        group = "group" in lower,
        ongoing = false,
        title = line.removeSuffix("."),
        subtitle = "",
    )
}

private val CALL_KIND = Regex("\\b(audio|video|voice) (?:call|chat)\\b", RegexOption.IGNORE_CASE)
private val CALL_EVENTS = listOf("started", "ended", "missed", "declined", "unanswered", "no answer")

/** Where a Messenger or Instagram chat opens in Meta's app, to call from there (omnia can't place Meta's calls). */
object OmniaMetaChats {
    const val MESSENGER_PACKAGE = "com.facebook.orca"
    const val INSTAGRAM_PACKAGE = "com.instagram.android"

    /**
     * The `m.me` link of the person a Messenger DM is with (opens in Messenger), or null for a group or another network.
     * Instagram's links need the chat's thread or the person's username, which the room doesn't have.
     */
    fun messengerLinkOf(info: RoomInfo): String? {
        if (!info.isDirect) return null
        val ids = info.heroes.mapNotNull { MESSENGER_GHOST.find(it.userId.value)?.groupValues?.get(1) }.distinct()
        return ids.singleOrNull()?.let { "https://m.me/$it" }
    }

    // The Meta bridge names Messenger people @facebook_<id> (or @meta_<id>).
    private val MESSENGER_GHOST = Regex("^@(?:facebook|meta)_(\\d+):")
}
