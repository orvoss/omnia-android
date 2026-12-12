/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.mediaviewer.impl.omnia

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.libraries.audio.api.AudioFocus
import io.element.android.libraries.audio.api.AudioFocusRequester
import io.element.android.libraries.dateformatter.api.toHumanReadableDuration
import io.element.android.libraries.designsystem.theme.components.Button
import io.element.android.libraries.designsystem.theme.components.ButtonSize
import io.element.android.libraries.designsystem.theme.components.CircularProgressIndicator
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.IconButton
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.mediaviewer.impl.local.player.MediaPlayerControllerState
import io.element.android.libraries.omnia.R
import io.element.android.libraries.ui.strings.CommonStrings
import timber.log.Timber

/** How far the skip buttons jump. */
const val OMNIA_SKIP_MILLIS = 10_000L

private val scrim = Color.Black.copy(alpha = 0.45f)

/** The viewer's top bar background: a dark fade over the media instead of a grey bar. */
val omniaViewerTopBarBrush = Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.6f), Color.Transparent))

/**
 * Omnia: the video player's controls, in place of Element's bar ([io.element.android.libraries.mediaviewer.impl.local.player.MediaPlayerControllerView]):
 * a large play/pause with 10 s skips in the middle, the time and a seek bar (showing how much has loaded) over a dark
 * fade at the bottom, and a thin progress line while the controls are hidden. [bufferedMillis] is the player's buffered position.
 */
@Composable
fun OmniaVideoControls(
    state: MediaPlayerControllerState,
    bufferedMillis: Long,
    extras: OmniaVideoExtras,
    onTogglePlay: () -> Unit,
    onSkip: (Long) -> Unit,
    onSeekChange: (Float) -> Unit,
    onToggleMute: () -> Unit,
    audioFocus: AudioFocus?,
    bottomPadding: Dp,
    modifier: Modifier = Modifier,
    /** The synced playback volume (0f..1f) the volume slider starts from. */
    volume: Float = 1f,
    /** The volume slider is being dragged: set the player's volume at once. */
    onVolumeChange: (Float) -> Unit = {},
    /** The volume slider was let go at this volume: save it. */
    onVolumeChangeFinished: (Float) -> Unit = {},
    /** The retry button of the error shown when [MediaPlayerControllerState.playbackError]. */
    onRetry: () -> Unit = {},
) {
    // While dragging, the slider follows the finger; it starts again from the synced volume whenever that changes.
    var draggedVolume by remember(volume) { mutableFloatStateOf(volume.coerceIn(0f, 1f)) }
    if (audioFocus != null) {
        val latestOnTogglePlay by rememberUpdatedState(onTogglePlay)
        LaunchedEffect(state.isPlaying) {
            if (state.isPlaying) {
                audioFocus.requestAudioFocus(
                    requester = AudioFocusRequester.MediaViewer,
                    onFocusLost = {
                        Timber.w("Audio focus lost")
                        latestOnTogglePlay()
                    },
                )
            } else {
                audioFocus.releaseAudioFocus()
            }
        }
    }
    val duration = state.durationInMillis.coerceAtLeast(1)
    val bufferedFraction = (bufferedMillis.toFloat() / duration).coerceIn(0f, 1f)
    Box(modifier = modifier.fillMaxSize()) {
        AnimatedVisibility(
            visible = state.isVisible,
            modifier = Modifier.align(Alignment.Center),
            enter = fadeIn(),
            exit = fadeOut(),
        ) {
            CentreButtons(state = state, isBuffering = extras.isBuffering, onTogglePlay = onTogglePlay, onSkip = onSkip)
        }
        // Waiting for a streamed video's data with the controls hidden: just the spinner.
        if (!state.isVisible && extras.isBuffering) {
            CircularProgressIndicator(color = Color.White, modifier = Modifier.align(Alignment.Center).size(40.dp))
        }
        extras.skipFeedback?.let { feedback ->
            SkipFeedback(feedback, Modifier.align(if (feedback.forward) Alignment.CenterEnd else Alignment.CenterStart))
        }
        AnimatedVisibility(
            visible = extras.isHoldingFast,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 96.dp),
            enter = fadeIn(),
            exit = fadeOut(),
        ) {
            Text(
                text = "2× ▸▸",
                color = Color.White,
                style = ElementTheme.typography.fontBodyMdMedium,
                modifier = Modifier
                    .clip(CircleShape)
                    .background(scrim)
                    .padding(horizontal = 14.dp, vertical = 6.dp),
            )
        }
        AnimatedVisibility(
            visible = state.isVisible,
            modifier = Modifier.align(Alignment.BottomCenter),
            enter = fadeIn(),
            exit = fadeOut(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.8f))))
                    .padding(start = 16.dp, end = 8.dp, top = 40.dp, bottom = bottomPadding + 12.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val position = state.displayProgressInMillis.toHumanReadableDuration()
                    val total = remember(state.durationInMillis) { state.durationInMillis.toHumanReadableDuration() }
                    Text(
                        text = "$position / $total",
                        color = Color.White,
                        style = ElementTheme.typography.fontBodySmMedium,
                    )
                    Spacer(Modifier.weight(1f))
                    Text(
                        text = formatSpeed(extras.speed),
                        color = Color.White,
                        style = ElementTheme.typography.fontBodySmMedium,
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable(onClick = extras::cycleSpeed)
                            .background(if (extras.speed != 1f) scrim else Color.Transparent)
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                    )
                    if (state.canMute) {
                        val a11yVolume = stringResource(R.string.omnia_video_volume)
                        Slider(
                            value = if (state.isMuted) 0f else draggedVolume,
                            onValueChange = {
                                draggedVolume = it
                                onVolumeChange(it)
                            },
                            onValueChangeFinished = { onVolumeChangeFinished(draggedVolume) },
                            valueRange = 0f..1f,
                            colors = SliderDefaults.colors(
                                thumbColor = Color.White,
                                activeTrackColor = Color.White,
                                inactiveTrackColor = Color.White.copy(alpha = 0.3f),
                            ),
                            modifier = Modifier
                                .width(72.dp)
                                .semantics { contentDescription = a11yVolume },
                        )
                        val a11yUnmute = stringResource(CommonStrings.common_unmute)
                        val a11yMute = stringResource(CommonStrings.common_mute)
                        IconButton(
                            onClick = onToggleMute,
                            modifier = Modifier.semantics { stateDescription = if (state.isMuted) a11yUnmute else a11yMute },
                        ) {
                            Icon(
                                imageVector = if (state.isMuted) CompoundIcons.VolumeOffSolid() else CompoundIcons.VolumeOnSolid(),
                                tint = Color.White,
                                contentDescription = null,
                            )
                        }
                    }
                    IconButton(onClick = extras::toggleLandscape) {
                        Icon(
                            imageVector = if (extras.isLandscape) CompoundIcons.ExitFullScreen() else CompoundIcons.FullScreen(),
                            tint = Color.White,
                            contentDescription = stringResource(R.string.omnia_video_rotate),
                        )
                    }
                }
                SeekBar(
                    state = state,
                    bufferedFraction = bufferedFraction,
                    onSeekChange = onSeekChange,
                    modifier = Modifier.padding(end = 8.dp),
                )
            }
        }
        AnimatedVisibility(
            visible = !state.isVisible && state.durationInMillis > 0,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = bottomPadding),
            enter = fadeIn(),
            exit = fadeOut(),
        ) {
            Track(
                playedFraction = state.progressAsFloat,
                bufferedFraction = bufferedFraction,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.dp),
            )
        }
        if (state.playbackError) {
            PlaybackError(onRetry = onRetry)
        }
    }
}

/** The video couldn't be played (a failed stream, expired credentials, a broken file): says so and offers another go. */
@Composable
private fun PlaybackError(onRetry: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.75f))
            // Takes the touches, so the video underneath isn't zoomed or toggled.
            .pointerInput(Unit) { detectTapGestures { } },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
    ) {
        Text(
            text = stringResource(R.string.omnia_video_playback_error),
            color = Color.White,
            style = ElementTheme.typography.fontBodyLgMedium,
        )
        Button(
            text = stringResource(R.string.omnia_video_retry),
            onClick = onRetry,
            size = ButtonSize.Medium,
        )
    }
}

@Composable
private fun CentreButtons(
    state: MediaPlayerControllerState,
    isBuffering: Boolean,
    onTogglePlay: () -> Unit,
    onSkip: (Long) -> Unit,
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(36.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SkipButton(forward = false, onClick = { onSkip(-OMNIA_SKIP_MILLIS) })
        val a11yPause = stringResource(CommonStrings.a11y_pause)
        val a11yPlay = stringResource(CommonStrings.a11y_play)
        Box(
            modifier = Modifier
                .size(68.dp)
                .clip(CircleShape)
                .background(scrim)
                .clickable(onClick = onTogglePlay)
                .semantics { stateDescription = if (state.isPlaying) a11yPause else a11yPlay },
            contentAlignment = Alignment.Center,
        ) {
            if (isBuffering) {
                CircularProgressIndicator(color = Color.White, modifier = Modifier.size(40.dp))
            } else {
                Icon(
                    imageVector = if (state.isPlaying) CompoundIcons.PauseSolid() else CompoundIcons.PlaySolid(),
                    tint = Color.White,
                    contentDescription = null,
                    modifier = Modifier.size(34.dp),
                )
            }
        }
        SkipButton(forward = true, onClick = { onSkip(OMNIA_SKIP_MILLIS) })
    }
}

/** Where a double-tap skipped: a soft half-circle on that side with how far the taps in a row went. */
@Composable
private fun SkipFeedback(feedback: OmniaSkipFeedback, modifier: Modifier = Modifier) {
    val shape = if (feedback.forward) {
        RoundedCornerShape(topStartPercent = 100, bottomStartPercent = 100)
    } else {
        RoundedCornerShape(topEndPercent = 100, bottomEndPercent = 100)
    }
    Box(
        modifier = modifier
            .fillMaxWidth(0.35f)
            .fillMaxHeight(0.45f)
            .clip(shape)
            .background(Color.White.copy(alpha = 0.15f)),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = if (feedback.forward) "${feedback.seconds} s ▸▸" else "◂◂ ${feedback.seconds} s",
            color = Color.White,
            style = ElementTheme.typography.fontBodyMdMedium,
        )
    }
}

private fun formatSpeed(speed: Float): String =
    (if (speed % 1f == 0f) speed.toInt().toString() else speed.toString().trimEnd('0')) + "×"

@Composable
private fun SkipButton(forward: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(48.dp)
            .clip(CircleShape)
            .background(scrim)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        // Compound's restart arrow turns anticlockwise; mirrored, it skips forward.
        Icon(
            imageVector = CompoundIcons.Restart(),
            tint = Color.White,
            contentDescription = if (forward) "+10 s" else "-10 s",
            modifier = Modifier
                .size(30.dp)
                .scale(scaleX = if (forward) -1f else 1f, scaleY = 1f),
        )
        Text(
            text = "10",
            color = Color.White,
            style = ElementTheme.typography.fontBodyXsMedium.copy(fontSize = 9.sp),
            modifier = Modifier.offset(y = 1.dp),
        )
    }
}

@Composable
private fun SeekBar(
    state: MediaPlayerControllerState,
    bufferedFraction: Float,
    onSeekChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    // While dragging, the bar follows the finger and the player seeks when it lets go.
    var dragFraction by remember { mutableFloatStateOf(-1f) }
    val latestOnSeekChange by rememberUpdatedState(onSeekChange)
    val duration = state.durationInMillis.toFloat()
    val playedFraction = dragFraction.takeIf { it >= 0f } ?: state.progressAsFloat
    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .height(28.dp)
            .semantics { stateDescription = "${(playedFraction * 100).toInt()}%" }
            .pointerInput(duration) {
                detectTapGestures { offset ->
                    latestOnSeekChange((offset.x / size.width).coerceIn(0f, 1f) * duration)
                }
            }
            .pointerInput(duration) {
                detectHorizontalDragGestures(
                    onDragStart = { offset -> dragFraction = (offset.x / size.width).coerceIn(0f, 1f) },
                    onHorizontalDrag = { change, _ -> dragFraction = (change.position.x / size.width).coerceIn(0f, 1f) },
                    onDragEnd = {
                        latestOnSeekChange(dragFraction * duration)
                        dragFraction = -1f
                    },
                    onDragCancel = { dragFraction = -1f },
                )
            },
        contentAlignment = Alignment.CenterStart,
    ) {
        val dragging = dragFraction >= 0f
        Track(
            playedFraction = playedFraction,
            bufferedFraction = bufferedFraction,
            modifier = Modifier
                .fillMaxWidth()
                .height(if (dragging) 6.dp else 4.dp)
                .clip(CircleShape),
        )
        val thumb = if (dragging) 18.dp else 14.dp
        val x = with(LocalDensity.current) { (constraints.maxWidth * playedFraction).toDp() } - thumb / 2
        Box(
            modifier = Modifier
                .offset(x = x)
                .size(thumb)
                .clip(CircleShape)
                .background(Color.White),
        )
    }
}

/** The bar: what's played in the accent colour, what's loaded lighter, the rest faint. */
@Composable
private fun Track(playedFraction: Float, bufferedFraction: Float, modifier: Modifier = Modifier) {
    Box(modifier = modifier.background(Color.White.copy(alpha = 0.2f))) {
        Box(
            modifier = Modifier
                .fillMaxHeight()
                .fillMaxWidth(maxOf(bufferedFraction, playedFraction))
                .background(Color.White.copy(alpha = 0.4f)),
        )
        Box(
            modifier = Modifier
                .fillMaxHeight()
                .fillMaxWidth(playedFraction)
                .background(ElementTheme.colors.bgAccentRest),
        )
    }
}
