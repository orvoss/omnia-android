/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.theme.components.Icon

/**
 * A small badge with the network's app icon, drawn over the corner of a chat's avatar, like Beeper: a rounded square in
 * the app's own colours (Instagram's gradient, WhatsApp green...) with its logo in white. [outlineColor] should match
 * the background behind it, so the badge looks cut out of the avatar.
 */
@Composable
fun NetworkBadge(
    network: OmniaNetwork,
    modifier: Modifier = Modifier,
    size: Dp = 18.dp,
    outlineColor: Color = ElementTheme.colors.bgCanvasDefault,
) {
    val shape = RoundedCornerShape(percent = 28)
    // The border is drawn over the icon, so it gets a clean edge.
    Box(
        modifier = modifier
            .size(size)
            .background(network.badgeBrush, shape)
            .border((size * 0.08f).coerceIn(1.dp, 2.dp), outlineColor, shape),
    ) {
        Icon(
            resourceId = network.icon,
            contentDescription = network.displayName,
            tint = Color.White,
            modifier = Modifier.fillMaxSize(),
        )
    }
}

/** The colours of the network's app icon: Instagram's and Messenger's gradients (bottom left to top right), else its colour. */
private val OmniaNetwork.badgeBrush: Brush
    get() = when (this) {
        OmniaNetwork.Instagram -> diagonalGradient(0xFFFEDA75, 0xFFFA7E1E, 0xFFD62976, 0xFF962FBF, 0xFF4F5BD5)
        OmniaNetwork.Meta -> diagonalGradient(0xFF0099FF, 0xFFA033FF, 0xFFFF5280, 0xFFFF7061)
        else -> SolidColor(color)
    }

private fun diagonalGradient(vararg colors: Long) = Brush.linearGradient(
    colors = colors.map { Color(it) },
    start = Offset(0f, Float.POSITIVE_INFINITY),
    end = Offset(Float.POSITIVE_INFINITY, 0f),
)

@PreviewsDayNight
@Composable
internal fun NetworkBadgePreview() = ElementPreview {
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        OmniaNetwork.entries.forEach { NetworkBadge(network = it, size = 32.dp) }
    }
}
