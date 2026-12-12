/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.room.RoomInfo

/**
 * WhatsApp chats. The WhatsApp bridge brings a poll over as a text message (question, options and this note), as votes
 * can't be sent back from Matrix; tapping it opens the chat in WhatsApp. WhatsApp has no link to one message or to a
 * group, so a DM opens at the person (their `wa.me` link) and anything else opens WhatsApp.
 */
object OmniaWhatsApp {
    private const val POLL_NOTE = "This message is a poll. Please open WhatsApp to vote."

    fun isPoll(body: String): Boolean = body.contains(POLL_NOTE)

    /** The `wa.me` link of the person a WhatsApp DM is with, or null for a group or someone known only by their LID. */
    fun chatLinkOf(info: RoomInfo): String? {
        if (!info.isDirect) return null
        val ghosts = info.heroes.map { it.userId }
            .filter { OmniaNetwork.ofUser(it) == OmniaNetwork.WhatsApp && !OmniaNetwork.isBridgeBot(it) }
            .distinct()
        return ghosts.singleOrNull()?.let(::phoneOf)?.let { "https://wa.me/$it" }
    }

    // Ghosts are @whatsapp_<phone number> (@whatsapp_lid-<id> when WhatsApp only gave a LID).
    private fun phoneOf(userId: UserId): String? = Regex("^@whatsapp_(\\d+):").find(userId.value)?.groupValues?.get(1)
}
