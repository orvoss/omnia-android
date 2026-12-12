/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2023-2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.preferences.impl.root

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.features.preferences.impl.R
import io.element.android.features.preferences.impl.account.PreferencesAccountView
import io.element.android.features.preferences.impl.user.OmniaProfileHero
import io.element.android.features.preferences.impl.userstatus.UserStatusState
import io.element.android.features.preferences.impl.userstatus.UserStatusView
import io.element.android.libraries.architecture.AsyncAction
import io.element.android.libraries.architecture.coverage.ExcludeFromCoverage
import io.element.android.libraries.designsystem.components.async.AsyncActionIndicator
import io.element.android.libraries.designsystem.components.async.AsyncIndicator
import io.element.android.libraries.designsystem.components.preferences.PreferencePage
import io.element.android.libraries.designsystem.preview.ElementPreviewDark
import io.element.android.libraries.designsystem.preview.ElementPreviewLight
import io.element.android.libraries.designsystem.preview.PreviewWithLargeHeight
import io.element.android.libraries.designsystem.theme.OmniaAppearance
import io.element.android.libraries.designsystem.theme.OmniaMode
import io.element.android.libraries.designsystem.theme.components.HorizontalDivider
import io.element.android.libraries.designsystem.theme.components.Switch
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.designsystem.utils.CommonDrawables
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarHost
import io.element.android.libraries.designsystem.utils.snackbar.rememberSnackbarHostState
import io.element.android.libraries.emoji.api.picker.EmojiPickerRenderer
import io.element.android.libraries.emoji.api.picker.NoOpEmojiPickerRenderer
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.user.MatrixUser
import io.element.android.libraries.matrix.ui.components.switchaccount.AccountSwitchSection
import io.element.android.libraries.omnia.OmniaAdBlockingDialog
import io.element.android.libraries.omnia.OmniaAppearanceDialog
import io.element.android.libraries.omnia.OmniaCallRelayItem
import io.element.android.libraries.omnia.OmniaClipboardRelayItem
import io.element.android.libraries.omnia.OmniaDeliveryCheckItem
import io.element.android.libraries.omnia.OmniaGeminiKeyDialog
import io.element.android.libraries.omnia.OmniaGifKeyDialog
import io.element.android.libraries.omnia.OmniaModeOption
import io.element.android.libraries.omnia.OmniaNavBarScrim
import io.element.android.libraries.omnia.OmniaSettingsGroup
import io.element.android.libraries.omnia.OmniaSettingsRow
import io.element.android.libraries.omnia.OmniaSettingsStyle
import io.element.android.libraries.omnia.summary
import io.element.android.libraries.testtags.TestTags
import io.element.android.libraries.testtags.testTag
import io.element.android.libraries.ui.strings.CommonStrings
import io.element.android.libraries.omnia.R as OmniaR

@Composable
fun PreferencesRootView(
    state: PreferencesRootState,
    emojiPickerRenderer: EmojiPickerRenderer,
    onBackClick: () -> Unit,
    onAddAccountClick: () -> Unit,
    onSwitchToSession: (SessionId) -> Unit,
    onOpenAnalytics: () -> Unit,
    onOpenMessageTextSize: () -> Unit,
    onOpenLockScreenSettings: () -> Unit,
    onOpenAbout: () -> Unit,
    onOpenDeveloperSettings: () -> Unit,
    onOpenMediaSettings: () -> Unit,
    onOpenLocationSettings: () -> Unit,
    onOpenLabs: () -> Unit,
    onEditProfileClick: (MatrixUser) -> Unit,
    onSecureBackupClick: () -> Unit,
    onManageAccountClick: (url: String) -> Unit,
    onLinkNewDeviceClick: () -> Unit,
    onOpenRageShake: () -> Unit,
    onModerationAndSafetyClick: () -> Unit,
    onOpenNotificationSettings: () -> Unit,
    onSignOutClick: () -> Unit,
    onDeactivateClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val snackbarHostState = rememberSnackbarHostState(snackbarMessage = state.snackbarMessage)

    Box(modifier = modifier) {
        // Include pref from other modules
        PreferencePage(
            onBackClick = onBackClick,
            title = stringResource(id = CommonStrings.common_settings),
            snackbarHost = { SnackbarHost(snackbarHostState) }
        ) {
            // Omnia: Telegram's centred profile header.
            OmniaProfileHero(
                modifier = Modifier
                    .testTag(TestTags.settingsUserProfile)
                    .clickable {
                        onEditProfileClick(state.myUser)
                    },
                matrixUser = state.myUser,
            )
            if (state.userStatusState != null) {
                UserStatusSection(
                    userStatusState = state.userStatusState,
                    emojiPickerRenderer = emojiPickerRenderer,
                )
            }
            if (state.isMultiAccountEnabled) {
                MultiAccountSection(
                    state = state,
                    onAddAccountClick = onAddAccountClick,
                    onSwitchToSession = onSwitchToSession,
                )
            }
            // Omnia: Telegram's look (OmniaSettingsStyle): rounded cards with coloured icon tiles, no grey band or
            // section titles. The settings people change (notifications, look, translation, ads...) first; Element's account,
            // encryption and sign-out settings after them.
            AppSettingsSection(
                state = state,
                onOpenNotificationSettings = onOpenNotificationSettings,
                onOpenMessageTextSize = onOpenMessageTextSize,
                onOpenLockScreenSettings = onOpenLockScreenSettings,
                onOpenMediaSettings = onOpenMediaSettings,
                onOpenLocationSettings = onOpenLocationSettings,
            )
            // Account settings section
            PreferencesAccountView(
                state = state.preferencesAccountState,
                onSecureBackupClick = onSecureBackupClick,
                onManageAccountClick = onManageAccountClick,
                onLinkNewDeviceClick = onLinkNewDeviceClick,
                onOpenRageShake = onOpenRageShake,
                onModerationAndSafetyClick = onModerationAndSafetyClick,
                onOpenNotificationSettings = onOpenNotificationSettings,
                onSignOutClick = onSignOutClick,
                onDeactivateClick = onDeactivateClick,
                omniaShowNotifications = false,
            )
            // General section
            GeneralSection(
                state = state,
                onOpenAbout = onOpenAbout,
                onOpenAnalytics = onOpenAnalytics,
                onOpenDeveloperSettings = onOpenDeveloperSettings,
                onOpenLabs = onOpenLabs,
            )
            // Version
            Footer(
                version = state.version,
                onClick = if (!state.showDeveloperSettings) {
                    { state.eventSink(PreferencesRootEvent.OnVersionInfoClick) }
                } else {
                    null
                }
            )
        }
        state.userStatusState?.let {
            UserStatusUpdateIndicator(it.updateStatusAction)
        }
        // Omnia: fade scrolling settings behind the bottom gesture bar.
        OmniaNavBarScrim(modifier = Modifier.align(Alignment.BottomCenter))
    }
}

@Composable
private fun BoxScope.UserStatusUpdateIndicator(updateStatusAction: AsyncAction<Unit>) {
    AsyncActionIndicator(
        asyncAction = updateStatusAction,
        modifier = Modifier
            .align(Alignment.TopCenter)
            .statusBarsPadding(),
        loading = { AsyncIndicator.Loading(text = stringResource(CommonStrings.common_saving)) },
        failure = { _ -> AsyncIndicator.Failure(text = stringResource(CommonStrings.common_failed)) },
    )
}

@Composable
private fun ColumnScope.UserStatusSection(
    userStatusState: UserStatusState,
    emojiPickerRenderer: EmojiPickerRenderer,
) {
    HorizontalDivider(
        thickness = 1.dp,
        color = ElementTheme.colors.bgSubtleSecondary,
    )
    UserStatusView(
        state = userStatusState,
        emojiPickerRenderer = emojiPickerRenderer,
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun ColumnScope.MultiAccountSection(
    state: PreferencesRootState,
    onAddAccountClick: () -> Unit,
    onSwitchToSession: (SessionId) -> Unit,
) {
    HorizontalDivider(
        thickness = 8.dp,
        color = ElementTheme.colors.bgSubtleSecondary,
    )
    AccountSwitchSection(
        otherAccounts = state.otherSessions,
        isExpanded = state.isOtherAccountsSectionExpanded,
        canAddAccount = true,
        onToggleExpand = { state.eventSink(PreferencesRootEvent.ToggleOtherAccountsExpanded) },
        onSelectAccount = onSwitchToSession,
        onAddAccountClick = onAddAccountClick,
    )
}

@Composable
private fun AppSettingsSection(
    state: PreferencesRootState,
    onOpenNotificationSettings: () -> Unit,
    onOpenMessageTextSize: () -> Unit,
    onOpenLockScreenSettings: () -> Unit,
    onOpenLocationSettings: () -> Unit,
    onOpenMediaSettings: () -> Unit,
) {
    OmniaSettingsGroup {
        // Omnia: moved here from the account section.
        OmniaSettingsRow(
            title = stringResource(id = R.string.screen_notification_settings_title),
            summary = stringResource(OmniaR.string.omnia_settings_notifications_summary),
            icon = CompoundIcons.Notifications(),
            color = OmniaSettingsStyle.Red,
            onClick = onOpenNotificationSettings,
        )
        // Omnia: one Appearance row: light/dark and omnia's colours, theme and chat style, in one screen. Its summary is the mode.
        var showOmniaAppearance by rememberSaveable { mutableStateOf(false) }
        OmniaSettingsRow(
            title = stringResource(id = CommonStrings.common_appearance),
            summary = stringResource(OmniaR.string.omnia_settings_appearance_summary, state.theme.getText()),
            icon = CompoundIcons.Theme(),
            color = OmniaSettingsStyle.Indigo,
            onClick = { showOmniaAppearance = true },
        )
        if (showOmniaAppearance) {
            val context = LocalContext.current
            OmniaAppearanceDialog(
                onDismiss = { showOmniaAppearance = false },
                syncedThemes = state.omniaSyncedThemes,
                modeOptions = state.availableThemeOptions.map { option ->
                    OmniaModeOption(
                        label = option.getText(),
                        selected = option == state.theme,
                        onSelect = {
                            state.eventSink(PreferencesRootEvent.SetTheme(option))
                            // Omnia: light or dark is synced to the account's other devices.
                            OmniaAppearance.save(context, OmniaAppearance.current.copy(mode = option.omniaMode()))
                        },
                    )
                },
            )
        }
        OmniaSettingsRow(
            title = stringResource(id = R.string.screen_settings_message_text_size_title),
            summary = state.messageTextSize.toString(),
            icon = CompoundIcons.TextFormatting(),
            color = OmniaSettingsStyle.Teal,
            onClick = onOpenMessageTextSize,
        )
        // Omnia: translation's Gemini key (also in a translated chat's bar).
        var showOmniaGeminiKey by rememberSaveable { mutableStateOf(false) }
        OmniaSettingsRow(
            title = stringResource(id = OmniaR.string.omnia_translate_settings_title),
            summary = stringResource(
                if (state.omniaHasGeminiKey) OmniaR.string.omnia_translate_settings_gemini_on else OmniaR.string.omnia_translate_settings_gemini_off
            ),
            icon = CompoundIcons.Translate(),
            color = OmniaSettingsStyle.Blue,
            onClick = { showOmniaGeminiKey = true },
        )
        if (showOmniaGeminiKey) {
            OmniaGeminiKeyDialog(
                hasKey = state.omniaHasGeminiKey,
                test = state.omniaGeminiKeyTest,
                onTest = { state.eventSink(PreferencesRootEvent.OmniaTestGeminiKey(it)) },
                onSave = {
                    state.eventSink(PreferencesRootEvent.OmniaSetGeminiKey(it))
                    showOmniaGeminiKey = false
                },
                onDismiss = { showOmniaGeminiKey = false },
            )
        }
        // Omnia: link preview cards under links in chats, on or off.
        OmniaSettingsRow(
            title = stringResource(id = OmniaR.string.omnia_link_previews_title),
            summary = stringResource(OmniaR.string.omnia_link_previews_hint),
            icon = CompoundIcons.Link(),
            color = OmniaSettingsStyle.Teal,
            trailing = {
                Switch(
                    checked = state.omniaLinkPreviews,
                    onCheckedChange = { state.eventSink(PreferencesRootEvent.OmniaSetLinkPreviews(it)) },
                )
            },
            onClick = { state.eventSink(PreferencesRootEvent.OmniaSetLinkPreviews(!state.omniaLinkPreviews)) },
        )
        // Omnia: the GIF picker's KLIPY key (the build's own key wins over a saved one).
        var showOmniaGifKey by rememberSaveable { mutableStateOf(false) }
        OmniaSettingsRow(
            title = stringResource(id = OmniaR.string.omnia_gif_key_title),
            summary = state.omniaGifKeyStatus.summary(),
            icon = CompoundIcons.Key(),
            color = OmniaSettingsStyle.Purple,
            onClick = { showOmniaGifKey = true },
        )
        if (showOmniaGifKey) {
            OmniaGifKeyDialog(
                status = state.omniaGifKeyStatus,
                hasSavedKey = state.omniaHasSavedGifKey,
                onSave = {
                    state.eventSink(PreferencesRootEvent.OmniaSetGifKey(it))
                    showOmniaGifKey = false
                },
                onDismiss = { showOmniaGifKey = false },
            )
        }
        // Omnia: ad blocking (posts marked as ads, the ads hidden lately, the ads reported).
        var showOmniaAdBlocking by rememberSaveable { mutableStateOf(false) }
        OmniaSettingsRow(
            title = stringResource(id = OmniaR.string.omnia_ad_blocking_title),
            summary = stringResource(OmniaR.string.omnia_settings_ad_blocking_summary),
            icon = CompoundIcons.VisibilityOff(),
            color = OmniaSettingsStyle.Pink,
            onClick = { showOmniaAdBlocking = true },
        )
        if (showOmniaAdBlocking) {
            OmniaAdBlockingDialog(
                settings = state.omniaAdSettings,
                recentlyHidden = state.omniaRecentlyHiddenAds,
                onSetHideMarked = { state.eventSink(PreferencesRootEvent.OmniaSetHideMarkedAds(it)) },
                onNotAnAd = { state.eventSink(PreferencesRootEvent.OmniaMarkNotAd(it.eventId)) },
                onRemoveReported = { state.eventSink(PreferencesRootEvent.OmniaRemoveReportedAd(it)) },
                onDismiss = { showOmniaAdBlocking = false },
            )
        }
        // Omnia: the delivery check (the networks' apps' notifications against the bridges).
        OmniaDeliveryCheckItem()
        // Omnia: this phone's calls shown on the user's other devices.
        OmniaCallRelayItem()
        // Omnia: clipboard sync across the user's other devices via the same relay.
        OmniaClipboardRelayItem()
    }
    OmniaSettingsGroup {
        OmniaSettingsRow(
            title = stringResource(id = OmniaR.string.omnia_settings_media_title),
            summary = stringResource(OmniaR.string.omnia_settings_media_summary),
            icon = CompoundIcons.Image(),
            color = OmniaSettingsStyle.Purple,
            onClick = onOpenMediaSettings,
        )
        OmniaSettingsRow(
            title = stringResource(id = OmniaR.string.omnia_settings_screen_lock_title),
            summary = stringResource(OmniaR.string.omnia_settings_screen_lock_summary),
            icon = CompoundIcons.Lock(),
            color = OmniaSettingsStyle.Amber,
            onClick = onOpenLockScreenSettings,
        )
        if (state.showLocationSettings) {
            OmniaSettingsRow(
                title = stringResource(id = OmniaR.string.omnia_settings_location_title),
                summary = stringResource(OmniaR.string.omnia_settings_location_summary),
                icon = CompoundIcons.LocationPin(),
                color = OmniaSettingsStyle.DeepOrange,
                onClick = onOpenLocationSettings,
            )
        }
    }
}

@Composable
private fun ColumnScope.GeneralSection(
    state: PreferencesRootState,
    onOpenAbout: () -> Unit,
    onOpenAnalytics: () -> Unit,
    onOpenLabs: () -> Unit,
    onOpenDeveloperSettings: () -> Unit,
) {
    OmniaSettingsGroup {
        if (state.showAnalyticsSettings) {
            OmniaSettingsRow(
                title = stringResource(id = CommonStrings.common_analytics),
                summary = stringResource(OmniaR.string.omnia_settings_analytics_summary),
                icon = CompoundIcons.Chart(),
                color = OmniaSettingsStyle.Blue,
                onClick = onOpenAnalytics,
            )
        }
        if (state.showLabsItem) {
            OmniaSettingsRow(
                title = stringResource(id = R.string.screen_labs_title),
                summary = stringResource(OmniaR.string.omnia_settings_labs_summary),
                icon = CompoundIcons.Labs(),
                color = OmniaSettingsStyle.Purple,
                onClick = onOpenLabs,
            )
        }
        OmniaSettingsRow(
            title = stringResource(id = CommonStrings.common_about),
            summary = stringResource(OmniaR.string.omnia_settings_about_summary),
            icon = CompoundIcons.Info(),
            color = OmniaSettingsStyle.Teal,
            onClick = onOpenAbout,
        )
        // Put developer settings at the end, so nothing bad happens if the user clicks 8 times to enable the entry
        AnimatedVisibility(
            visible = state.showDeveloperSettings,
        ) {
            DeveloperPreferencesView(onOpenDeveloperSettings)
        }
    }
}

@Composable
private fun ColumnScope.Footer(
    version: String,
    onClick: (() -> Unit)?,
) {
    Text(
        modifier = Modifier
            .align(Alignment.CenterHorizontally)
            .clickable(enabled = onClick != null, onClick = onClick ?: {})
            .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 24.dp),
        textAlign = TextAlign.Center,
        text = version,
        style = ElementTheme.typography.fontBodySmRegular,
        color = ElementTheme.colors.textSecondary,
    )
}

@Composable
private fun DeveloperPreferencesView(onOpenDeveloperSettings: () -> Unit) {
    OmniaSettingsRow(
        title = stringResource(id = OmniaR.string.omnia_settings_developer_options_title),
        icon = CompoundIcons.Code(),
        color = OmniaSettingsStyle.Grey,
        onClick = onOpenDeveloperSettings,
    )
}

@PreviewWithLargeHeight
@Composable
internal fun PreferencesRootViewLightPreview(@PreviewParameter(PreferencesRootStatePreviewParam::class) state: PreferencesRootState) =
    ElementPreviewLight(
        drawableFallbackForImages = CommonDrawables.sample_avatar,
    ) { ContentToPreview(state) }

@PreviewWithLargeHeight
@Composable
internal fun PreferencesRootViewDarkPreview(@PreviewParameter(PreferencesRootStatePreviewParam::class) state: PreferencesRootState) =
    ElementPreviewDark(
        drawableFallbackForImages = CommonDrawables.sample_avatar,
    ) { ContentToPreview(state) }

@ExcludeFromCoverage
@Composable
private fun ContentToPreview(state: PreferencesRootState) {
    PreferencesRootView(
        state = state,
        emojiPickerRenderer = NoOpEmojiPickerRenderer,
        onBackClick = {},
        onAddAccountClick = {},
        onSwitchToSession = {},
        onOpenAnalytics = {},
        onOpenDeveloperSettings = {},
        onOpenLocationSettings = {},
        onOpenMediaSettings = {},
        onOpenLabs = {},
        onOpenAbout = {},
        onOpenMessageTextSize = {},
        onOpenLockScreenSettings = {},
        onEditProfileClick = {},
        onSecureBackupClick = {},
        onManageAccountClick = {},
        onLinkNewDeviceClick = {},
        onOpenRageShake = {},
        onModerationAndSafetyClick = {},
        onOpenNotificationSettings = {},
        onSignOutClick = {},
        onDeactivateClick = {},
    )
}

private fun ThemeOption.omniaMode(): String = when (this) {
    ThemeOption.System -> OmniaMode.SYSTEM
    ThemeOption.Light -> OmniaMode.LIGHT
    ThemeOption.Dark, ThemeOption.Black -> OmniaMode.DARK
}
