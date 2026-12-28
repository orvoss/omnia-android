/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.appnav

import androidx.compose.ui.unit.dp
import com.bumble.appyx.navmodel.backstack.BackStack
import com.bumble.appyx.navmodel.backstack.operation.push
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Test

class OmniaTwoPaneTest {
    @Test
    fun `tablets and open foldables have two panes, phones don't`() {
        assertThat(omniaHasTwoPanes(widthDp = 1280, heightDp = 800)).isTrue()
        assertThat(omniaHasTwoPanes(widthDp = 800, heightDp = 1280)).isTrue()
        assertThat(omniaHasTwoPanes(widthDp = 412, heightDp = 915)).isFalse()
        // A phone on its side.
        assertThat(omniaHasTwoPanes(widthDp = 915, heightDp = 412)).isFalse()
    }

    @Test
    fun `the list keeps a usable width`() {
        assertThat(omniaListPaneWidth(720)).isEqualTo(300.dp)
        assertThat(omniaListPaneWidth(1000)).isEqualTo(360.dp)
        assertThat(omniaListPaneWidth(1600)).isEqualTo(400.dp)
    }

    @Test
    fun `the list stays on screen under a chat with two panes, also when the window changes`() = runTest {
        val panes = OmniaPanesOnScreenResolver(hasTwoPanes = false)
        val backstack = BackStack(initialElement = "home", savedStateMap = null, screenResolver = panes)
        backstack.push("chat")
        backstack.onTransitionFinished(backstack.elements.value.map { it.key })
        fun onScreen() = backstack.screenState.value.onScreen.map { it.key.navTarget }
        assertThat(onScreen()).containsExactly("chat")

        panes.hasTwoPanes = true
        backstack.accept(OmniaPanesChanged())
        assertThat(onScreen()).containsExactly("home", "chat")

        panes.hasTwoPanes = false
        backstack.accept(OmniaPanesChanged())
        backstack.onTransitionFinished(backstack.elements.value.map { it.key })
        assertThat(onScreen()).containsExactly("chat")
    }
}
