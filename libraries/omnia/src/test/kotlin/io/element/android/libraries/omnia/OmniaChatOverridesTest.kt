/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.RoomId
import org.junit.Test

class OmniaChatOverridesTest {
    private val a = RoomId("!a:example.com")
    private val b = RoomId("!b:example.com")

    @Test
    fun `overrides survive being stored`() {
        val overrides = mapOf(
            a to OmniaChatOverride(name = "Mum", avatar = "mxc://example.com/abc"),
            b to OmniaChatOverride(name = "Work"),
        )
        assertThat(OmniaChatOverrides.parse(OmniaChatOverrides.serialize(overrides))).isEqualTo(overrides)
    }

    @Test
    fun `a photo alone survives being stored`() {
        val overrides = mapOf(a to OmniaChatOverride(avatar = "mxc://example.com/abc"))
        assertThat(OmniaChatOverrides.parse(OmniaChatOverrides.serialize(overrides))).isEqualTo(overrides)
    }

    @Test
    fun `bad stored data is ignored`() {
        assertThat(OmniaChatOverrides.parse("not json")).isEmpty()
        assertThat(OmniaChatOverrides.parse("""{"rooms":3}""")).isEmpty()
        val content = """{"rooms":{"not a room":{"name":"x"},"${a.value}":{"name":"Mum","avatar":5},"${b.value}":{},"!c:x.y":"no"}}"""
        assertThat(OmniaChatOverrides.parse(content)).containsExactly(a, OmniaChatOverride(name = "Mum", avatar = "5"))
    }

    @Test
    fun `an entry is removed when both name and photo are cleared`() {
        val start = mapOf(a to OmniaChatOverride(name = "Mum", avatar = "mxc://x/y"))
        val nameCleared = OmniaChatOverrides.withOverride(start, a) { it.copy(name = null) }
        assertThat(nameCleared).containsExactly(a, OmniaChatOverride(avatar = "mxc://x/y"))
        val bothCleared = OmniaChatOverrides.withOverride(nameCleared, a) { it.copy(avatar = null) }
        assertThat(bothCleared).isEmpty()
    }

    @Test
    fun `a name can be set on a chat with no entry`() {
        val result = OmniaChatOverrides.withOverride(emptyMap(), b) { it.copy(name = "Work") }
        assertThat(result).containsExactly(b, OmniaChatOverride(name = "Work"))
    }
}
