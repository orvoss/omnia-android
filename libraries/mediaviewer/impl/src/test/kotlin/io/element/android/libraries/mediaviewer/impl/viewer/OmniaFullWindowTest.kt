@file:OptIn(ExperimentalTestApi::class)

/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.mediaviewer.impl.viewer

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertLeftPositionInRootIsEqualTo
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.unit.dp
import com.bumble.appyx.core.node.LocalNodeTargetVisibility
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.architecture.LocalOmniaPanes
import io.element.android.libraries.architecture.OmniaFullWindow
import io.element.android.libraries.architecture.OmniaOverlayBox
import io.element.android.libraries.architecture.OmniaTakesFullWindow
import io.element.android.libraries.architecture.omniaRightPane
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test

class OmniaFullWindowTest : RobolectricTest() {
    @Test
    fun `a photo takes the whole window, and only the chat right under it keeps to its pane`() = runAndroidComposeUiTest<ComponentActivity> {
        val panes = OmniaFullWindow(listWidth = 100.dp)
        var showsPhoto by mutableStateOf(false)
        setContent {
            CompositionLocalProvider(LocalOmniaPanes provides panes) {
                // A flow in another's back stack, like the media gallery in a chat's details.
                OmniaOverlayBox(
                    backstack = { outer ->
                        OmniaOverlayBox(
                            backstack = { Box(it.fillMaxSize().testTag("chat")) },
                            overlay = {
                                if (showsPhoto) {
                                    OmniaTakesFullWindow()
                                    Box(Modifier.fillMaxSize().testTag("photo"))
                                }
                            },
                            modifier = outer,
                        )
                    },
                    overlay = {},
                )
            }
        }
        onNodeWithTag("chat").assertLeftPositionInRootIsEqualTo(0.dp)
        assertThat(panes.isTaken).isFalse()

        showsPhoto = true
        waitForIdle()
        assertThat(panes.isTaken).isTrue()
        onNodeWithTag("photo").assertLeftPositionInRootIsEqualTo(0.dp)
        onNodeWithTag("chat").assertLeftPositionInRootIsEqualTo(100.dp)

        showsPhoto = false
        waitForIdle()
        assertThat(panes.isTaken).isFalse()
        onNodeWithTag("chat").assertLeftPositionInRootIsEqualTo(0.dp)
    }

    @Test
    fun `the pane on top widens though its modifier is kept from when it was opened`() = runAndroidComposeUiTest<ComponentActivity> {
        val panes = OmniaFullWindow(listWidth = 100.dp)
        val top = Modifier.omniaRightPane(panes, isOnTop = { true })
        val under = Modifier.omniaRightPane(panes, isOnTop = { false })
        setContent {
            Box {
                Box(under.fillMaxSize().testTag("under"))
                Box(top.fillMaxSize().testTag("top"))
            }
        }
        onNodeWithTag("top").assertLeftPositionInRootIsEqualTo(100.dp)

        runOnIdle { panes.take() }
        onNodeWithTag("top").assertLeftPositionInRootIsEqualTo(0.dp)
        onNodeWithTag("under").assertLeftPositionInRootIsEqualTo(100.dp)

        runOnIdle { panes.release() }
        onNodeWithTag("top").assertLeftPositionInRootIsEqualTo(100.dp)
    }

    @Test
    fun `as a screen of its own a photo has the whole window until it starts to leave`() = runAndroidComposeUiTest<ComponentActivity> {
        val panes = OmniaFullWindow(listWidth = 100.dp)
        var isTarget by mutableStateOf(true)
        setContent {
            CompositionLocalProvider(LocalOmniaPanes provides panes, LocalNodeTargetVisibility provides isTarget) { OmniaTakesFullWindow() }
        }
        waitForIdle()
        assertThat(panes.isTaken).isTrue()

        isTarget = false
        waitForIdle()
        assertThat(panes.isTaken).isFalse()
    }
}
