/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.preferences.impl.notifications.omnia

import android.media.RingtoneManager
import android.provider.Settings
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.tooling.preview.PreviewParameterProvider
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.features.preferences.impl.R
import io.element.android.features.preferences.impl.notifications.AdvancedSettingsCategory
import io.element.android.features.preferences.impl.notifications.MessageSoundDialog
import io.element.android.features.preferences.impl.notifications.NotificationSettingsEvent
import io.element.android.features.preferences.impl.notifications.NotificationSettingsState
import io.element.android.features.preferences.impl.notifications.SoundCopyErrorRow
import io.element.android.features.preferences.impl.notifications.SystemNotificationOffItem
import io.element.android.features.preferences.impl.notifications.aNotificationSettingsState
import io.element.android.features.preferences.impl.notifications.anAppSettings
import io.element.android.features.preferences.impl.notifications.getTitleForRoomNotificationMode
import io.element.android.features.preferences.impl.notifications.rememberSoundPickerOnClick
import io.element.android.libraries.architecture.coverage.ExcludeFromCoverage
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.theme.components.DropdownMenu
import io.element.android.libraries.designsystem.theme.components.DropdownMenuItem
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.ListSectionHeader
import io.element.android.libraries.designsystem.theme.components.SearchField
import io.element.android.libraries.designsystem.theme.components.Switch
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.designsystem.theme.components.TextButton
import io.element.android.libraries.omnia.NetworkBadge
import io.element.android.libraries.omnia.OmniaNotifyLevel
import io.element.android.libraries.omnia.OmniaSettingsGroup
import io.element.android.libraries.omnia.OmniaSettingsRow
import io.element.android.libraries.omnia.OmniaSettingsRowLayout
import io.element.android.libraries.omnia.OmniaSettingsStyle
import io.element.android.libraries.omnia.formatOmniaMuteEnd
import io.element.android.libraries.omnia.openOmniaNetworkChannelSettings
import kotlinx.coroutines.flow.drop
import io.element.android.libraries.omnia.R as OmniaR

/**
 * Omnia's notification settings (Telegram's look, [OmniaSettingsGroup]s) in place of Element's: the master switch, a level
 * and the Android channel for each network, the defaults for one-to-one and group chats, the chats muted from the chat list,
 * the message sound, then troubleshooting and the push provider. Calls, `@room` and invitations aren't shown (omnia has no
 * calls; the other two keep the value they have).
 */
@Composable
internal fun OmniaNotificationSettingsContent(
    state: NotificationSettingsState,
    matrixSettings: NotificationSettingsState.MatrixSettings.Valid,
    onNotificationsEnabledChange: (Boolean) -> Unit,
    onGroupChatsClick: () -> Unit,
    onDirectChatsClick: () -> Unit,
    onTroubleshootNotificationsClick: () -> Unit,
) {
    val appSettings = state.appSettings
    if (appSettings.appNotificationsEnabled && !appSettings.systemNotificationsEnabled) {
        OmniaSettingsGroup { SystemNotificationOffItem() }
    }
    OmniaSettingsGroup {
        OmniaSwitchRow(
            title = stringResource(OmniaR.string.omnia_notif_enable_title),
            summary = stringResource(OmniaR.string.omnia_notif_master_summary),
            icon = CompoundIcons.NotificationsSolid(),
            color = OmniaSettingsStyle.Red,
            checked = appSettings.appNotificationsEnabled,
            onCheckedChange = onNotificationsEnabledChange,
        )
    }
    if (!appSettings.appNotificationsEnabled) return

    ListSectionHeader(title = stringResource(OmniaR.string.omnia_notif_section_networks), hasDivider = false)
    OmniaSettingsGroup {
        if (state.omnia.networks.isEmpty()) {
            Text(
                text = stringResource(OmniaR.string.omnia_notif_no_networks),
                style = ElementTheme.typography.fontBodyMdRegular,
                color = ElementTheme.colors.textSecondary,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            )
        }
        state.omnia.networks.forEach { item ->
            OmniaNetworkRow(item = item, eventSink = state.omnia.eventSink)
        }
    }

    ListSectionHeader(title = stringResource(OmniaR.string.omnia_notif_section_chats), hasDivider = false)
    OmniaSettingsGroup {
        OmniaSettingsRow(
            title = stringResource(OmniaR.string.omnia_notif_direct_chats_title),
            summary = getTitleForRoomNotificationMode(matrixSettings.defaultOneToOneNotificationMode),
            icon = CompoundIcons.UserProfileSolid(),
            color = OmniaSettingsStyle.Blue,
            onClick = onDirectChatsClick,
        )
        OmniaSettingsRow(
            title = stringResource(OmniaR.string.omnia_notif_group_chats_title),
            summary = getTitleForRoomNotificationMode(matrixSettings.defaultGroupNotificationMode),
            icon = CompoundIcons.Group(),
            color = OmniaSettingsStyle.Green,
            onClick = onGroupChatsClick,
        )
        OmniaSwitchRow(
            title = stringResource(OmniaR.string.omnia_notif_show_all_activity_title),
            summary = stringResource(OmniaR.string.omnia_notif_activity_summary),
            icon = CompoundIcons.ChatSolid(),
            color = OmniaSettingsStyle.Purple,
            checked = state.showAllActivityInRoomList,
            onCheckedChange = { state.eventSink(NotificationSettingsEvent.ToggleShowAllActivityInRoomList(it)) },
        )
    }

    // Stays while a search matches nothing, so the search can be changed or cleared.
    if (state.omnia.mutedChats.isNotEmpty() || state.omnia.mutedSearchQuery.isNotEmpty()) {
        ListSectionHeader(title = stringResource(OmniaR.string.omnia_notif_section_muted), hasDivider = false)
        OmniaMutedSearchField(state.omnia)
        OmniaSettingsGroup {
            state.omnia.mutedChats.forEach { chat ->
                val unmute = { state.omnia.eventSink(OmniaNotificationsEvent.Unmute(chat.roomId)) }
                OmniaSettingsRow(
                    title = chat.name,
                    summary = chat.until?.let { stringResource(OmniaR.string.omnia_notif_muted_until, formatOmniaMuteEnd(it)) }
                        ?: stringResource(OmniaR.string.omnia_notif_muted_always),
                    icon = CompoundIcons.NotificationsOffSolid(),
                    color = OmniaSettingsStyle.Grey,
                    onClick = unmute,
                    trailing = { TextButton(text = stringResource(OmniaR.string.omnia_notif_unmute), onClick = unmute) },
                )
            }
        }
    }

    ListSectionHeader(title = stringResource(R.string.screen_notification_settings_sound_section_title), hasDivider = false)
    OmniaSettingsGroup {
        OmniaMessageSoundRow(state)
    }

    ListSectionHeader(title = stringResource(OmniaR.string.omnia_notif_section_more), hasDivider = false)
    OmniaSettingsGroup {
        OmniaSettingsRow(
            title = stringResource(OmniaR.string.omnia_notif_troubleshoot_title),
            icon = CompoundIcons.Help(),
            color = OmniaSettingsStyle.Orange,
            onClick = onTroubleshootNotificationsClick,
        )
    }
    // The push provider (its dialog too), as upstream's.
    if (state.showAdvancedSettings) {
        AdvancedSettingsCategory(state = state)
    }
}

/** The search box above the muted chats; typing filters them by name. */
@Composable
private fun OmniaMutedSearchField(omnia: OmniaNotificationsState) {
    val searchState = rememberTextFieldState(initialText = omnia.mutedSearchQuery)
    val eventSink by rememberUpdatedState(omnia.eventSink)
    LaunchedEffect(searchState) {
        // The first value is the text it started with, which the presenter already has.
        snapshotFlow { searchState.text.toString() }.drop(1).collect { eventSink(OmniaNotificationsEvent.SearchMuted(it)) }
    }
    SearchField(
        state = searchState,
        placeholder = stringResource(OmniaR.string.omnia_notif_muted_search_hint),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
    )
}

/** A network's row: its badge, the level on the right, and a menu with the levels and the Android channel's settings. */
@Composable
private fun OmniaNetworkRow(
    item: OmniaNotificationsState.Network,
    eventSink: (OmniaNotificationsEvent) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val context = LocalContext.current
    Box {
        OmniaSettingsRowLayout(
            title = item.network.displayName,
            onClick = { expanded = true },
            leading = { NetworkBadge(network = item.network, size = 30.dp, outlineColor = Color.Transparent, modifier = Modifier.size(30.dp)) },
            trailing = {
                Text(
                    text = stringResource(item.level.shortLabel),
                    style = ElementTheme.typography.fontBodyMdRegular,
                    color = ElementTheme.colors.textSecondary,
                )
            },
        )
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            OmniaNotifyLevel.entries.forEach { level ->
                DropdownMenuItem(
                    text = { Text(stringResource(level.shortLabel)) },
                    trailingIcon = if (level == item.level) {
                        { Icon(imageVector = CompoundIcons.Check(), contentDescription = null) }
                    } else {
                        null
                    },
                    onClick = {
                        expanded = false
                        eventSink(OmniaNotificationsEvent.SetNetworkLevel(item.network, level))
                    },
                )
            }
            DropdownMenuItem(
                text = { Text(stringResource(OmniaR.string.omnia_notif_sound_vibration)) },
                leadingIcon = { Icon(imageVector = CompoundIcons.VolumeOn(), contentDescription = null) },
                onClick = {
                    expanded = false
                    context.openOmniaNetworkChannelSettings(item.network)
                },
            )
        }
    }
}

@Composable
private fun OmniaMessageSoundRow(state: NotificationSettingsState) {
    val launchMessageSoundPicker = rememberSoundPickerOnClick(
        type = RingtoneManager.TYPE_NOTIFICATION,
        current = state.messageSound.sound,
        defaultUri = Settings.System.DEFAULT_NOTIFICATION_URI,
        onSoundPick = { sound -> state.eventSink(NotificationSettingsEvent.SetMessageSound(sound)) },
    )
    // Skip the initial 0 emission so the picker doesn't auto-open on screen entry; only
    // increments fired by LaunchMessageSoundPicker should launch it.
    LaunchedEffect(state.pendingMessageSoundPickerLaunch) {
        if (state.pendingMessageSoundPickerLaunch > 0) {
            launchMessageSoundPicker()
        }
    }
    OmniaSettingsRow(
        title = stringResource(OmniaR.string.omnia_notif_message_sound_title),
        summary = state.messageSound.displayName,
        icon = CompoundIcons.VolumeOnSolid(),
        color = OmniaSettingsStyle.Teal,
        onClick = { state.eventSink(NotificationSettingsEvent.ShowMessageSoundDialog) },
    )
    if (state.messageSound.copyError) {
        SoundCopyErrorRow(onDismissClick = { state.eventSink(NotificationSettingsEvent.DismissMessageSoundCopyError) })
    }
    if (state.showMessageSoundDialog) {
        MessageSoundDialog(state)
    }
}

@Composable
private fun OmniaSwitchRow(
    title: String,
    summary: String,
    icon: ImageVector,
    color: Color,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    OmniaSettingsRow(
        title = title,
        summary = summary,
        icon = icon,
        color = color,
        onClick = { onCheckedChange(!checked) },
        trailing = { Switch(checked = checked, onCheckedChange = null) },
    )
}

private val OmniaNotifyLevel.shortLabel: Int
    get() = when (this) {
        OmniaNotifyLevel.All -> OmniaR.string.omnia_notif_level_all
        OmniaNotifyLevel.MentionsOnly -> OmniaR.string.omnia_notif_level_mentions
        OmniaNotifyLevel.Off -> OmniaR.string.omnia_notif_level_off
    }

@PreviewsDayNight
@Composable
internal fun OmniaNotificationSettingsContentPreview(
    @PreviewParameter(OmniaNotificationSettingsStatePreviewParam::class) state: NotificationSettingsState,
) = ElementPreview {
    ContentToPreview(state)
}

@ExcludeFromCoverage
@Composable
private fun ContentToPreview(state: NotificationSettingsState) {
    Column {
        OmniaNotificationSettingsContent(
            state = state,
            matrixSettings = state.matrixSettings as NotificationSettingsState.MatrixSettings.Valid,
            onNotificationsEnabledChange = {},
            onGroupChatsClick = {},
            onDirectChatsClick = {},
            onTroubleshootNotificationsClick = {},
        )
    }
}

/** The states of omnia's notification settings: networks and muted chats, none yet, notifications off, and off in the system. */
class OmniaNotificationSettingsStatePreviewParam : PreviewParameterProvider<NotificationSettingsState> {
    override val values: Sequence<NotificationSettingsState>
        get() = sequenceOf(
            aNotificationSettingsState(),
            aNotificationSettingsState(omnia = OmniaNotificationsState.Empty),
            aNotificationSettingsState(appSettings = anAppSettings(appNotificationsEnabled = false)),
            aNotificationSettingsState(appSettings = anAppSettings(systemNotificationsEnabled = false)),
        )
}
