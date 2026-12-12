/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.messages.impl.omnia

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class OmniaReactionGoogleTest {
    @Test
    fun `names follow Noto's file names, with and without the emoji selector`() {
        assertThat(omniaGoogleAnimationNames("😂")).containsExactly("1f602", "1f602_fe0f").inOrder()
        assertThat(omniaGoogleAnimationNames("❤️")).containsExactly("2764", "2764_fe0f").inOrder()
        assertThat(omniaGoogleAnimationNames("❤‍🔥")).containsExactly("2764_200d_1f525", "2764_fe0f_200d_1f525").inOrder()
    }

    @Test
    fun `skin tones don't change the name`() {
        assertThat(omniaGoogleAnimationNames("👍🏽")).isEqualTo(omniaGoogleAnimationNames("👍"))
    }

    @Test
    fun `an emoji with no bundled file has no asset`() {
        assertThat(omniaGoogleAnimationAsset("💢", setOf("1f602"))).isNull()
    }

    @Test
    fun `the bundled file is found by either name`() {
        assertThat(omniaGoogleAnimationAsset("❤️", setOf("2764_fe0f"))).isEqualTo("omnia_reactions/2764_fe0f.json")
        assertThat(omniaGoogleAnimationAsset("😂", setOf("1f602"))).isEqualTo("omnia_reactions/1f602.json")
    }
}
