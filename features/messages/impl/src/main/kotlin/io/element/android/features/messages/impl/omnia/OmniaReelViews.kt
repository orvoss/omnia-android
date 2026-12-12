/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.messages.impl.omnia

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.features.messages.impl.timeline.model.TimelineItem
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemImageContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemTextBasedContent
import io.element.android.libraries.designsystem.components.dialogs.ConfirmationDialog
import io.element.android.libraries.designsystem.theme.components.CircularProgressIndicator
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.omnia.OmniaNetwork
import io.element.android.libraries.omnia.isInstagramReel
import io.element.android.libraries.omnia.reelUrlIn
import io.element.android.libraries.ui.strings.CommonStrings
import io.element.android.libraries.omnia.R as OmniaR

/** Omnia: the bridge couldn't fetch a tapped reel's video. [onRetry] asks it again; the other button opens Instagram's (or Facebook's) app. */
@Composable
fun OmniaReelFailedDialog(reelUrl: String, onRetry: () -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    ConfirmationDialog(
        title = stringResource(OmniaR.string.omnia_reel_unavailable_title),
        content = stringResource(OmniaR.string.omnia_reel_unavailable_failed),
        submitText = stringResource(CommonStrings.action_retry),
        onSubmitClick = {
            onRetry()
            onDismiss()
        },
        thirdButtonText = stringResource(
            if (isInstagramReel(reelUrl)) OmniaR.string.omnia_reel_open_in_instagram else OmniaR.string.omnia_reel_open_in_facebook
        ),
        onThirdButtonClick = {
            openReelOutside(context, reelUrl)
            onDismiss()
        },
        onDismiss = onDismiss,
    )
}

/** Opens [reelUrl] in Instagram's or Facebook's app (the browser without them); the app's web pages need a login. */
fun openReelOutside(context: Context, reelUrl: String) {
    val intent = Intent(Intent.ACTION_VIEW, reelUrl.toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { context.startActivity(intent) }
}

/**
 * Drawn over a reel's preview image: a play button (a spinner while the bridge fetches its video) and a tag saying it's
 * a reel, with Instagram's logo for an Instagram one.
 */
@Composable
fun OmniaReelOverlay(reelUrl: String, loading: Boolean, modifier: Modifier = Modifier) {
    val scrim = Color.Black.copy(alpha = 0.45f)
    Box(modifier = modifier) {
        Box(
            modifier = Modifier.align(Alignment.Center).size(56.dp).clip(CircleShape).background(scrim),
            contentAlignment = Alignment.Center,
        ) {
            if (loading) {
                CircularProgressIndicator(modifier = Modifier.size(28.dp), color = Color.White, strokeWidth = 2.5.dp)
            } else {
                Icon(
                    imageVector = CompoundIcons.PlaySolid(),
                    contentDescription = stringResource(CommonStrings.a11y_play),
                    tint = Color.White,
                    modifier = Modifier.size(30.dp),
                )
            }
        }
        Row(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(8.dp)
                .clip(RoundedCornerShape(50))
                .background(scrim)
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            if (isInstagramReel(reelUrl)) {
                Icon(
                    resourceId = OmniaNetwork.Instagram.icon,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(14.dp),
                )
            }
            Text(
                text = stringResource(OmniaR.string.omnia_reel_title),
                style = ElementTheme.typography.fontBodySmMedium,
                color = Color.White,
            )
        }
    }
}

/** The reel link in a message's text, or in its image's caption (the bridges' shared reels), or null. */
fun omniaReelUrlOf(event: TimelineItem.Event): String? {
    return when (val content = event.content) {
        is TimelineItemTextBasedContent -> reelUrlIn(content.body)
        is TimelineItemImageContent -> reelUrlIn(content.caption)
        else -> null
    }
}
