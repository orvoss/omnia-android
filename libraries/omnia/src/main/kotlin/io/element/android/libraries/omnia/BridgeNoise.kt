/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.timeline.item.event.EventContent
import io.element.android.libraries.matrix.api.timeline.item.event.FailedToParseStateContent
import io.element.android.libraries.matrix.api.timeline.item.event.MembershipChange
import io.element.android.libraries.matrix.api.timeline.item.event.MessageContent
import io.element.android.libraries.matrix.api.timeline.item.event.NoticeMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.ProfileChangeContent
import io.element.android.libraries.matrix.api.timeline.item.event.RoomMembershipContent
import io.element.android.libraries.matrix.api.timeline.item.event.StateContent
import io.element.android.libraries.matrix.api.timeline.item.event.UnknownContent

/**
 * Whether an event is bridge housekeeping, which Omnia hides from chats and chat previews:
 *
 * - The bridge bot's connection updates ("State update for …: CONNECTED"). Problems the user has to act on,
 *   like `BAD_CREDENTIALS` or `LOGGED_OUT`, stay visible.
 * - Room setup by the bridge bot (creation, encryption, permissions, name…).
 * - Bridge bots and ghosts (the people on the other network) joining or being invited, and their profile
 *   changes: the bridge copies these from the network, nobody did them in the chat. Leaving stays visible.
 * - The bridge inviting you into a chat, and you accepting an invite.
 * - Ads ([OmniaAdFilter]): Telegram posts marked as ads, and messages like the ads the user reported ([eventId] is the
 *   message's, so a reported photo with no caption is hidden too, and one the user said isn't an ad is shown).
 */
fun isBridgeNoise(senderId: UserId, content: EventContent, eventId: EventId? = null): Boolean {
    return isBridgeHousekeeping(senderId, content) || content is MessageContent && OmniaAdFilter.reasonFor(senderId, content, eventId) != null
}

/** [isBridgeNoise] without the ads. */
internal fun isBridgeHousekeeping(senderId: UserId, content: EventContent): Boolean {
    return when (content) {
        is MessageContent -> {
            val notice = content.type as? NoticeMessageType
            notice != null && OmniaNetwork.isBridgeBot(senderId) && isQuietBridgeStateUpdate(notice.body)
        }
        is StateContent -> OmniaNetwork.isBridgeBot(senderId)
        is RoomMembershipContent -> content.change in quietMembershipChanges && (
            OmniaNetwork.ofUser(content.userId) != null ||
                // The bridge bot inviting you into a portal, and you accepting it.
                OmniaNetwork.ofUser(senderId) != null ||
                content.userId == senderId && content.change == MembershipChange.INVITATION_ACCEPTED
            )
        // A bridged person's profile syncing, and your own Matrix name or picture changing, which nobody on the networks sees
        // (the bridges don't pass it on); omnia has no plain Matrix contacts whose changes would matter.
        is ProfileChangeContent -> true
        else -> false
    }
}

/** Whether [body] is a bridge state notice for a state that needs nothing from the user. */
internal fun isQuietBridgeStateUpdate(body: String): Boolean {
    if (!body.startsWith("State update for ")) return false
    val state = bridgeStateRegex.find(body.substringAfter(": "))?.value
    return state in quietBridgeStates
}

// mautrix's bridge states (status.BridgeStateEvent).
private val bridgeStateRegex = Regex(
    """\b(STARTING|UNCONFIGURED|RUNNING|BRIDGE_UNREACHABLE|CONNECTING|BACKFILLING|CONNECTED|TRANSIENT_DISCONNECT|BAD_CREDENTIALS|UNKNOWN_ERROR|LOGGED_OUT)\b"""
)
private val quietBridgeStates = setOf("STARTING", "RUNNING", "CONNECTING", "BACKFILLING", "CONNECTED", "TRANSIENT_DISCONNECT")

private val quietMembershipChanges = setOf(
    MembershipChange.JOINED,
    MembershipChange.INVITED,
    MembershipChange.INVITATION_ACCEPTED,
    MembershipChange.NONE,
)

/**
 * Whether an event moves its chat up the chat list, like a new message: not joins, accepted invites, profile or room
 * changes, nor anything a bridge bot does in a chat (except in your own chat with the bot, [isBridgeBotChat]). The
 * importer's and bridges' housekeeping otherwise put chats at the top.
 */
fun countsForChatOrder(senderId: UserId, content: EventContent, isBridgeBotChat: Boolean): Boolean = when (content) {
    is RoomMembershipContent, is ProfileChangeContent, is StateContent, is FailedToParseStateContent, UnknownContent -> false
    else -> !isBridgeNoise(senderId, content) && (isBridgeBotChat || !OmniaNetwork.isBridgeBot(senderId))
}
