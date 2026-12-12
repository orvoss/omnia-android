/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class MergeSuggestionsTest {
    private fun matches(a: Set<String>, b: Set<String>) = a.intersect(b).isNotEmpty()

    @Test
    fun `the same name on two networks matches, ignoring case, accents and suffixes`() {
        assertThat(matches(mergeKeys("Zoë Smith", emptyList()), mergeKeys("zoe smith (Signal)", emptyList()))).isTrue()
        assertThat(matches(mergeKeys("Zoë Smith", emptyList()), mergeKeys("Zoe Smithers", emptyList()))).isFalse()
    }

    @Test
    fun `a phone number matches a WhatsApp ghost's number, in any format`() {
        val whatsApp = mergeKeys("Mum", listOf("@whatsapp_61400111222:example.com"))
        val sms = mergeKeys("0400 111 222", listOf("@gmessages_1.42:example.com"))
        assertThat(matches(whatsApp, sms)).isTrue()
    }

    @Test
    fun `placeholder names don't match`() {
        assertThat(mergeKeys("Unknown user", emptyList())).isEmpty()
        assertThat(mergeKeys(null, emptyList())).isEmpty()
    }
}
