/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.messages.impl.omnia

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.libraries.designsystem.theme.components.HorizontalDivider
import io.element.android.libraries.designsystem.theme.components.Surface
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.matrix.api.core.MatrixPatterns
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.room.CurrentUserMembership
import io.element.android.libraries.matrix.api.roomlist.RoomSummary
import io.element.android.libraries.omnia.NetworkBadge
import io.element.android.libraries.omnia.OmniaContactBook
import io.element.android.libraries.omnia.OmniaDisplayNames
import io.element.android.libraries.omnia.OmniaFolder
import io.element.android.libraries.omnia.OmniaHiddenIndex
import io.element.android.libraries.omnia.OmniaHiddenItems
import io.element.android.libraries.omnia.OmniaNetwork
import io.element.android.libraries.omnia.OmniaPersonCandidate
import io.element.android.libraries.omnia.OmniaRoomFacts
import io.element.android.libraries.omnia.combinedByMergedChats
import io.element.android.libraries.omnia.mergeKeys
import io.element.android.libraries.omnia.omniaPeopleGroups
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn

/** One tab in the chat header's per-person network switcher bar (matching `omnia-windows`'s `NetworkTabs`). */
@Immutable
data class OmniaPersonChatTab(
    val roomId: RoomId,
    val label: String,
    val networks: ImmutableList<OmniaNetwork>,
    val isCurrent: Boolean,
)

private data class PersonChatEntry(
    val roomId: RoomId,
    val roomIds: List<RoomId>,
    val name: String?,
    val heroIds: List<String>,
    val networks: List<OmniaNetwork>,
    val latestTimestamp: Long?,
)

/**
 * [omniaPersonChatTabs] for [openRoomId] as the room list, contacts, merged chats and the rest change, worked out on
 * [dispatcher] and passed on only when the tabs themselves changed: the room list updates on every sync of any chat, and
 * the open chat's screen shouldn't recompose for that.
 */
internal fun omniaPersonChatTabsFlow(
    openRoomId: RoomId,
    summaries: Flow<List<RoomSummary>>,
    mergedChats: Flow<List<List<RoomId>>>,
    contacts: Flow<OmniaContactBook>,
    roomIndex: Flow<Map<RoomId, OmniaRoomFacts>>,
    hidden: Flow<OmniaHiddenItems>,
    folders: Flow<List<OmniaFolder>>,
    dispatcher: CoroutineDispatcher,
): Flow<ImmutableList<OmniaPersonChatTab>> = combine(
    combine(summaries, mergedChats, contacts) { rooms, merged, book -> Triple(rooms, merged, book) },
    combine(roomIndex, hidden, folders) { index, hiddenItems, folderList -> Triple(index, hiddenItems, folderList) },
) { (rooms, merged, book), (index, hiddenItems, folderList) ->
    omniaPersonChatTabs(
        openRoomId = openRoomId,
        summaries = rooms,
        mergedChats = merged,
        contacts = book,
        roomIndex = index,
        hidden = hiddenItems,
        folders = folderList,
    )
}
    .flowOn(dispatcher)
    .distinctUntilChanged()

/**
 * Computes the per-person network switcher tabs for [openRoomId]: when the open 1-on-1 chat belongs to a person
 * with two or more chats (across networks, with merged chats counted as one tab), returns a tab per chat; otherwise
 * returns an empty list.
 */
internal fun omniaPersonChatTabs(
    openRoomId: RoomId,
    summaries: List<RoomSummary>,
    mergedChats: List<List<RoomId>>,
    contacts: OmniaContactBook,
    roomIndex: Map<RoomId, OmniaRoomFacts>,
    hidden: OmniaHiddenItems = OmniaHiddenItems(),
    folders: List<OmniaFolder> = emptyList(),
): ImmutableList<OmniaPersonChatTab> {
    val hiddenIndex = OmniaHiddenIndex(hidden, folders)
    val dms = summaries.mapNotNull { summary ->
        val info = summary.info
        if (info.isSpace || info.currentUserMembership != CurrentUserMembership.JOINED) return@mapNotNull null
        if (info.heroes.isNotEmpty() && info.heroes.all { OmniaNetwork.isBridgeBot(it.userId) }) return@mapNotNull null
        val network = roomIndex[summary.roomId]?.network
            ?: OmniaNetwork.ofRoom(info.creators, info.heroes.map { it.userId })
        val isOneToOne = info.isDm || info.isDirect || info.activeMembersCount <= 2L ||
            (info.activeMembersCount <= 3L && info.heroes.any { OmniaNetwork.isBridgeBot(it.userId) })
        if (!isOneToOne) return@mapNotNull null
        PersonChatEntry(
            roomId = summary.roomId,
            roomIds = listOf(summary.roomId),
            name = OmniaDisplayNames.clean(info.name),
            heroIds = info.heroes.map { it.userId.value },
            networks = listOfNotNull(network),
            latestTimestamp = summary.latestEventTimestamp,
        )
    }.combinedByMergedChats(mergedChats, { it.roomId }) { main, all ->
        val newest = all.maxBy { it.latestTimestamp ?: Long.MIN_VALUE }
        main.copy(
            roomIds = all.map { it.roomId }.distinct(),
            heroIds = all.flatMap { it.heroIds }.distinct(),
            networks = all.flatMap { it.networks }.distinct(),
            latestTimestamp = newest.latestTimestamp,
        )
    }.filterNot { hiddenIndex.isHidden(it.roomIds) }

    if (dms.none { openRoomId in it.roomIds }) return persistentListOf()

    val candidates = dms.map { OmniaPersonCandidate(it.roomIds, it.name, it.heroIds) }
    val group = omniaPeopleGroups(candidates, contacts)
        .firstOrNull { indices -> indices.any { openRoomId in dms[it].roomIds } }
        ?: return persistentListOf()

    val newestFirst = group.map { dms[it] }.sortedByDescending { it.latestTimestamp ?: Long.MIN_VALUE }
    val contact = contacts.contactOf(newestFirst.flatMap { it.roomIds })
    val covered = HashSet<String>()
    val kept = newestFirst.filter { chat ->
        val phone = mergeKeys(chat.name, chat.heroIds).firstOrNull { it.startsWith("phone:") }.orEmpty()
        val accountId = if (phone.isNotEmpty()) {
            phone
        } else {
            chat.heroIds.firstOrNull { rawId ->
                if (!MatrixPatterns.isUserId(rawId)) return@firstOrNull false
                val userId = UserId(rawId)
                val net = OmniaNetwork.ofUser(userId)
                net != null && net != OmniaNetwork.GoogleMessages && !OmniaNetwork.isBridgeBot(userId)
            }.orEmpty()
        }
        val slots = chat.networks.ifEmpty { listOf(null) }.map { "${it?.name}|$accountId" }
        val inContact = contact != null && chat.roomIds.any { it in contact.rooms }
        val isOpen = openRoomId in chat.roomIds
        ((slots - covered).isNotEmpty() || inContact || isOpen).also { covered += slots }
    }
    if (kept.size < 2) return persistentListOf()

    return kept.map { chat ->
        val label = chat.networks.joinToString(" + ") { it.displayName }
            .ifEmpty { chat.name.orEmpty().ifEmpty { chat.roomId.value } }
        OmniaPersonChatTab(
            roomId = chat.roomId,
            label = label,
            networks = chat.networks.toImmutableList(),
            isCurrent = openRoomId in chat.roomIds,
        )
    }.toImmutableList()
}

/**
 * A compact bar under the chat header with one tab per network/chat for a person with two or more chats.
 * Tapping another tab switches directly to that chat in place.
 */
@Composable
internal fun OmniaPersonNetworkTabs(
    tabs: ImmutableList<OmniaPersonChatTab>,
    onSelectRoom: (RoomId) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (tabs.size < 2) return
    Surface(
        color = ElementTheme.colors.bgCanvasDefault,
        modifier = modifier.fillMaxWidth(),
    ) {
        androidx.compose.foundation.layout.Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                tabs.forEach { tab ->
                    val shape = RoundedCornerShape(16.dp)
                    val containerColor = if (tab.isCurrent) {
                        ElementTheme.colors.bgAccentRest.copy(alpha = 0.14f)
                    } else {
                        ElementTheme.colors.bgSubtleSecondary
                    }
                    val borderColor = if (tab.isCurrent) {
                        ElementTheme.colors.bgAccentRest
                    } else {
                        ElementTheme.colors.borderInteractiveSecondary.copy(alpha = 0.5f)
                    }
                    val textColor = if (tab.isCurrent) {
                        ElementTheme.colors.textActionAccent
                    } else {
                        ElementTheme.colors.textPrimary
                    }
                    Surface(
                        shape = shape,
                        color = containerColor,
                        border = BorderStroke(1.dp, borderColor),
                        modifier = Modifier
                            .clip(shape)
                            .semantics { selected = tab.isCurrent }
                            .clickable(enabled = !tab.isCurrent, role = Role.Tab) { onSelectRoom(tab.roomId) },
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            tab.networks.firstOrNull()?.let { network ->
                                NetworkBadge(network = network, size = 16.dp)
                            }
                            Text(
                                text = tab.label,
                                style = if (tab.isCurrent) ElementTheme.typography.fontBodySmMedium else ElementTheme.typography.fontBodySmRegular,
                                color = textColor,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
            HorizontalDivider(thickness = 0.5.dp, color = ElementTheme.colors.borderDisabled.copy(alpha = 0.5f))
        }
    }
}
