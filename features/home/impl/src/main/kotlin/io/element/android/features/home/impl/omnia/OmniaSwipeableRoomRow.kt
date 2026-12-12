/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.home.impl.omnia

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.features.home.impl.R
import io.element.android.features.home.impl.model.RoomListRoomSummary
import io.element.android.features.home.impl.model.RoomSummaryDisplayType
import io.element.android.features.home.impl.roomlist.RoomListEvent
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.ui.strings.CommonStrings
import kotlinx.coroutines.delay
import io.element.android.libraries.omnia.R as OmniaR

/** Omnia: a swipe on a chat's row is a shortcut: read or unread one way, archive (or unarchive) the other. */
internal enum class OmniaRowSwipe {
    /** Marks the chat read if it has new content, else unread. The row springs back. */
    ToggleRead,

    /** Archives the chat, or takes it out of the archive. The row goes. */
    ToggleArchive,
}

/** The swipe's event for [room]. */
internal fun OmniaRowSwipe.eventFor(room: RoomListRoomSummary): RoomListEvent = when (this) {
    OmniaRowSwipe.ToggleRead -> if (room.hasNewContent) RoomListEvent.MarkAsRead(room.roomId) else RoomListEvent.MarkAsUnread(room.roomId)
    OmniaRowSwipe.ToggleArchive -> RoomListEvent.SetRoomIsArchived(room.roomId, !room.isArchived)
}

/** Whether [this] row takes swipes: chats only, not a folder's entry, an invite, a knock or a placeholder. */
internal fun RoomListRoomSummary.omniaCanSwipe(): Boolean = displayType == RoomSummaryDisplayType.ROOM && omniaFolder == null

/**
 * Wraps a chat row in [SwipeToDismissBox]: a coloured background with an icon and a label shows behind the row as it's
 * dragged, and past the threshold the phone ticks and the action runs on release. It's the box's own drag (horizontal
 * only), so the list still scrolls vertically and a long press still opens the menu.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun OmniaSwipeableRoomRow(
    room: RoomListRoomSummary,
    eventSink: (RoomListEvent) -> Unit,
    modifier: Modifier = Modifier,
    // Omnia: no swipes while chats are being selected.
    swipeEnabled: Boolean = true,
    content: @Composable () -> Unit,
) {
    if (!swipeEnabled || !room.omniaCanSwipe()) {
        Box(modifier) { content() }
        return
    }
    // The list's items have no keys, so a row's swipe state would carry over to the chat that takes its place.
    key(room.roomId) {
        val latestRoom by rememberUpdatedState(room)
        val latestEventSink by rememberUpdatedState(eventSink)
        val haptics = LocalHapticFeedback.current
        // (confirmValueChange runs several times during one swipe, so it can't hold the action: it runs once the row settles.)
        val state = rememberSwipeToDismissBoxState()
        // A tick when the drag passes the threshold.
        LaunchedEffect(state.targetValue) {
            if (state.targetValue != SwipeToDismissBoxValue.Settled) haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        }
        LaunchedEffect(state.currentValue) {
            when (state.currentValue) {
                SwipeToDismissBoxValue.Settled -> Unit
                // Read or unread: the row springs back.
                SwipeToDismissBoxValue.StartToEnd -> {
                    latestEventSink(OmniaRowSwipe.ToggleRead.eventFor(latestRoom))
                    state.reset()
                }
                // Archive: the row stays away until the list drops it; if it's still there (a view that keeps archived
                // chats), bring it back.
                SwipeToDismissBoxValue.EndToStart -> {
                    latestEventSink(OmniaRowSwipe.ToggleArchive.eventFor(latestRoom))
                    delay(ARCHIVED_ROW_GRACE_MS)
                    state.reset()
                }
            }
        }
        val readLabel = stringResource(if (room.hasNewContent) CommonStrings.action_mark_as_read else R.string.screen_roomlist_mark_as_unread)
        val archiveLabel = stringResource(if (room.isArchived) OmniaR.string.omnia_action_unarchive else OmniaR.string.omnia_action_archive)
        SwipeToDismissBox(
            state = state,
            modifier = modifier,
            backgroundContent = {
                val direction = state.dismissDirection
                if (direction != SwipeToDismissBoxValue.Settled) {
                    val isRead = direction == SwipeToDismissBoxValue.StartToEnd
                    SwipeBackground(
                        color = if (isRead) ElementTheme.colors.bgAccentRest else ElementTheme.colors.iconSuccessPrimary,
                        icon = when {
                            !isRead -> CompoundIcons.ExportArchive()
                            room.hasNewContent -> CompoundIcons.MarkAsRead()
                            else -> CompoundIcons.MarkAsUnread()
                        },
                        label = if (isRead) readLabel else archiveLabel,
                        atStart = isRead,
                    )
                }
            },
        ) {
            Box(
                modifier = Modifier
                    .background(ElementTheme.colors.bgCanvasDefault)
                    // The swipes for TalkBack and the like, which can't drag.
                    .semantics {
                        customActions = listOf(
                            CustomAccessibilityAction(readLabel) {
                                latestEventSink(OmniaRowSwipe.ToggleRead.eventFor(latestRoom))
                                true
                            },
                            CustomAccessibilityAction(archiveLabel) {
                                latestEventSink(OmniaRowSwipe.ToggleArchive.eventFor(latestRoom))
                                true
                            },
                        )
                    }
            ) {
                content()
            }
        }
    }
}

@Composable
private fun SwipeBackground(
    color: Color,
    icon: ImageVector,
    label: String,
    atStart: Boolean,
) {
    Row(
        modifier = Modifier
            .fillMaxSize()
            .background(color)
            .padding(horizontal = 24.dp),
        horizontalArrangement = if (atStart) Arrangement.Start else Arrangement.End,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(imageVector = icon, contentDescription = null, tint = ElementTheme.colors.iconOnSolidPrimary)
            Text(text = label, style = ElementTheme.typography.fontBodySmMedium, color = ElementTheme.colors.iconOnSolidPrimary)
        }
    }
}

private const val ARCHIVED_ROW_GRACE_MS = 1_500L
