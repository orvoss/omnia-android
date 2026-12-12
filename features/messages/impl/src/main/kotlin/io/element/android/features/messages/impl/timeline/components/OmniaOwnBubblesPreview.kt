/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.messages.impl.timeline.components

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import io.element.android.features.messages.impl.timeline.aTimelineItemEvent
import io.element.android.features.messages.impl.timeline.di.LocalTimelineItemPresenterFactories
import io.element.android.features.messages.impl.timeline.di.aFakeTimelineItemPresenterFactories
import io.element.android.features.messages.impl.timeline.model.TimelineItemGroupPosition
import io.element.android.features.messages.impl.timeline.model.event.aTimelineItemAudioContent
import io.element.android.features.messages.impl.timeline.model.event.aTimelineItemFileContent
import io.element.android.features.messages.impl.timeline.model.event.aTimelineItemPollContent
import io.element.android.features.messages.impl.timeline.model.event.aTimelineItemVoiceContent
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.matrix.ui.media.contentvalidation.LocalEventContentValidationState
import io.element.android.libraries.matrix.ui.media.contentvalidation.NoopEventContentValidationCache

/** Omnia: your own (purple) bubbles with each kind of content, to check they read well on the bubble colour. */
@PreviewsDayNight
@Composable
internal fun OmniaOwnBubblesPreview() = ElementPreview {
    CompositionLocalProvider(
        LocalEventContentValidationState provides NoopEventContentValidationCache(),
        LocalTimelineItemPresenterFactories provides aFakeTimelineItemPresenterFactories(),
    ) {
        Column {
            listOf(
                aTimelineItemPollContent(),
                aTimelineItemFileContent(),
                aTimelineItemVoiceContent(),
                aTimelineItemAudioContent(),
            ).forEach { content ->
                ATimelineItemEventRow(event = aTimelineItemEvent(isMine = true, content = content, groupPosition = TimelineItemGroupPosition.None))
            }
        }
    }
}
