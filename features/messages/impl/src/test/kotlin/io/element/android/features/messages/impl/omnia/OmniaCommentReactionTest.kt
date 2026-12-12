/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.messages.impl.omnia

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.omnia.OmniaTelegramComment
import org.junit.Test

class OmniaCommentReactionTest {
    private fun comment(reactions: List<Pair<String, Int>>, chosen: List<String> = emptyList()) = OmniaTelegramComment(
        id = 1,
        sender = "Alice",
        text = "hi",
        timestamp = 0,
        links = emptyList(),
        media = null,
        link = null,
        reactions = reactions,
        chosen = chosen,
    )

    @Test
    fun `reacting adds one to that emoji`() {
        val result = comment(listOf("👍" to 2)).withOmniaReaction("👍")
        assertThat(result.reactions).containsExactly("👍" to 3)
        assertThat(result.chosen).containsExactly("👍")
    }

    @Test
    fun `a new reaction replaces the user's earlier one`() {
        val result = comment(listOf("👍" to 1, "❤️" to 1), chosen = listOf("👍")).withOmniaReaction("❤️")
        assertThat(result.reactions).containsExactly("❤️" to 2)
        assertThat(result.chosen).containsExactly("❤️")
    }

    @Test
    fun `taking it back removes it`() {
        val result = comment(listOf("🔥" to 4, "👍" to 1), chosen = listOf("🔥")).withOmniaReaction(null)
        assertThat(result.reactions).containsExactly("🔥" to 3, "👍" to 1).inOrder()
        assertThat(result.chosen).isEmpty()
    }
}
