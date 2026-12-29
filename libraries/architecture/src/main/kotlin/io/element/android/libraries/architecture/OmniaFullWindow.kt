/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.architecture

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset
import com.bumble.appyx.core.node.LocalNodeTargetVisibility

// Omnia: with two panes (appnav's `OmniaTwoPane`) a photo or video opens over the whole window, not only the chat's pane.
// While one is shown the pane is as wide as the window, and what's under it in the same flow keeps the pane's place.

/** Something that can be asked to make room: the panes, or the flow whose overlay asks. */
@Stable
class OmniaFullWindow(val listWidth: Dp = 0.dp) {
    private var claims by mutableIntStateOf(0)

    val isTaken: Boolean
        get() = claims > 0

    fun take() {
        claims++
    }

    fun release() {
        claims--
    }
}

/**
 * The right pane's place, beside the list, or the whole window while it's taken and this [isOnTop] (a chat under it would
 * show beside the photo). Read when laid out: the navigation library keeps a screen's modifier from when it was opened.
 */
fun Modifier.omniaRightPane(panes: OmniaFullWindow, isOnTop: () -> Boolean): Modifier = layout { measurable, constraints ->
    val start = if (panes.isTaken && isOnTop()) 0 else panes.listWidth.roundToPx()
    val placeable = measurable.measure(constraints.offset(horizontal = -start))
    layout(placeable.width + start, placeable.height) { placeable.placeRelative(start, 0) }
}

/** The two panes; null when there's one, which fills the window already. */
val LocalOmniaPanes = compositionLocalOf<OmniaFullWindow?> { null }

/** The flow in whose overlay this is; null outside one. */
private val LocalOmniaOverlayHost = compositionLocalOf<OmniaFullWindow?> { null }

/**
 * Takes the whole window while shown. In a flow's overlay that's until it has faded out, with what's under it kept in its
 * place. As a screen of its own (with a physical keyboard or TalkBack, photos aren't in the overlay) it's until it starts
 * to leave, so the chat coming back is laid out in its pane.
 */
@Composable
fun OmniaTakesFullWindow() {
    val panes = LocalOmniaPanes.current ?: return
    val host = LocalOmniaOverlayHost.current
    if (host == null && !LocalNodeTargetVisibility.current) return
    DisposableEffect(panes, host) {
        panes.take()
        host?.take()
        onDispose {
            panes.release()
            host?.release()
        }
    }
}

/** A flow's [backstack] with its [overlay] on top; the back stack stays in its pane while the overlay has the whole window. */
@Composable
fun OmniaOverlayBox(
    backstack: @Composable (Modifier) -> Unit,
    overlay: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit = {},
) {
    val host = remember { OmniaFullWindow() }
    val listWidth = LocalOmniaPanes.current?.listWidth ?: 0.dp
    Box(modifier = modifier) {
        backstack(Modifier.padding(start = if (host.isTaken) listWidth else 0.dp))
        CompositionLocalProvider(LocalOmniaOverlayHost provides host, content = overlay)
        content()
    }
}
