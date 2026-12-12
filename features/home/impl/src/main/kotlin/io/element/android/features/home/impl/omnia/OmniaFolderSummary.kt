/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.home.impl.omnia

import androidx.compose.runtime.Immutable
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.buildAnnotatedString
import io.element.android.features.home.impl.model.LatestEvent
import io.element.android.features.home.impl.model.RoomListRoomSummary
import io.element.android.libraries.matrix.api.room.RoomNotificationMode
import io.element.android.libraries.omnia.OmniaFolder
import io.element.android.libraries.omnia.sortedByPriorityThenLatestMessage
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList

/** Omnia: what the chat list needs to show a folder: its id, chat count, and whether it is expanded in place. */
@Immutable
data class OmniaFolderRow(
    val id: String,
    val chatCount: Int,
    val isExpanded: Boolean = false,
    val chats: ImmutableList<RoomListRoomSummary> = persistentListOf(),
)

/**
 * Omnia: the chat list entry for [folder], holding [chats]: the folder's name, the newest chat's latest message (after
 * the chat's name), and the unread counts of the chats that aren't muted.
 */
internal fun folderSummary(
    folder: OmniaFolder,
    chats: List<RoomListRoomSummary>,
    isExpanded: Boolean = false,
): RoomListRoomSummary {
    val sortedChats = chats.sortedByPriorityThenLatestMessage(
        priority = {
            when {
                it.isFavorite -> 0
                it.isLowPriority -> 2
                else -> 1
            }
        },
        timestamp = { it.latestEventTimestamp },
    )
    val latest = chats.maxBy { it.latestEventTimestamp ?: Long.MIN_VALUE }
    val notMuted = chats.filter { it.userDefinedNotificationMode != RoomNotificationMode.MUTE }
    return latest.copy(
        id = "omnia_folder_${folder.id}",
        name = folder.name,
        canonicalAlias = null,
        numberOfUnreadMessages = notMuted.sumOf { it.numberOfUnreadMessages },
        numberOfUnreadMentions = notMuted.sumOf { it.numberOfUnreadMentions },
        numberOfUnreadNotifications = notMuted.sumOf { it.numberOfUnreadNotifications },
        isMarkedUnread = notMuted.any { it.isMarkedUnread },
        latestEvent = latest.latestEvent.withSender(latest.name),
        // A muted folder shows the muted icon, like a muted chat.
        userDefinedNotificationMode = if (folder.muted) RoomNotificationMode.MUTE else null,
        hasRoomCall = chats.any { it.hasRoomCall },
        isDirect = false,
        isDm = false,
        // A pinned folder sorts with the pinned chats: a circle above the inbox, at the top of other lists.
        isFavorite = folder.pinned,
        isLowPriority = false,
        isTombstoned = false,
        heroes = persistentListOf(),
        isSpace = false,
        dmUserStatus = null,
        network = null,
        mergedRoomIds = persistentListOf(),
        mergedNetworks = chats.flatMap { listOfNotNull(it.network) + it.mergedNetworks }.distinct().toImmutableList(),
        omniaFolder = OmniaFolderRow(
            id = folder.id,
            chatCount = chats.size,
            isExpanded = isExpanded,
            chats = sortedChats.toImmutableList(),
        ),
    )
}

/**
 * Expands any folder marked [OmniaFolderRow.isExpanded] in place: expanded pinned folders (whose circles live in
 * [pinned]) appear at the top of the returned list with their child rows indented below them; expanded folders in
 * [rows] have their child rows inserted immediately beneath their own row.
 */
internal fun flattenExpandedFolders(
    rows: List<RoomListRoomSummary>,
    pinned: List<RoomListRoomSummary>,
): List<RoomListRoomSummary> {
    val expandedPinned = pinned.filter { it.omniaFolder?.isExpanded == true }
    if (expandedPinned.isEmpty() && rows.none { it.omniaFolder?.isExpanded == true }) return rows
    return buildList(rows.size + expandedPinned.size * 4) {
        expandedPinned.forEach { folderRow ->
            val folder = folderRow.omniaFolder ?: return@forEach
            add(folderRow)
            folder.chats.forEach { child ->
                add(child.copy(omniaFolderParentId = folder.id))
            }
        }
        rows.forEach { row ->
            add(row)
            val folder = row.omniaFolder
            if (folder != null && folder.isExpanded) {
                folder.chats.forEach { child ->
                    add(child.copy(omniaFolderParentId = folder.id))
                }
            }
        }
    }
}

private fun LatestEvent.withSender(chatName: String?): LatestEvent {
    val content = content()
    if (chatName == null || content == null) return this
    val prefixed = buildAnnotatedString {
        append(chatName)
        append(": ")
        if (content is AnnotatedString) append(content) else append(content.toString())
    }
    return when (this) {
        is LatestEvent.Synced -> LatestEvent.Synced(prefixed)
        is LatestEvent.Sending -> LatestEvent.Sending(prefixed)
        else -> this
    }
}
