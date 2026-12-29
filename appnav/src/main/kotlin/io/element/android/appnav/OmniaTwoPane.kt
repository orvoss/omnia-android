/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.appnav

import android.content.res.Configuration
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.Transition
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.bumble.appyx.core.navigation.onscreen.OnScreenStateResolver
import com.bumble.appyx.core.navigation.transition.ModifierTransitionHandler
import com.bumble.appyx.core.navigation.transition.TransitionDescriptor
import com.bumble.appyx.navmodel.backstack.BackStack
import com.bumble.appyx.navmodel.backstack.BackStackElements
import com.bumble.appyx.navmodel.backstack.operation.BackStackOperation
import com.bumble.appyx.navmodel.backstack.transitionhandler.rememberBackstackFader
import io.element.android.compound.theme.ElementTheme
import io.element.android.libraries.architecture.LocalOmniaPanes
import io.element.android.libraries.architecture.OmniaFullWindow
import io.element.android.libraries.architecture.omniaRightPane
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.matrix.api.core.RoomIdOrAlias
import io.element.android.libraries.omnia.LocalOmniaOpenChat
import kotlinx.parcelize.Parcelize
import java.util.UUID
import io.element.android.libraries.omnia.R as OmniaR

// Omnia: on a tablet or an open foldable the chat list stays at the left, and what is opened from it (a chat, Settings)
// is beside it. The back stack is the same as on a phone: Home at its bottom, which is drawn though something is on top.

private const val MIN_WINDOW_WIDTH_DP = 720
private const val MIN_WINDOW_HEIGHT_DP = 480

/** Whether a window has room for both panes (a phone on its side is wide but too low). */
internal fun omniaHasTwoPanes(widthDp: Int, heightDp: Int): Boolean =
    widthDp >= MIN_WINDOW_WIDTH_DP && heightDp >= MIN_WINDOW_HEIGHT_DP

internal fun Configuration.omniaHasTwoPanes(): Boolean = omniaHasTwoPanes(screenWidthDp, screenHeightDp)

/** The chat list's width beside a chat. */
internal fun omniaListPaneWidth(windowWidthDp: Int): Dp = (windowWidthDp * 0.36f).coerceIn(300f, 400f).dp

/** What the back stack keeps drawn and running: with two panes also what's below the top, for the chat list. */
class OmniaPanesOnScreenResolver(var hasTwoPanes: Boolean) : OnScreenStateResolver<BackStack.State> {
    override fun isOnScreen(state: BackStack.State): Boolean = when (state) {
        BackStack.State.CREATED,
        BackStack.State.ACTIVE -> true
        BackStack.State.STASHED -> hasTwoPanes
        BackStack.State.DESTROYED -> false
    }
}

/**
 * Has the back stack ask [OmniaPanesOnScreenResolver] again: it only does when its elements change, and the window can
 * change with the activity kept (rotation, folding). The [id] makes the elements differ.
 */
@Parcelize
internal data class OmniaPanesChanged<T : Any>(private val id: String = UUID.randomUUID().toString()) : BackStackOperation<T> {
    override fun isApplicable(elements: BackStackElements<T>): Boolean = true
    override fun invoke(elements: BackStackElements<T>): BackStackElements<T> =
        elements.map { if (it.targetState == BackStack.State.STASHED) it.transitionTo(BackStack.State.STASHED, this) else it }
}

/** Puts Home in the left pane and everything else in the right one, fading in; without Home (first sign-in) it's all full width. */
private class OmniaTwoPaneTransitionHandler(
    private val backstack: BackStack<LoggedInFlowNode.NavTarget>,
    private val panes: OmniaFullWindow,
    private val fader: ModifierTransitionHandler<LoggedInFlowNode.NavTarget, BackStack.State>,
) : ModifierTransitionHandler<LoggedInFlowNode.NavTarget, BackStack.State>() {
    override fun createModifier(
        modifier: Modifier,
        transition: Transition<BackStack.State>,
        descriptor: TransitionDescriptor<LoggedInFlowNode.NavTarget, BackStack.State>,
    ): Modifier = when {
        descriptor.element == LoggedInFlowNode.NavTarget.Home -> modifier.fillMaxHeight().width(panes.listWidth).clipToBounds()
        backstack.elements.value.none { it.key.navTarget == LoggedInFlowNode.NavTarget.Home } -> fader.createModifier(modifier, transition, descriptor)
        else -> fader.createModifier(
            modifier.omniaRightPane(panes, isOnTop = { transition.targetState == BackStack.State.ACTIVE }).clipToBounds(),
            transition,
            descriptor,
        )
    }
}

@Composable
internal fun rememberOmniaTwoPaneTransitionHandler(
    backstack: BackStack<LoggedInFlowNode.NavTarget>,
    panes: OmniaFullWindow,
): ModifierTransitionHandler<LoggedInFlowNode.NavTarget, BackStack.State> {
    val fader = rememberBackstackFader<LoggedInFlowNode.NavTarget>(transitionSpec = { spring(stiffness = Spring.StiffnessMedium) })
    return remember(backstack, panes, fader) { OmniaTwoPaneTransitionHandler(backstack, panes, fader) }
}

/** What's behind and between the panes: "Pick a chat" while nothing is open, and a line at the list's edge. */
@Composable
internal fun OmniaTwoPaneBox(
    backstack: BackStack<LoggedInFlowNode.NavTarget>,
    panes: OmniaFullWindow,
    content: @Composable () -> Unit,
) {
    val listWidth = panes.listWidth
    val elements by backstack.elements.collectAsState()
    val hasHome = elements.any { it.key.navTarget == LoggedInFlowNode.NavTarget.Home }
    val openChat = (elements.lastOrNull { it.targetState == BackStack.State.ACTIVE }?.key?.navTarget as? LoggedInFlowNode.NavTarget.Room)
        ?.let { it.roomIdOrAlias as? RoomIdOrAlias.Id }
        ?.roomId
    Box(modifier = Modifier.fillMaxSize().background(ElementTheme.colors.bgCanvasDefault)) {
        if (hasHome) {
            Box(modifier = Modifier.fillMaxSize().padding(start = listWidth), contentAlignment = Alignment.Center) {
                Text(
                    text = stringResource(OmniaR.string.omnia_two_pane_empty),
                    style = ElementTheme.typography.fontBodyLgRegular,
                    color = ElementTheme.colors.textSecondary,
                )
            }
        }
        CompositionLocalProvider(LocalOmniaOpenChat provides openChat, LocalOmniaPanes provides panes, content = content)
        if (hasHome && !panes.isTaken) {
            VerticalDivider(
                modifier = Modifier.padding(start = listWidth).fillMaxHeight(),
                thickness = 0.5.dp,
                color = ElementTheme.colors.borderDisabled,
            )
        }
    }
}
