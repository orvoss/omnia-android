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
import io.element.android.libraries.omnia.OmniaDateTimePickerDialog
import io.element.android.libraries.omnia.OmniaMuteDuration
import io.element.android.libraries.omnia.OmniaQuickTime
import io.element.android.libraries.omnia.formatOmniaMuteEnd
import io.element.android.libraries.omnia.formatOmniaTime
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
    // Omnia: whether the reminder times are shown.
    var showReminderTimes by remember { mutableStateOf(false) }
    var showReminderPicker by remember { mutableStateOf(false) }
    if (showReminderPicker) {
        OmniaDateTimePickerDialog(
            onPicked = { at ->
                showReminderPicker = false
                onReminderChange(at)
            },
            onDismiss = { showReminderPicker = false },
        )
    }
    // Omnia: snooze, like Beeper's: hidden until then, back at the top marked unread.
    var showSnoozeTimes by remember { mutableStateOf(false) }
    var showSnoozePicker by remember { mutableStateOf(false) }
    if (showSnoozePicker) {
        OmniaDateTimePickerDialog(
            onPicked = { at ->
                showSnoozePicker = false
                onSnoozeChange(at)
            },
            onDismiss = { showSnoozePicker = false },
        )
    }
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
        // Omnia: multi-select starts here, with this chat selected.
        ListItem(
            content = { Text(text = stringResource(OmniaR.string.omnia_select), style = MaterialTheme.typography.bodyLarge) },
            leadingContent = ListItemContent.Icon(iconSource = IconSource.Vector(CompoundIcons.Check())),
            onClick = onSelectClick,
        )
        // Omnia: only the one that applies (a merged chat's unread count covers all its rooms).
        if (contextMenu.hasNewContent) {
            ListItem(
                content = {
                    Text(
                        text = stringResource(id = CommonStrings.action_mark_as_read),
                        style = MaterialTheme.typography.bodyLarge,
                    )
                },
                onClick = onRoomMarkReadClick,
                leadingContent = ListItemContent.Icon(
                    iconSource = IconSource.Vector(CompoundIcons.MarkAsRead())
                ),
            )
        } else {
            ListItem(
                content = {
                    Text(
                        text = stringResource(id = R.string.screen_roomlist_mark_as_unread),
                        style = MaterialTheme.typography.bodyLarge,
                    )
                },
                onClick = onRoomMarkUnreadClick,
                leadingContent = ListItemContent.Icon(
                    iconSource = IconSource.Vector(CompoundIcons.MarkAsUnread())
                ),
            )
        }
        val (textResId, icon) = if (contextMenu.isFavorite) {
            // Omnia: favourites are shown as Beeper's pinned chats.
            OmniaR.string.omnia_pinned to CompoundIcons.PinSolid()
        } else {
            OmniaR.string.omnia_pin to CompoundIcons.Pin()
        }
        ListItem(
            content = {
                Text(
                    text = stringResource(id = textResId),
                    style = MaterialTheme.typography.bodyLarge,
                )
            },
            leadingContent = ListItemContent.Icon(
                iconSource = IconSource.Vector(
                    icon,
                )
            ),
            trailingContent = ListItemContent.Switch(
                checked = contextMenu.isFavorite,
            ),
            onClick = {
                onFavoriteChange(!contextMenu.isFavorite)
            },
        )
        // Omnia: mute for a while or for good; a muted chat offers Unmute, saying when a timed mute ends.
        if (contextMenu.isMuted) {
            ListItem(
                content = {
                    Text(text = stringResource(OmniaR.string.omnia_unmute), style = MaterialTheme.typography.bodyLarge)
                },
                supportingContent = contextMenu.mutedUntil?.let {
                    { Text(stringResource(OmniaR.string.omnia_muted_until, formatOmniaMuteEnd(it))) }
                },
                leadingContent = ListItemContent.Icon(iconSource = IconSource.Vector(CompoundIcons.Notifications())),
                onClick = onUnmuteClick,
            )
        } else {
            ListItem(
                content = {
                    Text(text = stringResource(OmniaR.string.omnia_mute), style = MaterialTheme.typography.bodyLarge)
                },
                leadingContent = ListItemContent.Icon(iconSource = IconSource.Vector(CompoundIcons.NotificationsOff())),
                onClick = { showMuteDurations = !showMuteDurations },
            )
            if (showMuteDurations) {
                OmniaMuteDuration.entries.forEach { duration ->
                    ListItem(
                        content = { Text(text = stringResource(duration.label), style = MaterialTheme.typography.bodyLarge) },
                        modifier = Modifier.padding(start = 40.dp),
                        onClick = { onMuteClick(duration) },
                    )
                }
            }
        }
        OmniaMenuDivider()
        ListItem(
            content = {
                Text(
                    text = stringResource(id = if (contextMenu.isArchived) OmniaR.string.omnia_action_unarchive else OmniaR.string.omnia_action_archive),
                    style = MaterialTheme.typography.bodyLarge,
                )
            },
            leadingContent = ListItemContent.Icon(
                iconSource = IconSource.Vector(CompoundIcons.ExportArchive())
            ),
            onClick = {
                onArchiveChange(!contextMenu.isArchived)
            },
        )
        // Omnia: low priority and archive, like Beeper.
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
        // Omnia: reminders, like Beeper.
        ListItem(
            content = {
                Text(
                    text = contextMenu.reminderAt?.takeIf { !contextMenu.isSnoozed }
                        ?.let { stringResource(OmniaR.string.omnia_reminder_set, formatOmniaTime(it)) }
                        ?: stringResource(OmniaR.string.omnia_remind_me),
                    style = MaterialTheme.typography.bodyLarge,
                )
            },
            leadingContent = ListItemContent.Icon(iconSource = IconSource.Vector(CompoundIcons.Time())),
            onClick = { showReminderTimes = !showReminderTimes },
        )
        if (showReminderTimes) {
            OmniaQuickTime.entries.forEach { time ->
                ListItem(
                    content = { Text(text = stringResource(time.label), style = MaterialTheme.typography.bodyLarge) },
                    modifier = Modifier.padding(start = 40.dp),
                    onClick = { onReminderChange(time.at()) },
                )
            }
            ListItem(
                content = { Text(text = stringResource(OmniaR.string.omnia_picker_custom), style = MaterialTheme.typography.bodyLarge) },
                modifier = Modifier.padding(start = 40.dp),
                onClick = { showReminderPicker = true },
            )
            if (contextMenu.reminderAt != null && !contextMenu.isSnoozed) {
                ListItem(
                    content = { Text(text = stringResource(OmniaR.string.omnia_reminder_clear), style = MaterialTheme.typography.bodyLarge) },
                    modifier = Modifier.padding(start = 40.dp),
                    onClick = { onReminderChange(null) },
                )
            }
        }
        ListItem(
            content = {
                Text(
                    text = contextMenu.reminderAt?.takeIf { contextMenu.isSnoozed }
                        ?.let { stringResource(OmniaR.string.omnia_snoozed_until, formatOmniaTime(it)) }
                        ?: stringResource(OmniaR.string.omnia_snooze),
                    style = MaterialTheme.typography.bodyLarge,
                )
            },
            leadingContent = ListItemContent.Icon(iconSource = IconSource.Vector(CompoundIcons.NotificationsOff())),
            onClick = { showSnoozeTimes = !showSnoozeTimes },
        )
        if (showSnoozeTimes) {
            OmniaQuickTime.entries.forEach { time ->
                ListItem(
                    content = { Text(text = stringResource(time.label), style = MaterialTheme.typography.bodyLarge) },
                    modifier = Modifier.padding(start = 40.dp),
                    onClick = { onSnoozeChange(time.at()) },
                )
            }
            ListItem(
                content = { Text(text = stringResource(OmniaR.string.omnia_picker_custom), style = MaterialTheme.typography.bodyLarge) },
                modifier = Modifier.padding(start = 40.dp),
                onClick = { showSnoozePicker = true },
            )
            if (contextMenu.isSnoozed) {
                ListItem(
                    content = { Text(text = stringResource(OmniaR.string.omnia_unsnooze), style = MaterialTheme.typography.bodyLarge) },
                    modifier = Modifier.padding(start = 40.dp),
                    onClick = { onSnoozeChange(null) },
                )
            }
        }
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
        OmniaMenuDivider()
        // Omnia: the chat's own name and photo, shown in omnia only.
        ListItem(
            content = { Text(text = stringResource(OmniaR.string.omnia_chat_rename), style = MaterialTheme.typography.bodyLarge) },
            leadingContent = ListItemContent.Icon(iconSource = IconSource.Vector(CompoundIcons.Edit())),
            onClick = { showRenameDialog = true },
        )
        if (contextMenu.hasOwnName) {
            ListItem(
                content = { Text(text = stringResource(OmniaR.string.omnia_chat_reset_name), style = MaterialTheme.typography.bodyLarge) },
                leadingContent = ListItemContent.Icon(iconSource = IconSource.Vector(CompoundIcons.Close())),
                onClick = { onRenameChat("") },
            )
        }
        ListItem(
            content = { Text(text = stringResource(OmniaR.string.omnia_chat_change_photo), style = MaterialTheme.typography.bodyLarge) },
            leadingContent = ListItemContent.Icon(iconSource = IconSource.Vector(CompoundIcons.Image())),
            onClick = { photoPicker?.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
        )
        if (contextMenu.hasOwnPhoto) {
            ListItem(
                content = { Text(text = stringResource(OmniaR.string.omnia_chat_reset_photo), style = MaterialTheme.typography.bodyLarge) },
                leadingContent = ListItemContent.Icon(iconSource = IconSource.Vector(CompoundIcons.Close())),
                onClick = { onChatPhotoChange(null) },
            )
        }
        // Omnia: merge one person's chats on different networks, like Beeper. A merged chat's picker can also take one out.
        ListItem(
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
