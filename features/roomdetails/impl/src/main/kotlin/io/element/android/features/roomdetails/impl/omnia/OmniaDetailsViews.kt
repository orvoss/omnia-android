/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.roomdetails.impl.omnia

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.features.roomdetails.impl.RoomDetailsEvent
import io.element.android.features.roomdetails.impl.RoomDetailsState
import io.element.android.features.roomdetails.impl.RoomDetailsType
import io.element.android.libraries.designsystem.components.avatar.Avatar
import io.element.android.libraries.designsystem.components.avatar.AvatarData
import io.element.android.libraries.designsystem.components.avatar.AvatarSize
import io.element.android.libraries.designsystem.components.avatar.AvatarType
import io.element.android.libraries.designsystem.components.button.MainActionButton
import io.element.android.libraries.designsystem.components.dialogs.ConfirmationDialog
import io.element.android.libraries.designsystem.components.dialogs.TextFieldDialog
import io.element.android.libraries.designsystem.modifiers.niceClickable
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.matrix.api.room.RoomNotificationMode
import io.element.android.libraries.matrix.ui.model.getAvatarData
import io.element.android.libraries.omnia.NetworkBadge
import io.element.android.libraries.omnia.OmniaSettingsGroup
import io.element.android.libraries.omnia.OmniaSettingsRow
import io.element.android.libraries.omnia.OmniaSettingsStyle
import io.element.android.libraries.omnia.openOmniaChatInApp
import io.element.android.libraries.testtags.TestTags
import io.element.android.libraries.testtags.testTag
import io.element.android.libraries.ui.strings.CommonStrings
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import io.element.android.libraries.omnia.R as OmniaR

/**
 * Omnia: the header of a bridged chat's info: the chat's own photo and name (the room passed in is wrapped by
 * `omniaOverriddenRoom`), the network's badge on the photo (every network of a merged chat), and under the name the
 * networks and who it's with.
 */
@Composable
internal fun OmniaChatHeader(
    state: RoomDetailsState,
    omnia: OmniaDetailsState,
    openAvatarPreview: (name: String, url: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val dm = (state.roomType as? RoomDetailsType.Dm)?.otherMember
    val avatarUrl = state.roomAvatarUrl ?: dm?.avatarUrl
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box {
            Avatar(
                avatarData = AvatarData(dm?.userId?.value ?: state.roomId.value, state.roomName, avatarUrl, AvatarSize.RoomDetailsHeader),
                avatarType = AvatarType.Room(
                    heroes = if (dm != null) {
                        persistentListOf(dm.getAvatarData(size = AvatarSize.RoomDetailsHeader))
                    } else {
                        state.heroes.map { it.getAvatarData(size = AvatarSize.RoomDetailsHeader) }.toImmutableList()
                    },
                    isTombstoned = state.isTombstoned,
                ),
                contentDescription = stringResource(CommonStrings.a11y_room_avatar),
                modifier = Modifier
                    .clip(CircleShape)
                    .clickable(
                        enabled = avatarUrl != null,
                        onClickLabel = stringResource(CommonStrings.action_view),
                    ) {
                        openAvatarPreview(state.roomName, avatarUrl!!)
                    }
                    .testTag(TestTags.roomDetailAvatar)
            )
            Row(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .offset(x = 4.dp, y = 4.dp),
                horizontalArrangement = Arrangement.spacedBy((-8).dp),
            ) {
                omnia.networks.forEach { network -> NetworkBadge(network = network, size = 28.dp) }
            }
        }
        Spacer(modifier = Modifier.height(24.dp))
        Text(
            text = state.roomName,
            style = ElementTheme.typography.fontHeadingLgBold,
            textAlign = TextAlign.Center,
        )
        omnia.subtitle?.let { subtitle ->
            Spacer(modifier = Modifier.height(12.dp))
            val identifier = omnia.identifier
            Text(
                modifier = if (identifier != null) {
                    Modifier.niceClickable { state.eventSink(RoomDetailsEvent.CopyToClipboard(identifier)) }
                } else {
                    Modifier
                },
                text = subtitle,
                style = ElementTheme.typography.fontBodyLgRegular,
                color = ElementTheme.colors.textSecondary,
                textAlign = TextAlign.Center,
            )
        }
        Spacer(modifier = Modifier.height(12.dp))
    }
}

/**
 * Omnia: the buttons under a bridged chat's header, Telegram's style: mute, search the chat, and open it in the
 * network's app. (No call buttons: bridged chats can't be called from omnia.)
 */
@Composable
internal fun OmniaActionsRow(
    state: RoomDetailsState,
    omnia: OmniaDetailsState,
    onSearchClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scrollable = omnia.openInApps.size > 2
    Row(
        modifier = modifier
            .fillMaxWidth()
            .then(if (scrollable) Modifier.horizontalScroll(rememberScrollState()) else Modifier)
            .padding(horizontal = 16.dp),
        horizontalArrangement = if (scrollable) Arrangement.spacedBy(12.dp) else Arrangement.SpaceEvenly,
    ) {
        state.roomNotificationSettings?.let { settings ->
            if (settings.mode == RoomNotificationMode.MUTE) {
                MainActionButton(
                    title = stringResource(CommonStrings.common_unmute),
                    imageVector = CompoundIcons.NotificationsOff(),
                    onClick = { state.eventSink(RoomDetailsEvent.UnmuteNotification) },
                )
            } else {
                MainActionButton(
                    title = stringResource(CommonStrings.common_mute),
                    imageVector = CompoundIcons.Notifications(),
                    onClick = { state.eventSink(RoomDetailsEvent.MuteNotification) },
                )
            }
        }
        MainActionButton(
            title = stringResource(OmniaR.string.omnia_chat_info_search),
            imageVector = CompoundIcons.Search(),
            onClick = onSearchClick,
        )
        omnia.openInApps.forEach { app ->
            MainActionButton(
                title = stringResource(OmniaR.string.omnia_chat_info_open_in, app.network.displayName),
                imageVector = CompoundIcons.PopOut(),
                onClick = { openOmniaChatInApp(context, app) },
            )
        }
    }
}

/** Omnia: hide the chat, and give it a name of its own in omnia, styled with Omnia's grouped settings cards. */
@Composable
internal fun OmniaOptionsSection(omnia: OmniaDetailsState) {
    var showRename by rememberSaveable { mutableStateOf(false) }
    OmniaSettingsGroup {
        OmniaSettingsRow(
            title = stringResource(if (omnia.isHidden) OmniaR.string.omnia_chat_info_unhide else OmniaR.string.omnia_chat_info_hide),
            summary = stringResource(OmniaR.string.omnia_chat_info_hide_summary),
            icon = if (omnia.isHidden) CompoundIcons.VisibilityOn() else CompoundIcons.VisibilityOff(),
            color = OmniaSettingsStyle.Indigo,
            onClick = { omnia.eventSink(OmniaDetailsEvent.SetHidden(!omnia.isHidden)) },
        )
        OmniaSettingsRow(
            title = stringResource(OmniaR.string.omnia_chat_info_rename),
            summary = stringResource(OmniaR.string.omnia_chat_info_rename_summary),
            icon = CompoundIcons.Edit(),
            color = OmniaSettingsStyle.Blue,
            onClick = { showRename = true },
        )
        if (omnia.hasCustomName) {
            OmniaSettingsRow(
                title = stringResource(OmniaR.string.omnia_chat_info_rename_reset),
                icon = CompoundIcons.Close(),
                color = OmniaSettingsStyle.Grey,
                onClick = { omnia.eventSink(OmniaDetailsEvent.Rename(null)) },
            )
        }
    }
    if (showRename) {
        TextFieldDialog(
            title = stringResource(OmniaR.string.omnia_chat_info_rename),
            value = omnia.currentName,
            placeholder = null,
            onSubmit = {
                showRename = false
                omnia.eventSink(OmniaDetailsEvent.Rename(it))
            },
            onDismissRequest = { showRename = false },
            validation = { !it.isNullOrBlank() },
        )
    }
}

/** Omnia: leaving a bridged chat only leaves it in omnia, which the confirmation says before it goes ahead. */
@Composable
internal fun OmniaLeaveConfirmation(
    omnia: OmniaDetailsState,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    ConfirmationDialog(
        title = stringResource(OmniaR.string.omnia_chat_info_leave_title),
        content = stringResource(
            OmniaR.string.omnia_chat_info_leave_body,
            omnia.networks.joinToString(", ") { it.displayName },
        ),
        submitText = stringResource(CommonStrings.action_leave),
        destructiveSubmit = true,
        onSubmitClick = onConfirm,
        onDismiss = onDismiss,
    )
}
