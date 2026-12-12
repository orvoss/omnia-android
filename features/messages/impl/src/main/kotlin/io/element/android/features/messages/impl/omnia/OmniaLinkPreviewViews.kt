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
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import io.element.android.compound.theme.ElementTheme
import io.element.android.features.messages.impl.timeline.model.TimelineItem
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemTextContent
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.matrixmedia.api.MediaRequestData
import io.element.android.libraries.omnia.OmniaLinkPreview
import io.element.android.libraries.omnia.OmniaLinkPreviews
import io.element.android.libraries.omnia.linkPreviewsIn
import io.element.android.libraries.omnia.previewUrlIn
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// Omnia: link previews in chat bubbles, like WhatsApp's and Telegram's: a card under the text with the link's image, title,
// description and site. The mautrix bridges send the preview with the message (`com.beeper.linkpreviews`, an empty list
// meaning none); a message without that key is looked up on the homeserver (`OmniaLinkPreviews`, if its URL previews are on).

/** The chat screen's link previews: where to ask the server, and how a tapped card opens its link (as the text's links do). */
class OmniaLinkPreviewsState(
    val previews: OmniaLinkPreviews,
    val onOpenLink: (String) -> Unit,
)

val LocalOmniaLinkPreviews = staticCompositionLocalOf<OmniaLinkPreviewsState?> { null }

/** The preview [event] shows, or null: plain text messages with a link, not deleted ones. */
@Composable
private fun rememberOmniaLinkPreview(event: TimelineItem.Event): OmniaLinkPreview? {
    val state = LocalOmniaLinkPreviews.current ?: return null
    val content = event.content as? TimelineItemTextContent ?: return null
    if (event.omniaDeleted) return null
    val preview by produceState<OmniaLinkPreview?>(null, event.id, event.eventId, content.body, content.isEdited, state.previews) {
        value = null
        // Read event debugInfo and parse bridge link previews off the main thread so opening a chat doesn't stall Compose.
        val fromBridge = withContext(Dispatchers.Default) {
            linkPreviewsIn(event.debugInfo.originalJson)
        }
        value = if (fromBridge != null) {
            fromBridge.firstOrNull()
        } else {
            previewUrlIn(content.body)?.let { state.previews.load(it) }
        }
    }
    return preview
}

private val PREFERRED_CARD_WIDTH = 280.dp

/**
 * The bubble's [content] with [event]'s link preview card under it, widening the bubble to fit it. Always a layout, so the
 * content isn't recomposed from scratch when a preview arrives.
 */
@Composable
internal fun OmniaWithLinkPreview(event: TimelineItem.Event, onLongClick: () -> Unit, content: @Composable () -> Unit) {
    val preview = rememberOmniaLinkPreview(event)
    val state = LocalOmniaLinkPreviews.current
    val updatedLongClick by rememberUpdatedState(onLongClick)
    Layout(
        contents = listOf(
            content,
            {
                if (preview != null && state != null) {
                    OmniaLinkPreviewCard(
                        preview = preview,
                        onClick = { state.onOpenLink(preview.url) },
                        onLongClick = { updatedLongClick() },
                        modifier = Modifier.padding(start = 4.dp, end = 4.dp, bottom = 4.dp),
                    )
                }
            },
        ),
    ) { (contentMeasurables, cardMeasurables), constraints ->
        val placeables = contentMeasurables.map { it.measure(constraints) }
        val contentWidth = placeables.maxOfOrNull { it.width } ?: 0
        val contentHeight = placeables.sumOf { it.height }
        val card = cardMeasurables.firstOrNull()
        val width = maxOf(contentWidth, if (card != null) minOf(constraints.maxWidth, PREFERRED_CARD_WIDTH.roundToPx()) else 0)
            .coerceIn(constraints.minWidth, constraints.maxWidth)
        val cardPlaceable = card?.measure(Constraints.fixedWidth(width))
        layout(width, contentHeight + (cardPlaceable?.height ?: 0)) {
            var y = 0
            placeables.forEach {
                it.place(0, y)
                y += it.height
            }
            cardPlaceable?.place(0, y)
        }
    }
}

/**
 * A link preview card: a wide image on top, or a small one at the side, then the title (bold, 2 lines), description (3 lines)
 * and site. Drawn in the bubble's own text colour so it reads in your coloured bubbles, others', and chat themes.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun OmniaLinkPreviewCard(
    preview: OmniaLinkPreview,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val textColor = ElementTheme.colors.textPrimary
    val secondary = ElementTheme.colors.textSecondary
    // A soft fill that darkens in a coloured bubble (light text) and tints in a plain one, as the reply quote does.
    val fill = if (textColor.luminance() > 0.5f) Color.Black.copy(alpha = 0.13f) else textColor.copy(alpha = 0.07f)
    val shape = RoundedCornerShape(12.dp)
    var imageFailed by remember(preview.imageUrl) { mutableStateOf(false) }
    val showImage = preview.imageUrl != null && !imageFailed
    val wide = showImage && preview.hasWideImage
    val a11y = listOfNotNull(preview.title, preview.displaySite).joinToString(", ")
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(fill, shape)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .semantics { contentDescription = a11y },
    ) {
        if (wide) {
            val ratio = (preview.imageWidth!!.toFloat() / preview.imageHeight!!).coerceIn(1.5f, 2.2f)
            OmniaLinkPreviewImage(preview, Modifier.fillMaxWidth().aspectRatio(ratio), onFailed = { imageFailed = true })
        }
        Row(modifier = Modifier.padding(8.dp), verticalAlignment = Alignment.Top) {
            if (showImage && !wide) {
                OmniaLinkPreviewImage(
                    preview,
                    Modifier.size(64.dp).clip(RoundedCornerShape(8.dp)),
                    onFailed = { imageFailed = true },
                )
                Spacer(Modifier.size(8.dp))
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = preview.displaySite,
                    style = ElementTheme.typography.fontBodyXsRegular,
                    color = secondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                preview.title?.let {
                    Text(
                        text = it,
                        style = ElementTheme.typography.fontBodyMdMedium.copy(fontWeight = FontWeight.Bold),
                        color = textColor,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                preview.description?.let {
                    Text(
                        text = it,
                        style = ElementTheme.typography.fontBodySmRegular,
                        color = secondary,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun OmniaLinkPreviewImage(preview: OmniaLinkPreview, modifier: Modifier, onFailed: () -> Unit) {
    if (LocalInspectionMode.current) {
        // Previews don't load media.
        Box(modifier.background(ElementTheme.colors.bgSubtleSecondary).fillMaxSize())
        return
    }
    AsyncImage(
        model = MediaRequestData(preview.imageSource, MediaRequestData.Kind.Content),
        contentDescription = null,
        contentScale = ContentScale.Crop,
        onError = { onFailed() },
        modifier = modifier,
    )
}

private fun aPreview(wide: Boolean, image: Boolean = true) = OmniaLinkPreview(
    url = "https://www.example.com/articles/a-long-article",
    title = "A long article title that goes over more than one line of the card",
    description = "The description of the article, which is long enough to need more than one line, and a bit more, and more still.",
    siteName = "Example",
    imageUrl = "mxc://example.com/abc".takeIf { image },
    imageWidth = if (wide) 1200 else 200,
    imageHeight = if (wide) 630 else 200,
    imageEncryptionJson = null,
)

@PreviewsDayNight
@Composable
internal fun OmniaLinkPreviewCardPreview() = ElementPreview {
    Column(modifier = Modifier.padding(8.dp)) {
        OmniaLinkPreviewCard(aPreview(wide = true), onClick = {}, onLongClick = {})
        Box(Modifier.size(8.dp))
        OmniaLinkPreviewCard(aPreview(wide = false), onClick = {}, onLongClick = {})
        Box(Modifier.size(8.dp))
        OmniaLinkPreviewCard(aPreview(wide = false, image = false), onClick = {}, onLongClick = {})
    }
}
