/*
 * Copyright (c) 2026 omnia.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.messages.impl.omnia

import android.os.Build
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.LayoutAwareModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.util.lerp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.features.messages.impl.actionlist.ActionListState
import io.element.android.features.messages.impl.actionlist.model.TimelineItemAction
import io.element.android.features.messages.impl.timeline.components.MessageShieldView
import io.element.android.features.messages.impl.timeline.model.TimelineItem
import io.element.android.libraries.designsystem.theme.components.HorizontalDivider
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.matrix.api.core.UniqueId
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import io.element.android.libraries.omnia.R as OmniaR

/**
 * Omnia: the message menu opens over the chat like Google Messages': the chat blurs and dims, the pressed bubble lifts
 * out of it and glides to where its reactions (above) and actions (below) fit, and both pop out of its side. Closing
 * plays it backwards, the bubble settling back into its place. Bubbles shrink a little while pressed.
 *
 * The lifted bubble is a picture of the real one: [capture] asks its [omniaMessageMenuSource] to draw itself into
 * [layer] for a frame, then the picture is taken and the real bubble is hidden while the menu shows.
 * `ActionListView` falls back to its bottom sheet when there's no picture (the pinned messages list, a bubble that
 * scrolled away).
 */
@Stable
class OmniaMessageMenuState internal constructor(internal val layer: GraphicsLayer) {
    internal class Anchor(val id: UniqueId, val boundsOnScreen: Rect, val image: ImageBitmap, val startScale: Float)

    internal val sources = HashMap<UniqueId, OmniaMenuSourceNode>()
    internal var capturing by mutableStateOf<UniqueId?>(null)
    internal var anchor by mutableStateOf<Anchor?>(null)

    /** The bubble left out of the chat, as its picture is shown in the menu. */
    internal var hidden by mutableStateOf<UniqueId?>(null)

    /** How far the menu is open, 0 to 1 (a little over while springing open): blurs the chat. */
    internal var progress by mutableFloatStateOf(0f)
    private var pendingBounds: Rect? = null
    private var pendingScale = 1f

    /** Takes a picture of [event]'s bubble, if it's on screen, for the menu that's about to open. */
    fun capture(event: TimelineItem.Event) {
        val node = sources[event.id] ?: return
        val coordinates = node.coordinates?.takeIf { it.isAttached } ?: return
        if (coordinates.size.width <= 0 || coordinates.size.height <= 0) return
        pendingBounds = Rect(coordinates.positionOnScreen(), coordinates.size.toSize())
        pendingScale = node.pressScale
        anchor = null
        capturing = event.id
    }

    /** Whether the menu for [event] is opening or open over the chat (so `ActionListView` shows no sheet). */
    internal fun handles(event: TimelineItem.Event): Boolean = capturing == event.id || anchor?.id == event.id

    internal suspend fun finishCapture(id: UniqueId) {
        // One frame for the bubble to draw itself into the layer, one more to be sure it has.
        repeat(2) { withFrameNanos { } }
        val bounds = pendingBounds
        val image = runCatching { layer.toImageBitmap() }.getOrNull()
        if (capturing != id) return
        anchor = if (bounds != null && image != null && image.width > 1 && image.height > 1) {
            Anchor(id, bounds, image, pendingScale)
        } else {
            null
        }
        capturing = null
    }

    internal fun onShown(id: UniqueId) {
        hidden = id
    }

    /** The menu was closed: the chat is drawn as usual again. */
    internal fun forget() {
        anchor = null
        hidden = null
        progress = 0f
    }
}

/** The message menu of the chat being drawn; null outside a chat (its bubbles then just shrink when pressed). */
val LocalOmniaMessageMenu = staticCompositionLocalOf<OmniaMessageMenuState?> { null }

@Composable
fun rememberOmniaMessageMenu(): OmniaMessageMenuState {
    val layer = rememberGraphicsLayer()
    val menu = remember(layer) { OmniaMessageMenuState(layer) }
    LaunchedEffect(menu) {
        snapshotFlow { menu.capturing }.collect { id -> if (id != null) menu.finishCapture(id) }
    }
    return menu
}

/** Blurs the chat behind the open menu (Android 12 and later; the menu's scrim dims it on every version). */
fun Modifier.omniaBlurredBy(menu: OmniaMessageMenuState): Modifier = graphicsLayer {
    val radius = menu.progress.coerceIn(0f, 1f) * 18.dp.toPx()
    renderEffect = if (radius >= 1f && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) BlurEffect(radius, radius, TileMode.Clamp) else null
}

/**
 * On a message's bubble: shrinks it while [interactionSource] is pressed, draws it into the menu's layer while it's
 * being captured and leaves it out while the menu shows its picture.
 */
fun Modifier.omniaMessageMenuSource(menu: OmniaMessageMenuState?, id: UniqueId, interactionSource: InteractionSource): Modifier =
    this then OmniaMenuSourceElement(menu, id, interactionSource)

private data class OmniaMenuSourceElement(
    val menu: OmniaMessageMenuState?,
    val id: UniqueId,
    val interactionSource: InteractionSource,
) : ModifierNodeElement<OmniaMenuSourceNode>() {
    override fun create() = OmniaMenuSourceNode(menu, id, interactionSource)
    override fun update(node: OmniaMenuSourceNode) = node.update(menu, id, interactionSource)
}

internal class OmniaMenuSourceNode(
    private var menu: OmniaMessageMenuState?,
    private var id: UniqueId,
    private var interactionSource: InteractionSource,
) : Modifier.Node(), DrawModifierNode, LayoutAwareModifierNode {
    var coordinates: LayoutCoordinates? = null
        private set
    private val press = Animatable(1f)
    private var pressJob: Job? = null
    val pressScale: Float get() = press.value

    override fun onAttach() {
        menu?.sources?.put(id, this)
        observePresses()
    }

    override fun onDetach() {
        menu?.sources?.let { if (it[id] === this) it.remove(id) }
        pressJob = null
    }

    fun update(menu: OmniaMessageMenuState?, id: UniqueId, interactionSource: InteractionSource) {
        if (menu != this.menu || id != this.id) {
            this.menu?.sources?.let { if (it[this.id] === this) it.remove(this.id) }
            this.menu = menu
            this.id = id
            if (isAttached) menu?.sources?.put(id, this)
            invalidateDraw()
        }
        if (interactionSource != this.interactionSource) {
            this.interactionSource = interactionSource
            if (isAttached) observePresses()
        }
    }

    private fun observePresses() {
        pressJob?.cancel()
        pressJob = coroutineScope.launch {
            interactionSource.interactions.collect { interaction ->
                when (interaction) {
                    is PressInteraction.Press -> launch { press.animateTo(PRESSED_SCALE, tween(durationMillis = 140)) }
                    is PressInteraction.Release, is PressInteraction.Cancel -> launch {
                        press.animateTo(1f, spring(dampingRatio = 0.5f, stiffness = Spring.StiffnessMedium))
                    }
                }
            }
        }
    }

    override fun onPlaced(coordinates: LayoutCoordinates) {
        this.coordinates = coordinates
    }

    override fun ContentDrawScope.draw() {
        val menu = menu
        val capturing = menu != null && menu.capturing == id
        if (capturing) {
            menu.layer.record { this@draw.drawContent() }
        }
        if (menu != null && menu.hidden == id) return
        scale(press.value) {
            if (capturing) drawLayer(menu.layer) else this@draw.drawContent()
        }
    }
}

private const val PRESSED_SCALE = 0.96f

/** Where the parts were laid out, for their open/close animation (read while drawing). */
private class OmniaMenuGeometry {
    var bubbleShift = 0f
    var pivotX = 0.5f
}

/** The menu over the chat, for [target], once [menu] has the bubble's picture. */
@Composable
internal fun OmniaMessageMenu(
    menu: OmniaMessageMenuState,
    target: ActionListState.Target.Success,
    onActionClick: (TimelineItemAction) -> Unit,
    onClosed: () -> Unit,
    sendFailure: (@Composable (close: (then: () -> Unit) -> Unit) -> Unit)?,
    reactions: (@Composable (close: (then: () -> Unit) -> Unit) -> Unit)?,
) {
    val anchor = menu.anchor?.takeIf { it.id == target.event.id } ?: return
    DisposableEffect(anchor) { onDispose { menu.forget() } }
    val scope = rememberCoroutineScope()
    var closing by remember(anchor) { mutableStateOf(false) }

    fun close(then: () -> Unit) {
        if (closing) return
        closing = true
        scope.launch {
            animate(menu.progress, 0f, animationSpec = tween(durationMillis = 170, easing = FastOutSlowInEasing)) { value, _ ->
                menu.progress = value
            }
            onClosed()
            then()
        }
    }

    LaunchedEffect(anchor, closing) {
        if (closing) return@LaunchedEffect
        menu.onShown(anchor.id)
        animate(menu.progress, 1f, animationSpec = spring(dampingRatio = 0.72f, stiffness = 420f)) { value, _ ->
            menu.progress = value
        }
    }

    Dialog(
        onDismissRequest = { close {} },
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        val view = LocalView.current
        SideEffect {
            (view.parent as? DialogWindowProvider)?.window?.let { window ->
                window.setWindowAnimations(0)
                window.setDimAmount(0f)
            }
        }
        val scrim = if (ElementTheme.isLightTheme) 0.18f else 0.45f
        var origin by remember { mutableStateOf<Offset?>(null) }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .onPlaced { origin = it.positionOnScreen() }
                .drawBehind { drawRect(Color.Black.copy(alpha = scrim * menu.progress.coerceIn(0f, 1f))) }
                .pointerInput(Unit) { detectTapGestures { close {} } },
        ) {
            origin?.let { origin ->
                OmniaMessageMenuLayout(
                    menu = menu,
                    anchor = anchor,
                    origin = origin,
                    reactions = reactions?.let { { it(::close) } },
                    actions = {
                        OmniaMenuCard(
                            target = target,
                            onActionClick = { action -> close { onActionClick(action) } },
                            sendFailure = sendFailure?.let { { it(::close) } },
                        )
                    },
                )
            }
        }
    }
}

@Composable
private fun OmniaMessageMenuLayout(
    menu: OmniaMessageMenuState,
    anchor: OmniaMessageMenuState.Anchor,
    origin: Offset,
    reactions: (@Composable () -> Unit)?,
    actions: @Composable () -> Unit,
) {
    val geometry = remember { OmniaMenuGeometry() }
    val insets = WindowInsets.systemBars.union(WindowInsets.ime)

    // The reactions and actions travel with the bubble and grow out of its side.
    fun Modifier.popOut(fromBottom: Boolean, minScale: Float) = graphicsLayer {
        val p = menu.progress
        alpha = p.coerceIn(0f, 1f)
        val s = lerp(minScale, 1f, p)
        scaleX = s
        scaleY = s
        translationY = geometry.bubbleShift * (1f - p)
        transformOrigin = TransformOrigin(geometry.pivotX, if (fromBottom) 1f else 0f)
    }
    Layout(
        contents = listOf(
            { Box(Modifier.popOut(fromBottom = true, minScale = 0.7f)) { reactions?.invoke() } },
            { OmniaLiftedBubble(menu, anchor, geometry) },
            { Box(Modifier.popOut(fromBottom = false, minScale = 0.55f)) { actions() } },
        ),
        modifier = Modifier.fillMaxSize(),
    ) { (barMeasurables, bubbleMeasurables, menuMeasurables), constraints ->
        val width = constraints.maxWidth
        val height = constraints.maxHeight
        val margin = 8.dp.roundToPx()
        val side = 12.dp.roundToPx()
        val gap = 8.dp.roundToPx()
        val safeTop = insets.getTop(this) + margin
        val safeBottom = max(safeTop, height - insets.getBottom(this) - margin)
        val available = safeBottom - safeTop

        val bubbleWidth = min(anchor.image.width, width)
        val bubbleHeight = anchor.image.height
        val bar = barMeasurables.first().measure(Constraints(maxWidth = width, maxHeight = available))
        val barHeight = if (reactions != null) bar.height else 0
        val minBubble = min(bubbleHeight, 96.dp.roundToPx())
        val menuMax = max(available - barHeight - minBubble - gap, min(available, 160.dp.roundToPx()))
        val card = menuMeasurables.first().measure(
            Constraints(maxWidth = min(width - 2 * side, 300.dp.roundToPx()).coerceAtLeast(0), maxHeight = menuMax.coerceAtLeast(0))
        )
        val bubbleVisible = min(bubbleHeight, available - barHeight - card.height - gap).coerceAtLeast(minBubble)
        val bubble = bubbleMeasurables.first().measure(Constraints.fixed(bubbleWidth, bubbleVisible))

        val anchorTop = (anchor.boundsOnScreen.top - origin.y).roundToInt()
        val anchorLeft = (anchor.boundsOnScreen.left - origin.x).roundToInt().coerceIn(0, width - bubbleWidth)
        val groupHeight = barHeight + bubbleVisible + gap + card.height
        val groupTop = (anchorTop - barHeight).coerceIn(safeTop, max(safeTop, safeBottom - groupHeight))
        val bubbleTop = groupTop + barHeight
        // The menu lines up with the bubble's outer side: the end for your own messages.
        val alignEnd = anchorLeft + bubbleWidth / 2 > width / 2
        val cardX = if (alignEnd) anchorLeft + bubbleWidth - card.width else anchorLeft
        geometry.bubbleShift = (anchorTop - bubbleTop).toFloat()
        geometry.pivotX = if (alignEnd) 1f else 0f
        layout(width, height) {
            if (reactions != null) bar.place(0, groupTop)
            bubble.place(anchorLeft, bubbleTop)
            card.place(cardX.coerceIn(side, max(side, width - side - card.width)), bubbleTop + bubbleVisible + gap)
        }
    }
}

/** The bubble's picture, gliding from where it was and popping as it lands; a tall one is cut off with a fade. */
@Composable
private fun OmniaLiftedBubble(
    menu: OmniaMessageMenuState,
    anchor: OmniaMessageMenuState.Anchor,
    geometry: OmniaMenuGeometry,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer {
                val p = menu.progress
                translationY = geometry.bubbleShift * (1f - p)
                val s = lerp(anchor.startScale, 1f, p)
                scaleX = s
                scaleY = s
                compositingStrategy = if (size.height < anchor.image.height) CompositingStrategy.Offscreen else CompositingStrategy.Auto
            }
            .drawBehind {
                drawImage(anchor.image)
                if (size.height < anchor.image.height) {
                    val fade = 40.dp.toPx()
                    drawRect(
                        brush = Brush.verticalGradient(0f to Color.Black, 1f to Color.Transparent, startY = size.height - fade, endY = size.height),
                        blendMode = BlendMode.DstIn,
                    )
                }
            }
    )
}

/** Quick-action tiles shown in a compact horizontal row at the top of the message menu card. */
private val QUICK_ACTIONS = listOf(
    TimelineItemAction.Reply,
    TimelineItemAction.CopyText,
    TimelineItemAction.CopyCaption,
    TimelineItemAction.Forward,
    TimelineItemAction.OmniaSelect,
)

/** Secondary/niche actions tucked behind "More" when the menu has several rows. */
private val MORE_ACTIONS = setOf(
    TimelineItemAction.ViewSource,
)

/** Actions separated into the bottom moderation/destructive section. */
private fun TimelineItemAction.isBottomSection(): Boolean =
    destructive || this == TimelineItemAction.OmniaReportAd

/** Google Messages' action card: timestamp, compact quick actions, primary rows, then destructive/more. */
@Composable
private fun OmniaMenuCard(
    target: ActionListState.Target.Success,
    onActionClick: (TimelineItemAction) -> Unit,
    sendFailure: (@Composable () -> Unit)?,
) {
    val shape = RoundedCornerShape(24.dp)
    val borderColor = ElementTheme.colors.borderDisabled.copy(alpha = 0.6f)
    val quickActions = remember(target.actions) {
        val available = QUICK_ACTIONS.filter { it in target.actions }.take(4)
        if (available.size >= 2) available else emptyList()
    }
    val remaining = remember(target.actions, quickActions) {
        val quickSet = quickActions.toSet()
        target.actions.filterNot { it in quickSet }
    }
    val primaryRows = remember(remaining) { remaining.filter { !it.isBottomSection() && it !in MORE_ACTIONS } }
    val bottomRows = remember(remaining) { remaining.filter { it.isBottomSection() } }
    val extraRows = remember(remaining) { remaining.filter { it in MORE_ACTIONS } }
    val collapseExtras = extraRows.isNotEmpty() && (primaryRows.size + bottomRows.size) >= 3
    var showMore by remember(target.event.id) { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .width(IntrinsicSize.Max)
            .widthIn(min = if (quickActions.isNotEmpty()) 268.dp else 200.dp)
            .shadow(6.dp, shape)
            .clip(shape)
            .background(ElementTheme.colors.bgSubtleSecondary)
            .border(0.5.dp, borderColor, shape)
            // Taps on the card don't close the menu.
            .pointerInput(Unit) { detectTapGestures { } }
            .verticalScroll(rememberScrollState())
            .padding(vertical = 8.dp),
    ) {
        if (target.sentTimeFull.isNotBlank()) {
            Text(
                text = target.sentTimeFull,
                style = ElementTheme.typography.fontBodySmRegular,
                color = ElementTheme.colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
            )
        }
        target.event.messageShield?.let { shield ->
            MessageShieldView(shield = shield, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
        }
        sendFailure?.invoke()
        if (quickActions.isNotEmpty()) {
            OmniaMenuQuickActionsRow(
                actions = quickActions,
                onActionClick = onActionClick,
            )
            if (remaining.isNotEmpty()) {
                HorizontalDivider(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                    color = ElementTheme.colors.borderDisabled.copy(alpha = 0.55f),
                )
            }
        }
        primaryRows.forEach { action ->
            OmniaMenuRow(
                icon = { tint -> Icon(resourceId = action.icon, contentDescription = null, tint = tint) },
                text = stringResource(action.titleRes),
                destructive = action.destructive,
                onClick = { onActionClick(action) },
            )
        }
        if (bottomRows.isNotEmpty()) {
            if (primaryRows.isNotEmpty()) {
                HorizontalDivider(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                    color = ElementTheme.colors.borderDisabled.copy(alpha = 0.55f),
                )
            }
            bottomRows.forEach { action ->
                OmniaMenuRow(
                    icon = { tint -> Icon(resourceId = action.icon, contentDescription = null, tint = tint) },
                    text = stringResource(action.titleRes),
                    destructive = action.destructive,
                    onClick = { onActionClick(action) },
                )
            }
        }
        if (extraRows.isNotEmpty()) {
            if (!collapseExtras || showMore) {
                extraRows.forEach { action ->
                    OmniaMenuRow(
                        icon = { tint -> Icon(resourceId = action.icon, contentDescription = null, tint = tint) },
                        text = stringResource(action.titleRes),
                        destructive = action.destructive,
                        onClick = { onActionClick(action) },
                    )
                }
            }
            if (collapseExtras) {
                OmniaMenuRow(
                    icon = { tint ->
                        Icon(
                            imageVector = if (showMore) CompoundIcons.ChevronUp() else CompoundIcons.ChevronDown(),
                            contentDescription = null,
                            tint = tint,
                        )
                    },
                    text = stringResource(if (showMore) OmniaR.string.omnia_menu_less else OmniaR.string.omnia_menu_more),
                    destructive = false,
                    subtle = true,
                    onClick = { showMore = !showMore },
                )
            }
        }
    }
}

@Composable
private fun OmniaMenuQuickActionsRow(
    actions: List<TimelineItemAction>,
    onActionClick: (TimelineItemAction) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        actions.forEach { action ->
            Column(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(14.dp))
                    .clickable { onActionClick(action) }
                    .padding(horizontal = 4.dp, vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(Modifier.size(22.dp), contentAlignment = Alignment.Center) {
                    Icon(resourceId = action.icon, contentDescription = null, tint = ElementTheme.colors.iconPrimary)
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    text = stringResource(action.titleRes),
                    style = ElementTheme.typography.fontBodyXsMedium,
                    color = ElementTheme.colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun OmniaMenuRow(
    icon: @Composable (Color) -> Unit,
    text: String,
    destructive: Boolean,
    onClick: () -> Unit,
    subtle: Boolean = false,
) {
    val color = when {
        destructive -> ElementTheme.colors.textCriticalPrimary
        subtle -> ElementTheme.colors.textSecondary
        else -> ElementTheme.colors.textPrimary
    }
    val iconColor = when {
        destructive -> ElementTheme.colors.iconCriticalPrimary
        subtle -> ElementTheme.colors.iconSecondary
        else -> ElementTheme.colors.iconPrimary
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(22.dp), contentAlignment = Alignment.Center) {
            icon(iconColor)
        }
        Spacer(Modifier.width(16.dp))
        Text(
            text = text,
            style = ElementTheme.typography.fontBodyLgRegular,
            color = color,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
