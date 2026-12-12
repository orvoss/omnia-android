/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.messages.impl.omnia

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import io.element.android.compound.theme.ElementTheme
import io.element.android.libraries.designsystem.theme.components.CircularProgressIndicator
import io.element.android.libraries.designsystem.theme.components.ModalBottomSheet
import io.element.android.libraries.designsystem.theme.components.SearchField
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.designsystem.theme.components.TextButton
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarDispatcher
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarMessage
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.media.ImageInfo
import io.element.android.libraries.matrix.api.room.JoinedRoom
import io.element.android.libraries.omnia.OmniaGif
import io.element.android.libraries.omnia.OmniaGifKeyStore
import io.element.android.libraries.omnia.OmniaGifs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import timber.log.Timber
import java.io.File
import io.element.android.libraries.omnia.R as OmniaR

/** Omnia: KLIPY GIF picker state wired into the chat screen. */
@Immutable
data class OmniaGifPickerState(
    val customerId: String,
    val sendGif: (gif: OmniaGif, cacheDir: File, replyTo: EventId?) -> Unit,
)

@Composable
internal fun rememberOmniaGifPicker(
    room: JoinedRoom,
    client: MatrixClient,
    snackbarDispatcher: SnackbarDispatcher,
    sessionCoroutineScope: CoroutineScope,
): OmniaGifPickerState = remember(room, client) {
    OmniaGifPickerState(
        customerId = client.sessionId.value,
        sendGif = { gif, cacheDir, replyTo ->
            sessionCoroutineScope.launch {
                val downloaded = OmniaGifs.downloadToCache(cacheDir, gif).getOrElse { error ->
                    Timber.w(error, "Could not download GIF ${gif.id}")
                    snackbarDispatcher.post(SnackbarMessage(OmniaR.string.omnia_gif_send_failed))
                    return@launch
                }
                try {
                    val info = ImageInfo(
                        height = gif.height.toLong().takeIf { it > 0 },
                        width = gif.width.toLong().takeIf { it > 0 },
                        mimetype = "image/gif",
                        size = downloaded.length(),
                        thumbnailInfo = null,
                        thumbnailSource = null,
                        blurhash = null,
                    )
                    room.liveTimeline.sendImage(
                        file = downloaded,
                        thumbnailFile = null,
                        imageInfo = info,
                        caption = null,
                        formattedCaption = null,
                        inReplyToEventId = replyTo,
                    ).onSuccess { handler ->
                        handler.await()
                    }.onFailure { error ->
                        Timber.w(error, "Could not send GIF ${gif.id}")
                        snackbarDispatcher.post(SnackbarMessage(OmniaR.string.omnia_gif_send_failed))
                    }
                } finally {
                    runCatching { downloaded.delete() }
                }
            }
        },
    )
}

/**
 * Omnia: modal bottom sheet for searching and picking KLIPY GIFs (matching `omnia-windows/ui/src/components/GifPicker.tsx`).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun OmniaGifPickerSheet(
    state: OmniaGifPickerState,
    onPick: (OmniaGif, File) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val cacheDir = context.cacheDir
    val queryState = rememberTextFieldState()
    val query = queryState.text.toString()
    // The built-in key, else the one saved in Settings (KLIPY API Key).
    val klipyKey = remember { OmniaGifKeyStore.of(context).resolved() }
    val configured = klipyKey != null

    var gifs by remember { mutableStateOf<List<OmniaGif>>(emptyList()) }
    var page by remember { mutableIntStateOf(1) }
    var hasNext by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(configured) }
    var loadingMore by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var reloadToken by remember { mutableIntStateOf(0) }

    LaunchedEffect(query, reloadToken) {
        if (!configured) return@LaunchedEffect
        if (query.isNotBlank()) delay(300)
        loading = true
        error = null
        page = 1
        OmniaGifs.search(query = query, page = 1, customerId = state.customerId, keyOverride = klipyKey)
            .onSuccess { result ->
                gifs = result.gifs
                hasNext = result.hasNext
            }
            .onFailure { throwable ->
                Timber.w(throwable, "KLIPY GIF search failed")
                gifs = emptyList()
                hasNext = false
                error = throwable.message
            }
        loading = false
    }

    LaunchedEffect(page) {
        if (!configured || page <= 1) return@LaunchedEffect
        loadingMore = true
        OmniaGifs.search(query = query, page = page, customerId = state.customerId, keyOverride = klipyKey)
            .onSuccess { result ->
                val seen = gifs.mapTo(HashSet()) { it.id }
                gifs = gifs + result.gifs.filter { seen.add(it.id) }
                hasNext = result.hasNext
            }
            .onFailure { Timber.w(it, "KLIPY GIF next page failed") }
        loadingMore = false
    }

    ModalBottomSheet(
        modifier = modifier,
        sheetState = rememberBottomSheetState(
            initialValue = SheetValue.Expanded,
            enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
        ),
        onDismissRequest = onDismiss,
        scrollable = false,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 360.dp, max = 560.dp)
                .navigationBarsPadding()
                .imePadding(),
        ) {
            SearchField(
                state = queryState,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                // Required by KLIPY attribution rules.
                placeholder = stringResource(OmniaR.string.omnia_gif_search_hint),
            )
            when {
                !configured -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .padding(24.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = stringResource(OmniaR.string.omnia_gif_not_configured),
                            style = ElementTheme.typography.fontBodyMdRegular,
                            color = ElementTheme.colors.textSecondary,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
                loading && gifs.isEmpty() -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator()
                    }
                }
                error != null && gifs.isEmpty() -> {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Text(
                            text = stringResource(OmniaR.string.omnia_gif_failed),
                            style = ElementTheme.typography.fontBodyMdRegular,
                            color = ElementTheme.colors.textSecondary,
                            textAlign = TextAlign.Center,
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        TextButton(
                            text = stringResource(OmniaR.string.omnia_gif_retry),
                            onClick = { reloadToken++ },
                        )
                    }
                }
                gifs.isEmpty() -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .padding(24.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = stringResource(OmniaR.string.omnia_gif_empty),
                            style = ElementTheme.typography.fontBodyMdRegular,
                            color = ElementTheme.colors.textSecondary,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
                else -> {
                    LazyVerticalStaggeredGrid(
                        columns = StaggeredGridCells.Fixed(2),
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalItemSpacing = 8.dp,
                    ) {
                        itemsIndexed(gifs, key = { index, gif -> "${gif.id}_$index" }) { index, gif ->
                            if (hasNext && !loadingMore && index >= gifs.lastIndex - 6) {
                                LaunchedEffect(page, gifs.size) { page += 1 }
                            }
                            val ratio = if (gif.width > 0 && gif.height > 0) {
                                (gif.width.toFloat() / gif.height.toFloat()).coerceIn(0.6f, 2.2f)
                            } else {
                                1.33f
                            }
                            AsyncImage(
                                model = gif.previewUrl,
                                contentDescription = gif.title.ifBlank { stringResource(OmniaR.string.omnia_gif) },
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .aspectRatio(ratio)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(ElementTheme.colors.bgSubtleSecondary)
                                    .clickable { onPick(gif, cacheDir) },
                            )
                        }
                        if (loadingMore) {
                            item(span = StaggeredGridItemSpan.FullLine) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(12.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    CircularProgressIndicator()
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
