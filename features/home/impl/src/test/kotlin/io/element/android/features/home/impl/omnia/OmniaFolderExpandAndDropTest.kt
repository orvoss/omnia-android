/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.home.impl.omnia

import com.google.common.truth.Truth.assertThat
import io.element.android.features.home.impl.model.RoomSummaryDisplayType
import io.element.android.features.home.impl.model.aRoomListRoomSummary
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.omnia.OmniaFolder
import org.junit.Test

class OmniaFolderExpandAndDropTest {
    private fun chat(
        id: String,
        name: String = id,
        time: Long = 10L,
        favorite: Boolean = false,
        parentFolderId: String? = null,
        displayType: RoomSummaryDisplayType = RoomSummaryDisplayType.ROOM,
    ) = aRoomListRoomSummary(id = id, name = name).copy(
        latestEventTimestamp = time,
        isFavorite = favorite,
        omniaFolderParentId = parentFolderId,
        displayType = displayType,
    )

    @Test
    fun `flattenExpandedFolders inserts expanded folder children directly beneath folder row`() {
        val f1 = OmniaFolder(id = "work", name = "Work", rooms = listOf(RoomId("!a:s"), RoomId("!b:s")))
        val childOld = chat("!a:s", "Alpha", time = 100)
        val childNew = chat("!b:s", "Beta", time = 200)
        val folderRow = folderSummary(f1, listOf(childOld, childNew), isExpanded = true)
        val other = chat("!c:s", "Other", time = 50)

        val flattened = flattenExpandedFolders(rows = listOf(folderRow, other), pinned = emptyList())

        assertThat(flattened.map { it.id }).containsExactly("omnia_folder_work", "!b:s", "!a:s", "!c:s").inOrder()
        assertThat(flattened[1].omniaFolderParentId).isEqualTo("work")
        assertThat(flattened[2].omniaFolderParentId).isEqualTo("work")
        assertThat(flattened[3].omniaFolderParentId).isNull()
    }

    @Test
    fun `flattenExpandedFolders prepends expanded pinned folder and its children above rest`() {
        val pinnedFolder = OmniaFolder(id = "vip", name = "VIP", rooms = listOf(RoomId("!a:s")), pinned = true)
        val folderRow = folderSummary(pinnedFolder, listOf(chat("!a:s", "Alice", time = 100)), isExpanded = true)
        val regular = chat("!r:s", "Regular", time = 50)

        val flattened = flattenExpandedFolders(rows = listOf(regular), pinned = listOf(folderRow))

        assertThat(flattened.map { it.id }).containsExactly("omnia_folder_vip", "!a:s", "!r:s").inOrder()
        assertThat(flattened[1].omniaFolderParentId).isEqualTo("vip")
    }

    @Test
    fun `omniaDropAction adds chats to folder, pins top-level unpinned chats, and removes folder children on list`() {
        val topUnpinned = chat("!top:s")
        val topPinned = chat("!pin:s", favorite = true)
        val inWork = chat("!inw:s", parentFolderId = "work")
        val invite = chat("!inv:s", displayType = RoomSummaryDisplayType.INVITE)
        val folderRow = folderSummary(OmniaFolder("work", "Work", listOf(RoomId("!inw:s"))), listOf(inWork))

        // Drop onto another folder moves both top-level and other-folder chats, skipping invites & folders.
        assertThat(omniaDropAction(listOf(topUnpinned, inWork, invite, folderRow), OmniaDropTarget.Folder("other")))
            .isEqualTo(OmniaDropAction.AddToFolder("other", listOf(RoomId("!top:s"), RoomId("!inw:s"))))

        // Dropping a chat already in "work" onto "work" is a no-op.
        assertThat(omniaDropAction(listOf(inWork), OmniaDropTarget.Folder("work"))).isNull()

        // Drop onto Pinned pins only top-level unpinned chats (ignores already pinned & folder children).
        assertThat(omniaDropAction(listOf(topUnpinned, topPinned, inWork), OmniaDropTarget.Pinned))
            .isEqualTo(OmniaDropAction.Pin(listOf(RoomId("!top:s"))))
        assertThat(omniaDropAction(listOf(inWork), OmniaDropTarget.Pinned)).isNull()

        // Drop onto List removes only chats currently inside a folder.
        assertThat(omniaDropAction(listOf(topUnpinned, inWork), OmniaDropTarget.List))
            .isEqualTo(OmniaDropAction.RemoveFromFolder(listOf(RoomId("!inw:s"))))
        assertThat(omniaDropAction(listOf(topUnpinned), OmniaDropTarget.List)).isNull()
    }

    @Test
    fun `omniaDragItems carries all selected chats when dragging a selected row, else just the row`() {
        val a = chat("!a:s")
        val b = chat("!b:s")
        val c = chat("!c:s")
        val listed = listOf(a, b, c)
        val selected = setOf(RoomId("!a:s"), RoomId("!b:s"))

        assertThat(omniaDragItems(a, selected, listed).map { it.roomId }).containsExactly(RoomId("!a:s"), RoomId("!b:s")).inOrder()
        assertThat(omniaDragItems(c, selected, listed).map { it.roomId }).containsExactly(RoomId("!c:s"))
    }
}
