/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.home.impl.omnia

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.features.home.impl.model.RoomListRoomSummary
import io.element.android.features.home.impl.model.aRoomListRoomSummary
import io.element.android.libraries.designsystem.components.avatar.Avatar
import io.element.android.libraries.designsystem.components.avatar.AvatarType
import io.element.android.libraries.designsystem.components.list.ListItemContent
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.ListItem
import io.element.android.libraries.designsystem.theme.components.ListSectionHeader
import io.element.android.libraries.designsystem.theme.components.ModalBottomSheet
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.designsystem.theme.components.TextField
import io.element.android.libraries.omnia.NetworkBadge
import io.element.android.libraries.omnia.OmniaNetwork
import kotlinx.collections.immutable.persistentListOf
import io.element.android.libraries.omnia.R as OmniaR

/** Omnia: a sheet listing the chats [OmniaMergeState.chat] can be merged with, suggestions first. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OmniaMergeSheet(state: OmniaMergeState) {
    val chat = state.chat ?: return
    ModalBottomSheet(
        onDismissRequest = { state.eventSink(OmniaMergeEvent.Close) },
        scrollable = false,
    ) {
        OmniaMergeContent(chat = chat, state = state)
    }
}

@Composable
private fun OmniaMergeContent(chat: RoomListRoomSummary, state: OmniaMergeState) {
    LazyColumn {
        item {
            Text(
                text = stringResource(OmniaR.string.omnia_merge_title, chat.name.orEmpty()),
                style = ElementTheme.typography.fontHeadingSmMedium,
                color = ElementTheme.colors.textPrimary,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
            // Kept here, not only in the presenter: a plain string coming back from it each keystroke resets the cursor.
            var query by remember { mutableStateOf(TextFieldValue(state.query)) }
            TextField(
                value = query,
                onValueChange = {
                    query = it
                    state.eventSink(OmniaMergeEvent.UpdateQuery(it.text))
                },
                placeholder = stringResource(OmniaR.string.omnia_merge_search),
                singleLine = true,
                leadingIcon = { Icon(imageVector = CompoundIcons.Search(), contentDescription = null) },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
            )
        }
        if (state.mergedRooms.isNotEmpty()) {
            item { ListSectionHeader(title = stringResource(OmniaR.string.omnia_merge_in_chat), hasDivider = false) }
            items(state.mergedRooms, key = { "merged_${it.roomId.value}" }) { room ->
                MergeCandidateRow(room = room, onClick = { state.eventSink(OmniaMergeEvent.TakeOut(room.roomId)) }, takeOut = true)
            }
        }
        if (state.suggestions.isNotEmpty()) {
            item { ListSectionHeader(title = stringResource(OmniaR.string.omnia_merge_suggested), hasDivider = state.mergedRooms.isNotEmpty()) }
            items(state.suggestions, key = { "suggested_${it.roomId.value}" }) { room ->
                MergeCandidateRow(room = room, onClick = { state.eventSink(OmniaMergeEvent.MergeWith(room.roomId)) })
            }
        }
        if (state.otherChats.isNotEmpty()) {
            item { ListSectionHeader(title = stringResource(OmniaR.string.omnia_merge_all_chats), hasDivider = state.suggestions.isNotEmpty()) }
            items(state.otherChats, key = { it.roomId.value }) { room ->
                MergeCandidateRow(room = room, onClick = { state.eventSink(OmniaMergeEvent.MergeWith(room.roomId)) })
            }
        }
    }
}

@Composable
private fun MergeCandidateRow(room: RoomListRoomSummary, onClick: () -> Unit, takeOut: Boolean = false) {
    ListItem(
        leadingContent = ListItemContent.Custom {
            Box {
                Avatar(
                    avatarData = room.avatarData,
                    avatarType = AvatarType.Room(heroes = room.heroes, isTombstoned = room.isTombstoned),
                    forcedAvatarSize = 36.dp,
                )
                if (room.network != null) {
                    NetworkBadge(
                        network = room.network,
                        size = 16.dp,
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .offset(x = 3.dp, y = 3.dp),
                    )
                }
            }
        },
        supportingContent = room.network?.let { network -> @Composable { Text(network.displayName) } },
        trailingContent = if (takeOut) {
            ListItemContent.Text(stringResource(OmniaR.string.omnia_merge_take_out))
        } else {
            null
        },
        onClick = onClick,
    ) {
        Text(room.name.orEmpty())
    }
}

@PreviewsDayNight
@Composable
internal fun OmniaMergeContentPreview() = ElementPreview {
    val chat = aRoomListRoomSummary(name = "Alice").copy(network = OmniaNetwork.WhatsApp)
    OmniaMergeContent(
        chat = chat,
        state = OmniaMergeState(
            chat = chat,
            query = "",
            suggestions = persistentListOf(aRoomListRoomSummary(id = "!s:server", name = "Alice").copy(network = OmniaNetwork.Signal)),
            otherChats = persistentListOf(aRoomListRoomSummary(id = "!o:server", name = "Bob").copy(network = OmniaNetwork.Telegram)),
            eventSink = {},
        ),
    )
}
