/*
 * Copyright (c) 2026 Element Creations Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.designsystem.components.media

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput

/**
 * Omnia: seeking in a waveform by a horizontal drag or a quick tap, without taking the touch away from the message
 * around it, so a long press on a voice message still opens its menu (upstream's touch filter took every touch).
 */
internal fun Modifier.omniaWaveformSeek(
    waveformWidthPx: () -> Float,
    onUpdateSeekProgress: (Float?) -> Unit,
    onCommitSeek: (Float) -> Unit,
): Modifier = pointerInput(Unit) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        val width = waveformWidthPx()
        if (width <= 0f || seekProgressFromPointerX(down.position.x, width) == null) return@awaitEachGesture
        fun progressAt(x: Float) = x.coerceIn(0f, width) / width
        val drag = awaitHorizontalTouchSlopOrCancellation(down.id) { change, _ -> change.consume() }
        if (drag != null) {
            var progress = progressAt(drag.position.x)
            onUpdateSeekProgress(progress)
            val completed = horizontalDrag(drag.id) { change ->
                change.consume()
                progress = progressAt(change.position.x)
                onUpdateSeekProgress(progress)
            }
            onUpdateSeekProgress(null)
            if (completed) onCommitSeek(progress)
        } else {
            // A quick tap seeks there; a long press is left to the message.
            val up = currentEvent.changes.firstOrNull { it.id == down.id }
            if (up != null && up.changedToUp() && !up.isConsumed &&
                up.uptimeMillis - down.uptimeMillis < viewConfiguration.longPressTimeoutMillis) {
                up.consume()
                onCommitSeek(progressAt(down.position.x))
            }
        }
    }
}
