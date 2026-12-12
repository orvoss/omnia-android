/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.home.impl.omnia

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class OmniaBarViewsTest {
    @Test
    fun `lists are added at the end and moved up one place at a time`() {
        val bar = OmniaBarViews(preferences = null)
        assertThat(bar.views).containsExactly(OmniaView.Inbox, OmniaView.Archive, OmniaView.Reminders, OmniaView.LowPriority).inOrder()
        bar.setInBar(OmniaView.Archive, inBar = false)
        bar.setInBar(OmniaView.Hidden, inBar = true)
        assertThat(bar.views).containsExactly(OmniaView.Inbox, OmniaView.Reminders, OmniaView.LowPriority, OmniaView.Hidden).inOrder()
        // Full: a fifth isn't added.
        bar.setInBar(OmniaView.Requests, inBar = true)
        assertThat(bar.views).doesNotContain(OmniaView.Requests)
        bar.moveUp(OmniaView.Hidden)
        assertThat(bar.views).containsExactly(OmniaView.Inbox, OmniaView.Reminders, OmniaView.Hidden, OmniaView.LowPriority).inOrder()
        bar.moveUp(OmniaView.Inbox)
        assertThat(bar.views.first()).isEqualTo(OmniaView.Inbox)
    }

    @Test
    fun `a synced list is taken in its order, unknown ids left out`() {
        val bar = OmniaBarViews(preferences = null)
        bar.applySynced(listOf("low_priority", "stories", "inbox", "inbox"))
        assertThat(bar.views).containsExactly(OmniaView.LowPriority, OmniaView.Inbox).inOrder()
        assertThat(OmniaView.entries.map { it.syncId }.toSet()).hasSize(OmniaView.entries.size)
    }
}
