/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.designsystem.theme

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/**
 * Omnia: a chat theme's bubble colours (Google Messages' chat themes, `OmniaChatThemes` in libraries/omnia), provided over
 * a themed chat screen. [messageFromMeBackground] and [messageFromOtherBackground] use them before the app-wide ones.
 */
@Immutable
data class OmniaChatBubbleColors(
    val myBubble: Color,
    val otherBubble: Color,
)

val LocalOmniaChatBubbleColors = staticCompositionLocalOf<OmniaChatBubbleColors?> { null }
