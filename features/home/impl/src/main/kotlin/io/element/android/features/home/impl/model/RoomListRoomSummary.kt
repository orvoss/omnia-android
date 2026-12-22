/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2022-2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.home.impl.model

import androidx.compose.runtime.Immutable
import io.element.android.features.home.impl.omnia.OmniaFolderRow
import io.element.android.features.home.impl.omnia.OmniaPerson
import io.element.android.features.invite.api.InviteData
import io.element.android.libraries.designsystem.components.avatar.AvatarData
import io.element.android.libraries.matrix.api.core.RoomAlias
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.notification.CallIntent
import io.element.android.libraries.matrix.api.room.RoomNotificationMode
import io.element.android.libraries.matrix.api.user.DisplayedStatus
import io.element.android.libraries.matrix.ui.model.InviteSender
import io.element.android.libraries.omnia.OmniaNetwork
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf

@Immutable
data class RoomListRoomSummary(
    val id: String,
    val displayType: RoomSummaryDisplayType,
    val roomId: RoomId,
    val name: String?,
    val canonicalAlias: RoomAlias?,
    val numberOfUnreadMessages: Long,
    val numberOfUnreadMentions: Long,
    val numberOfUnreadNotifications: Long,
    val isMarkedUnread: Boolean,
    val timestamp: String?,
    val latestEvent: LatestEvent,
    val avatarData: AvatarData,
    val userDefinedNotificationMode: RoomNotificationMode?,
    val hasRoomCall: Boolean,
    val activeCallIntent: CallIntent?,
    val isDirect: Boolean,
    val isDm: Boolean,
    val isFavorite: Boolean,
    val inviteSender: InviteSender?,
    val isTombstoned: Boolean,
    val heroes: ImmutableList<AvatarData>,
    val isSpace: Boolean,
    val dmUserStatus: DisplayedStatus?,
    // Omnia: the network the chat is bridged from, shown as a badge on its avatar.
    val network: OmniaNetwork? = null,
    // Omnia: when the latest message was sent, for sorting the list like Beeper.
    val latestEventTimestamp: Long? = null,
    // Omnia: false when the latest event is a join, a room change or bridge housekeeping, which shouldn't move the chat;
    // the list then uses the chat's last message time instead (OmniaMessageTimes).
    val omniaLatestIsMessage: Boolean = true,
    // Omnia: low priority chats sort to the bottom; archived chats are hidden until a new message.
    val isLowPriority: Boolean = false,
    val isArchived: Boolean = false,
    // Omnia: for a merged chat, its other rooms and all its rooms' networks.
    val mergedRoomIds: ImmutableList<RoomId> = persistentListOf(),
    val mergedNetworks: ImmutableList<OmniaNetwork> = persistentListOf(),
    // Omnia: set when this entry is a folder of chats rather than a chat.
    val omniaFolder: OmniaFolderRow? = null,
    // Omnia: set on a chat row shown indented beneath its expanded folder.
    val omniaFolderParentId: String? = null,
    // Omnia: when this chat's reminder is due, if it has one.
    val omniaReminderAt: Long? = null,
    // Omnia: the verification code in the latest message, if it is one: the chat is in the Codes list, not the inbox.
    val omniaCode: String? = null,
    // Omnia: that code comes from a business or a service, not a person, so the chat is in Codes even if the user wrote in it.
    val omniaCodeIsAutomated: Boolean = false,
    // Omnia: the latest message is the user's own.
    val omniaLatestIsOwn: Boolean = false,
    // Omnia: a one-to-one chat (a DM, or a bridged chat with one person and the bridge bot), for the People list.
    val omniaIsPerson: Boolean = false,
    // Omnia: in the People list, the person's chats on each network (newest first), when there's more than this one.
    val omniaPerson: OmniaPerson? = null,
) {
    val isHighlighted = userDefinedNotificationMode != RoomNotificationMode.MUTE &&
        (numberOfUnreadNotifications > 0 || numberOfUnreadMentions > 0) ||
        isMarkedUnread

    val hasNewContent = numberOfUnreadMessages > 0 ||
        numberOfUnreadMentions > 0 ||
        numberOfUnreadNotifications > 0 ||
        isMarkedUnread

    // Omnia: whether the row looks unread (bold, bright preview, accent time): not a muted chat, unless the user marked it as unread.
    val omniaStandsOut = hasNewContent && (userDefinedNotificationMode != RoomNotificationMode.MUTE || isMarkedUnread)

    fun toInviteData() = InviteData(
        roomId = roomId,
        roomName = name ?: roomId.value,
        isDm = isDm,
    )
}
