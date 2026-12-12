/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2023-2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.preferences.impl.root

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.res.stringResource
import io.element.android.features.preferences.impl.R
import io.element.android.features.preferences.impl.account.PreferencesAccountState
import io.element.android.features.preferences.impl.userstatus.UserStatusState
import io.element.android.libraries.designsystem.components.preferences.DropdownOption
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarMessage
import io.element.android.libraries.matrix.api.user.MatrixUser
import io.element.android.libraries.matrix.ui.components.switchaccount.OtherAccount
import io.element.android.libraries.omnia.OmniaAdSettings
import io.element.android.libraries.omnia.OmniaGeminiKeyTest
import io.element.android.libraries.omnia.OmniaGifKeyStatus
import io.element.android.libraries.omnia.OmniaHiddenAd
import io.element.android.libraries.omnia.OmniaSyncedThemes
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf

data class PreferencesRootState(
    val myUser: MatrixUser,
    val theme: ThemeOption,
    val messageTextSize: Int,
    val preferencesAccountState: PreferencesAccountState,
    val availableThemeOptions: ImmutableList<ThemeOption>,
    val userStatusState: UserStatusState?,
    val version: String,
    val isMultiAccountEnabled: Boolean,
    val isOtherAccountsSectionExpanded: Boolean,
    val otherSessions: ImmutableList<OtherAccount>,
    val showAnalyticsSettings: Boolean,
    val showDeveloperSettings: Boolean,
    val showLabsItem: Boolean,
    val showLocationSettings: Boolean,
    val snackbarMessage: SnackbarMessage?,
    val eventSink: (PreferencesRootEvent) -> Unit,
    // Omnia: ad blocking's settings and the ads hidden lately.
    val omniaAdSettings: OmniaAdSettings = OmniaAdSettings(),
    val omniaRecentlyHiddenAds: ImmutableList<OmniaHiddenAd> = persistentListOf(),
    // Omnia: whether a Gemini key is set for translation.
    val omniaHasGeminiKey: Boolean = false,
    // Omnia: the imported VS Code themes, synced between devices (null in previews).
    val omniaSyncedThemes: OmniaSyncedThemes? = null,
    val omniaGeminiKeyTest: OmniaGeminiKeyTest? = null,
    // Omnia: whether link preview cards are shown under links in chats.
    val omniaLinkPreviews: Boolean = true,
    // Omnia: where the GIF picker's KLIPY key comes from, and whether the user saved one.
    val omniaGifKeyStatus: OmniaGifKeyStatus = OmniaGifKeyStatus.NotSet,
    val omniaHasSavedGifKey: Boolean = false,
)

enum class ThemeOption : DropdownOption {
    System {
        @Composable
        @ReadOnlyComposable
        override fun getText(): String = stringResource(R.string.theme_system)
    },

    Light {
        @Composable
        @ReadOnlyComposable
        override fun getText(): String = stringResource(R.string.theme_light)
    },

    Dark {
        @Composable
        @ReadOnlyComposable
        override fun getText(): String = stringResource(R.string.theme_dark)
    },

    Black {
        @Composable
        @ReadOnlyComposable
        override fun getText(): String = stringResource(R.string.theme_black)
    }
}
