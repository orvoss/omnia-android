/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import io.element.android.libraries.matrix.api.core.RoomId

/**
 * [OmniaHidden.isHidden] for many chats against the same [hidden] and [folders]: the folders are indexed once, so each
 * check is a few look-ups instead of a scan of every folder. Gives the same answers as [OmniaHidden.isHidden].
 */
class OmniaHiddenIndex(private val hidden: OmniaHiddenItems, private val folders: List<OmniaFolder>) {
    // The first folder (in list order) holding each room, like OmniaFolders.folderOf.
    private val firstFolderIndex: Map<RoomId, Int> = HashMap<RoomId, Int>().also { map ->
        folders.forEachIndexed { index, folder -> folder.rooms.forEach { map.putIfAbsent(it, index) } }
    }

    fun isHidden(roomIds: Collection<RoomId>): Boolean {
        var folderIndex = Int.MAX_VALUE
        for (id in roomIds) {
            if (id in hidden.rooms) return true
            firstFolderIndex[id]?.let { if (it < folderIndex) folderIndex = it }
        }
        return folderIndex != Int.MAX_VALUE && folders[folderIndex].id in hidden.folders
    }
}
