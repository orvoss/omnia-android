/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import androidx.compose.ui.graphics.Color
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.designsystem.theme.OmniaAppearanceSettings
import io.element.android.libraries.designsystem.theme.OmniaMode
import org.junit.Test

class OmniaAppearanceSyncTest {
    @Test
    fun `settings round-trip through account data`() {
        val settings = OmniaAppearanceSettings(
            accent = Color(0xFF7B5CF5),
            myBubble = Color(0x80123456),
            darkBackground = Color.Black,
            showMessageTimes = true,
        )
        val content = AccountDataOmniaAppearanceSync.serialize(settings, changedAt = 42)
        assertThat(content).contains("\"accent\":\"#FF7B5CF5\"")
        assertThat(AccountDataOmniaAppearanceSync.parse(content)).isEqualTo(settings to 42L)
    }

    @Test
    fun `bad content reads as none or defaults`() {
        assertThat(AccountDataOmniaAppearanceSync.parse("not json")).isNull()
        assertThat(AccountDataOmniaAppearanceSync.parse("""{"accent": "purple"}""")).isEqualTo(OmniaAppearanceSettings() to 0L)
    }

    @Test
    fun `light or dark syncs, an unknown mode reads as none`() {
        val settings = OmniaAppearanceSettings(mode = OmniaMode.DARK)
        val content = AccountDataOmniaAppearanceSync.serialize(settings, changedAt = 7)
        assertThat(content).contains("\"mode\":\"dark\"")
        assertThat(AccountDataOmniaAppearanceSync.parse(content)).isEqualTo(settings to 7L)
        assertThat(AccountDataOmniaAppearanceSync.parse("""{"mode": "sepia"}""")).isEqualTo(OmniaAppearanceSettings() to 0L)
    }
}
