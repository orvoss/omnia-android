/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.messages.impl.omnia

import androidx.compose.ui.geometry.isUnspecified
import coil3.compose.AsyncImagePainter
import kotlin.math.abs

/**
 * Omnia: the loaded picture's own shape (width / height) when the event's [declared] one is missing or more than 5% off,
 * else null. Bridges often get it wrong (a reel's preview is 9:16 but sent with no size, or a square's), which left the
 * bubble's colour showing around the picture.
 */
fun omniaLoadedAspectRatio(state: AsyncImagePainter.State, declared: Float?): Float? {
    val size = (state as? AsyncImagePainter.State.Success)?.painter?.intrinsicSize ?: return null
    if (size.isUnspecified || size.width <= 0f || size.height <= 0f) return null
    val actual = size.width / size.height
    return actual.takeIf { declared == null || abs(actual / declared - 1f) > 0.05f }
}
