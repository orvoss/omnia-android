/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.home.impl.omnia

import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.omnia.OmniaFolder
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.ImmutableSet
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentSetOf

/** Omnia: chat list folders: the open folder, and the sheets and dialogs for managing folders. */
data class OmniaFoldersState(
    val folders: ImmutableList<OmniaFolder>,
    /** The folder whose chats the chat list shows, if one is open. */
    val openFolder: OmniaFolder?,
    /** The chat being put in a folder, while the folder picker is shown. */
    val picker: Chat?,
    /** The folder whose menu (rename, delete) is shown. */
    val menu: OmniaFolder?,
    val nameDialog: NameDialog?,
    /** Folders hidden from the inbox. */
    val hiddenFolderIds: ImmutableSet<String>,
    /** Which list the bottom bar has selected: the inbox, the archive, the hidden chats... */
    val view: OmniaView,
    val eventSink: (OmniaFoldersEvent) -> Unit,
) {
    val showingArchived get() = view == OmniaView.Archive
    val showingHidden get() = view == OmniaView.Hidden
    val showingReminders get() = view == OmniaView.Reminders

    /** [more] are further chats put in the same folder at once (multi-select); then [name] is null. */
    data class Chat(val roomId: RoomId, val name: String?, val more: List<RoomId> = emptyList()) {
        val all get() = listOf(roomId) + more
    }

    sealed interface NameDialog {
        /** Name a new folder, which [chat] goes into. */
        data class New(val chat: Chat) : NameDialog
        data class Rename(val folder: OmniaFolder) : NameDialog
    }

    companion object {
        val Default = OmniaFoldersState(
            folders = persistentListOf(),
            openFolder = null,
            picker = null,
            menu = null,
            nameDialog = null,
            hiddenFolderIds = persistentSetOf(),
            view = OmniaView.Inbox,
            eventSink = {},
        )
    }
}

sealed interface OmniaFoldersEvent {
    data class Open(val folderId: String) : OmniaFoldersEvent
    data object Close : OmniaFoldersEvent
    data class ToggleExpanded(val folderId: String) : OmniaFoldersEvent
    data class ShowPicker(val chat: OmniaFoldersState.Chat) : OmniaFoldersEvent
    data object HidePicker : OmniaFoldersEvent
    data class AddTo(val folderId: String) : OmniaFoldersEvent
    data class AddRoomsTo(val folderId: String, val roomIds: List<RoomId>) : OmniaFoldersEvent
    data object NewFolder : OmniaFoldersEvent
    data class RemoveFromFolder(val roomId: RoomId) : OmniaFoldersEvent
    data class RemoveRoomsFromFolder(val roomIds: List<RoomId>) : OmniaFoldersEvent
    data class ShowMenu(val folderId: String) : OmniaFoldersEvent
    data object HideMenu : OmniaFoldersEvent
    data class Rename(val folderId: String) : OmniaFoldersEvent
    data class Delete(val folderId: String) : OmniaFoldersEvent
    data class SubmitName(val name: String) : OmniaFoldersEvent
    data object DismissNameDialog : OmniaFoldersEvent
    data class SetFolderHidden(val folderId: String, val isHidden: Boolean) : OmniaFoldersEvent
    data class SetFolderMuted(val folderId: String, val isMuted: Boolean) : OmniaFoldersEvent
    data class SetFolderPinned(val folderId: String, val isPinned: Boolean) : OmniaFoldersEvent

    /** Handled by the room list presenter, which marks rooms read. */
    data class MarkAsRead(val folderId: String) : OmniaFoldersEvent
    data class SetChatHidden(val roomId: RoomId, val isHidden: Boolean) : OmniaFoldersEvent
    data class SetChatsHidden(val roomIds: List<RoomId>, val isHidden: Boolean) : OmniaFoldersEvent

    /** The bottom bar's buttons and the Spaces sheet: the inbox, the archive, the hidden chats... */
    data class ShowView(val view: OmniaView) : OmniaFoldersEvent
}
