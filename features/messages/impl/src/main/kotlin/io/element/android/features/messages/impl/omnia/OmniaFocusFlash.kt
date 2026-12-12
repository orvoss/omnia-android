/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.messages.impl.omnia

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalInspectionMode
import io.element.android.libraries.matrix.api.core.EventId
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Omnia: the focused message (a jump to a reply, a search result or a permalink) flashes its bubble towards the accent
 * colour and gives it a small bounce, like Telegram's and iMessage's, instead of Element's highlight band across the row.
 * Read by `MessageEventBubble` through [LocalOmniaFocusFlash].
 */
@Stable
class OmniaFocusFlash internal constructor() {
    internal val tintAnimatable = Animatable(0f)
    internal val scaleAnimatable = Animatable(1f)

    /** How far the bubble is blended towards the flash colour, 0 to 1. Read it while drawing. */
    val tint: Float get() = tintAnimatable.value

    /** The bubble's scale. Read it in a graphics layer. */
    val scale: Float get() = scaleAnimatable.value
}

/** The focus flash of the message being drawn, or null when it isn't the focused one. */
val LocalOmniaFocusFlash = staticCompositionLocalOf<OmniaFocusFlash?> { null }

/** A flash that plays once when [eventId] (the focused message) is shown; null when there's none. */
@Composable
fun rememberOmniaFocusFlash(eventId: EventId?): OmniaFocusFlash? {
    if (eventId == null) return null
    val flash = remember(eventId) { OmniaFocusFlash() }
    if (!LocalInspectionMode.current) {
        LaunchedEffect(flash) {
            // Lets the jump's scroll settle first.
            delay(150)
            coroutineScope {
                launch {
                    flash.scaleAnimatable.animateTo(1.05f, tween(durationMillis = 120))
                    flash.scaleAnimatable.animateTo(1f, spring(dampingRatio = 0.45f, stiffness = Spring.StiffnessMediumLow))
                }
                flash.tintAnimatable.animateTo(1f, tween(durationMillis = 150))
                delay(700)
                flash.tintAnimatable.animateTo(0f, tween(durationMillis = 600))
            }
        }
    }
    return flash
}
