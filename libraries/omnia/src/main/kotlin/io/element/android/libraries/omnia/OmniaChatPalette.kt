/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

@file:SuppressLint("RestrictedApi")

package io.element.android.libraries.omnia

import android.annotation.SuppressLint
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import com.google.android.material.color.utilities.Hct
import com.google.android.material.color.utilities.QuantizerCelebi
import com.google.android.material.color.utilities.SchemeContent
import com.google.android.material.color.utilities.Score

/**
 * A chat theme's colours in one mode, made from one seed colour the way Google Messages' chat themes are: Material You's
 * scheme for that colour (`SchemeContent`, which keeps the seed's own colourfulness, so a picked swatch or a photo's
 * colour stays recognisable).
 */
@Immutable
data class OmniaChatPalette(
    /** Your own bubbles: strong, with white text (omnia's coloured bubbles). */
    val myBubble: Color,
    /** Others' bubbles: a pale (light) or deep (dark) tint of the theme. */
    val otherBubble: Color,
    /** The chat's background when there's no photo. */
    val background: Color,
    /** Buttons, links, the send button (dark enough for their white icons in both modes). */
    val accent: Color,
) {
    companion object {
        fun from(seed: Int, isDark: Boolean): OmniaChatPalette {
            val scheme = SchemeContent(Hct.fromInt(seed), isDark, 0.0)
            return if (isDark) {
                OmniaChatPalette(
                    myBubble = Color(scheme.primaryPalette.tone(40)),
                    otherBubble = Color(scheme.secondaryPalette.tone(25)),
                    background = Color(scheme.neutralPalette.tone(6)),
                    accent = Color(scheme.primaryPalette.tone(50)),
                )
            } else {
                OmniaChatPalette(
                    myBubble = Color(scheme.primaryPalette.tone(40)),
                    otherBubble = Color(scheme.secondaryPalette.tone(90)),
                    background = Color(scheme.neutralPalette.tone(96)),
                    accent = Color(scheme.primaryPalette.tone(40)),
                )
            }
        }

        /**
         * The colour a theme for a photo should be made from: Material You's choice for a wallpaper (the image's colours
         * quantised and scored for how much they stand out), or [fallback] for a photo without any (black and white).
         * [pixels] are ARGB, best from a small copy of the photo (a few thousand pixels are plenty).
         */
        fun seedOf(pixels: IntArray, fallback: Int = OmniaChatThemes.PRESETS.first()): Int {
            if (pixels.isEmpty()) return fallback
            val quantized = QuantizerCelebi.quantize(pixels, MAX_COLORS)
            return Score.score(quantized, 1, fallback, true).firstOrNull() ?: fallback
        }

        private const val MAX_COLORS = 128
    }
}
