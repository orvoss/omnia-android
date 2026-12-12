/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.pushproviders.api

/**
 * Omnia: the push Synapse sends every pusher when the user's unread count changes (a chat was read somewhere), with no
 * event or room. Upstream drops it as invalid; omnia clears the notifications of chats that are now read.
 */
data class OmniaUnreadCountPush(
    val unread: Int,
    val clientSecret: String,
) {
    companion object {
        /** The push, if [eventId] is missing (Synapse sends an empty id, Sygnal null) and there is a count. */
        fun from(eventId: String?, unread: Int?, clientSecret: String?): OmniaUnreadCountPush? {
            if (!eventId.isNullOrEmpty() && eventId != "null") return null
            return OmniaUnreadCountPush(unread ?: return null, clientSecret ?: return null)
        }
    }
}
