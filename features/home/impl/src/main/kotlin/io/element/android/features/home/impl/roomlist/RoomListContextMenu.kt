/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2023-2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.home.impl.roomlist

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.features.home.impl.R
import io.element.android.features.home.impl.omnia.OmniaMenuTile
import io.element.android.features.home.impl.omnia.OmniaMenuTiles
import io.element.android.features.home.impl.omnia.OmniaRemindMe
import io.element.android.features.home.impl.omnia.omniaMenuChevron
import io.element.android.features.home.impl.omnia.readOmniaChatPhoto
import io.element.android.libraries.designsystem.components.dialogs.TextFieldDialog
import io.element.android.libraries.designsystem.components.list.ListItemContent
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.theme.components.HorizontalDivider
import io.element.android.libraries.designsystem.theme.components.IconSource
import io.element.android.libraries.designsystem.theme.components.ListItem
import io.element.android.libraries.designsystem.theme.components.ListItemStyle
import io.element.android.libraries.designsystem.theme.components.ModalBottomSheet
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.omnia.OmniaMuteDuration
import io.element.android.libraries.omnia.formatOmniaMuteEnd
import io.element.android.libraries.ui.strings.CommonStrings
import kotlinx.coroutines.launch
import io.element.android.libraries.omnia.R as OmniaR

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RoomListContextMenu(
    contextMenu: RoomListState.ContextMenu.Shown,
    canReportRoom: Boolean,
    eventSink: (RoomListEvent.ContextMenuEvent) -> Unit,
    onRoomSettingsClick: (roomId: RoomId) -> Unit,
    onReportRoomClick: (roomId: RoomId) -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = { eventSink(RoomListEvent.HideContextMenu) },
        scrollable = false,
        // Omnia: the menu is long; opened half way, its lower items couldn't be tapped.
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        RoomListModalBottomSheetContent(
            contextMenu = contextMenu,
            canReportRoom = canReportRoom,
            onRoomMarkReadClick = {
                eventSink(RoomListEvent.HideContextMenu)
                eventSink(RoomListEvent.MarkAsRead(contextMenu.roomId))
            },
            onRoomMarkUnreadClick = {
                eventSink(RoomListEvent.HideContextMenu)
                eventSink(RoomListEvent.MarkAsUnread(contextMenu.roomId))
            },
            onSelectClick = {
                eventSink(RoomListEvent.HideContextMenu)
                eventSink(RoomListEvent.OmniaSelectChat(contextMenu.roomId))
            },
            onRoomSettingsClick = {
                eventSink(RoomListEvent.HideContextMenu)
                onRoomSettingsClick(contextMenu.roomId)
            },
            onLeaveRoomClick = {
                eventSink(RoomListEvent.HideContextMenu)
                eventSink(RoomListEvent.LeaveRoom(contextMenu.roomId, needsConfirmation = true))
            },
            onFavoriteChange = { isFavorite ->
                eventSink(RoomListEvent.SetRoomIsFavorite(contextMenu.roomId, isFavorite))
            },
            onReportRoomClick = {
                eventSink(RoomListEvent.HideContextMenu)
                onReportRoomClick(contextMenu.roomId)
            },
            onLowPriorityChange = { isLowPriority ->
                eventSink(RoomListEvent.HideContextMenu)
                eventSink(RoomListEvent.SetRoomIsLowPriority(contextMenu.roomId, isLowPriority))
            },
            onArchiveChange = { isArchived ->
                eventSink(RoomListEvent.HideContextMenu)
                eventSink(RoomListEvent.SetRoomIsArchived(contextMenu.roomId, isArchived))
            },
            onMergeClick = {
                eventSink(RoomListEvent.HideContextMenu)
                eventSink(RoomListEvent.MergeChat(contextMenu.roomId))
            },
            onUnmergeClick = {
                eventSink(RoomListEvent.HideContextMenu)
                eventSink(RoomListEvent.UnmergeChat(contextMenu.roomId))
            },
            onMergeWithSuggestedClick = {
                eventSink(RoomListEvent.HideContextMenu)
                contextMenu.suggestedMergeRoomId?.let { eventSink(RoomListEvent.MergeChatWith(contextMenu.roomId, it)) }
            },
            onMuteClick = { duration ->
                eventSink(RoomListEvent.HideContextMenu)
                eventSink(RoomListEvent.MuteChat(contextMenu.roomId, duration))
            },
            onUnmuteClick = {
                eventSink(RoomListEvent.HideContextMenu)
                eventSink(RoomListEvent.UnmuteChat(contextMenu.roomId))
            },
            onReminderChange = { at ->
                eventSink(RoomListEvent.HideContextMenu)
                eventSink(RoomListEvent.SetReminder(contextMenu.roomId, contextMenu.roomName, at))
            },
            onSnoozeChange = { at ->
                eventSink(RoomListEvent.HideContextMenu)
                eventSink(RoomListEvent.SetReminder(contextMenu.roomId, contextMenu.roomName, at, snooze = at != null))
            },
            onHiddenChange = { isHidden ->
                eventSink(RoomListEvent.HideContextMenu)
                eventSink(RoomListEvent.SetChatHidden(contextMenu.roomId, isHidden))
            },
            onRenameChat = { name ->
                eventSink(RoomListEvent.HideContextMenu)
                eventSink(RoomListEvent.SetChatName(contextMenu.roomId, name))
            },
            onChatPhotoChange = { jpeg ->
                eventSink(RoomListEvent.HideContextMenu)
                eventSink(RoomListEvent.SetChatPhoto(contextMenu.roomId, jpeg))
            },
            onFolderClick = {
                eventSink(RoomListEvent.HideContextMenu)
                if (contextMenu.isInFolder) {
                    eventSink(RoomListEvent.RemoveFromFolder(contextMenu.roomId))
                } else {
                    eventSink(RoomListEvent.AddToFolder(contextMenu.roomId, contextMenu.roomName))
                }
            },
        )
    }
}

@Composable
private fun RoomListModalBottomSheetContent(
    contextMenu: RoomListState.ContextMenu.Shown,
    canReportRoom: Boolean,
    onRoomSettingsClick: () -> Unit,
    onLeaveRoomClick: () -> Unit,
    onFavoriteChange: (isFavorite: Boolean) -> Unit,
    onRoomMarkReadClick: () -> Unit,
    onRoomMarkUnreadClick: () -> Unit,
    onReportRoomClick: () -> Unit,
    // Omnia
    onSelectClick: () -> Unit = {},
    onLowPriorityChange: (isLowPriority: Boolean) -> Unit = {},
    onArchiveChange: (isArchived: Boolean) -> Unit = {},
    onMergeClick: () -> Unit = {},
    onUnmergeClick: () -> Unit = {},
    onMergeWithSuggestedClick: () -> Unit = {},
    onFolderClick: () -> Unit = {},
    onHiddenChange: (isHidden: Boolean) -> Unit = {},
    onReminderChange: (at: Long?) -> Unit = {},
    onSnoozeChange: (at: Long?) -> Unit = {},
    onMuteClick: (duration: OmniaMuteDuration) -> Unit = {},
    onUnmuteClick: () -> Unit = {},
    // Omnia: the chat's own name (empty goes back to the real one) and photo (null goes back), in omnia only.
    onRenameChat: (name: String) -> Unit = {},
    onChatPhotoChange: (jpeg: ByteArray?) -> Unit = {},
) {
    // Omnia: renaming and changing the photo. The sheet stays open while the picker is shown, so its result arrives.
    var showRenameDialog by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val photoScope = rememberCoroutineScope()
    // (Not in previews, which have no activity result registry.)
    val photoPicker = if (LocalInspectionMode.current) {
        null
    } else {
        rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
            if (uri != null) {
                photoScope.launch { readOmniaChatPhoto(context, uri)?.let(onChatPhotoChange) }
            }
        }
    }
    if (showRenameDialog) {
        TextFieldDialog(
            title = stringResource(OmniaR.string.omnia_chat_rename_title),
            content = stringResource(OmniaR.string.omnia_chat_rename_hint),
            value = contextMenu.roomName,
            placeholder = stringResource(OmniaR.string.omnia_chat_name),
            onSubmit = {
                showRenameDialog = false
                onRenameChat(it)
            },
            onDismissRequest = { showRenameDialog = false },
        )
    }
    // Omnia: whether the mute durations are shown.
    var showMuteDurations by remember { mutableStateOf(false) }
    // Omnia: whether the chat's name, photo and merging are shown.
    var showCustomise by remember { mutableStateOf(false) }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
    ) {
        ListItem(
            content = {
                Text(
                    text = contextMenu.roomName ?: stringResource(id = CommonStrings.common_no_room_name),
                    style = ElementTheme.typography.fontBodyLgMedium,
                    fontStyle = FontStyle.Italic.takeIf { contextMenu.roomName == null }
                )
            }
        )
        // Omnia: the actions used most, side by side.
        OmniaMenuTiles {
            // Only the one that applies (a merged chat's unread count covers all its rooms).
            if (contextMenu.hasNewContent) {
                OmniaMenuTile(
                    icon = CompoundIcons.MarkAsRead(),
                    label = stringResource(OmniaR.string.omnia_tile_read),
                    description = stringResource(CommonStrings.action_mark_as_read),
                    onClick = onRoomMarkReadClick,
                )
            } else {
                OmniaMenuTile(
                    icon = CompoundIcons.MarkAsUnread(),
                    label = stringResource(OmniaR.string.omnia_tile_unread),
                    description = stringResource(R.string.screen_roomlist_mark_as_unread),
                    onClick = onRoomMarkUnreadClick,
                )
            }
            // Favourites are shown as Beeper's pinned chats.
            OmniaMenuTile(
                icon = if (contextMenu.isFavorite) CompoundIcons.PinSolid() else CompoundIcons.Pin(),
                label = stringResource(if (contextMenu.isFavorite) OmniaR.string.omnia_pinned else OmniaR.string.omnia_pin),
                isOn = contextMenu.isFavorite,
                onClick = { onFavoriteChange(!contextMenu.isFavorite) },
            )
            // Mute for a while or for good (the durations open under the tiles).
            OmniaMenuTile(
                icon = if (contextMenu.isMuted) CompoundIcons.Notifications() else CompoundIcons.NotificationsOff(),
                label = stringResource(if (contextMenu.isMuted) OmniaR.string.omnia_unmute else OmniaR.string.omnia_mute),
                isOn = contextMenu.isMuted || showMuteDurations,
                onClick = { if (contextMenu.isMuted) onUnmuteClick() else showMuteDurations = !showMuteDurations },
            )
            OmniaMenuTile(
                icon = CompoundIcons.ExportArchive(),
                label = stringResource(if (contextMenu.isArchived) OmniaR.string.omnia_action_unarchive else OmniaR.string.omnia_action_archive),
                onClick = { onArchiveChange(!contextMenu.isArchived) },
            )
        }
        contextMenu.mutedUntil?.takeIf { contextMenu.isMuted }?.let {
            Text(
                text = stringResource(OmniaR.string.omnia_muted_until, formatOmniaMuteEnd(it)),
                style = ElementTheme.typography.fontBodySmRegular,
                color = ElementTheme.colors.textSecondary,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
        }
        if (showMuteDurations && !contextMenu.isMuted) {
            OmniaMuteDuration.entries.forEach { duration ->
                ListItem(
                    content = { Text(text = stringResource(duration.label), style = MaterialTheme.typography.bodyLarge) },
                    modifier = Modifier.padding(start = 40.dp),
                    onClick = { onMuteClick(duration) },
                )
            }
            OmniaMenuDivider()
        }
        // Omnia: multi-select starts here, with this chat selected.
        ListItem(
            content = { Text(text = stringResource(OmniaR.string.omnia_select), style = MaterialTheme.typography.bodyLarge) },
            leadingContent = ListItemContent.Icon(iconSource = IconSource.Vector(CompoundIcons.Check())),
            onClick = onSelectClick,
        )
        // Omnia: reminders and snoozes, like Beeper.
        OmniaRemindMe(
            reminderAt = contextMenu.reminderAt,
            isSnoozed = contextMenu.isSnoozed,
            onReminderChange = onReminderChange,
            onSnoozeChange = onSnoozeChange,
        )
        // Omnia: low priority, like Beeper.
        ListItem(
            content = {
                Text(
                    text = stringResource(id = OmniaR.string.omnia_low_priority),
                    style = MaterialTheme.typography.bodyLarge,
                )
            },
            leadingContent = ListItemContent.Icon(
                iconSource = IconSource.Vector(CompoundIcons.ArrowDown())
            ),
            trailingContent = ListItemContent.Switch(
                checked = contextMenu.isLowPriority,
            ),
            onClick = {
                onLowPriorityChange(!contextMenu.isLowPriority)
            },
        )
        // Omnia: folders on the chat list.
        ListItem(
            content = {
                Text(
                    text = stringResource(id = if (contextMenu.isInFolder) OmniaR.string.omnia_folder_remove else OmniaR.string.omnia_folder_add),
                    style = MaterialTheme.typography.bodyLarge,
                )
            },
            leadingContent = ListItemContent.Icon(
                iconSource = IconSource.Vector(CompoundIcons.Folder())
            ),
            onClick = onFolderClick,
        )
        // Omnia: hidden chats only show in the bottom bar's Hidden view.
        ListItem(
            content = {
                Text(
                    text = stringResource(id = if (contextMenu.isHidden) OmniaR.string.omnia_action_unhide else OmniaR.string.omnia_action_hide),
                    style = MaterialTheme.typography.bodyLarge,
                )
            },
            leadingContent = ListItemContent.Icon(
                iconSource = IconSource.Vector(if (contextMenu.isHidden) CompoundIcons.VisibilityOn() else CompoundIcons.VisibilityOff())
            ),
            onClick = { onHiddenChange(!contextMenu.isHidden) },
        )
        // Omnia: what's changed once per chat, if at all, is behind one row.
        ListItem(
            content = { Text(text = stringResource(OmniaR.string.omnia_customise), style = MaterialTheme.typography.bodyLarge) },
            supportingContent = { Text(stringResource(OmniaR.string.omnia_customise_hint)) },
            leadingContent = ListItemContent.Icon(iconSource = IconSource.Vector(CompoundIcons.Edit())),
            trailingContent = omniaMenuChevron(showCustomise),
            onClick = { showCustomise = !showCustomise },
        )
        if (showCustomise) {
            // Omnia: the chat's own name and photo, shown in omnia only.
            ListItem(
                modifier = Modifier.padding(start = 24.dp),
                content = { Text(text = stringResource(OmniaR.string.omnia_chat_rename), style = MaterialTheme.typography.bodyLarge) },
                leadingContent = ListItemContent.Icon(iconSource = IconSource.Vector(CompoundIcons.Edit())),
                onClick = { showRenameDialog = true },
            )
            if (contextMenu.hasOwnName) {
                ListItem(
                modifier = Modifier.padding(start = 24.dp),
                    content = { Text(text = stringResource(OmniaR.string.omnia_chat_reset_name), style = MaterialTheme.typography.bodyLarge) },
                    leadingContent = ListItemContent.Icon(iconSource = IconSource.Vector(CompoundIcons.Close())),
                    onClick = { onRenameChat("") },
                )
            }
            ListItem(
                modifier = Modifier.padding(start = 24.dp),
                content = { Text(text = stringResource(OmniaR.string.omnia_chat_change_photo), style = MaterialTheme.typography.bodyLarge) },
                leadingContent = ListItemContent.Icon(iconSource = IconSource.Vector(CompoundIcons.Image())),
                onClick = { photoPicker?.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
            )
            if (contextMenu.hasOwnPhoto) {
                ListItem(
                modifier = Modifier.padding(start = 24.dp),
                    content = { Text(text = stringResource(OmniaR.string.omnia_chat_reset_photo), style = MaterialTheme.typography.bodyLarge) },
                    leadingContent = ListItemContent.Icon(iconSource = IconSource.Vector(CompoundIcons.Close())),
                    onClick = { onChatPhotoChange(null) },
                )
            }
            // Omnia: merge one person's chats on different networks, like Beeper. A merged chat's picker can also take one out.
            ListItem(
                modifier = Modifier.padding(start = 24.dp),
                content = {
                    Text(
                        text = stringResource(id = OmniaR.string.omnia_action_merge),
                        style = MaterialTheme.typography.bodyLarge,
                    )
                },
                leadingContent = ListItemContent.Icon(
                    iconSource = IconSource.Vector(CompoundIcons.Link())
                ),
                onClick = onMergeClick,
            )
            if (contextMenu.suggestedMergeRoomId != null) {
                ListItem(
                modifier = Modifier.padding(start = 24.dp),
                    content = {
                        Text(
                            text = stringResource(id = OmniaR.string.omnia_action_merge_suggested, contextMenu.suggestedMergeName.orEmpty()),
                            style = MaterialTheme.typography.bodyLarge,
                        )
                    },
                    supportingContent = { Text(stringResource(id = OmniaR.string.omnia_action_merge_suggested_hint)) },
                    leadingContent = ListItemContent.Icon(
                        iconSource = IconSource.Vector(CompoundIcons.Link())
                    ),
                    onClick = onMergeWithSuggestedClick,
                )
            }
            if (contextMenu.isMerged) {
                ListItem(
                modifier = Modifier.padding(start = 24.dp),
                    content = {
                        Text(
                            text = stringResource(id = OmniaR.string.omnia_action_unmerge),
                            style = MaterialTheme.typography.bodyLarge,
                        )
                    },
                    leadingContent = ListItemContent.Icon(
                        iconSource = IconSource.Vector(CompoundIcons.Close())
                    ),
                    onClick = onUnmergeClick,
                )
            }
        }
        ListItem(
            content = {
                Text(
                    text = stringResource(id = CommonStrings.common_settings),
                    style = MaterialTheme.typography.bodyLarge,
                )
            },
            modifier = Modifier.clickable { onRoomSettingsClick() },
            leadingContent = ListItemContent.Icon(
                iconSource = IconSource.Vector(
                    CompoundIcons.Settings(),
                )
            ),
        )
        OmniaMenuDivider()
        // Omnia: a bridged chat is on another network, where the homeserver can't act on a report.
        if (canReportRoom && !contextMenu.isBridged) {
            ListItem(
                content = {
                    Text(text = stringResource(CommonStrings.action_report_room))
                },
                modifier = Modifier.clickable { onReportRoomClick() },
                leadingContent = ListItemContent.Icon(
                    iconSource = IconSource.Vector(
                        CompoundIcons.ChatProblem(),
                    )
                ),
                style = ListItemStyle.Destructive,
            )
        }
        ListItem(
            content = {
                Text(text = stringResource(CommonStrings.action_leave_room))
            },
            modifier = Modifier.clickable { onLeaveRoomClick() },
            leadingContent = ListItemContent.Icon(
                iconSource = IconSource.Vector(
                    CompoundIcons.Leave(),
                )
            ),
            style = ListItemStyle.Destructive,
        )
    }
}

/** Omnia: a thin line between the menu's groups. */
@Composable
private fun OmniaMenuDivider() {
    HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp), thickness = 0.5.dp)
}

@PreviewsDayNight
@Composable
internal fun RoomListContextMenuPreview(
    @PreviewParameter(RoomListStateContextMenuShownPreviewParam::class) contextMenu: RoomListState.ContextMenu.Shown
) = ElementPreview(fillMaxSize = true) {
    RoomListContextMenu(
        contextMenu = contextMenu,
        canReportRoom = true,
        onRoomSettingsClick = {},
        onReportRoomClick = {},
        eventSink = {},
    )
}
