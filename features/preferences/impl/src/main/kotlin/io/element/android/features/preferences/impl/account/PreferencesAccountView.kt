/*
 * Copyright (c) 2026 Element Creations Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.preferences.impl.account

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.PreviewParameter
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.features.preferences.impl.R
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.omnia.OmniaSettingsBadge
import io.element.android.libraries.omnia.OmniaSettingsGroup
import io.element.android.libraries.omnia.OmniaSettingsRow
import io.element.android.libraries.omnia.OmniaSettingsStyle
import io.element.android.libraries.ui.strings.CommonStrings
import io.element.android.libraries.omnia.R as OmniaR

@Composable
fun PreferencesAccountView(
    state: PreferencesAccountState,
    onSecureBackupClick: () -> Unit,
    onManageAccountClick: (url: String) -> Unit,
    onLinkNewDeviceClick: () -> Unit,
    onOpenRageShake: () -> Unit,
    onModerationAndSafetyClick: () -> Unit,
    onOpenNotificationSettings: () -> Unit,
    onSignOutClick: () -> Unit,
    onDeactivateClick: () -> Unit,
    modifier: Modifier = Modifier,
    // Omnia: Notifications is shown with omnia's app settings, at the top of Settings.
    omniaShowNotifications: Boolean = true,
) {
    Column(modifier = modifier) {
        // 'Account settings' section
        OmniaSettingsGroup {
            ManageAccountSection(
                state = state,
                onManageAccountClick = onManageAccountClick,
                onLinkNewDeviceClick = onLinkNewDeviceClick,
            )
            OtherSettingsSection(
                state = state,
                onOpenNotificationSettings = onOpenNotificationSettings,
                onSecureBackupClick = onSecureBackupClick,
                omniaShowNotifications = omniaShowNotifications,
            )
            // Omnia: moderation and problem reports share the encryption row's card.
            GeneralSection(
                state = state,
                onModerationAndSafetyClick = onModerationAndSafetyClick,
                onOpenRageShake = onOpenRageShake,
            )
        }
        OmniaSettingsGroup {
            SignOutSection(
                state = state,
                onSignOutClick = onSignOutClick,
                onDeactivateClick = onDeactivateClick,
            )
        }
    }
}

@Composable
private fun ManageAccountSection(
    state: PreferencesAccountState,
    onManageAccountClick: (url: String) -> Unit,
    onLinkNewDeviceClick: () -> Unit,
) {
    // Omnia: Telegram's look, rows in rounded cards with coloured icon tiles (OmniaSettingsStyle), no section titles.
    // The card holds the account rows and the encryption row (OtherSettingsSection).
    state.accountManagementUrl?.let { url ->
        OmniaSettingsRow(
            title = stringResource(id = OmniaR.string.omnia_settings_manage_account_title),
            icon = CompoundIcons.UserProfile(),
            color = OmniaSettingsStyle.Blue,
            trailing = { Icon(imageVector = CompoundIcons.PopOut(), contentDescription = null, tint = ElementTheme.colors.iconSecondary) },
            onClick = { onManageAccountClick(url) },
        )
    }
    if (state.showLinkNewDevice) {
        OmniaSettingsRow(
            title = stringResource(id = OmniaR.string.omnia_settings_link_device_title),
            summary = stringResource(OmniaR.string.omnia_settings_link_device_summary),
            icon = CompoundIcons.Devices(),
            color = OmniaSettingsStyle.Teal,
            onClick = onLinkNewDeviceClick,
        )
    }
}

@Composable
private fun OtherSettingsSection(
    state: PreferencesAccountState,
    onOpenNotificationSettings: () -> Unit,
    onSecureBackupClick: () -> Unit,
    omniaShowNotifications: Boolean,
) {
    if (omniaShowNotifications) {
        OmniaSettingsRow(
            title = stringResource(id = R.string.screen_notification_settings_title),
            summary = stringResource(OmniaR.string.omnia_settings_notifications_summary),
            icon = CompoundIcons.Notifications(),
            color = OmniaSettingsStyle.Red,
            onClick = onOpenNotificationSettings,
        )
    }
    if (state.showSecureBackup) {
        OmniaSettingsRow(
            title = stringResource(id = CommonStrings.common_encryption),
            summary = stringResource(OmniaR.string.omnia_settings_encryption_summary),
            icon = CompoundIcons.Key(),
            color = OmniaSettingsStyle.Green,
            trailing = if (state.showSecureBackupBadge) {
                { OmniaSettingsBadge(text = stringResource(OmniaR.string.omnia_settings_encryption_action), critical = true) }
            } else {
                null
            },
            onClick = onSecureBackupClick,
        )
    }
}

@Composable
private fun GeneralSection(
    state: PreferencesAccountState,
    onModerationAndSafetyClick: () -> Unit,
    onOpenRageShake: () -> Unit,
) {
    OmniaSettingsRow(
        title = stringResource(id = OmniaR.string.omnia_settings_moderation_title),
        summary = stringResource(OmniaR.string.omnia_settings_moderation_summary),
        icon = CompoundIcons.Admin(),
        color = OmniaSettingsStyle.DeepOrange,
        onClick = onModerationAndSafetyClick,
    )

    if (state.canReportBug) {
        OmniaSettingsRow(
            title = stringResource(id = OmniaR.string.omnia_settings_report_title),
            summary = stringResource(OmniaR.string.omnia_settings_report_summary),
            icon = CompoundIcons.ChatProblem(),
            color = OmniaSettingsStyle.Grey,
            onClick = onOpenRageShake,
        )
    }
}

// Omnia: sign out and delete account, in their own card.
@Composable
private fun SignOutSection(
    state: PreferencesAccountState,
    onSignOutClick: () -> Unit,
    onDeactivateClick: () -> Unit,
) {
    OmniaSettingsRow(
        title = stringResource(id = OmniaR.string.omnia_settings_signout_title),
        icon = CompoundIcons.Close(),
        color = OmniaSettingsStyle.Red,
        destructive = true,
        onClick = onSignOutClick,
    )
    // Omnia: no "Delete account": on omnia's single-user server it would delete the account and every bridge login with it.
    if (state.canDeactivateAccount && !OMNIA_HIDES_DELETE_ACCOUNT) {
        OmniaSettingsRow(
            title = stringResource(id = OmniaR.string.omnia_settings_delete_account_title),
            icon = CompoundIcons.Delete(),
            color = OmniaSettingsStyle.Red,
            destructive = true,
            onClick = onDeactivateClick,
        )
    }
}

// Omnia: see the "Delete account" row above.
private const val OMNIA_HIDES_DELETE_ACCOUNT = true

@PreviewsDayNight
@Composable
internal fun PreferencesAccountViewPreview(@PreviewParameter(PreferencesAccountStatePreviewParam::class) state: PreferencesAccountState) =
    ElementPreview {
        PreferencesAccountView(
            state = state,
            onModerationAndSafetyClick = {},
            onOpenRageShake = {},
            onSecureBackupClick = {},
            onManageAccountClick = {},
            onLinkNewDeviceClick = {},
            onOpenNotificationSettings = {},
            onSignOutClick = {},
            onDeactivateClick = {},
        )
    }
