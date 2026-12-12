/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2023-2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.designsystem.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.graphics.Color
import io.element.android.compound.annotations.CoreColorToken
import io.element.android.compound.previews.ColorListPreview
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.SemanticColors
import io.element.android.compound.tokens.generated.internal.DarkColorTokens
import io.element.android.compound.tokens.generated.internal.LightColorTokens
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import kotlinx.collections.immutable.persistentMapOf

/**
 * Room list.
 */
val SemanticColors.roomListRoomName
    get() = textPrimary

val SemanticColors.roomListRoomMessage
    get() = textSecondary

val SemanticColors.roomListRoomMessageDate
    get() = textSecondary

val SemanticColors.placeholderBackground
    get() = bgSubtleSecondary

// This color is not present in Semantic color, so put hard-coded value for now
@OptIn(CoreColorToken::class)
// Omnia: your own messages are purple, like Beeper's coloured bubbles (white text inside, see libraries/omnia/OmniaColors).
// Omnia: or the colour picked in Settings (OmniaAppearance), else the accent picked there, else the VS Code theme's
// Omnia: (its saved bubble colour, else its accent).
// Omnia: a themed chat's own colour comes first (LocalOmniaChatBubbleColors), so this reads the composition.
val SemanticColors.messageFromMeBackground
    @Composable @ReadOnlyComposable
    get() = LocalOmniaChatBubbleColors.current?.myBubble
        ?: OmniaAppearance.current.let { it.myBubble ?: it.accent ?: it.theme?.forMode(isDark = !isLight)?.roles?.myBubble }
        ?: if (isLight) LightColorTokens.colorPurple900 else DarkColorTokens.colorPurple800

// This color is not present in Semantic color, so put hard-coded value for now
@OptIn(CoreColorToken::class)
// Omnia: or the colour picked in Settings (OmniaAppearance), else the VS Code theme's.
val SemanticColors.messageFromOtherBackground
    @Composable @ReadOnlyComposable
    get() = LocalOmniaChatBubbleColors.current?.otherBubble
        ?: OmniaAppearance.current.let { it.otherBubble ?: it.theme?.forMode(isDark = !isLight)?.roles?.otherBubble }
        // Omnia: dark mode's grey is tinted like omnia's dark surfaces (OmniaColors).
        ?: if (isLight) LightColorTokens.colorGray300 else Color(0xFF25252F)

// This color is not present in Semantic color, so put hard-coded value for now
@OptIn(CoreColorToken::class)
val SemanticColors.progressIndicatorTrackColor
    get() = if (isLight) LightColorTokens.colorAlphaGray500 else DarkColorTokens.colorAlphaGray500

// Temporary color, which is not in the token right now
val SemanticColors.temporaryColorBgSpecial
    get() = if (isLight) Color(0xFFE4E8F0) else Color(0xFF3A4048)

// This color is not present in Semantic color, so put hard-coded value for now
@OptIn(CoreColorToken::class)
val SemanticColors.pinDigitBg
    get() = if (isLight) LightColorTokens.colorGray300 else DarkColorTokens.colorGray400

@OptIn(CoreColorToken::class)
val SemanticColors.pinnedMessageBannerIndicator
    get() = if (isLight) LightColorTokens.colorAlphaGray600 else DarkColorTokens.colorAlphaGray600

@OptIn(CoreColorToken::class)
val SemanticColors.pinnedMessageBannerBorder
    get() = if (isLight) LightColorTokens.colorAlphaGray400 else DarkColorTokens.colorAlphaGray400

val SemanticColors.floatingDateBadgeBackground
    get() = if (isLight) bgCanvasDefault else bgSubtlePrimary

@PreviewsDayNight
@Composable
internal fun ColorAliasesPreview() = ElementPreview {
    ColorListPreview(
        backgroundColor = Color.Black,
        foregroundColor = Color.White,
        colors = persistentMapOf(
            "roomListRoomName" to ElementTheme.colors.roomListRoomName,
            "roomListRoomMessage" to ElementTheme.colors.roomListRoomMessage,
            "roomListRoomMessageDate" to ElementTheme.colors.roomListRoomMessageDate,
            "placeholderBackground" to ElementTheme.colors.placeholderBackground,
            "messageFromMeBackground" to ElementTheme.colors.messageFromMeBackground,
            "messageFromOtherBackground" to ElementTheme.colors.messageFromOtherBackground,
            "progressIndicatorTrackColor" to ElementTheme.colors.progressIndicatorTrackColor,
            "temporaryColorBgSpecial" to ElementTheme.colors.temporaryColorBgSpecial,
        )
    )
}
