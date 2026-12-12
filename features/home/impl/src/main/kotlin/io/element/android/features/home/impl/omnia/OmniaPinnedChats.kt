/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.home.impl.omnia

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.features.home.impl.model.LatestEvent
import io.element.android.features.home.impl.model.RoomListRoomSummary
import io.element.android.features.home.impl.model.aRoomListRoomSummary
import io.element.android.libraries.designsystem.atomic.atoms.UnreadIndicatorAtom
import io.element.android.libraries.designsystem.components.avatar.Avatar
import io.element.android.libraries.designsystem.components.avatar.AvatarType
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.theme.components.HorizontalDivider
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.room.RoomNotificationMode
import io.element.android.libraries.omnia.NetworkBadge
import io.element.android.libraries.omnia.OmniaNetwork
import io.element.android.libraries.omnia.omniaCleanLayout
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import io.element.android.libraries.omnia.R as OmniaR

private const val PINNED_PER_SCREEN = 4
private val pinnedAvatarSize = 56.dp
private val pinnedItemWidth = 84.dp

/**
 * Omnia: pinned (favourite) chats as circles above the chat list, like Beeper: one row, which scrolls sideways when
 * there are more than fit (two rows of big circles took a third of the screen). Up to [PINNED_PER_SCREEN] share the
 * width centred. In the clean layout they sit under a subtle "Pinned" eyebrow with a hairline separator below. A pinned
 * folder is a circle too, with the folder icon.
 */
@Composable
fun OmniaPinnedChats(
    chats: ImmutableList<RoomListRoomSummary>,
    onClick: (RoomListRoomSummary) -> Unit,
    onLongClick: (RoomListRoomSummary) -> Unit,
    modifier: Modifier = Modifier,
    // Omnia: chats selected in multi-select get a checkmark.
    selected: Set<RoomId> = emptySet(),
    // Omnia: drag-and-drop target for pinning chats or dropping into a pinned folder.
    dragState: OmniaChatDragState? = null,
    allowEmptyDropTarget: Boolean = false,
) {
    val showEmptyDrop = chats.isEmpty() && allowEmptyDropTarget && dragState?.canDropOn(OmniaDropTarget.Pinned) == true
    if (chats.isEmpty() && !showEmptyDrop) {
        DisposableEffect(dragState) {
            dragState?.registerPinnedBounds(null)
            onDispose {}
        }
        return
    }
    DisposableEffect(dragState) {
        onDispose { dragState?.registerPinnedBounds(null) }
    }
    val pinnedHovered = dragState?.hoveredTarget == OmniaDropTarget.Pinned
    val dropModifier = Modifier
        .onGloballyPositioned { coords ->
            if (coords.isAttached) dragState?.registerPinnedBounds(coords.boundsInRoot())
        }
        .then(
            if (pinnedHovered) {
                Modifier
                    .padding(horizontal = 8.dp, vertical = 2.dp)
                    .border(2.dp, ElementTheme.colors.bgAccentRest, RoundedCornerShape(16.dp))
                    .background(ElementTheme.colors.bgAccentRest.copy(alpha = 0.08f), RoundedCornerShape(16.dp))
            } else {
                Modifier
            }
        )
    if (showEmptyDrop) {
        Box(
            modifier = modifier
                .fillMaxWidth()
                .then(dropModifier)
                .padding(horizontal = 16.dp, vertical = 12.dp)
                .border(
                    width = 1.dp,
                    color = if (pinnedHovered) ElementTheme.colors.bgAccentRest else ElementTheme.colors.borderInteractiveSecondary,
                    shape = RoundedCornerShape(12.dp),
                )
                .padding(vertical = 14.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = stringResource(OmniaR.string.omnia_drag_drop_to_pin),
                style = ElementTheme.typography.fontBodySmMedium,
                color = if (pinnedHovered) ElementTheme.colors.textActionAccent else ElementTheme.colors.textSecondary,
            )
        }
        return
    }
    val clean = omniaCleanLayout()
    if (clean) {
        Column(modifier = modifier.fillMaxWidth().then(dropModifier)) {
            Text(
                text = stringResource(OmniaR.string.omnia_pinned),
                style = ElementTheme.typography.fontBodyXsMedium,
                color = ElementTheme.colors.textSecondary,
                modifier = Modifier.padding(start = 16.dp, top = 4.dp),
            )
            PinnedChatsRow(
                chats = chats,
                onClick = onClick,
                onLongClick = onLongClick,
                selected = selected,
                dragState = dragState,
                verticalPadding = 2.dp,
            )
            HorizontalDivider(
                thickness = 0.5.dp,
                color = ElementTheme.colors.borderDisabled.copy(alpha = 0.45f),
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
        }
        return
    }
    PinnedChatsRow(
        chats = chats,
        onClick = onClick,
        onLongClick = onLongClick,
        selected = selected,
        dragState = dragState,
        verticalPadding = 4.dp,
        modifier = modifier.then(dropModifier),
    )
}

@Composable
private fun PinnedChatsRow(
    chats: ImmutableList<RoomListRoomSummary>,
    onClick: (RoomListRoomSummary) -> Unit,
    onLongClick: (RoomListRoomSummary) -> Unit,
    selected: Set<RoomId>,
    dragState: OmniaChatDragState?,
    verticalPadding: Dp,
    modifier: Modifier = Modifier,
) {
    val fits = chats.size <= PINNED_PER_SCREEN
    Row(
        modifier = modifier
            .fillMaxWidth()
            .then(if (fits) Modifier else Modifier.horizontalScroll(rememberScrollState()))
            .padding(horizontal = 8.dp, vertical = verticalPadding),
    ) {
        // Fewer than fit: the circles keep their size and sit in the middle (half the empty slots on each side).
        val emptySlots = if (fits) (PINNED_PER_SCREEN - chats.size).toFloat() else 0f
        val leadingSlots = emptySlots / 2f
        val trailingSlots = emptySlots - leadingSlots
        if (leadingSlots > 0f) Spacer(modifier = Modifier.weight(leadingSlots))
        chats.forEach { chat ->
            val folderId = chat.omniaFolder?.id
            if (folderId != null && dragState != null) {
                DisposableEffect(dragState, folderId) {
                    onDispose { dragState.unregisterFolderBound(folderId, "pinned") }
                }
            }
            val folderHovered = folderId != null && dragState?.hoveredTarget == OmniaDropTarget.Folder(folderId)
            val folderModifier = if (folderId != null && dragState != null) {
                Modifier.onGloballyPositioned { coords ->
                    if (coords.isAttached) dragState.registerFolderBound(folderId, "pinned", coords.boundsInRoot())
                }
            } else {
                Modifier
            }
            PinnedChat(
                chat = chat,
                onClick = { onClick(chat) },
                onLongClick = { onLongClick(chat) },
                isSelected = chat.roomId in selected,
                isDropHovered = folderHovered,
                modifier = (if (fits) Modifier.weight(1f) else Modifier.width(pinnedItemWidth)).then(folderModifier),
            )
        }
        if (trailingSlots > 0f) Spacer(modifier = Modifier.weight(trailingSlots))
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PinnedChat(
    chat: RoomListRoomSummary,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    isSelected: Boolean,
    isDropHovered: Boolean,
    modifier: Modifier = Modifier,
) {
    val isMuted = chat.userDefinedNotificationMode == RoomNotificationMode.MUTE
    val isUnread = chat.hasNewContent && !isMuted
    val isExpandedFolder = chat.omniaFolder?.isExpanded == true
    val clean = omniaCleanLayout()
    // Beeper shows an unread pinned chat's latest message in a bubble over the top of its circle; the clean layout doesn't.
    val preview = chat.latestEvent.content()?.toString()?.trim().orEmpty()
    val showBubble = !clean && isUnread && preview.isNotEmpty()
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .then(
                when {
                    isDropHovered -> Modifier
                        .border(2.dp, ElementTheme.colors.bgAccentRest, RoundedCornerShape(16.dp))
                        .background(ElementTheme.colors.bgAccentRest.copy(alpha = 0.12f), RoundedCornerShape(16.dp))
                    isExpandedFolder -> Modifier.background(ElementTheme.colors.bgSubtleSecondary, RoundedCornerShape(16.dp))
                    else -> Modifier
                }
            )
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            // Beeper's: room above the circle for the bubble, inside the clip.
            .padding(top = if (clean) 10.dp else 28.dp, bottom = 6.dp, start = 4.dp, end = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // The bubble is centred over the circle, and may be wider than it without pushing the circle aside.
        Box(contentAlignment = Alignment.TopCenter) {
            PinnedCircle(chat = chat, isUnread = isUnread, isMuted = isMuted, showCount = !showBubble, isSelected = isSelected)
            if (showBubble) {
                Text(
                    text = preview,
                    style = ElementTheme.typography.fontBodyXsRegular,
                    color = ElementTheme.colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        // Clear of the ring (it covered its top: the UI hill climb jury, twice).
                        .offset(y = (-25).dp)
                        .widthIn(max = pinnedItemWidth)
                        .border(1.5.dp, ElementTheme.colors.bgCanvasDefault, RoundedCornerShape(10.dp))
                        .background(ElementTheme.colors.bgSubtleSecondary, RoundedCornerShape(10.dp))
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                )
            }
        }
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = chat.name.orEmpty(),
            style = if (isUnread) ElementTheme.typography.fontBodySmMedium else ElementTheme.typography.fontBodySmRegular,
            color = if (chat.hasNewContent) ElementTheme.colors.textPrimary else ElementTheme.colors.textSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
    }
}

/** The chat's circle: an accent ring when unread, the network's badge and, unless the message bubble says it, the unread count. */
@Composable
private fun PinnedCircle(chat: RoomListRoomSummary, isUnread: Boolean, isMuted: Boolean, showCount: Boolean, isSelected: Boolean) {
    Box {
        // The padding is always there so the circles don't move when the ring comes and goes.
        Box(
            modifier = Modifier
                .then(if (isUnread) Modifier.border(2.5.dp, ElementTheme.colors.iconAccentPrimary, CircleShape) else Modifier)
                .padding(4.dp),
        ) {
            if (chat.omniaFolder != null) {
                OmniaFolderAvatar(size = pinnedAvatarSize)
            } else {
                Avatar(
                    avatarData = chat.avatarData,
                    avatarType = AvatarType.Room(heroes = chat.heroes, isTombstoned = chat.isTombstoned),
                    forcedAvatarSize = pinnedAvatarSize,
                )
            }
        }
        if (chat.network != null) {
            NetworkBadge(
                network = chat.network,
                size = 18.dp,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .offset(x = 2.dp, y = 2.dp),
            )
        }
        if (isSelected) {
            OmniaSelectedCheck(modifier = Modifier.align(Alignment.BottomEnd).offset(x = 2.dp, y = 2.dp))
        }
        if (chat.hasNewContent && showCount) {
            UnreadIndicatorAtom(
                count = chat.numberOfUnreadNotifications.takeIf { it > 0 && !isMuted } ?: 0,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .offset(x = 2.dp, y = (-2).dp),
                dotIndicatorSize = 18.dp,
                color = if (isMuted) ElementTheme.colors.iconQuaternary else ElementTheme.colors.iconAccentPrimary,
                border = BorderStroke(2.dp, ElementTheme.colors.bgCanvasDefault),
            )
        }
    }
}

@PreviewsDayNight
@Composable
internal fun OmniaPinnedChatsPreview() = ElementPreview {
    OmniaPinnedChats(
        chats = persistentListOf(
            aRoomListRoomSummary(id = "!a:server", name = "Scripts"),
            aRoomListRoomSummary(id = "!b:server", name = "Note to self").copy(network = OmniaNetwork.WhatsApp),
            aRoomListRoomSummary(id = "!c:server", name = "Alice", numberOfUnreadNotifications = 3, latestEvent = LatestEvent.Synced("See you at 6!")),
            aRoomListRoomSummary(id = "!d:server", name = "Bob"),
        ),
        onClick = {},
        onLongClick = {},
    )
}
