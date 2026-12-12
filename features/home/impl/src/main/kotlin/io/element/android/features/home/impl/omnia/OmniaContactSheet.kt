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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.features.home.impl.model.RoomListRoomSummary
import io.element.android.features.home.impl.model.aRoomListRoomSummary
import io.element.android.libraries.designsystem.components.avatar.Avatar
import io.element.android.libraries.designsystem.components.avatar.AvatarType
import io.element.android.libraries.designsystem.components.dialogs.TextFieldDialog
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.theme.components.DropdownMenu
import io.element.android.libraries.designsystem.theme.components.DropdownMenuItem
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.IconButton
import io.element.android.libraries.designsystem.theme.components.ModalBottomSheet
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.designsystem.theme.components.TextField
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.omnia.NetworkBadge
import io.element.android.libraries.omnia.OmniaNetwork
import kotlinx.collections.immutable.persistentListOf
import io.element.android.libraries.omnia.R as OmniaR

/** Omnia: the contact card of a person in the People list, shown while [OmniaContactState.person] is set. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OmniaContactSheet(state: OmniaContactState, onOpenRoom: (RoomId) -> Unit) {
    val person = state.person ?: return
    ModalBottomSheet(
        onDismissRequest = { state.eventSink(OmniaContactEvent.Close) },
        scrollable = false,
    ) {
        if (state.isAdding) {
            OmniaContactAddPicker(state)
        } else {
            OmniaContactContent(
                person = person,
                eventSink = state.eventSink,
                onOpenRoom = { roomId ->
                    state.eventSink(OmniaContactEvent.Close)
                    onOpenRoom(roomId)
                },
            )
        }
    }
}

@Composable
private fun OmniaContactContent(person: RoomListRoomSummary, eventSink: (OmniaContactEvent) -> Unit, onOpenRoom: (RoomId) -> Unit) {
    val details = person.omniaPerson ?: return
    var renaming by remember { mutableStateOf(false) }
    if (renaming) {
        TextFieldDialog(
            title = stringResource(OmniaR.string.omnia_contact_rename_title),
            content = stringResource(OmniaR.string.omnia_contact_rename_hint),
            value = details.contactName ?: person.name,
            placeholder = stringResource(OmniaR.string.omnia_chat_name),
            onSubmit = {
                renaming = false
                eventSink(OmniaContactEvent.Rename(it))
            },
            onDismissRequest = { renaming = false },
        )
    }
    LazyColumn(contentPadding = PaddingValues(bottom = 16.dp)) {
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Avatar(
                    avatarData = person.avatarData,
                    avatarType = AvatarType.Room(heroes = person.heroes, isTombstoned = person.isTombstoned),
                    forcedAvatarSize = 88.dp,
                )
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = person.name.orEmpty(),
                    style = ElementTheme.typography.fontHeadingMdBold,
                    color = ElementTheme.colors.textPrimary,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                details.phone?.let { phone ->
                    Text(
                        text = phone,
                        style = ElementTheme.typography.fontBodyMdRegular,
                        color = ElementTheme.colors.textSecondary,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
                Spacer(modifier = Modifier.height(16.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                    ContactAction(
                        icon = { Icon(imageVector = CompoundIcons.ChatSolid(), contentDescription = null) },
                        label = stringResource(OmniaR.string.omnia_contact_message),
                        onClick = { onOpenRoom(details.chats.first().roomId) },
                    )
                    ContactAction(
                        icon = { Icon(imageVector = CompoundIcons.Edit(), contentDescription = null) },
                        label = stringResource(OmniaR.string.omnia_contact_rename),
                        onClick = { renaming = true },
                    )
                    if (details.canMerge) {
                        ContactAction(
                            icon = { Icon(imageVector = CompoundIcons.CollapseAll(), contentDescription = null) },
                            label = stringResource(OmniaR.string.omnia_people_merge),
                            onClick = { eventSink(OmniaContactEvent.Merge) },
                        )
                    }
                }
            }
        }
        item {
            Text(
                text = stringResource(OmniaR.string.omnia_contact_chats),
                style = ElementTheme.typography.fontBodyMdMedium,
                color = ElementTheme.colors.textSecondary,
                modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 4.dp),
            )
        }
        item {
            Column(
                modifier = Modifier
                    .padding(horizontal = 16.dp)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(ElementTheme.colors.bgSubtleSecondary),
            ) {
                details.chats.forEach { chat ->
                    ContactChatRow(
                        chat = chat,
                        canSeparate = details.chats.size > 1,
                        onClick = { onOpenRoom(chat.roomId) },
                        onSeparate = { eventSink(OmniaContactEvent.NotThisPerson(chat.roomId)) },
                    )
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { eventSink(OmniaContactEvent.SetAdding(true)) }
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(imageVector = CompoundIcons.Plus(), contentDescription = null, tint = ElementTheme.colors.iconAccentPrimary)
                    Spacer(modifier = Modifier.width(16.dp))
                    Text(
                        text = stringResource(OmniaR.string.omnia_contact_add_chat),
                        style = ElementTheme.typography.fontBodyLgRegular,
                        color = ElementTheme.colors.textActionAccent,
                    )
                }
            }
        }
        item {
            Text(
                text = stringResource(OmniaR.string.omnia_contact_footer),
                style = ElementTheme.typography.fontBodySmRegular,
                color = ElementTheme.colors.textSecondary,
                modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 8.dp),
            )
        }
    }
}

@Composable
private fun ContactAction(icon: @Composable () -> Unit, label: String, onClick: () -> Unit) {
    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(CircleShape)
                .background(ElementTheme.colors.bgSubtleSecondary),
            contentAlignment = Alignment.Center,
        ) {
            icon()
        }
        Text(
            text = label,
            style = ElementTheme.typography.fontBodySmMedium,
            color = ElementTheme.colors.textPrimary,
            modifier = Modifier.padding(top = 4.dp),
        )
    }
}

@Composable
private fun ContactChatRow(chat: OmniaPersonChat, canSeparate: Boolean, onClick: () -> Unit, onSeparate: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(start = 16.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(modifier = Modifier.size(32.dp), contentAlignment = Alignment.Center) {
            chat.networks.firstOrNull()?.let { NetworkBadge(network = it, size = 32.dp) }
                ?: Icon(imageVector = CompoundIcons.Chat(), contentDescription = null, tint = ElementTheme.colors.iconSecondary)
        }
        Spacer(modifier = Modifier.width(16.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = chat.networks.joinToString(" + ") { it.displayName }.ifEmpty { stringResource(OmniaR.string.omnia_merge_review_matrix) },
                style = ElementTheme.typography.fontBodyLgMedium,
                color = ElementTheme.colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val time = chat.latestEventTimestamp?.let {
                DateUtils.getRelativeTimeSpanString(it, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString()
            }
            Text(
                text = listOfNotNull(chat.phone ?: chat.name, time).joinToString(" · "),
                style = ElementTheme.typography.fontBodySmRegular,
                color = ElementTheme.colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (chat.networks.size > 1) {
            Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                chat.networks.drop(1).forEach { NetworkBadge(network = it, size = 16.dp) }
            }
        }
        if (canSeparate) {
            var menu by remember { mutableStateOf(false) }
            Box {
                IconButton(onClick = { menu = true }) {
                    Icon(
                        imageVector = CompoundIcons.OverflowVertical(),
                        contentDescription = stringResource(OmniaR.string.omnia_contact_chat_options),
                        tint = ElementTheme.colors.iconSecondary,
                    )
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(
                        text = { Text(stringResource(OmniaR.string.omnia_contact_not_this_person)) },
                        onClick = {
                            menu = false
                            onSeparate()
                        },
                    )
                }
            }
        } else {
            Spacer(modifier = Modifier.width(12.dp))
        }
    }
}

@Composable
private fun OmniaContactAddPicker(state: OmniaContactState) {
    var query by remember { mutableStateOf(TextFieldValue("")) }
    val shown = state.others.filter { it.name.orEmpty().contains(query.text.trim(), ignoreCase = true) }
    LazyColumn(contentPadding = PaddingValues(bottom = 16.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 4.dp, end = 16.dp)) {
                IconButton(onClick = { state.eventSink(OmniaContactEvent.SetAdding(false)) }) {
                    Icon(imageVector = CompoundIcons.ArrowLeft(), contentDescription = stringResource(OmniaR.string.omnia_contact_back))
                }
                Text(
                    text = stringResource(OmniaR.string.omnia_contact_add_title, state.person?.name.orEmpty()),
                    style = ElementTheme.typography.fontHeadingSmMedium,
                    color = ElementTheme.colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            TextField(
                value = query,
                onValueChange = { query = it },
                placeholder = stringResource(OmniaR.string.omnia_merge_search),
                singleLine = true,
                leadingIcon = { Icon(imageVector = CompoundIcons.Search(), contentDescription = null) },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
            )
        }
        items(shown, key = { it.roomId.value }) { other ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { state.eventSink(OmniaContactEvent.Add(other.roomId)) }
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box {
                    Avatar(
                        avatarData = other.avatarData,
                        avatarType = AvatarType.Room(heroes = other.heroes, isTombstoned = other.isTombstoned),
                        forcedAvatarSize = 40.dp,
                    )
                    other.network?.let { network ->
                        NetworkBadge(network = network, size = 16.dp, modifier = Modifier.align(Alignment.BottomEnd).offset(x = 3.dp, y = 3.dp))
                    }
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = other.name.orEmpty(),
                        style = ElementTheme.typography.fontBodyLgMedium,
                        color = ElementTheme.colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val networks = (listOfNotNull(other.network) + other.mergedNetworks).distinct()
                    Text(
                        text = networks.joinToString(" · ") { it.displayName },
                        style = ElementTheme.typography.fontBodySmRegular,
                        color = ElementTheme.colors.textSecondary,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@PreviewsDayNight
@Composable
internal fun OmniaContactContentPreview() = ElementPreview {
    val chats = persistentListOf(
        OmniaPersonChat(RoomId("!wa:server"), persistentListOf(OmniaNetwork.WhatsApp), "Alice", phone = "+61400000000", latestEventTimestamp = 0),
        OmniaPersonChat(RoomId("!tg:server"), persistentListOf(OmniaNetwork.Telegram), "Alice", latestEventTimestamp = 0),
    )
    OmniaContactContent(
        person = aRoomListRoomSummary(id = "!wa:server", name = "Alice").copy(omniaPerson = OmniaPerson(chats)),
        eventSink = {},
        onOpenRoom = {},
    )
}
