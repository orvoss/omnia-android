/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.home.impl.omnia

import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.features.home.impl.model.aRoomListRoomSummary
import io.element.android.libraries.designsystem.components.avatar.Avatar
import io.element.android.libraries.designsystem.components.avatar.AvatarType
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.theme.components.Button
import io.element.android.libraries.designsystem.theme.components.ButtonSize
import io.element.android.libraries.designsystem.theme.components.Checkbox
import io.element.android.libraries.designsystem.theme.components.CircularProgressIndicator
import io.element.android.libraries.designsystem.theme.components.ModalBottomSheet
import io.element.android.libraries.designsystem.theme.components.OutlinedButton
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.omnia.NetworkBadge
import io.element.android.libraries.omnia.OmniaNetwork
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentSetOf
import io.element.android.libraries.omnia.R as OmniaR

/** Omnia: the "Find chats to merge" sheet, shown while [OmniaMergeReviewState.isOpen]. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OmniaMergeReviewSheet(state: OmniaMergeReviewState) {
    if (!state.isOpen) return
    ModalBottomSheet(
        onDismissRequest = { state.eventSink(OmniaMergeReviewEvent.Close) },
        scrollable = false,
    ) {
        OmniaMergeReviewContent(state)
    }
}

@Composable
private fun OmniaMergeReviewContent(state: OmniaMergeReviewState) {
    LazyColumn(contentPadding = PaddingValues(bottom = 16.dp)) {
        item {
            Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                Text(
                    text = stringResource(OmniaR.string.omnia_merge_review_title),
                    style = ElementTheme.typography.fontHeadingSmMedium,
                    color = ElementTheme.colors.textPrimary,
                )
                Text(
                    text = stringResource(OmniaR.string.omnia_merge_review_description),
                    style = ElementTheme.typography.fontBodyMdRegular,
                    color = ElementTheme.colors.textSecondary,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
        when {
            state.isLoading -> item {
                Box(modifier = Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            }
            state.groups.isEmpty() -> item {
                Text(
                    text = stringResource(OmniaR.string.omnia_merge_review_empty),
                    style = ElementTheme.typography.fontBodyLgRegular,
                    color = ElementTheme.colors.textSecondary,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 32.dp),
                )
            }
            else -> items(state.groups, key = { it.key }) { group ->
                MergeGroupCard(group = group, unticked = state.unticked, eventSink = state.eventSink)
            }
        }
    }
}

@Composable
private fun MergeGroupCard(group: OmniaMergeGroup, unticked: Set<RoomId>, eventSink: (OmniaMergeReviewEvent) -> Unit) {
    Column(
        modifier = Modifier
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(ElementTheme.colors.bgSubtleSecondary)
            .padding(vertical = 4.dp),
    ) {
        group.chats.forEach { chat ->
            val roomId = chat.roomIds.first()
            MergeReviewRow(chat = chat, checked = roomId !in unticked, onToggle = { eventSink(OmniaMergeReviewEvent.Toggle(roomId)) })
        }
        val ticked = group.chats.count { it.roomIds.first() !in unticked }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
        ) {
            OutlinedButton(
                text = stringResource(OmniaR.string.omnia_merge_review_skip),
                onClick = { eventSink(OmniaMergeReviewEvent.Skip(group.key)) },
                size = ButtonSize.Small,
            )
            Button(
                text = stringResource(OmniaR.string.omnia_merge_review_merge),
                onClick = { eventSink(OmniaMergeReviewEvent.Merge(group.key)) },
                enabled = ticked >= 2,
                size = ButtonSize.Small,
            )
        }
    }
}

@Composable
private fun MergeReviewRow(chat: OmniaMergeReviewChat, checked: Boolean, onToggle: () -> Unit) {
    val room = chat.room
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onToggle)
            .padding(start = 4.dp, end = 12.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = checked, onCheckedChange = { onToggle() })
        Box {
            Avatar(
                avatarData = room.avatarData,
                avatarType = AvatarType.Room(heroes = room.heroes, isTombstoned = room.isTombstoned),
                forcedAvatarSize = 40.dp,
            )
            chat.networks.firstOrNull()?.let { network ->
                NetworkBadge(
                    network = network,
                    size = 16.dp,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .offset(x = 3.dp, y = 3.dp),
                )
            }
        }
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = room.name.orEmpty(),
                style = ElementTheme.typography.fontBodyLgMedium,
                color = ElementTheme.colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val networks = chat.networks.joinToString(" + ") { it.displayName }
                .ifEmpty { stringResource(OmniaR.string.omnia_merge_review_matrix) }
            val time = chat.latestEventTimestamp?.let {
                DateUtils.getRelativeTimeSpanString(it, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString()
            }
            Text(
                text = listOfNotNull(networks, time).joinToString(" · "),
                style = ElementTheme.typography.fontBodySmRegular,
                color = ElementTheme.colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (chat.networks.size > 1) {
            Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                chat.networks.drop(1).forEach { NetworkBadge(network = it, size = 16.dp, modifier = Modifier.size(16.dp)) }
            }
        }
    }
}

@PreviewsDayNight
@Composable
internal fun OmniaMergeReviewContentPreview() = ElementPreview {
    fun chat(id: String, network: OmniaNetwork) = OmniaMergeReviewChat(
        room = aRoomListRoomSummary(id = id, name = "Alice").copy(network = network),
        roomIds = persistentListOf(RoomId(id)),
        networks = persistentListOf(network),
        latestEventTimestamp = null,
    )
    OmniaMergeReviewContent(
        OmniaMergeReviewState(
            isOpen = true,
            isLoading = false,
            groups = persistentListOf(
                OmniaMergeGroup(key = "a", chats = persistentListOf(chat("!a:server", OmniaNetwork.WhatsApp), chat("!b:server", OmniaNetwork.Signal))),
            ),
            unticked = persistentSetOf(),
            eventSink = {},
        )
    )
}
