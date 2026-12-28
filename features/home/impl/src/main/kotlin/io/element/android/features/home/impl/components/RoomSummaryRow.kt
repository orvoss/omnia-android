/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2023-2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.home.impl.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Arrangement.Absolute.spacedBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.features.home.impl.R
import io.element.android.features.home.impl.model.LatestEvent
import io.element.android.features.home.impl.model.RoomListRoomSummary
import io.element.android.features.home.impl.model.RoomListRoomSummaryPreviewParam
import io.element.android.features.home.impl.model.RoomSummaryDisplayType
import io.element.android.features.home.impl.omnia.LocalOmniaChatListTyping
import io.element.android.features.home.impl.omnia.OmniaChatDragState
import io.element.android.features.home.impl.omnia.OmniaChatSelectionEvent
import io.element.android.features.home.impl.omnia.OmniaCodeChip
import io.element.android.features.home.impl.omnia.OmniaContactEvent
import io.element.android.features.home.impl.omnia.OmniaDropAction
import io.element.android.features.home.impl.omnia.OmniaDropTarget
import io.element.android.features.home.impl.omnia.OmniaFolderAvatar
import io.element.android.features.home.impl.omnia.OmniaPersonChats
import io.element.android.features.home.impl.omnia.OmniaSelectedCheck
import io.element.android.features.home.impl.omnia.omniaCanSelect
import io.element.android.features.home.impl.omnia.omniaChatDragSource
import io.element.android.features.home.impl.omnia.omniaTypingText
import io.element.android.features.home.impl.omnia.typingIn
import io.element.android.features.home.impl.roomlist.RoomListEvent
import io.element.android.libraries.core.extensions.toSafeLength
import io.element.android.libraries.designsystem.atomic.atoms.UnreadIndicatorAtom
import io.element.android.libraries.designsystem.atomic.molecules.InviteButtonsRowMolecule
import io.element.android.libraries.designsystem.components.avatar.Avatar
import io.element.android.libraries.designsystem.components.avatar.AvatarType
import io.element.android.libraries.designsystem.modifiers.onKeyboardContextMenuAction
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.designsystem.theme.roomListRoomMessage
import io.element.android.libraries.designsystem.theme.roomListRoomMessageDate
import io.element.android.libraries.designsystem.theme.roomListRoomName
import io.element.android.libraries.matrix.api.notification.CallIntent
import io.element.android.libraries.matrix.api.room.RoomNotificationMode
import io.element.android.libraries.matrix.api.user.DisplayedStatus
import io.element.android.libraries.matrix.ui.components.DisplayNameWithStatus
import io.element.android.libraries.matrix.ui.components.InviteSenderView
import io.element.android.libraries.matrix.ui.model.InviteSender
import io.element.android.libraries.omnia.LocalOmniaOpenChat
import io.element.android.libraries.omnia.NetworkBadge
import io.element.android.libraries.omnia.formatOmniaTime
import io.element.android.libraries.ui.strings.CommonStrings
import timber.log.Timber

// Omnia: 72dp rows with a one-line preview, like WhatsApp and Telegram (Element: 84dp, two lines).
internal val minHeight = 72.dp

@Composable
internal fun RoomSummaryRow(
    room: RoomListRoomSummary,
    hideInviteAvatars: Boolean,
    isInviteSeen: Boolean,
    onClick: (RoomListRoomSummary) -> Unit,
    modifier: Modifier = Modifier,
    showUnreadCount: Boolean = false,
    showAllActivity: Boolean = false,
    eventSink: (RoomListEvent) -> Unit,
    // Omnia: multi-select. While selecting, a long press toggles the chat too.
    omniaSelecting: Boolean = false,
    omniaSelected: Boolean = false,
    // Omnia: drag-and-drop into/out of folders and onto the pinned strip.
    omniaDragState: OmniaChatDragState? = null,
    omniaDragItems: (() -> List<RoomListRoomSummary>)? = null,
    onOmniaDrop: ((OmniaDropAction) -> Unit)? = null,
) {
    Box(modifier = modifier) {
        when (room.displayType) {
            RoomSummaryDisplayType.PLACEHOLDER -> {
                RoomSummaryPlaceholderRow()
            }
            RoomSummaryDisplayType.INVITE -> {
                RoomSummaryScaffoldRow(
                    room = room,
                    hideAvatarImage = hideInviteAvatars,
                    onClick = onClick,
                    onLongClick = {
                        Timber.d("Long click on invite room")
                    },
                ) {
                    InviteNameAndIndicatorRow(name = room.name, isInviteSeen = isInviteSeen)
                    InviteSubtitle(isDm = room.isDm, inviteSender = room.inviteSender)
                    if (!room.isDm && room.inviteSender != null) {
                        Spacer(modifier = Modifier.height(4.dp))
                        InviteSenderView(
                            modifier = Modifier.fillMaxWidth(),
                            inviteSender = room.inviteSender,
                            hideAvatarImage = hideInviteAvatars
                        )
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                    InviteButtonsRowMolecule(
                        onAcceptClick = {
                            eventSink(RoomListEvent.AcceptInvite(room))
                        },
                        onDeclineClick = {
                            eventSink(RoomListEvent.ShowDeclineInviteMenu(room))
                        }
                    )
                }
            }
            RoomSummaryDisplayType.ROOM -> {
                RoomSummaryScaffoldRow(
                    room = room,
                    // Omnia: in People, a tap opens the person's contact card.
                    onClick = if (room.omniaPerson != null && !omniaSelecting) {
                        { eventSink(RoomListEvent.OmniaContact(OmniaContactEvent.Open(room.roomId))) }
                    } else {
                        onClick
                    },
                    omniaSelected = omniaSelected,
                    omniaDragState = omniaDragState,
                    omniaDragItems = omniaDragItems,
                    onOmniaDrop = onOmniaDrop,
                    onLongClick = {
                        // Omnia: a folder has its own menu.
                        if (omniaSelecting) {
                            eventSink(RoomListEvent.OmniaSelection(OmniaChatSelectionEvent.Toggle(room.roomId)))
                        } else if (room.omniaFolder != null) {
                            eventSink(RoomListEvent.ShowFolderMenu(room.omniaFolder.id))
                        } else {
                            eventSink(RoomListEvent.ShowContextMenu(room))
                        }
                    },
                ) {
                    NameAndTimestampRow(
                        name = room.name,
                        timestamp = room.timestamp,
                        isHighlighted = room.isHighlighted,
                        dmUserStatus = room.dmUserStatus,
                        // Omnia: unread chats stand out, like Beeper, but not muted ones.
                        isUnread = room.omniaStandsOut,
                        reminderAt = room.omniaReminderAt,
                        folderExpanded = room.omniaFolder?.isExpanded,
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    // Omnia: in the People list, the person's chats on each network instead of the preview.
                    if (room.omniaPerson != null && room.omniaPerson.chats.size > 1 && !omniaSelecting) {
                        OmniaPersonChats(
                            person = room.omniaPerson,
                            onOpenChat = { roomId -> onClick(room.copy(roomId = roomId, omniaPerson = null)) },
                        )
                    } else {
                        MessagePreviewAndIndicatorRow(room = room, showUnreadCount = showUnreadCount, showAllActivity = showAllActivity)
                    }
                }
            }
            RoomSummaryDisplayType.KNOCKED -> {
                RoomSummaryScaffoldRow(
                    room = room,
                    onClick = onClick,
                    onLongClick = {
                        Timber.d("Long click on knocked room")
                    },
                ) {
                    NameAndTimestampRow(
                        name = room.name,
                        timestamp = null,
                        isHighlighted = room.isHighlighted,
                        dmUserStatus = null,
                    )
                    if (room.canonicalAlias != null) {
                        Text(
                            text = room.canonicalAlias.value,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = ElementTheme.typography.fontBodyMdRegular,
                            color = ElementTheme.colors.textSecondary,
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                    }
                    Text(
                        text = stringResource(id = R.string.screen_roomlist_knock_event_sent_description),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = ElementTheme.typography.fontBodyMdRegular,
                        color = ElementTheme.colors.textSecondary,
                    )
                }
            }
        }
    }
}

@Composable
private fun RoomSummaryScaffoldRow(
    room: RoomListRoomSummary,
    onClick: (RoomListRoomSummary) -> Unit,
    onLongClick: (RoomListRoomSummary) -> Unit,
    modifier: Modifier = Modifier,
    hideAvatarImage: Boolean = false,
    omniaSelected: Boolean = false,
    omniaDragState: OmniaChatDragState? = null,
    omniaDragItems: (() -> List<RoomListRoomSummary>)? = null,
    onOmniaDrop: ((OmniaDropAction) -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val folderBoundId = room.omniaFolder?.id ?: room.omniaFolderParentId
    val folderBoundKey = if (room.omniaFolder != null) "row" else "child_${room.roomId.value}"
    if (folderBoundId != null && omniaDragState != null) {
        DisposableEffect(omniaDragState, folderBoundId, folderBoundKey) {
            onDispose { omniaDragState.unregisterFolderBound(folderBoundId, folderBoundKey) }
        }
    }
    val folderDropHovered = room.omniaFolder != null && omniaDragState?.hoveredTarget == OmniaDropTarget.Folder(room.omniaFolder.id)
    val canDrag = omniaDragState != null && omniaDragItems != null && onOmniaDrop != null && room.omniaCanSelect()
    val longClickLabel = stringResource(CommonStrings.action_open_context_menu)
    val clickModifier = if (canDrag) {
        Modifier
            .omniaChatDragSource(
                enabled = true,
                dragState = omniaDragState,
                itemsProvider = omniaDragItems,
                onLongClick = { onLongClick(room) },
                onDrop = onOmniaDrop,
            )
            .clickable(
                onClick = { onClick(room) },
                indication = ripple(),
                interactionSource = remember { MutableInteractionSource() },
            )
            .semantics {
                onLongClick(label = longClickLabel) {
                    onLongClick(room)
                    true
                }
            }
            .onKeyboardContextMenuAction { onLongClick(room) }
    } else {
        Modifier
            .combinedClickable(
                onClick = { onClick(room) },
                onLongClick = { onLongClick(room) },
                onLongClickLabel = longClickLabel,
                indication = ripple(),
                interactionSource = remember { MutableInteractionSource() }
            )
            .onKeyboardContextMenuAction { onLongClick(room) }
    }
    val boundsModifier = if (folderBoundId != null && omniaDragState != null) {
        Modifier.onGloballyPositioned { coords ->
            if (coords.isAttached) omniaDragState.registerFolderBound(folderBoundId, folderBoundKey, coords.boundsInRoot())
        }
    } else {
        Modifier
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .then(boundsModifier)
            .heightIn(min = minHeight)
            // Omnia: highlight drop target folders and selected chats.
            .then(
                when {
                    folderDropHovered -> Modifier
                        .background(ElementTheme.colors.bgAccentRest.copy(alpha = 0.10f))
                        .border(1.5.dp, ElementTheme.colors.bgAccentRest, RoundedCornerShape(10.dp))
                    omniaSelected -> Modifier.background(ElementTheme.colors.bgSubtleSecondary)
                    // The chat open beside the list.
                    room.roomId == LocalOmniaOpenChat.current && room.omniaFolder == null -> Modifier
                        .background(ElementTheme.colors.bgAccentRest.copy(alpha = 0.16f))
                    else -> Modifier
                }
            )
            .then(clickModifier)
            .padding(
                start = if (room.omniaFolderParentId != null) 28.dp else 16.dp,
                end = 16.dp,
                top = 10.dp,
                bottom = 10.dp,
            )
            .height(IntrinsicSize.Min),
    ) {
        if (room.omniaFolderParentId != null) {
            Box(
                modifier = Modifier
                    .padding(end = 10.dp)
                    .width(2.dp)
                    .fillMaxHeight()
                    .background(ElementTheme.colors.borderInteractiveSecondary.copy(alpha = 0.45f), RoundedCornerShape(1.dp)),
            )
        }
        // Omnia: the network badge sits on the avatar's bottom-right corner.
        Box {
            // Omnia: a folder shows a folder icon instead of an avatar.
            if (room.omniaFolder != null) {
                OmniaFolderAvatar(size = room.avatarData.size.dp)
            } else {
                Avatar(
                    avatarData = room.avatarData,
                    avatarType = if (room.isSpace) {
                        AvatarType.Space(isTombstoned = room.isTombstoned)
                    } else {
                        AvatarType.Room(
                            heroes = room.heroes,
                            isTombstoned = room.isTombstoned,
                        )
                    },
                    hideImage = hideAvatarImage,
                )
            }
            // Omnia: a selected chat has a checkmark over its avatar.
            if (omniaSelected) {
                OmniaSelectedCheck(modifier = Modifier.align(Alignment.BottomEnd).offset(x = 3.dp, y = 3.dp))
            } else if (room.network != null) {
                NetworkBadge(
                    network = room.network,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .offset(x = 2.dp, y = 2.dp),
                )
            }
        }
        Spacer(modifier = Modifier.width(12.dp))
        // Omnia: name and preview centred beside the avatar.
        Column(
            modifier = Modifier.fillMaxWidth().fillMaxHeight(),
            verticalArrangement = Arrangement.Center,
            content = content,
        )
    }
}

@Composable
private fun NameAndTimestampRow(
    name: String?,
    timestamp: String?,
    isHighlighted: Boolean,
    dmUserStatus: DisplayedStatus?,
    modifier: Modifier = Modifier,
    isUnread: Boolean = false,
    reminderAt: Long? = null,
    folderExpanded: Boolean? = null,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val displayName = name?.toSafeLength(ellipsize = true) ?: stringResource(id = CommonStrings.common_no_room_name)
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (folderExpanded != null) {
                Icon(
                    imageVector = if (folderExpanded) CompoundIcons.ChevronDown() else CompoundIcons.ChevronRight(),
                    contentDescription = null,
                    tint = ElementTheme.colors.iconSecondary,
                    modifier = Modifier.size(16.dp),
                )
            }
            DisplayNameWithStatus(
                name = displayName,
                status = dmUserStatus,
                modifier = Modifier.weight(1f, fill = false),
                // Omnia: bold when unread, regular when read (like Beeper's own app), so unread chats stand out.
                // Omnia: 17sp, a step above the 15sp preview, so the two lines don't read as one block.
                style = omniaNameStyle(isUnread),
                nameColor = ElementTheme.colors.roomListRoomName,
                nameFontStyle = FontStyle.Italic.takeIf { name == null },
            )
        }
        // Omnia: a chat with a reminder shows when it's due.
        if (reminderAt != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = CompoundIcons.Time(),
                    contentDescription = null,
                    tint = ElementTheme.colors.iconAccentPrimary,
                    modifier = Modifier.size(14.dp),
                )
                Text(
                    text = formatOmniaTime(reminderAt),
                    style = ElementTheme.typography.fontBodySmMedium,
                    color = ElementTheme.colors.textActionAccent,
                    modifier = Modifier.padding(start = 2.dp),
                )
            }
        }
        // Timestamp
        Text(
            text = timestamp.orEmpty(),
            style = ElementTheme.typography.fontBodySmMedium,
            // Omnia: tint unread timestamps in the accent colour to visually anchor the unread pill.
            color = if (isUnread) ElementTheme.colors.textActionAccent else ElementTheme.colors.roomListRoomMessageDate,
        )
    }
}

@Composable
private fun omniaNameStyle(isUnread: Boolean) = ElementTheme.typography.fontBodyLgRegular.copy(
    fontSize = 17.sp,
    lineHeight = 22.sp,
    fontWeight = if (isUnread) FontWeight.Bold else FontWeight.Normal,
)

@Composable
private fun omniaPreviewStyle() = ElementTheme.typography.fontBodyMdRegular.copy(fontSize = 15.sp, lineHeight = 20.sp)

@Composable
private fun InviteSubtitle(
    isDm: Boolean,
    inviteSender: InviteSender?,
    modifier: Modifier = Modifier
) {
    val subtitle = if (isDm) {
        inviteSender?.userId?.value
    } else {
        null
    }
    if (subtitle != null) {
        Text(
            modifier = modifier.clipToBounds(),
            text = subtitle,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            style = ElementTheme.typography.fontBodyMdRegular,
            color = ElementTheme.colors.roomListRoomMessage,
        )
    }
}

@Composable
private fun MessagePreviewAndIndicatorRow(
    room: RoomListRoomSummary,
    showUnreadCount: Boolean,
    showAllActivity: Boolean,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
    ) {
        if (room.isTombstoned) {
            Text(
                modifier = Modifier.weight(1f),
                text = stringResource(R.string.screen_roomlist_tombstoned_room_description),
                color = ElementTheme.colors.roomListRoomMessage,
                style = ElementTheme.typography.fontBodyMdRegular,
                minLines = 2,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        } else {
            if (room.latestEvent is LatestEvent.Error) {
                Icon(
                    modifier = Modifier
                        .padding(top = 2.dp)
                        .size(16.dp),
                    imageVector = CompoundIcons.ErrorSolid(),
                    // The last message contains the error.
                    contentDescription = null,
                    tint = ElementTheme.colors.iconCriticalPrimary,
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    modifier = Modifier.weight(1f),
                    text = stringResource(CommonStrings.common_message_failed_to_send),
                    color = ElementTheme.colors.textCriticalPrimary,
                    style = omniaPreviewStyle(),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            } else {
                if (room.latestEvent is LatestEvent.Sending) {
                    Icon(
                        modifier = Modifier
                            .padding(top = 2.dp)
                            .size(16.dp),
                        imageVector = CompoundIcons.Time(),
                        contentDescription = stringResource(CommonStrings.common_sending),
                        tint = ElementTheme.colors.iconTertiary,
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                }
                // Omnia: "typing…" in place of the preview, like WhatsApp and Telegram.
                val typing = LocalOmniaChatListTyping.current.typingIn(room)
                val messagePreview = if (typing != null) omniaTypingText(typing, room) else room.latestEvent.content()
                val annotatedMessagePreview = messagePreview as? AnnotatedString ?: AnnotatedString(text = messagePreview?.toString().orEmpty())
                Text(
                    modifier = Modifier
                        .weight(1f)
                        .clipToBounds(),
                    text = annotatedMessagePreview,
                    // Omnia: an unread chat's message is brighter, like Beeper, unless the chat is muted.
                    color = when {
                        typing != null -> ElementTheme.colors.textActionAccent
                        room.omniaStandsOut -> ElementTheme.colors.textPrimary
                        else -> ElementTheme.colors.roomListRoomMessage
                    },
                    // Omnia: one 15sp line, like WhatsApp and Telegram.
                    style = omniaPreviewStyle(),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(modifier = Modifier.width(16.dp))
        // Call and unread
        Row(
            modifier = Modifier
                // Used to force this line to be read aloud earlier than the latest event when using Talkback
                .zIndex(-1f),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val tint = if (room.isHighlighted) ElementTheme.colors.textActionAccent else ElementTheme.colors.iconQuaternary
            // Omnia: a verification code can be copied from the list.
            room.omniaCode?.let { OmniaCodeChip(code = it) }
            if (room.hasRoomCall) {
                OnGoingCallIcon(
                    color = tint,
                    isAudio = room.activeCallIntent == CallIntent.AUDIO
                )
            }
            val isMuted = room.userDefinedNotificationMode == RoomNotificationMode.MUTE
            if (isMuted) {
                NotificationOffIndicatorAtom()
            } else if (room.numberOfUnreadMentions > 0) {
                MentionIndicatorAtom()
            }
            if (room.hasNewContent) {
                val contentDescription = stringResource(CommonStrings.a11y_notifications_new_messages)
                UnreadIndicatorAtom(
                    color = tint,
                    count = room.unreadIndicatorCount(showUnreadCount = showUnreadCount, showAllActivity = showAllActivity),
                    contentDescription = contentDescription,
                )
            }
        }
    }
}

/**
 * Computes the value to pass to [UnreadIndicatorAtom] as `count`.
 * - `null`: nothing is displayed.
 * - `0`: dot indicator without a count.
 * - `> 0`: the number to display.
 */
internal fun RoomListRoomSummary.unreadIndicatorCount(
    showUnreadCount: Boolean,
    showAllActivity: Boolean,
): Long? {
    val isMuted = userDefinedNotificationMode == RoomNotificationMode.MUTE
    return when {
        // Show only unread notifications when the room is not muted and there are unread notifications
        !isMuted && numberOfUnreadNotifications > 0 -> if (showUnreadCount) numberOfUnreadNotifications else 0
        // If the room is manually marked as unread, show a dot regardless of the number of unread messages
        isMarkedUnread -> 0
        // Otherwise, show a dot for unread messages when showAllActivity is true and there are unread messages
        showAllActivity -> if (numberOfUnreadMessages > 0) 0 else null
        // Or don't display anything
        else -> null
    }
}

@Composable
private fun InviteNameAndIndicatorRow(
    name: String?,
    isInviteSeen: Boolean,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            modifier = Modifier
                .weight(1f)
                .clipToBounds(),
            style = ElementTheme.typography.fontBodyLgMedium,
            text = name?.toSafeLength(ellipsize = true) ?: stringResource(id = CommonStrings.common_no_room_name),
            fontStyle = FontStyle.Italic.takeIf { name == null },
            color = ElementTheme.colors.roomListRoomName,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        if (!isInviteSeen) {
            UnreadIndicatorAtom(count = 0)
        }
    }
}

@Composable
private fun OnGoingCallIcon(
    color: Color,
    isAudio: Boolean
) {
    Icon(
        modifier = Modifier.size(16.dp),
        imageVector = if (isAudio) CompoundIcons.VoiceCallSolid() else CompoundIcons.VideoCallSolid(),
        contentDescription = stringResource(CommonStrings.a11y_notifications_ongoing_call),
        tint = color,
    )
}

@Composable
private fun NotificationOffIndicatorAtom() {
    Icon(
        modifier = Modifier.size(16.dp),
        contentDescription = stringResource(CommonStrings.a11y_notifications_muted),
        imageVector = CompoundIcons.NotificationsOffSolid(),
        tint = ElementTheme.colors.iconQuaternary,
    )
}

@Composable
private fun MentionIndicatorAtom() {
    Icon(
        modifier = Modifier.size(16.dp),
        contentDescription = stringResource(CommonStrings.a11y_notifications_new_mentions),
        imageVector = CompoundIcons.Mention(),
        tint = ElementTheme.colors.iconAccentPrimary,
    )
}

@PreviewsDayNight
@Composable
internal fun RoomSummaryRowPreview(@PreviewParameter(RoomListRoomSummaryPreviewParam::class) data: RoomListRoomSummary) = ElementPreview {
    RoomSummaryRow(
        room = data,
        hideInviteAvatars = false,
        // Set isInviteSeen to true for the preview when the room has name "Bob"
        isInviteSeen = data.name == "Bob",
        onClick = {},
        eventSink = {},
        showUnreadCount = data.numberOfUnreadNotifications > 0,
        showAllActivity = true,
    )
}
