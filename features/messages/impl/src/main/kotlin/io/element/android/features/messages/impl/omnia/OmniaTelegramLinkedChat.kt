/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.messages.impl.omnia

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.room.JoinedRoom
import io.element.android.libraries.omnia.OmniaTelegramExtras
import io.element.android.libraries.omnia.OmniaTelegramLinkedChat
import io.element.android.libraries.omnia.R as OmniaR

// Omnia: a Telegram channel and its discussion group, connected like in Telegram (and Nagram XF): the channel's bottom
// bar opens the group ("Discuss", with the group's unread count), and each one's ⋮ menu opens the other. From omnia's
// server (`telegram-reactions`' `/linked`). A linked chat that isn't bridged opens in Telegram.

/** This chat's linked Telegram chat. */
data class OmniaLinkedChatState(
    val chat: OmniaTelegramLinkedChat,
    /** The linked chat's unread messages, when it's bridged. */
    val unread: Long,
)

@Composable
internal fun rememberOmniaLinkedChat(room: JoinedRoom, store: OmniaTelegramExtras, client: MatrixClient): OmniaLinkedChatState? {
    val chat by produceState<OmniaTelegramLinkedChat?>(null, room.roomId) {
        value = store.linkedChat(room.roomId)
    }
    val linkedRoomId = chat?.roomId
    val unread by produceState(0L, linkedRoomId) {
        linkedRoomId ?: return@produceState
        client.getRoomInfoFlow(linkedRoomId).collect { value = it.orElse(null)?.numUnreadMessages ?: 0L }
    }
    return chat?.let { OmniaLinkedChatState(chat = it, unread = unread) }
}

/** Opens the linked chat: in omnia when it's bridged, else in Telegram. */
internal fun OmniaLinkedChatState.open(context: Context, openRoom: (RoomId) -> Unit) {
    val roomId = chat.roomId
    val link = chat.link
    when {
        roomId != null -> openRoom(roomId)
        link != null -> openTelegramLink(context, link)
    }
}

/** A channel's floating button (One UI style) that opens its discussion group, with the group's unread count. */
@Composable
internal fun OmniaDiscussButton(state: OmniaLinkedChatState, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(modifier = modifier) {
        Box(
            modifier = Modifier
                .size(56.dp)
                .shadow(6.dp, CircleShape)
                .clip(CircleShape)
                .background(ElementTheme.colors.iconAccentPrimary)
                .clickable(onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = CompoundIcons.Chat(),
                contentDescription = stringResource(OmniaR.string.omnia_telegram_discuss),
                tint = ElementTheme.colors.iconOnSolidPrimary,
                modifier = Modifier.size(24.dp),
            )
        }
        if (state.unread > 0) {
            Text(
                text = if (state.unread > 999) "999+" else state.unread.toString(),
                style = ElementTheme.typography.fontBodyXsMedium,
                color = ElementTheme.colors.textOnSolidPrimary,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .offset(x = 4.dp, y = (-2).dp)
                    .background(ElementTheme.colors.bgCanvasDefault, RoundedCornerShape(10.dp))
                    .padding(1.5.dp)
                    .background(ElementTheme.colors.iconCriticalPrimary, RoundedCornerShape(10.dp))
                    .padding(horizontal = 5.dp),
            )
        }
    }
}

/** The ⋮ menu's name for the linked chat. */
@Composable
internal fun OmniaLinkedChatState.menuLabel(): String = stringResource(
    if (chat.isGroup) OmniaR.string.omnia_telegram_linked_group else OmniaR.string.omnia_telegram_linked_channel
)
