/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.features.messages.impl.omnia

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import io.element.android.compound.theme.ElementTheme
import io.element.android.features.messages.impl.R
import io.element.android.features.messages.impl.timeline.DefaultTimelineSampleRenderer
import io.element.android.features.messages.impl.timeline.aTimelineItemEvent
import io.element.android.features.messages.impl.timeline.model.event.aTimelineItemTextContent
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.omnia.OmniaLinkPreviews
import io.element.android.libraries.preferences.api.store.MessageTextSize
import io.element.android.tests.testutils.robolectric.RobolectricTest
import io.element.android.tests.testutils.setSafeContent
import org.junit.Test

class OmniaLinkPreviewViewsTest : RobolectricTest() {
    @Test
    fun `timeline sample renders without reading debugInfo`() = runAndroidComposeUiTest<ComponentActivity> {
        setSafeContent {
            ElementTheme {
                DefaultTimelineSampleRenderer().Render(
                    textSizeSp = MessageTextSize.DEFAULT,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        val question = activity!!.getString(R.string.screen_timeline_sample_question)
        onAllNodesWithText(question).onFirst().assertIsDisplayed()
        onNodeWithText("Today").assertIsDisplayed()
    }

    @Test
    fun `OmniaWithLinkPreview skips debugInfo for deleted events even when previews are provided`() = runAndroidComposeUiTest<ComponentActivity> {
        val event = aTimelineItemEvent(
            content = aTimelineItemTextContent(body = "https://example.com"),
        ).copy(
            omniaDeleted = true,
            timelineItemDebugInfoProvider = { error("debugInfo should not be read") },
        )
        setSafeContent {
            ElementTheme {
                CompositionLocalProvider(LocalOmniaLinkPreviews provides OmniaLinkPreviewsState(OmniaLinkPreviews.None) {}) {
                    OmniaWithLinkPreview(event = event, onLongClick = {}) {
                        Text("Deleted body")
                    }
                }
            }
        }
        onNodeWithText("Deleted body").assertIsDisplayed()
    }
}
