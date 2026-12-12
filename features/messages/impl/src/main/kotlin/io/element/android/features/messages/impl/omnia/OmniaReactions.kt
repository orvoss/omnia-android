/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.messages.impl.omnia

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInParent
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.features.messages.impl.timeline.a11y.a11yReactionAction
import io.element.android.libraries.designsystem.text.toSp
import io.element.android.libraries.designsystem.theme.components.ButtonSize
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.designsystem.theme.components.TextButton
import io.element.android.libraries.designsystem.theme.components.TextField
import io.element.android.libraries.omnia.AccountDataOmniaReactionFavourites
import io.element.android.libraries.omnia.omniaEmojisIn
import io.element.android.libraries.ui.strings.CommonStrings
import io.element.android.libraries.omnia.R as OmniaR

private val EMOJI_SLOT = 44.dp
private val ROW_HEIGHT = 52.dp

/**
 * Omnia: the message menu's reactions, in a pill: evenly spaced when they fit, else scrolling with a faded end; "+" (if
 * [onMoreClick] is set) picks any emoji. Holding a reaction or "+" calls [onEdit], to change the favourites.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun OmniaReactionsRow(
    emojis: List<String>,
    highlightedEmojis: List<String>,
    onEmojiClick: (String) -> Unit,
    onMoreClick: (() -> Unit)?,
    onEdit: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .weight(1f)
                .height(ROW_HEIGHT)
                .clip(RoundedCornerShape(ROW_HEIGHT / 2))
                .background(ElementTheme.colors.bgSubtleSecondary),
            contentAlignment = Alignment.Center,
        ) {
            val fits = emojis.size * (EMOJI_SLOT.value + 2) <= maxWidth.value - 8
            @Composable
            fun Item(emoji: String) = OmniaReactionButton(
                emoji = emoji,
                isHighlighted = emoji in highlightedEmojis,
                onClick = { onEmojiClick(emoji) },
                onLongClick = onEdit,
                // After the more useful actions for the accessibility service, as upstream's row.
                modifier = Modifier.semantics { traversalIndex = 1f },
            )
            if (fits) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    emojis.forEach { Item(it) }
                }
            } else {
                LazyRow(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                        .drawWithContent {
                            drawContent()
                            val fade = 28.dp.toPx()
                            drawRect(
                                brush = Brush.horizontalGradient(
                                    0f to Color.Black,
                                    1f to Color.Transparent,
                                    startX = size.width - fade,
                                    endX = size.width,
                                ),
                                blendMode = BlendMode.DstIn,
                            )
                        },
                    contentPadding = PaddingValues(horizontal = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    items(emojis) { Item(it) }
                }
            }
        }
        if (onMoreClick != null) {
            Spacer(Modifier.width(8.dp))
            Box(
                modifier = Modifier
                    .size(ROW_HEIGHT)
                    .clip(CircleShape)
                    .background(ElementTheme.colors.bgSubtleSecondary)
                    .combinedClickable(
                        onClick = onMoreClick,
                        onLongClick = onEdit,
                        onClickLabel = stringResource(CommonStrings.a11y_react_with_other_emojis),
                    )
                    .semantics { traversalIndex = 1f },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = CompoundIcons.ReactionAdd(),
                    contentDescription = stringResource(CommonStrings.a11y_react_with_other_emojis),
                    tint = ElementTheme.colors.iconSecondary,
                    modifier = Modifier.size(24.dp),
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun OmniaReactionButton(
    emoji: String,
    isHighlighted: Boolean,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .size(EMOJI_SLOT)
            .clip(CircleShape)
            .background(if (isHighlighted) ElementTheme.colors.iconAccentPrimary.copy(alpha = 0.28f) else Color.Transparent)
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick,
                onClickLabel = a11yReactionAction(emoji = emoji, userAlreadyReacted = isHighlighted),
            ),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = emoji,
            style = ElementTheme.typography.fontBodyLgRegular.copy(fontSize = 26.dp.toSp(), color = Color.White),
        )
    }
}

/**
 * Omnia: edits the favourite reactions in place of the row: tap one to take it out, add more from the keyboard's emoji
 * panel. [onChange] gets the new list on every change.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun OmniaFavouriteReactionsEditor(
    favourites: List<String>,
    onChange: (List<String>) -> Unit,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = stringResource(OmniaR.string.omnia_reactions_favourites),
                style = ElementTheme.typography.fontBodyLgMedium,
                color = ElementTheme.colors.textPrimary,
                modifier = Modifier.weight(1f),
            )
            TextButton(
                text = stringResource(OmniaR.string.omnia_appearance_reset),
                onClick = { onChange(AccountDataOmniaReactionFavourites.DEFAULT) },
                size = ButtonSize.Small,
            )
            TextButton(
                text = stringResource(CommonStrings.action_done),
                onClick = onDone,
                size = ButtonSize.Small,
            )
        }
        Spacer(Modifier.height(8.dp))
        // Holding a reaction picks it up; dragging it over another moves it there. The new order is saved on release.
        var order by remember(favourites) { mutableStateOf(favourites) }
        val bounds = remember { mutableStateMapOf<String, Rect>() }
        var dragged by remember { mutableStateOf<String?>(null) }
        var pointer by remember { mutableStateOf(Offset.Zero) }
        var grab by remember { mutableStateOf(Offset.Zero) }
        // Set when a hold turned into a drag, so letting go isn't also a tap (which would remove the reaction).
        var pressDragged by remember { mutableStateOf(false) }
        fun endDrag() {
            if (dragged != null && order != favourites) onChange(order)
            dragged = null
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            order.forEach { emoji ->
                key(emoji) {
                    val isDragged = dragged == emoji
                    Box(
                        modifier = Modifier
                            .onGloballyPositioned { bounds[emoji] = it.boundsInParent() }
                            .pointerInput(Unit) {
                                awaitEachGesture {
                                    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                                    pressDragged = false
                                }
                            }
                            .zIndex(if (isDragged) 1f else 0f)
                            .pointerInput(emoji) {
                                detectDragGesturesAfterLongPress(
                                    onDragStart = { position ->
                                        dragged = emoji
                                        pressDragged = true
                                        grab = position
                                        pointer = (bounds[emoji]?.topLeft ?: Offset.Zero) + position
                                    },
                                    // Where the finger is in the row: the slot's place plus the touch within it (this
                                    // comes before the drag's translation, and the slot moves as the others reflow).
                                    onDrag = { change, _ ->
                                        change.consume()
                                        pointer = (bounds[emoji]?.topLeft ?: Offset.Zero) + change.position
                                        val target = bounds.entries.firstOrNull { it.key != emoji && it.key in order && it.value.contains(pointer) }?.key
                                        if (target != null) order = omniaMoved(order, emoji, target)
                                    },
                                    onDragEnd = ::endDrag,
                                    onDragCancel = ::endDrag,
                                )
                            }
                            .graphicsLayer {
                                if (isDragged) {
                                    val at = bounds[emoji]?.topLeft ?: Offset.Zero
                                    translationX = pointer.x - grab.x - at.x
                                    translationY = pointer.y - grab.y - at.y
                                    scaleX = 1.15f
                                    scaleY = 1.15f
                                }
                            },
                    ) {
                        Box(
                            modifier = Modifier
                                .size(EMOJI_SLOT)
                                .clip(CircleShape)
                                .background(ElementTheme.colors.bgSubtleSecondary)
                                .combinedClickable(onClick = { if (!pressDragged) onChange(favourites - emoji) }),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(text = emoji, style = ElementTheme.typography.fontBodyLgRegular.copy(fontSize = 24.dp.toSp(), color = Color.White))
                        }
                        Icon(
                            imageVector = CompoundIcons.Close(),
                            contentDescription = stringResource(CommonStrings.action_remove),
                            tint = ElementTheme.colors.iconOnSolidPrimary,
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .offset(x = 4.dp, y = (-4).dp)
                                .size(18.dp)
                                .background(ElementTheme.colors.iconSecondary, CircleShape)
                                .padding(3.dp),
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        OmniaKeyboardEmojiField(
            placeholder = stringResource(OmniaR.string.omnia_reactions_add_from_keyboard),
            onEmojis = { added -> onChange((favourites + added).distinct()) },
        )
        Text(
            text = stringResource(OmniaR.string.omnia_reactions_favourites_hint),
            style = ElementTheme.typography.fontBodySmRegular,
            color = ElementTheme.colors.textSecondary,
            modifier = Modifier.padding(top = 6.dp),
        )
    }
}

/** [list] with [item] moved to where [target] is (before it when moving back, after it when moving forward). */
internal fun omniaMoved(list: List<String>, item: String, target: String): List<String> {
    val to = list.indexOf(target)
    if (item !in list || to < 0 || item == target) return list
    return list.toMutableList().apply {
        remove(item)
        add(to, item)
    }
}

/** A text field that opens the keyboard and reports the emojis typed into it (letters are dropped), then clears. */
@Composable
private fun OmniaKeyboardEmojiField(
    placeholder: String,
    onEmojis: (List<String>) -> Unit,
) {
    var text by remember { mutableStateOf("") }
    val focusRequester = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(Unit) {
        focusRequester.requestFocus()
        keyboard?.show()
    }
    TextField(
        value = text,
        onValueChange = { value ->
            val emojis = omniaEmojisIn(value)
            text = ""
            if (emojis.isNotEmpty()) onEmojis(emojis)
        },
        placeholder = placeholder,
        singleLine = true,
        modifier = Modifier
            .fillMaxWidth()
            .focusRequester(focusRequester),
    )
}
