/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.messages.impl.omnia

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class OmniaReactionsOrderTest {
    private val list = listOf("👍", "❤️", "😂", "😮")

    @Test
    fun `moving forward puts the reaction where the target was`() {
        assertThat(omniaMoved(list, "👍", "😂")).containsExactly("❤️", "😂", "👍", "😮").inOrder()
    }

    @Test
    fun `moving back puts the reaction before the target`() {
        assertThat(omniaMoved(list, "😮", "❤️")).containsExactly("👍", "😮", "❤️", "😂").inOrder()
    }

    @Test
    fun `unknown reactions leave the list as it is`() {
        assertThat(omniaMoved(list, "🎉", "❤️")).isEqualTo(list)
        assertThat(omniaMoved(list, "👍", "🎉")).isEqualTo(list)
        assertThat(omniaMoved(list, "👍", "👍")).isEqualTo(list)
    }
}
