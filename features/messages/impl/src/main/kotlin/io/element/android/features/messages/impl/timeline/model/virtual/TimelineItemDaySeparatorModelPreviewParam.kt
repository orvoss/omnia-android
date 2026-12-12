/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2023-2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.messages.impl.timeline.model.virtual

import androidx.compose.ui.tooling.preview.PreviewParameterProvider

class TimelineItemDaySeparatorModelPreviewParam : PreviewParameterProvider<TimelineItemDaySeparatorModel> {
    override val values = sequenceOf(
        aTimelineItemDaySeparatorModel("Today"),
        aTimelineItemDaySeparatorModel("March 6, 2023"),
        // Omnia: a new day with its first message's time, and a gap between messages.
        TimelineItemDaySeparatorModel(formattedDate = "Yesterday", omniaTime = "9:15 pm"),
        TimelineItemDaySeparatorModel(formattedDate = "3:42 pm", omniaTimeGap = true),
    )
}

fun aTimelineItemDaySeparatorModel(formattedDate: String) = TimelineItemDaySeparatorModel(
    formattedDate = formattedDate
)
