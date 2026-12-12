/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class OmniaDisplayNamesTest {
    @Test
    fun `the WhatsApp suffix is dropped`() {
        assertThat(OmniaDisplayNames.clean("Alice (WA)")).isEqualTo("Alice")
    }

    @Test
    fun `the suffix is dropped from every name in a chat named after its people`() {
        assertThat(OmniaDisplayNames.clean("Alice (WA), Bob (WA) and Carol")).isEqualTo("Alice, Bob and Carol")
    }

    @Test
    fun `other names are left alone`() {
        assertThat(OmniaDisplayNames.clean("Alice")).isEqualTo("Alice")
        assertThat(OmniaDisplayNames.clean("Dr (Wa) Who")).isEqualTo("Dr (Wa) Who")
        assertThat(OmniaDisplayNames.clean(null as String?)).isNull()
    }

    @Test
    fun `a name that is only the suffix is kept`() {
        assertThat(OmniaDisplayNames.clean("(WA)")).isEqualTo("(WA)")
    }
}
