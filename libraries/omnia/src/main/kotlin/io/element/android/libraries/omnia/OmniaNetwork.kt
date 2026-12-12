/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import androidx.annotation.DrawableRes
import androidx.compose.ui.graphics.Color
import io.element.android.libraries.matrix.api.core.UserId

/**
 * A chat network bridged into Omnia by a mautrix bridge.
 *
 * [bridge] is the bridge's name on the Omnia server: its bot is `@<bridge>bot` and its ghost users
 * (the people on that network) are `@<bridge>_<id>`.
 */
enum class OmniaNetwork(
    val displayName: String,
    val bridge: String,
    @DrawableRes val icon: Int,
    /** The logo as a notification's small (status bar) icon: [icon] fills more of its box, like other apps' icons. */
    @DrawableRes val notificationIcon: Int,
    val color: Color,
) {
    WhatsApp("WhatsApp", "whatsapp", R.drawable.ic_omnia_network_whatsapp, R.drawable.ic_omnia_notification_whatsapp, Color(0xFF25D366)),
    Signal("Signal", "signal", R.drawable.ic_omnia_network_signal, R.drawable.ic_omnia_notification_signal, Color(0xFF3A76F0)),
    Telegram("Telegram", "telegram", R.drawable.ic_omnia_network_telegram, R.drawable.ic_omnia_notification_telegram, Color(0xFF26A5E4)),
    GoogleMessages("Google Messages", "gmessages", R.drawable.ic_omnia_network_googlemessages, R.drawable.ic_omnia_notification_googlemessages, Color(0xFF1A73E8)),

    Instagram("Instagram", "instagram", R.drawable.ic_omnia_network_instagram, R.drawable.ic_omnia_notification_instagram, Color(0xFFE4405F)),

    // The Meta bridge, which only does Facebook Messenger since v26.08 (Instagram is its own bridge).
    Meta("Messenger", "meta", R.drawable.ic_omnia_network_messenger, R.drawable.ic_omnia_notification_messenger, Color(0xFF0866FF)),
    Discord("Discord", "discord", R.drawable.ic_omnia_network_discord, R.drawable.ic_omnia_notification_discord, Color(0xFF5865F2)),
    LinkedIn("LinkedIn", "linkedin", R.drawable.ic_omnia_network_linkedin, R.drawable.ic_omnia_notification_linkedin, Color(0xFF0A66C2));

    companion object {
        /** The network whose bridge bot or ghost user [userId] is, if any. */
        fun ofUser(userId: UserId): OmniaNetwork? {
            val localpart = userId.value.removePrefix("@").substringBefore(':')
            return entries.firstOrNull { network ->
                localpart == "${network.bridge}bot" || network.ghostPrefixes.any { localpart.startsWith("${it}_") }
            }
        }

        // The Meta bridge names Messenger users @facebook_<id> (its own template), not after the bridge.
        private val OmniaNetwork.ghostPrefixes get() = if (this == Meta) listOf(bridge, "facebook") else listOf(bridge)

        /**
         * Whether ads from [userId] can be reported: a bridge's person, or the Telegram bridge bot (it posts Telegram's
         * sponsored messages); other bots only post the bridge's own notices.
         */
        fun isReportableAdSender(userId: UserId): Boolean = !isBridgeBot(userId) || ofUser(userId) == Telegram

        /** Whether [userId] is a bridge's bot, rather than a ghost user or a person on Omnia. */
        fun isBridgeBot(userId: UserId): Boolean {
            val localpart = userId.value.removePrefix("@").substringBefore(':')
            return entries.any { localpart == "${it.bridge}bot" }
        }

        /**
         * The network a room is bridged from. Bridges create their portal rooms, so the creator is the
         * best signal; the room's heroes (some of its members) cover rooms created by someone else.
         *
         * Sliding sync doesn't fetch the bridge's `m.bridge` state event, so it can't be used here.
         */
        fun ofRoom(creators: List<UserId>, heroes: List<UserId>): OmniaNetwork? {
            return creators.firstNotNullOfOrNull(::ofUser) ?: heroes.firstNotNullOfOrNull(::ofUser)
        }
    }
}
