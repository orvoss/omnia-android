/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.core.net.toUri
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.room.RoomInfo
import io.element.android.libraries.matrix.api.room.RoomMember
import io.element.android.libraries.matrix.api.room.RoomMembershipState
import timber.log.Timber

/** Where a bridged chat can be opened in its network's own app: [link] when the app has one for the chat, else just the app. */
data class OmniaOpenInApp(val network: OmniaNetwork, val link: String?)

/** What the chat info screen works out about a chat that doesn't need the Matrix SDK, kept pure so it can be tested. */
object OmniaChatInfo {
    /**
     * The network a room is bridged from: the server's room map ([OmniaRoomIndex]) when it knows the room, else the
     * guess from the room's creators and heroes ([OmniaNetwork.ofRoom]). Null for a plain Matrix room.
     */
    fun networkOf(facts: OmniaRoomFacts?, info: RoomInfo?): OmniaNetwork? {
        return facts?.network ?: info?.let { OmniaNetwork.ofRoom(it.creators, it.heroes.map { hero -> hero.userId }) }
    }

    /** The networks of a chat's rooms (a merged chat has several), each once, in the rooms' order. */
    fun networksOf(rooms: List<RoomId>, index: Map<RoomId, OmniaRoomFacts>, infos: Map<RoomId, RoomInfo?>): List<OmniaNetwork> {
        return rooms.mapNotNull { networkOf(index[it], infos[it]) }.distinct()
    }

    /**
     * What identifies the person a bridged DM is with on [network]: a WhatsApp phone number ("+61400123456", from the
     * ghost `@whatsapp_<number>`). The other bridges' ghosts are internal ids (Telegram's numeric id, Instagram's pk,
     * Signal's UUID...) that mean nothing to the user, so those give null. A bridged DM isn't always marked direct (the
     * bridge bot makes it 3 members), so a chat counts as one when it is, or has at most 3 joined members and one ghost.
     */
    fun identifierOf(network: OmniaNetwork?, info: RoomInfo?): String? {
        if (network != OmniaNetwork.WhatsApp || info == null || !(info.isDirect || info.joinedMembersCount <= 3)) return null
        val ghosts = info.heroes.map { it.userId }
            .filter { OmniaNetwork.ofUser(it) == OmniaNetwork.WhatsApp && !OmniaNetwork.isBridgeBot(it) }
            .distinct()
        val digits = ghosts.singleOrNull()?.let { WHATSAPP_PHONE.find(it.value)?.groupValues?.get(1) } ?: return null
        return "+$digits"
    }

    /** The header's line under the name: the networks' names, then the person's [identifier] when there is one. */
    fun subtitleOf(networks: List<OmniaNetwork>, identifier: String?): String? {
        val names = networks.joinToString(", ") { it.displayName }.takeIf { it.isNotEmpty() } ?: return null
        return if (identifier != null) "$names · $identifier" else names
    }

    /** [members] without the bridges' bots, which are in every bridged room but aren't people in the chat. */
    fun withoutBridgeBots(members: List<RoomMember>): List<RoomMember> = members.filterNot { OmniaNetwork.isBridgeBot(it.userId) }

    /** The room's joined member count ([joined] counts the bridge bot) without the bots among the [members] known so far. */
    fun peopleCount(joined: Long, members: List<RoomMember>?): Long {
        val bots = members.orEmpty().count { it.membership == RoomMembershipState.JOIN && OmniaNetwork.isBridgeBot(it.userId) }
        return (joined - bots).coerceAtLeast(0)
    }

    /** How to open a chat of [network] (whose room is [info]) in the network's app, or null for a network omnia can't open. */
    fun openInApp(network: OmniaNetwork, info: RoomInfo?): OmniaOpenInApp? = when (network) {
        OmniaNetwork.WhatsApp -> OmniaOpenInApp(network, info?.let(OmniaWhatsApp::chatLinkOf))
        OmniaNetwork.Meta -> OmniaOpenInApp(network, info?.let(OmniaMetaChats::messengerLinkOf))
        OmniaNetwork.Instagram, OmniaNetwork.Telegram -> OmniaOpenInApp(network, null)
        else -> null
    }

    // Ghosts are @whatsapp_<phone number> (@whatsapp_lid-<id> when WhatsApp only gave a LID).
    private val WHATSAPP_PHONE = Regex("^@whatsapp_(\\d+):")

    /** The packages of each network's app, to open it without a link. */
    internal val OmniaNetwork.packages: List<String>
        get() = when (this) {
            OmniaNetwork.WhatsApp -> listOf("com.whatsapp", "com.whatsapp.w4b")
            OmniaNetwork.Telegram -> listOf("org.telegram.messenger", "org.telegram.messenger.web")
            OmniaNetwork.Meta -> listOf(OmniaMetaChats.MESSENGER_PACKAGE)
            OmniaNetwork.Instagram -> listOf(OmniaMetaChats.INSTAGRAM_PACKAGE)
            else -> emptyList()
        }
}

/** Opens [app]'s [OmniaOpenInApp.link] in the network's app, or the app itself without one. */
fun openOmniaChatInApp(context: Context, app: OmniaOpenInApp) {
    val intent = if (app.link != null) {
        Intent(Intent.ACTION_VIEW, app.link.toUri())
    } else {
        with(OmniaChatInfo) { app.network.packages }.firstNotNullOfOrNull { context.packageManager.getLaunchIntentForPackage(it) }
    }
    if (intent == null) {
        Timber.w("${app.network.displayName}'s app isn't installed")
        return
    }
    try {
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (e: ActivityNotFoundException) {
        Timber.w(e, "No app opens ${app.network.displayName} links")
    }
}
