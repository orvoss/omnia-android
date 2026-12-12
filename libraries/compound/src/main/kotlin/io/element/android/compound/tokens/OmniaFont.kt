/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.compound.tokens

import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.font.DeviceFontFamilyName
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight

/**
 * Omnia: the app's font, like Beeper's: Google Sans Text, which Pixel phones (and some others) have built in. Phones
 * without it fall back to the default font (Roboto), as before. Used by every text style in `TypographyTokens`.
 */
@OptIn(ExperimentalTextApi::class)
val omniaFontFamily: FontFamily = FontFamily(
    // Some phones have one family with every weight, others (Pixels) a family per weight: try the latter first.
    Font(DeviceFontFamilyName("google-sans-text"), FontWeight.Normal),
    Font(DeviceFontFamilyName("google-sans-text-medium"), FontWeight.Medium),
    Font(DeviceFontFamilyName("google-sans-text"), FontWeight.Medium),
    Font(DeviceFontFamilyName("google-sans-text-bold"), FontWeight.SemiBold),
    Font(DeviceFontFamilyName("google-sans-text"), FontWeight.SemiBold),
    Font(DeviceFontFamilyName("google-sans-text-bold"), FontWeight.Bold),
    Font(DeviceFontFamilyName("google-sans-text"), FontWeight.Bold),
)
