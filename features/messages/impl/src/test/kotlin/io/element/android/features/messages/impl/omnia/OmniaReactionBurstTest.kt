/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.messages.impl.omnia

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class OmniaReactionBurstTest {
    @Test
    fun `each kind of emoji gets its own animation`() {
        assertThat(omniaBurstStyleOf("❤️")).isEqualTo(OmniaBurstStyle.Love)
        assertThat(omniaBurstStyleOf("❤")).isEqualTo(OmniaBurstStyle.Love)
        assertThat(omniaBurstStyleOf("😂")).isEqualTo(OmniaBurstStyle.Laugh)
        assertThat(omniaBurstStyleOf("😮")).isEqualTo(OmniaBurstStyle.Wow)
        assertThat(omniaBurstStyleOf("😢")).isEqualTo(OmniaBurstStyle.Sad)
        assertThat(omniaBurstStyleOf("😡")).isEqualTo(OmniaBurstStyle.Angry)
        assertThat(omniaBurstStyleOf("🔥")).isEqualTo(OmniaBurstStyle.Fire)
        assertThat(omniaBurstStyleOf("🎉")).isEqualTo(OmniaBurstStyle.Party)
        assertThat(omniaBurstStyleOf("🦄")).isEqualTo(OmniaBurstStyle.Pop)
        assertThat(omniaBurstStyleOf("not an emoji")).isEqualTo(OmniaBurstStyle.Pop)
    }

    @Test
    fun `skin tones don't change the animation`() {
        assertThat(omniaBurstStyleOf("👍🏽")).isEqualTo(OmniaBurstStyle.Approve)
        assertThat(omniaBurstStyleOf("👏🏻")).isEqualTo(OmniaBurstStyle.Approve)
    }

    @Test
    fun `a reaction plays once`() {
        val reaction = OmniaNewestReaction(key = "👍", senderId = "@alice:example.org", timestamp = 1)
        assertThat(OmniaPlayedReactionBursts.claim("\$burst-test", reaction)).isTrue()
        assertThat(OmniaPlayedReactionBursts.claim("\$burst-test", reaction)).isFalse()
        assertThat(OmniaPlayedReactionBursts.claim("\$burst-test", reaction.copy(senderId = "@bob:example.org"))).isTrue()
    }
}
