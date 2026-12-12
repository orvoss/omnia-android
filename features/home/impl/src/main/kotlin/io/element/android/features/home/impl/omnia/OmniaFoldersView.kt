/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.home.impl.omnia

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.libraries.designsystem.components.dialogs.TextFieldDialog
import io.element.android.libraries.designsystem.components.list.ListItemContent
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.IconButton
import io.element.android.libraries.designsystem.theme.components.IconSource
import io.element.android.libraries.designsystem.theme.components.ListItem
import io.element.android.libraries.designsystem.theme.components.ListItemStyle
import io.element.android.libraries.designsystem.theme.components.ModalBottomSheet
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.omnia.OmniaFolder
import io.element.android.libraries.ui.strings.CommonStrings
import kotlinx.collections.immutable.persistentListOf
import io.element.android.libraries.omnia.R as OmniaR

/** Omnia: the round folder icon shown instead of an avatar for a folder on the chat list. */
@Composable
fun OmniaFolderAvatar(size: Dp, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .size(size)
            .background(ElementTheme.colors.bgAccentRest, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = CompoundIcons.Folder(),
            contentDescription = null,
            tint = ElementTheme.colors.iconOnSolidPrimary,
            modifier = Modifier.size(size / 2),
        )
    }
}

/** Omnia: shown above the chat list while [folder] is open, with a way back to all chats. */
@Composable
fun OmniaFolderHeader(folder: OmniaFolder, onBack: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = 4.dp, end = 16.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onBack) {
            Icon(imageVector = CompoundIcons.ArrowLeft(), contentDescription = stringResource(OmniaR.string.omnia_folder_back))
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = folder.name,
                style = ElementTheme.typography.fontHeadingSmMedium,
                color = ElementTheme.colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = pluralStringResource(OmniaR.plurals.omnia_folder_chat_count, folder.rooms.size, folder.rooms.size),
                style = ElementTheme.typography.fontBodySmRegular,
                color = ElementTheme.colors.textSecondary,
            )
        }
    }
}

/** Omnia: the folder picker, a folder's menu and the folder name dialog, each shown when [state] asks for it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OmniaFolderSheets(state: OmniaFoldersState) {
    state.picker?.let { chat ->
        ModalBottomSheet(
            onDismissRequest = { state.eventSink(OmniaFoldersEvent.HidePicker) },
            scrollable = false,
        ) {
            OmniaFolderPickerContent(chat = chat, folders = state.folders, eventSink = state.eventSink)
        }
    }
    state.menu?.let { folder ->
        ModalBottomSheet(
            onDismissRequest = { state.eventSink(OmniaFoldersEvent.HideMenu) },
            scrollable = false,
        ) {
            OmniaFolderMenuContent(folder = folder, isHidden = folder.id in state.hiddenFolderIds, eventSink = state.eventSink)
        }
    }
    state.nameDialog?.let { dialog ->
        TextFieldDialog(
            title = stringResource(
                when (dialog) {
                    is OmniaFoldersState.NameDialog.New -> OmniaR.string.omnia_folder_new
                    is OmniaFoldersState.NameDialog.Rename -> OmniaR.string.omnia_folder_rename
                }
            ),
            value = (dialog as? OmniaFoldersState.NameDialog.Rename)?.folder?.name,
            placeholder = stringResource(OmniaR.string.omnia_folder_name),
            validation = { !it.isNullOrBlank() },
            onSubmit = { state.eventSink(OmniaFoldersEvent.SubmitName(it)) },
            onDismissRequest = { state.eventSink(OmniaFoldersEvent.DismissNameDialog) },
        )
    }
}

@Composable
private fun OmniaFolderPickerContent(
    chat: OmniaFoldersState.Chat,
    folders: List<OmniaFolder>,
    eventSink: (OmniaFoldersEvent) -> Unit,
) {
    LazyColumn {
        item {
            Text(
                // Omnia: several chats from multi-select have no single name.
                text = if (chat.more.isEmpty()) {
                    stringResource(OmniaR.string.omnia_folder_pick_title, chat.name.orEmpty())
                } else {
                    stringResource(OmniaR.string.omnia_folder_pick_title_many, chat.all.size)
                },
                style = ElementTheme.typography.fontHeadingSmMedium,
                color = ElementTheme.colors.textPrimary,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
        }
        items(folders, key = { it.id }) { folder ->
            ListItem(
                leadingContent = ListItemContent.Custom { OmniaFolderAvatar(size = 36.dp) },
                supportingContent = { Text(pluralStringResource(OmniaR.plurals.omnia_folder_chat_count, folder.rooms.size, folder.rooms.size)) },
                onClick = { eventSink(OmniaFoldersEvent.AddTo(folder.id)) },
            ) {
                Text(folder.name)
            }
        }
        item {
            ListItem(
                leadingContent = ListItemContent.Icon(IconSource.Vector(CompoundIcons.Plus())),
                style = ListItemStyle.Primary,
                onClick = { eventSink(OmniaFoldersEvent.NewFolder) },
            ) {
                Text(stringResource(OmniaR.string.omnia_folder_new))
            }
        }
    }
}

@Composable
private fun OmniaFolderMenuContent(folder: OmniaFolder, isHidden: Boolean, eventSink: (OmniaFoldersEvent) -> Unit) {
    Column {
        ListItem {
            Text(text = folder.name, style = ElementTheme.typography.fontBodyLgMedium)
        }
        ListItem(
            leadingContent = ListItemContent.Icon(IconSource.Vector(CompoundIcons.MarkAsRead())),
            onClick = { eventSink(OmniaFoldersEvent.MarkAsRead(folder.id)) },
        ) {
            Text(stringResource(CommonStrings.action_mark_as_read))
        }
        ListItem(
            leadingContent = ListItemContent.Icon(IconSource.Vector(if (folder.pinned) CompoundIcons.Unpin() else CompoundIcons.Pin())),
            onClick = { eventSink(OmniaFoldersEvent.SetFolderPinned(folder.id, !folder.pinned)) },
        ) {
            Text(stringResource(if (folder.pinned) OmniaR.string.omnia_folder_unpin else OmniaR.string.omnia_folder_pin))
        }
        ListItem(
            leadingContent = ListItemContent.Icon(IconSource.Vector(CompoundIcons.Edit())),
            onClick = { eventSink(OmniaFoldersEvent.Rename(folder.id)) },
        ) {
            Text(stringResource(OmniaR.string.omnia_folder_rename))
        }
        ListItem(
            leadingContent = ListItemContent.Icon(
                IconSource.Vector(if (folder.muted) CompoundIcons.Notifications() else CompoundIcons.NotificationsOff())
            ),
            onClick = { eventSink(OmniaFoldersEvent.SetFolderMuted(folder.id, !folder.muted)) },
        ) {
            Text(stringResource(if (folder.muted) OmniaR.string.omnia_folder_unmute else OmniaR.string.omnia_folder_mute))
        }
        ListItem(
            leadingContent = ListItemContent.Icon(IconSource.Vector(if (isHidden) CompoundIcons.VisibilityOn() else CompoundIcons.VisibilityOff())),
            onClick = { eventSink(OmniaFoldersEvent.SetFolderHidden(folder.id, !isHidden)) },
        ) {
            Text(stringResource(if (isHidden) OmniaR.string.omnia_folder_unhide else OmniaR.string.omnia_folder_hide))
        }
        ListItem(
            leadingContent = ListItemContent.Icon(IconSource.Vector(CompoundIcons.Delete())),
            supportingContent = { Text(stringResource(OmniaR.string.omnia_folder_delete_hint)) },
            style = ListItemStyle.Destructive,
            onClick = { eventSink(OmniaFoldersEvent.Delete(folder.id)) },
        ) {
            Text(stringResource(OmniaR.string.omnia_folder_delete))
        }
    }
}

private val previewFolder = OmniaFolder(id = "work", name = "Work", rooms = listOf(RoomId("!a:server"), RoomId("!b:server")))

@PreviewsDayNight
@Composable
internal fun OmniaFolderHeaderPreview() = ElementPreview {
    OmniaFolderHeader(folder = previewFolder, onBack = {})
}

@PreviewsDayNight
@Composable
internal fun OmniaFolderPickerContentPreview() = ElementPreview {
    OmniaFolderPickerContent(
        chat = OmniaFoldersState.Chat(RoomId("!c:server"), "Alice"),
        folders = persistentListOf(previewFolder),
        eventSink = {},
    )
}

@PreviewsDayNight
@Composable
internal fun OmniaFolderMenuContentPreview() = ElementPreview {
    OmniaFolderMenuContent(folder = previewFolder, isHidden = false, eventSink = {})
}
