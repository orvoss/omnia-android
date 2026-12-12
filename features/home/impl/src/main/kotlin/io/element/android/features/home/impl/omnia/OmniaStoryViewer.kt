/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.home.impl.omnia

import android.text.format.DateUtils
import androidx.annotation.OptIn
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.net.toUri
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import coil3.compose.AsyncImage
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.libraries.designsystem.components.avatar.Avatar
import io.element.android.libraries.designsystem.components.avatar.AvatarData
import io.element.android.libraries.designsystem.components.avatar.AvatarSize
import io.element.android.libraries.designsystem.components.avatar.AvatarType
import io.element.android.libraries.designsystem.theme.components.CircularProgressIndicator
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.IconButton
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.matrix.api.media.MediaFile
import io.element.android.libraries.matrixmedia.api.MediaRequestData
import io.element.android.libraries.omnia.LocalOmniaPlayback
import io.element.android.libraries.ui.strings.CommonStrings
import kotlinx.coroutines.delay
import java.io.File
import kotlin.math.abs
import io.element.android.libraries.omnia.R as OmniaR

/** How long a photo or text status shows; a video shows for its own length. */
private const val STORY_SHOW_MS = 5_000

/** Text statuses' backgrounds (WhatsApp's own come over without their colour), picked by the status. */
private val textBackgrounds = listOf(0xFF075E54, 0xFF128C7E, 0xFF6A1B9A, 0xFFAD1457, 0xFF1565C0, 0xFFEF6C00, 0xFF2E7D32).map(::Color)

/**
 * Omnia: WhatsApp's status viewer: one person's statuses in turn with a bar for each, then the next person's. Tap the
 * right side for the next, the left for the previous; hold to pause; swipe down to close. Each status shown is marked
 * seen. The menu opens the status chat itself.
 */
@Composable
internal fun OmniaStoryViewer(state: OmniaStoriesState, startPerson: Int, onOpenChat: (() -> Unit)?) {
    val people = state.people
    var personIndex by remember { mutableIntStateOf(startPerson) }
    val person = people.getOrNull(personIndex) ?: return
    var storyIndex by remember(personIndex) { mutableIntStateOf(person.firstUnseen) }
    val story = person.stories.getOrNull(storyIndex) ?: return
    var paused by remember { mutableStateOf(false) }
    // Photos and videos start their timer once they show.
    var ready by remember(story.eventId) { mutableStateOf(story.content is OmniaStoryContent.Text) }
    var videoLengthMs by remember(story.eventId) { mutableStateOf<Long?>(null) }
    val progress = remember(story.eventId) { Animatable(0f) }
    var dragY by remember { mutableFloatStateOf(0f) }
    val close = { state.eventSink(OmniaStoriesEvent.Close) }
    fun next() {
        when {
            storyIndex < person.stories.lastIndex -> storyIndex++
            personIndex < people.lastIndex -> personIndex++
            else -> close()
        }
    }
    fun previous() {
        when {
            storyIndex > 0 -> storyIndex--
            personIndex > 0 -> personIndex--
            else -> storyIndex = 0
        }
    }
    val onNext by rememberUpdatedState(::next)

    LaunchedEffect(story.eventId) { state.eventSink(OmniaStoriesEvent.Seen(story.eventId)) }
    // The bar fills over the status's time, and stops while held or loading.
    LaunchedEffect(story.eventId, paused, ready, videoLengthMs) {
        if (paused || !ready) return@LaunchedEffect
        val total = (videoLengthMs ?: STORY_SHOW_MS.toLong()).coerceAtLeast(1_000L)
        val left = ((1f - progress.value) * total).toInt()
        progress.animateTo(1f, tween(durationMillis = left, easing = LinearEasing))
        onNext()
    }

    Dialog(
        onDismissRequest = close,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        val density = LocalDensity.current
        Box(
            modifier = Modifier
                .fillMaxSize()
                .offset { IntOffset(0, dragY.coerceAtLeast(0f).toInt()) }
                .background(Color.Black)
                .pointerInput(Unit) {
                    detectVerticalDragGestures(
                        onDragEnd = {
                            if (dragY > with(density) { 120.dp.toPx() }) close() else dragY = 0f
                        },
                        onDragCancel = { dragY = 0f },
                    ) { change, amount ->
                        change.consume()
                        dragY += amount
                    }
                }
                .pointerInput(personIndex, storyIndex) {
                    detectTapGestures(
                        onPress = {
                            paused = true
                            tryAwaitRelease()
                            paused = false
                        },
                        onTap = { offset -> if (offset.x < size.width / 3f) previous() else next() },
                    )
                },
        ) {
            when (val content = story.content) {
                is OmniaStoryContent.Image -> AsyncImage(
                    model = MediaRequestData(content.source, MediaRequestData.Kind.File(content.filename, content.mimeType ?: "image/jpeg")),
                    contentDescription = story.caption,
                    contentScale = ContentScale.Fit,
                    onSuccess = { ready = true },
                    onError = { ready = true },
                    modifier = Modifier.fillMaxSize(),
                )
                is OmniaStoryContent.Video -> OmniaStoryVideo(
                    video = content,
                    paused = paused,
                    download = state.downloadVideo,
                    onReady = { lengthMs ->
                        videoLengthMs = lengthMs
                        ready = true
                    },
                )
                is OmniaStoryContent.Text -> Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(textBackgrounds[abs(story.eventId.value.hashCode()) % textBackgrounds.size])
                        .padding(32.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = content.text,
                        color = Color.White,
                        style = ElementTheme.typography.fontBodyLgRegular.copy(
                            fontSize = if (content.text.length < 80) 28.sp else 20.sp,
                            lineHeight = if (content.text.length < 80) 34.sp else 26.sp,
                        ),
                        textAlign = TextAlign.Center,
                    )
                }
            }
            if (!ready) {
                CircularProgressIndicator(color = Color.White, modifier = Modifier.align(Alignment.Center))
            }
            // The top: a bar per status, then who posted it and when.
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.55f), Color.Transparent)))
                    .safeDrawingPadding()
                    .padding(horizontal = 8.dp, vertical = 6.dp),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(3.dp), modifier = Modifier.fillMaxWidth()) {
                    person.stories.forEachIndexed { index, _ ->
                        val filled = when {
                            index < storyIndex -> 1f
                            index == storyIndex -> progress.value
                            else -> 0f
                        }
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(2.5.dp)
                                .clip(RoundedCornerShape(2.dp))
                                .background(Color.White.copy(alpha = 0.35f)),
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth(filled)
                                    .height(2.5.dp)
                                    .background(Color.White),
                            )
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Avatar(
                        avatarData = AvatarData(person.userId.value, person.name, person.avatarUrl, AvatarSize.TimelineRoom),
                        avatarType = AvatarType.User,
                        forcedAvatarSize = 36.dp,
                    )
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .padding(start = 10.dp),
                    ) {
                        Text(
                            text = if (person.isOwn) stringResource(OmniaR.string.omnia_stories_mine) else person.name,
                            color = Color.White,
                            style = ElementTheme.typography.fontBodyMdMedium,
                            maxLines = 1,
                        )
                        Text(
                            text = DateUtils.getRelativeTimeSpanString(story.timestamp, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString(),
                            color = Color.White.copy(alpha = 0.75f),
                            style = ElementTheme.typography.fontBodySmRegular,
                        )
                    }
                    if (onOpenChat != null) {
                        IconButton(onClick = onOpenChat) {
                            Icon(
                                imageVector = CompoundIcons.Chat(),
                                contentDescription = stringResource(OmniaR.string.omnia_stories_open_chat),
                                tint = Color.White,
                            )
                        }
                    }
                    IconButton(onClick = close) {
                        Icon(imageVector = CompoundIcons.Close(), contentDescription = stringResource(CommonStrings.action_close), tint = Color.White)
                    }
                }
            }
            story.caption?.let { caption ->
                Text(
                    text = caption,
                    color = Color.White,
                    style = ElementTheme.typography.fontBodyLgRegular,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.7f))))
                        .safeDrawingPadding()
                        .padding(horizontal = 20.dp, vertical = 24.dp),
                )
            }
        }
    }
}

/** A video status: downloaded (the server can't stream it to ExoPlayer here), then played without controls. */
@OptIn(UnstableApi::class)
@Composable
private fun OmniaStoryVideo(
    video: OmniaStoryContent.Video,
    paused: Boolean,
    download: suspend (OmniaStoryContent.Video) -> MediaFile?,
    onReady: (Long?) -> Unit,
) {
    val context = LocalContext.current
    var file by remember(video.source) { mutableStateOf<MediaFile?>(null) }
    LaunchedEffect(video.source) {
        val downloaded = download(video)
        if (downloaded == null) onReady(video.durationMs) else file = downloaded
    }
    DisposableEffect(video.source) {
        onDispose { file?.close() }
    }
    val player = remember(video.source) { ExoPlayer.Builder(context).build() }
    val omniaPlaybackState by LocalOmniaPlayback.current.state.collectAsState()
    LaunchedEffect(player, omniaPlaybackState) {
        player.volume = omniaPlaybackState.videoVolume
    }
    DisposableEffect(player) {
        onDispose { player.release() }
    }
    val path = file?.path() ?: return
    val readyCallback by rememberUpdatedState(onReady)
    LaunchedEffect(path) {
        var reported = false
        player.setMediaItem(MediaItem.fromUri(File(path).toUri()))
        player.prepare()
        player.playWhenReady = true
        player.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_READY && !reported) {
                    reported = true
                    readyCallback(player.duration.takeIf { it > 0 } ?: video.durationMs)
                    player.removeListener(this)
                }
            }
        })
        // A video that never gets ready still moves on.
        delay(20_000)
        if (!reported) {
            reported = true
            readyCallback(video.durationMs)
        }
    }
    LaunchedEffect(paused) { player.playWhenReady = !paused }
    AndroidView(
        factory = { ctx ->
            PlayerView(ctx).apply {
                useController = false
                resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                setShutterBackgroundColor(android.graphics.Color.BLACK)
                this.player = player
            }
        },
        modifier = Modifier.fillMaxSize(),
    )
}
