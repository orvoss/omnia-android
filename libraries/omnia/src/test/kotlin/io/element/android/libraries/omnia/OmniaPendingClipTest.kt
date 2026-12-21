/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class OmniaPendingClipTest {
    private fun text(text: String) = OmniaClipboardPayload.Text(text, sha256 = "sha of $text")

    @Test
    fun `a waiting clip isn't kept past its age, its account or a newer clip`() {
        var now = 1_000L
        val pending = OmniaPendingClip { now }
        val generation = pending.startNew()
        val clip = OmniaPendingClip.Held(text("a"), "@a:x", generation, failedAt = now)
        assertThat(pending.hold(clip)).isTrue()
        assertThat(pending.take("@a:x")).isEqualTo(clip)
        assertThat(pending.isHolding).isFalse()

        // Put back after failing again, for the time left since it first failed.
        assertThat(pending.hold(clip)).isTrue()
        now += OmniaPendingClip.MAX_AGE_MS + 1
        assertThat(pending.take("@a:x")).isNull()

        val second = OmniaPendingClip.Held(text("b"), "@a:x", pending.startNew(), failedAt = now)
        pending.hold(second)
        assertThat(pending.take("@someone:else")).isNull()
        assertThat(pending.isHolding).isFalse()

        // Something newer was copied while it was being sent.
        val third = OmniaPendingClip.Held(text("c"), "@a:x", pending.startNew(), failedAt = now)
        pending.startNew()
        assertThat(pending.hold(third)).isFalse()
    }
}
