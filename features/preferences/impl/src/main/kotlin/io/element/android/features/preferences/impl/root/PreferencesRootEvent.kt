/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2024, 2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.preferences.impl.root

import io.element.android.libraries.omnia.OmniaReportedAd

sealed interface PreferencesRootEvent {
    data object OnVersionInfoClick : PreferencesRootEvent
    data object ToggleOtherAccountsExpanded : PreferencesRootEvent
    data class SetTheme(val theme: ThemeOption) : PreferencesRootEvent

    // Omnia: ad blocking.
    data class OmniaRemoveReportedAd(val ad: OmniaReportedAd) : PreferencesRootEvent
    data class OmniaMarkNotAd(val eventId: String) : PreferencesRootEvent
    data class OmniaSetHideMarkedAds(val hide: Boolean) : PreferencesRootEvent

    // Omnia: translation's Gemini key (empty removes it).
    data class OmniaSetGeminiKey(val key: String) : PreferencesRootEvent

    // Omnia: tries a Gemini key (blank: the saved one).
    data class OmniaTestGeminiKey(val key: String) : PreferencesRootEvent

    // Omnia: link preview cards under links in chats, on or off.
    data class OmniaSetLinkPreviews(val enabled: Boolean) : PreferencesRootEvent

    // Omnia: the GIF picker's KLIPY key (empty removes the saved one).
    data class OmniaSetGifKey(val key: String) : PreferencesRootEvent
}
