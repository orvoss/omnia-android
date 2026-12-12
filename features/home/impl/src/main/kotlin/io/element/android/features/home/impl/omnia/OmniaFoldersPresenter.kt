/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.home.impl.omnia

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import dev.zacsweers.metro.Inject
import io.element.android.libraries.architecture.Presenter
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.notificationsettings.NotificationSettingsService
import io.element.android.libraries.omnia.OmniaFolders
import io.element.android.libraries.omnia.OmniaHidden
import io.element.android.libraries.omnia.OmniaMergedChats
import kotlinx.collections.immutable.toImmutableList
import kotlinx.collections.immutable.toImmutableSet
import kotlinx.coroutines.launch
import timber.log.Timber

/** Omnia: opens folders on the chat list, and makes, fills, renames and deletes them. */
@Inject
class OmniaFoldersPresenter(
    private val folders: OmniaFolders,
    private val filter: OmniaRoomListFilter,
    private val mergedChats: OmniaMergedChats,
    private val hidden: OmniaHidden,
    private val notificationSettingsService: NotificationSettingsService,
) : Presenter<OmniaFoldersState> {
    @Composable
    override fun present(): OmniaFoldersState {
        val coroutineScope = rememberCoroutineScope()
        val allFolders by folders.folders.collectAsState()
        val openFolderId by filter.openFolder.collectAsState()
        val hiddenItems by hidden.hidden.collectAsState()
        val view by filter.view.collectAsState()
        var picker by remember { mutableStateOf<OmniaFoldersState.Chat?>(null) }
        var menuFolderId by remember { mutableStateOf<String?>(null) }
        var nameDialog by remember { mutableStateOf<OmniaFoldersState.NameDialog?>(null) }

        fun change(action: suspend () -> Result<Unit>) {
            coroutineScope.launch { action().onFailure { Timber.e(it, "Could not change Omnia folders") } }
        }

        // A merged chat is in a folder by its main room; take all its rooms out, in case another client used another.
        fun roomsOf(roomId: RoomId) = mergedChats.roomsMergedWith(roomId).ifEmpty { listOf(roomId) }

        // A muted folder mutes its chats with Matrix's per-room mute, so the server sends no push for them.
        fun setMuted(roomIds: List<RoomId>, muted: Boolean) {
            coroutineScope.launch {
                roomIds.flatMap { roomsOf(it) }.distinct().forEach { roomId ->
                    val result = if (muted) {
                        notificationSettingsService.muteRoom(roomId)
                    } else {
                        notificationSettingsService.restoreDefaultRoomNotificationMode(roomId)
                    }
                    result.onFailure { Timber.e(it, "Could not change notifications for $roomId") }
                }
            }
        }

        fun wasInMutedFolder(roomId: RoomId) = OmniaFolders.folderOf(allFolders, roomsOf(roomId))?.muted == true

        fun addRoomsToFolder(folderId: String, roomIds: List<RoomId>) {
            if (roomIds.isEmpty()) return
            val muted = allFolders.firstOrNull { it.id == folderId }?.muted == true
            if (muted) {
                setMuted(roomIds, true)
            } else {
                // Only unmute chats that were actually in a muted folder, not individually muted ones.
                val fromMutedFolder = roomIds.filter { wasInMutedFolder(it) }
                if (fromMutedFolder.isNotEmpty()) setMuted(fromMutedFolder, false)
            }
            val otherMergedRooms = roomIds.flatMap(::roomsOf) - roomIds.toSet()
            change { folders.add(folderId, roomIds, alsoRemove = otherMergedRooms) }
        }

        fun removeRoomsFromFolder(roomIds: List<RoomId>) {
            if (roomIds.isEmpty()) return
            val fromMutedFolder = roomIds.filter { wasInMutedFolder(it) }
            if (fromMutedFolder.isNotEmpty()) setMuted(fromMutedFolder, false)
            change { folders.remove(roomIds.flatMap(::roomsOf).distinct()) }
        }

        fun handleEvent(event: OmniaFoldersEvent) {
            when (event) {
                is OmniaFoldersEvent.Open -> filter.openFolder(event.folderId)
                OmniaFoldersEvent.Close -> filter.openFolder(null)
                is OmniaFoldersEvent.ToggleExpanded -> filter.toggleFolderExpanded(event.folderId)
                is OmniaFoldersEvent.ShowPicker -> {
                    picker = event.chat
                    // Another Omnia client may have changed the folders.
                    coroutineScope.launch { folders.refresh() }
                }
                OmniaFoldersEvent.HidePicker -> picker = null
                is OmniaFoldersEvent.AddTo -> {
                    val chat = picker ?: return
                    picker = null
                    addRoomsToFolder(event.folderId, chat.all)
                }
                is OmniaFoldersEvent.AddRoomsTo -> addRoomsToFolder(event.folderId, event.roomIds)
                OmniaFoldersEvent.NewFolder -> {
                    val chat = picker ?: return
                    picker = null
                    nameDialog = OmniaFoldersState.NameDialog.New(chat)
                }
                is OmniaFoldersEvent.RemoveFromFolder -> removeRoomsFromFolder(listOf(event.roomId))
                is OmniaFoldersEvent.RemoveRoomsFromFolder -> removeRoomsFromFolder(event.roomIds)
                is OmniaFoldersEvent.ShowMenu -> menuFolderId = event.folderId
                OmniaFoldersEvent.HideMenu -> menuFolderId = null
                is OmniaFoldersEvent.Rename -> {
                    menuFolderId = null
                    val folder = allFolders.firstOrNull { it.id == event.folderId } ?: return
                    nameDialog = OmniaFoldersState.NameDialog.Rename(folder)
                }
                is OmniaFoldersEvent.Delete -> {
                    menuFolderId = null
                    if (openFolderId == event.folderId) filter.openFolder(null)
                    filter.setFolderExpanded(event.folderId, false)
                    allFolders.firstOrNull { it.id == event.folderId }?.takeIf { it.muted }?.let { setMuted(it.rooms, false) }
                    change { folders.delete(event.folderId) }
                    if (event.folderId in hiddenItems.folders) {
                        change { hidden.setFolderHidden(event.folderId, false) }
                    }
                }
                is OmniaFoldersEvent.SubmitName -> {
                    val name = event.name.trim()
                    if (name.isEmpty()) {
                        nameDialog = null
                        return
                    }
                    when (val dialog = nameDialog) {
                        is OmniaFoldersState.NameDialog.New -> {
                            val fromMutedFolder = dialog.chat.all.filter { wasInMutedFolder(it) }
                            if (fromMutedFolder.isNotEmpty()) setMuted(fromMutedFolder, false)
                            val otherMergedRooms = dialog.chat.all.flatMap(::roomsOf) - dialog.chat.all.toSet()
                            change { folders.create(name, dialog.chat.all, alsoRemove = otherMergedRooms) }
                        }
                        is OmniaFoldersState.NameDialog.Rename -> change { folders.rename(dialog.folder.id, name) }
                        null -> Unit
                    }
                    nameDialog = null
                }
                OmniaFoldersEvent.DismissNameDialog -> nameDialog = null
                is OmniaFoldersEvent.SetFolderHidden -> {
                    menuFolderId = null
                    if (event.isHidden && openFolderId == event.folderId && view != OmniaView.Hidden) filter.openFolder(null)
                    if (event.isHidden && view != OmniaView.Hidden) filter.setFolderExpanded(event.folderId, false)
                    change { hidden.setFolderHidden(event.folderId, event.isHidden) }
                }
                is OmniaFoldersEvent.SetChatHidden -> change { hidden.setRoomsHidden(roomsOf(event.roomId), event.isHidden) }
                is OmniaFoldersEvent.SetChatsHidden -> change { hidden.setRoomsHidden(event.roomIds.flatMap(::roomsOf).distinct(), event.isHidden) }
                is OmniaFoldersEvent.SetFolderMuted -> {
                    menuFolderId = null
                    allFolders.firstOrNull { it.id == event.folderId }?.let { setMuted(it.rooms, event.isMuted) }
                    change { folders.setMuted(event.folderId, event.isMuted) }
                }
                is OmniaFoldersEvent.SetFolderPinned -> {
                    menuFolderId = null
                    change { folders.setPinned(event.folderId, event.isPinned) }
                }
                // Marking read is done by RoomListPresenter, which wraps this event sink.
                is OmniaFoldersEvent.MarkAsRead -> menuFolderId = null
                is OmniaFoldersEvent.ShowView -> filter.showView(event.view)
            }
        }

        return OmniaFoldersState(
            folders = allFolders.toImmutableList(),
            openFolder = openFolderId?.let { id -> allFolders.firstOrNull { it.id == id } },
            picker = picker,
            menu = menuFolderId?.let { id -> allFolders.firstOrNull { it.id == id } },
            nameDialog = nameDialog,
            hiddenFolderIds = hiddenItems.folders.toImmutableSet(),
            view = view,
            eventSink = ::handleEvent,
        )
    }
}
