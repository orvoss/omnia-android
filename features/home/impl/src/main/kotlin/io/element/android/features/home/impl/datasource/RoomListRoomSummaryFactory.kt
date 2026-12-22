/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2024, 2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.home.impl.datasource

import dev.zacsweers.metro.Inject
import io.element.android.features.home.impl.model.LatestEvent
import io.element.android.features.home.impl.model.RoomListRoomSummary
import io.element.android.features.home.impl.model.RoomSummaryDisplayType
import io.element.android.libraries.core.extensions.orEmpty
import io.element.android.libraries.dateformatter.api.DateFormatter
import io.element.android.libraries.dateformatter.api.DateFormatterMode
import io.element.android.libraries.designsystem.components.avatar.AvatarSize
import io.element.android.libraries.eventformatter.api.RoomLatestEventFormatter
import io.element.android.libraries.matrix.api.room.CallIntentConsensus
import io.element.android.libraries.matrix.api.room.CurrentUserMembership
import io.element.android.libraries.matrix.api.room.RoomInfo
import io.element.android.libraries.matrix.api.roomlist.LatestEventValue
import io.element.android.libraries.matrix.api.roomlist.RoomSummary
import io.element.android.libraries.matrix.api.timeline.item.event.getDisplayName
import io.element.android.libraries.matrix.ui.model.dmUserStatus
import io.element.android.libraries.matrix.ui.model.getAvatarData
import io.element.android.libraries.matrix.ui.model.toInviteSender
import io.element.android.libraries.omnia.OmniaDisplayNames
import io.element.android.libraries.omnia.OmniaNetwork
import io.element.android.libraries.omnia.countsForChatOrder
import io.element.android.libraries.omnia.isBridgeNoise
import kotlinx.collections.immutable.toImmutableList

@Inject
class RoomListRoomSummaryFactory(
    private val dateFormatter: DateFormatter,
    private val roomLatestEventFormatter: RoomLatestEventFormatter,
) {
    fun create(roomSummary: RoomSummary): RoomListRoomSummary {
        val roomInfo = roomSummary.info
        val avatarData = roomInfo.getAvatarData(size = AvatarSize.RoomListItem)
        return RoomListRoomSummary(
            id = roomSummary.roomId.value,
            roomId = roomSummary.roomId,
            name = roomInfo.name,
            numberOfUnreadMessages = roomInfo.numUnreadMessages,
            numberOfUnreadMentions = roomInfo.numUnreadMentions,
            numberOfUnreadNotifications = roomInfo.numUnreadNotifications,
            isMarkedUnread = roomInfo.isMarkedUnread,
            timestamp = dateFormatter.format(
                timestamp = roomSummary.latestEventTimestamp,
                mode = DateFormatterMode.TimeOrDate,
                useRelative = true,
            ),
            latestEvent = computeLatestEvent(
                roomSummary.latestEvent,
                // Omnia: a chat named after the latest message's sender is that person's chat; no "Name:" before the message.
                roomInfo.hasOnlyTwoMembers() || isNamedAfterSender(roomInfo.name, roomSummary.latestEvent),
            ),
            avatarData = avatarData,
            userDefinedNotificationMode = roomInfo.userDefinedNotificationMode,
            hasRoomCall = roomInfo.hasRoomCall,
            activeCallIntent = when (val consensus = roomInfo.activeCallIntentConsensus) {
                is CallIntentConsensus.Full -> consensus.callIntent
                is CallIntentConsensus.Partial -> consensus.callIntent
                CallIntentConsensus.None -> null
            },
            isDirect = roomInfo.isDirect,
            isFavorite = roomInfo.isFavorite,
            inviteSender = roomInfo.inviter?.toInviteSender(),
            isDm = roomInfo.isDm,
            canonicalAlias = roomInfo.canonicalAlias,
            displayType = when (roomInfo.currentUserMembership) {
                CurrentUserMembership.INVITED -> {
                    RoomSummaryDisplayType.INVITE
                }
                CurrentUserMembership.KNOCKED -> {
                    RoomSummaryDisplayType.KNOCKED
                }
                CurrentUserMembership.JOINED,
                CurrentUserMembership.LEFT,
                CurrentUserMembership.BANNED -> {
                    RoomSummaryDisplayType.ROOM
                }
            },
            heroes = roomInfo.heroes.map { user ->
                user.getAvatarData(size = AvatarSize.RoomListItem)
            }.toImmutableList(),
            isTombstoned = roomInfo.successorRoom != null,
            isSpace = roomInfo.isSpace,
            dmUserStatus = roomInfo.dmUserStatus(),
            // Omnia
            network = OmniaNetwork.ofRoom(roomInfo.creators, roomInfo.heroes.map { it.userId }),
            latestEventTimestamp = roomSummary.latestEventTimestamp,
            omniaLatestIsMessage = when (val latest = roomSummary.latestEvent) {
                is LatestEventValue.Remote -> countsForChatOrder(
                    senderId = latest.senderId,
                    content = latest.content,
                    isBridgeBotChat = roomInfo.heroes.isNotEmpty() && roomInfo.heroes.all { OmniaNetwork.isBridgeBot(it.userId) },
                )
                is LatestEventValue.Local, is LatestEventValue.RoomInvite -> true
                LatestEventValue.None -> false
            },
            omniaLatestIsOwn = (roomSummary.latestEvent as? LatestEventValue.Remote)?.isOwn == true,
            isLowPriority = roomInfo.isLowPriority,
            omniaIsPerson = roomInfo.hasOnlyTwoMembers() && !roomInfo.isSpace &&
                !(roomInfo.heroes.isNotEmpty() && roomInfo.heroes.all { OmniaNetwork.isBridgeBot(it.userId) }),
        )
    }

    private fun RoomInfo.hasOnlyTwoMembers(): Boolean {
        // Omnia: a bridged DM also holds the bridge bot, so it's 3 members; don't prefix its previews with the sender's name.
        return isDm || activeMembersCount <= 2 ||
            (activeMembersCount <= 3 && heroes.any { OmniaNetwork.isBridgeBot(it.userId) })
    }

    private fun isNamedAfterSender(name: String?, latestEvent: LatestEventValue): Boolean {
        val sender = (latestEvent as? LatestEventValue.Remote)?.takeIf { !it.isOwn }?.senderProfile?.getDisplayName()
        return name != null && sender != null && OmniaDisplayNames.clean(sender).equals(OmniaDisplayNames.clean(name), ignoreCase = true)
    }

    private fun computeLatestEvent(latestEvent: LatestEventValue, dm: Boolean): LatestEvent {
        return when (latestEvent) {
            is LatestEventValue.None -> {
                LatestEvent.None
            }
            is LatestEventValue.Local -> {
                if (latestEvent.isSending) {
                    val content = roomLatestEventFormatter.format(latestEvent, dm).orEmpty()
                    LatestEvent.Sending(
                        content = content,
                    )
                } else {
                    LatestEvent.Error
                }
            }
            // Omnia: bridge housekeeping isn't a message worth previewing.
            is LatestEventValue.Remote if isBridgeNoise(latestEvent.senderId, latestEvent.content) -> LatestEvent.None
            is LatestEventValue.Remote -> {
                val content = roomLatestEventFormatter.format(latestEvent, dm).orEmpty()
                LatestEvent.Synced(
                    content = content,
                )
            }
            is LatestEventValue.RoomInvite -> LatestEvent.None
        }
    }
}
