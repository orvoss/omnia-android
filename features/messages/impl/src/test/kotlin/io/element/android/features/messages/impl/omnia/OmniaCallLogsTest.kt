/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.messages.impl.omnia

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.omnia.R
import org.junit.Test

class OmniaCallLogsTest {
    @Test
    fun `the user's own calls offer to call again`() {
        assertThat(omniaCallActionLabelRes(isMine = true, missed = false)).isEqualTo(R.string.omnia_call_again)
        // An own call the other side didn't pick up is still the user's call.
        assertThat(omniaCallActionLabelRes(isMine = true, missed = true)).isEqualTo(R.string.omnia_call_again)
    }

    @Test
    fun `incoming calls offer to call back, answered or missed`() {
        assertThat(omniaCallActionLabelRes(isMine = false, missed = false)).isEqualTo(R.string.omnia_call_back)
        assertThat(omniaCallActionLabelRes(isMine = false, missed = true)).isEqualTo(R.string.omnia_call_back)
    }
}
