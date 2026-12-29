/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import app.cash.molecule.RecompositionMode
import app.cash.molecule.moleculeFlow
import com.google.common.truth.Truth.assertThat
import io.element.android.compound.tokens.generated.SemanticColors
import io.element.android.libraries.designsystem.theme.messageFromMeBackground
import io.element.android.libraries.designsystem.theme.messageFromOtherBackground
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test

/**
 * Omnia's default colours are the desktop app's: `omnia-tokens.json` is the same file as omnia-windows'
 * `ui/src/theme/omnia-tokens.json`, checked there by `tokens.test.ts`. Change a colour in both apps and both copies.
 */
class OmniaTokensTest {
    private val shared = Json.parseToJsonElement(checkNotNull(javaClass.getResource("/omnia-tokens.json")).readText()).jsonObject

    @Test
    fun `dark colours are the shared ones`() = runTest {
        assertThat(tokensOf(omniaSemanticColors.dark)).isEqualTo(sharedTokens("dark"))
    }

    @Test
    fun `light colours are the shared ones`() = runTest {
        assertThat(tokensOf(omniaSemanticColors.light)).isEqualTo(sharedTokens("light"))
    }

    private fun sharedTokens(mode: String) = shared.getValue(mode).jsonObject.mapValues { it.value.jsonPrimitive.content }

    private suspend fun tokensOf(colors: SemanticColors): Map<String, String> {
        val (own, other) = moleculeFlow(RecompositionMode.Immediate) {
            colors.messageFromMeBackground to colors.messageFromOtherBackground
        }.first()
        return mapOf(
            "canvas" to colors.bgCanvasDefault,
            "surface" to colors.bgSubtleSecondary,
            "surface-strong" to colors.bgSubtlePrimary,
            "text" to colors.textPrimary,
            "text-secondary" to colors.textSecondary,
            "border" to colors.borderInteractivePrimary,
            "accent" to colors.bgAccentRest,
            "accent-hover" to colors.bgAccentHovered,
            "accent-pressed" to colors.bgAccentPressed,
            "critical" to colors.textCriticalPrimary,
            "success" to colors.iconSuccessPrimary,
            "bubble-own" to own,
            "bubble-other" to other,
        ).mapValues { it.value.hex() }
    }

    private fun Color.hex() = "#%06x".format(toArgb() and 0xFFFFFF)
}
