/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.libraries.designsystem.components.list.ListItemContent
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.Text

/**
 * Telegram's settings look (owner, 2026-11-14): rows in rounded cards on the page background, each with its icon white
 * on a coloured rounded square.
 */
object OmniaSettingsStyle {
    // Telegram's tile colours.
    val Red = Color(0xFFEF5350)
    val Orange = Color(0xFFF5A33B)
    val Amber = Color(0xFFE8B730)
    val DeepOrange = Color(0xFFF07B3F)
    val Green = Color(0xFF4CBF56)
    val Teal = Color(0xFF34B7C1)
    val Blue = Color(0xFF3E9BF2)
    val Indigo = Color(0xFF5B7CE6)
    val Purple = Color(0xFF9A6DE8)
    val Pink = Color(0xFFE5689B)
    val Grey = Color(0xFF8A94A6)

    /** A row's leading icon: [icon] in white on a [color] rounded square. */
    fun tile(icon: ImageVector, color: Color): ListItemContent = ListItemContent.Custom { OmniaSettingsTile(icon, color) }
}

@Composable
fun OmniaSettingsTile(icon: ImageVector, color: Color, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .size(30.dp)
            .clip(RoundedCornerShape(9.dp))
            .background(color),
        contentAlignment = Alignment.Center,
    ) {
        Icon(imageVector = icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(19.dp))
    }
}

/**
 * A settings row, Telegram's: [icon]'s tile, the [title] and a one-line [summary] (brighter than Element's secondary
 * text), tighter than Element's list items (52dp with one line, 64dp with a summary).
 */
@Composable
fun OmniaSettingsRow(
    title: String,
    icon: ImageVector,
    color: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    summary: String? = null,
    destructive: Boolean = false,
    trailing: (@Composable () -> Unit)? = null,
) = OmniaSettingsRowLayout(
    title = title,
    onClick = onClick,
    leading = { OmniaSettingsTile(icon, color) },
    modifier = modifier,
    summary = summary,
    destructive = destructive,
    trailing = trailing,
)

/** [OmniaSettingsRow] with any [leading] content (e.g. a network's badge) in place of the icon tile. */
@Composable
fun OmniaSettingsRowLayout(
    title: String,
    onClick: () -> Unit,
    leading: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    summary: String? = null,
    destructive: Boolean = false,
    trailing: (@Composable () -> Unit)? = null,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        leading()
        Spacer(Modifier.width(16.dp))
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(
                text = title,
                style = ElementTheme.typography.fontBodyLgRegular,
                color = if (destructive) ElementTheme.colors.textCriticalPrimary else ElementTheme.colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (summary != null) {
                Text(
                    text = summary,
                    style = ElementTheme.typography.fontBodyMdRegular,
                    color = ElementTheme.colors.textPrimary.copy(alpha = 0.66f),
                    // Large text leaves room for only a few words on a line.
                    maxLines = if (LocalDensity.current.fontScale > 1.15f) 2 else 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (trailing != null) {
            Spacer(Modifier.width(12.dp))
            trailing()
        }
    }
}

/** A compact pill badge on the trailing side of a settings row (e.g. "Verify" or a current state). */
@Composable
fun OmniaSettingsBadge(
    text: String,
    modifier: Modifier = Modifier,
    critical: Boolean = false,
) {
    val bg = if (critical) ElementTheme.colors.bgCriticalSubtle else ElementTheme.colors.bgSubtlePrimary
    val fg = if (critical) ElementTheme.colors.textCriticalPrimary else ElementTheme.colors.textSecondary
    Text(
        text = text,
        style = ElementTheme.typography.fontBodyXsMedium,
        color = fg,
        maxLines = 1,
        modifier = modifier
            .clip(CircleShape)
            .background(bg)
            .padding(horizontal = 10.dp, vertical = 4.dp),
    )
}

/**
 * Fades scrollable settings content cleanly behind the bottom gesture bar so text doesn't collide with the pill.
 */
@Composable
fun OmniaNavBarScrim(modifier: Modifier = Modifier) {
    val canvas = ElementTheme.colors.bgCanvasDefault
    val navHeight = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    if (navHeight <= 0.dp) return
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(navHeight + 16.dp)
            .background(Brush.verticalGradient(0f to canvas.copy(alpha = 0f), 0.55f to canvas.copy(alpha = 0.85f), 1f to canvas)),
    )
}

private class OmniaDividerOffsets {
    var ys: FloatArray = FloatArray(0)
    var count: Int = 0
}

/** A group of settings rows in one rounded card, with subtle border and inset hairlines between visible rows. */
@Composable
fun OmniaSettingsGroup(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val shape = RoundedCornerShape(20.dp)
    val borderColor = ElementTheme.colors.borderDisabled.copy(alpha = 0.6f)
    val dividerColor = ElementTheme.colors.borderDisabled.copy(alpha = 0.55f)
    val dividerOffsets = remember { OmniaDividerOffsets() }
    Layout(
        content = content,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp)
            .clip(shape)
            .background(ElementTheme.colors.bgSubtleSecondary)
            .border(0.5.dp, borderColor, shape)
            .padding(vertical = 4.dp)
            .drawWithContent {
                drawContent()
                val startX = 62.dp.toPx()
                val endX = size.width - 16.dp.toPx()
                if (endX > startX) {
                    val stroke = 0.5.dp.toPx()
                    for (i in 0 until dividerOffsets.count) {
                        val y = dividerOffsets.ys[i]
                        drawLine(dividerColor, start = Offset(startX, y), end = Offset(endX, y), strokeWidth = stroke)
                    }
                }
            },
    ) { measurables, constraints ->
        val childConstraints = constraints.copy(minHeight = 0)
        val placeables = measurables.map { it.measure(childConstraints) }
        var totalHeight = 0
        var visibleCount = 0
        placeables.forEach { if (it.height > 0) visibleCount++ }
        val neededDividers = (visibleCount - 1).coerceAtLeast(0)
        if (dividerOffsets.ys.size < neededDividers) {
            dividerOffsets.ys = FloatArray(neededDividers)
        }
        var dividerIdx = 0
        var seenVisible = false
        placeables.forEach { placeable ->
            if (placeable.height > 0) {
                if (seenVisible) {
                    dividerOffsets.ys[dividerIdx++] = totalHeight.toFloat()
                }
                seenVisible = true
                totalHeight += placeable.height
            }
        }
        dividerOffsets.count = dividerIdx
        layout(constraints.maxWidth, totalHeight) {
            var y = 0
            placeables.forEach { placeable ->
                placeable.placeRelative(0, y)
                y += placeable.height
            }
        }
    }
}
