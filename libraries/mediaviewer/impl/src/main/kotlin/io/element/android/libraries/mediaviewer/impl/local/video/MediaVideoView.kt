/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2024, 2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.mediaviewer.impl.local.video

import android.annotation.SuppressLint
import android.view.LayoutInflater
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.widget.FrameLayout
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.media3.common.MediaItem
import androidx.media3.common.ParserException
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Player.STATE_READY
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlaybackException
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import io.element.android.compound.theme.ElementTheme
import io.element.android.libraries.audio.api.AudioFocus
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.text.toDp
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.designsystem.utils.KeepScreenOn
import io.element.android.libraries.designsystem.utils.OnLifecycleEvent
import io.element.android.libraries.mediaviewer.api.local.LocalMedia
import io.element.android.libraries.mediaviewer.impl.R
import io.element.android.libraries.mediaviewer.impl.local.LocalMediaViewState
import io.element.android.libraries.mediaviewer.impl.local.PlayableState
import io.element.android.libraries.mediaviewer.impl.local.player.MediaPlayerControllerState
import io.element.android.libraries.mediaviewer.impl.local.player.rememberExoPlayer
import io.element.android.libraries.mediaviewer.impl.local.player.seekToEnsurePlaying
import io.element.android.libraries.mediaviewer.impl.local.player.togglePlay
import io.element.android.libraries.mediaviewer.impl.local.rememberLocalMediaViewState
import io.element.android.libraries.mediaviewer.impl.omnia.OmniaVideoControls
import io.element.android.libraries.omnia.LocalOmniaPlayback
import io.element.android.libraries.omnia.OmniaPlaybackSettings
import io.element.android.libraries.mediaviewer.impl.omnia.rememberOmniaVideoExtras
import io.element.android.libraries.mediaviewer.impl.omnia.shouldRetryPlayback
import io.element.android.libraries.ui.strings.CommonStrings
import io.element.android.libraries.ui.utils.a11y.isTalkbackActive
import kotlinx.coroutines.delay
import me.saket.telephoto.zoomable.zoomable
import timber.log.Timber
import kotlin.time.Duration.Companion.seconds

@SuppressLint("UnsafeOptInUsageError")
@Composable
fun MediaVideoView(
    isDisplayed: Boolean,
    localMediaViewState: LocalMediaViewState,
    bottomPaddingInPixels: Int,
    localMedia: LocalMedia?,
    autoplay: Boolean,
    audioFocus: AudioFocus?,
    forPreview: Boolean,
    modifier: Modifier = Modifier,
) {
    val exoPlayer = rememberExoPlayer(forAudioOnly = false)
    ExoPlayerMediaVideoView(
        isDisplayed = isDisplayed,
        localMediaViewState = localMediaViewState,
        bottomPaddingInPixels = bottomPaddingInPixels,
        exoPlayer = exoPlayer,
        localMedia = localMedia,
        autoplay = autoplay,
        audioFocus = audioFocus,
        forPreview = forPreview,
        modifier = modifier,
    )
}

@SuppressLint("UnsafeOptInUsageError")
@Composable
private fun ExoPlayerMediaVideoView(
    isDisplayed: Boolean,
    localMediaViewState: LocalMediaViewState,
    bottomPaddingInPixels: Int,
    exoPlayer: ExoPlayer,
    localMedia: LocalMedia?,
    autoplay: Boolean,
    audioFocus: AudioFocus?,
    forPreview: Boolean,
    modifier: Modifier = Modifier,
) {
    // Omnia: synced playback volume and mute state across devices.
    val omniaPlayback = LocalOmniaPlayback.current
    val omniaPlaybackState by omniaPlayback.state.collectAsState()

    var mediaPlayerControllerState: MediaPlayerControllerState by remember {
        mutableStateOf(
            MediaPlayerControllerState(
                isVisible = true,
                isPlaying = false,
                isReady = false,
                progressInMillis = 0,
                durationInMillis = 0,
                canMute = true,
                isMuted = omniaPlaybackState.muted || omniaPlaybackState.volume == 0f,
                seekingToMillis = null,
                playbackSpeed = exoPlayer.playbackParameters.speed,
            )
        )
    }

    LaunchedEffect(exoPlayer, omniaPlaybackState) {
        exoPlayer.volume = omniaPlaybackState.videoVolume
        mediaPlayerControllerState = mediaPlayerControllerState.copy(
            isMuted = omniaPlaybackState.muted || omniaPlaybackState.volume == 0f,
        )
    }

    val playableState: PlayableState.Playable by remember {
        derivedStateOf {
            PlayableState.Playable(
                isShowingControls = mediaPlayerControllerState.isVisible,
            )
        }
    }

    localMediaViewState.playableState = playableState

    // Omnia: how many times a parse error has restarted the video by itself (see shouldRetryPlayback).
    var parserRetries by remember { mutableIntStateOf(0) }

    val playerListener = remember {
        object : Player.Listener {
            override fun onRenderedFirstFrame() {
                localMediaViewState.isReady = true
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                mediaPlayerControllerState = mediaPlayerControllerState.copy(
                    isPlaying = isPlaying,
                )
            }

            override fun onVolumeChanged(volume: Float) {
                mediaPlayerControllerState = mediaPlayerControllerState.copy(
                    isMuted = volume == 0f,
                )
            }

            override fun onTimelineChanged(timeline: Timeline, reason: Int) {
                if (reason == Player.TIMELINE_CHANGE_REASON_SOURCE_UPDATE) {
                    exoPlayer.duration.takeIf { it >= 0 }
                        ?.let {
                            mediaPlayerControllerState = mediaPlayerControllerState.copy(
                                durationInMillis = it,
                            )
                        }
                }
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                mediaPlayerControllerState = mediaPlayerControllerState.copy(
                    isReady = playbackState == STATE_READY,
                    // Omnia: playing again, so no error.
                    playbackError = mediaPlayerControllerState.playbackError && playbackState != STATE_READY,
                )
            }

            override fun onPlayerError(error: PlaybackException) {
                super.onPlayerError(error)
                Timber.w(error, "Player error")
                val isParserError = error is ExoPlaybackException && error.cause is ParserException
                if (shouldRetryPlayback(isParserError, parserRetries)) {
                    // The cause can be:
                    // androidx.media3.common.ParserException: Invalid NAL length {contentIsMalformed=true, dataType=1}
                    // This has been observed when the user wants to play a second time a recorded video.
                    // Workaround the issue #6956, start the playback again (once: a file that really is malformed
                    // would otherwise restart forever).
                    parserRetries++
                    exoPlayer.prepare()
                    exoPlayer.play()
                } else {
                    // Omnia: a failed stream, expired credentials, no network or a broken file: say so, with a retry button.
                    mediaPlayerControllerState = mediaPlayerControllerState.copy(
                        playbackError = true,
                        isPlaying = false,
                        isVisible = true,
                    )
                }
            }
        }
    }

    var autoHideController by remember { mutableIntStateOf(0) }

    val isTalkbackActive = isTalkbackActive()
    LaunchedEffect(autoHideController, isTalkbackActive) {
        if (isTalkbackActive) {
            // Ensure that the controller is always visible when talkback is active
            mediaPlayerControllerState = mediaPlayerControllerState.copy(
                isVisible = true,
            )
        } else {
            // Omnia: the controls hide sooner, as in Telegram.
            delay(3.seconds)
            if (exoPlayer.isPlaying) {
                mediaPlayerControllerState = mediaPlayerControllerState.copy(
                    isVisible = false,
                )
            }
        }
    }

    if (localMedia?.uri != null) {
        LaunchedEffect(localMedia.uri) {
            val mediaItem = MediaItem.fromUri(localMedia.uri)
            exoPlayer.setMediaItem(mediaItem)
            // Omnia: a new video starts without the last one's error.
            parserRetries = 0
            mediaPlayerControllerState = mediaPlayerControllerState.copy(playbackError = false)
        }
    } else {
        exoPlayer.setMediaItems(emptyList())
    }
    KeepScreenOn(mediaPlayerControllerState.isPlaying)
    // Omnia: how much of the video has loaded, for the seek bar (it keeps loading while paused).
    var omniaBufferedMillis by remember { mutableLongStateOf(0L) }
    LaunchedEffect(exoPlayer) {
        while (true) {
            omniaBufferedMillis = exoPlayer.bufferedPosition
            delay(500)
        }
    }
    // Omnia: double-tap to skip, hold for 2×, speed, landscape and the buffering spinner.
    val omniaExtras = rememberOmniaVideoExtras(exoPlayer)
    val omniaSkip: (Long) -> Unit = { delta ->
        autoHideController++
        val target = (exoPlayer.currentPosition + delta).coerceIn(0L, exoPlayer.duration.coerceAtLeast(0L))
        mediaPlayerControllerState = mediaPlayerControllerState.copy(seekingToMillis = target)
        exoPlayer.seekTo(target)
    }
    Box(
        modifier = modifier
            // Omnia: black behind the video, not grey.
            .background(Color.Black),
    ) {
        val context = LocalContext.current
        if (LocalInspectionMode.current) {
            Text(
                modifier = Modifier
                    .background(ElementTheme.colors.bgSubtlePrimary)
                    .align(Alignment.Center),
                text = "A Video Player will render here",
            )
        } else {
            val videoDescription = if (forPreview) {
                stringResource(CommonStrings.a11y_video_preview)
            } else {
                stringResource(CommonStrings.common_video)
            }
            AndroidView(
                modifier = Modifier
                    .fillMaxSize()
                    .then(omniaExtras.gestureModifier())
                    .zoomable(
                        state = localMediaViewState.zoomableState,
                        onClick = {
                            autoHideController++
                            mediaPlayerControllerState = mediaPlayerControllerState.copy(
                                isVisible = !mediaPlayerControllerState.isVisible,
                            )
                        },
                        onLongClick = { omniaExtras.startHold() },
                        onDoubleClick = omniaExtras.doubleClickListener(omniaSkip),
                    ),
                factory = {
                    // Omnia: on a TextureView (omnia_video_player_view), so OmniaVideoControls show over the video.
                    (LayoutInflater.from(context).inflate(R.layout.omnia_video_player_view, null) as PlayerView).apply {
                        player = exoPlayer
                        resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                        layoutParams = FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT)
                        useController = false
                        contentDescription = videoDescription
                    }
                },
                onRelease = { playerView ->
                    playerView.player = null
                },
            )
        }
        if (localMedia != null) {
            // Omnia: Beeper/Telegram-style controls instead of Element's bar.
            OmniaVideoControls(
                state = mediaPlayerControllerState,
                bufferedMillis = omniaBufferedMillis,
                extras = omniaExtras,
                onSkip = omniaSkip,
                onTogglePlay = {
                    autoHideController++
                    exoPlayer.togglePlay()
                },
                onSeekChange = {
                    autoHideController++
                    mediaPlayerControllerState = mediaPlayerControllerState.copy(
                        seekingToMillis = it.toLong(),
                    )
                    exoPlayer.seekToEnsurePlaying(it.toLong())
                },
                onToggleMute = {
                    autoHideController++
                    val next = OmniaPlaybackSettings.toggledMute(omniaPlaybackState)
                    exoPlayer.volume = next.videoVolume
                    omniaPlayback.update(volume = next.volume, muted = next.muted)
                },
                audioFocus = audioFocus,
                bottomPadding = bottomPaddingInPixels.toDp(),
                volume = omniaPlaybackState.volume,
                onVolumeChange = {
                    autoHideController++
                    // Heard at once while dragging; saved (and synced) when let go.
                    exoPlayer.volume = it
                },
                onVolumeChangeFinished = { volume ->
                    omniaPlayback.update(volume = volume, muted = if (volume > 0f) false else omniaPlaybackState.muted)
                },
                onRetry = {
                    autoHideController++
                    parserRetries = 0
                    mediaPlayerControllerState = mediaPlayerControllerState.copy(playbackError = false)
                    exoPlayer.prepare()
                    exoPlayer.play()
                },
            )
        }
    }

    LaunchedEffect(exoPlayer.isPlaying) {
        if (exoPlayer.isPlaying) {
            while (true) {
                val position = exoPlayer.currentPosition
                val seekingTo = mediaPlayerControllerState.seekingToMillis
                mediaPlayerControllerState = mediaPlayerControllerState.copy(
                    progressInMillis = position,
                    seekingToMillis = if (seekingTo != null && position >= seekingTo) null else seekingTo,
                )
                delay(200)
            }
        } else {
            // Ensure we render the final state
            val position = exoPlayer.currentPosition
            val seekingTo = mediaPlayerControllerState.seekingToMillis
            mediaPlayerControllerState = mediaPlayerControllerState.copy(
                progressInMillis = position,
                seekingToMillis = if (seekingTo != null && position >= seekingTo) null else seekingTo,
            )
        }
    }

    ExoPlayerLifecycleHelper(
        exoPlayer = exoPlayer,
        autoplay = autoplay,
        isDisplayed = isDisplayed,
        playerListener = playerListener,
        mediaPlayerControllerState = mediaPlayerControllerState,
    )
}

@OptIn(UnstableApi::class)
@Composable
private fun ExoPlayerLifecycleHelper(
    exoPlayer: ExoPlayer,
    autoplay: Boolean,
    isDisplayed: Boolean,
    playerListener: Player.Listener,
    mediaPlayerControllerState: MediaPlayerControllerState,
) {
    // Prepare and release the exoPlayer with the composable lifecycle
    DisposableEffect(Unit) {
        Timber.d("ExoPlayerMediaVideoView DisposableEffect: initializing exoPlayer")
        exoPlayer.addListener(playerListener)
        exoPlayer.prepare()

        onDispose {
            Timber.d("Disposing exoplayer")
            if (!exoPlayer.isReleased) {
                exoPlayer.removeListener(playerListener)
                exoPlayer.release()
            }
        }
    }

    var needsAutoPlay by remember { mutableStateOf(autoplay) }
    LaunchedEffect(needsAutoPlay, isDisplayed) {
        if (needsAutoPlay && isDisplayed) {
            // Start playback as soon as the first buffered frames are ready without an extra Compose recomposition hop.
            exoPlayer.playWhenReady = true
            needsAutoPlay = false
        } else if (!isDisplayed && exoPlayer.isPlaying) {
            exoPlayer.pause()
        }
    }

    // Pause playback when lifecycle is paused
    OnLifecycleEvent { _, event ->
        if (event == Lifecycle.Event.ON_PAUSE && exoPlayer.isPlaying) {
            exoPlayer.pause()
        }
    }
}

@PreviewsDayNight
@Composable
internal fun MediaVideoViewPreview() = ElementPreview {
    MediaVideoView(
        isDisplayed = true,
        modifier = Modifier.fillMaxSize(),
        bottomPaddingInPixels = 0,
        localMediaViewState = rememberLocalMediaViewState(),
        localMedia = null,
        audioFocus = null,
        autoplay = false,
        forPreview = false,
    )
}
