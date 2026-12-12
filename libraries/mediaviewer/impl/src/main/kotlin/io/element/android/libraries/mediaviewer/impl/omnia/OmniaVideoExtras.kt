/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.mediaviewer.impl.omnia

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.media3.common.Player
import kotlinx.coroutines.delay
import me.saket.telephoto.zoomable.DoubleClickToZoomListener

/** The speeds the speed button steps through. */
internal val OMNIA_VIDEO_SPEEDS = listOf(1f, 1.25f, 1.5f, 2f, 0.5f)

/** How fast a held video plays. */
private const val HOLD_SPEED = 2f

private const val VIDEO_SPEED_PREFERENCES = "omnia"
private const val VIDEO_SPEED_KEY = "video_playback_speed"

/** How many times a video that fails to parse is restarted by itself before it is shown as failed. */
internal const val OMNIA_MAX_PARSER_RETRIES = 1

/**
 * Whether to start the video again by itself after a player error: only for a parse error (a recorded video played a
 * second time can be read wrongly once, issue #6956), and at most [OMNIA_MAX_PARSER_RETRIES] times,
 * so a file that is really malformed doesn't loop forever. [attempts] is how many automatic restarts have been made.
 */
internal fun shouldRetryPlayback(isParserError: Boolean, attempts: Int): Boolean =
    isParserError && attempts < OMNIA_MAX_PARSER_RETRIES

/** A double-tap skip being shown: which side, and how far the taps in a row have skipped. */
data class OmniaSkipFeedback(val forward: Boolean, val seconds: Int, val id: Int)

/**
 * Omnia: the video player's extras: double-tap the left or right third to skip 10 s (the middle still zooms), hold to
 * play at 2×, the speed button, landscape, and whether the player is waiting for data (the buffering spinner).
 */
@Stable
class OmniaVideoExtras internal constructor(
    private val player: Player,
    private val activity: Activity?,
    initialSpeed: Float = 1f,
    private val onSpeedChanged: (Float) -> Unit = {},
) {
    /** The speed picked with the speed button. */
    var speed by mutableFloatStateOf(if (initialSpeed in OMNIA_VIDEO_SPEEDS) initialSpeed else 1f)
        private set
    var isHoldingFast by mutableStateOf(false)
        private set
    var isBuffering by mutableStateOf(false)
        internal set
    var skipFeedback by mutableStateOf<OmniaSkipFeedback?>(null)
        private set
    var isLandscape by mutableStateOf(false)
        private set

    private var width by mutableIntStateOf(0)
    private var nextFeedbackId = 0
    private val originalOrientation = activity?.requestedOrientation ?: ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED

    init {
        if (speed != 1f) {
            player.setPlaybackSpeed(speed)
        }
    }

    fun cycleSpeed() {
        speed = OMNIA_VIDEO_SPEEDS[(OMNIA_VIDEO_SPEEDS.indexOf(speed) + 1) % OMNIA_VIDEO_SPEEDS.size]
        onSpeedChanged(speed)
        if (!isHoldingFast) player.setPlaybackSpeed(speed)
    }

    fun toggleLandscape() {
        val activity = activity ?: return
        isLandscape = !isLandscape
        activity.requestedOrientation = if (isLandscape) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else originalOrientation
    }

    internal fun startHold() {
        if (!player.isPlaying) return
        isHoldingFast = true
        player.setPlaybackSpeed(HOLD_SPEED)
    }

    internal fun endHold() {
        if (!isHoldingFast) return
        isHoldingFast = false
        player.setPlaybackSpeed(speed)
    }

    internal fun restore() {
        if (isLandscape) activity?.requestedOrientation = originalOrientation
    }

    internal fun clearSkipFeedback(id: Int) {
        if (skipFeedback?.id == id) skipFeedback = null
    }

    /** The video's double-tap: skips on the sides (more taps in a row skip further), zooms in the middle or when zoomed. */
    fun doubleClickListener(onSkip: (Long) -> Unit) = DoubleClickToZoomListener { state, centroid ->
        val zoomed = (state.zoomFraction ?: 0f) > 0.01f
        val third = width / 3f
        when {
            zoomed || width == 0 || centroid.x in third..(2 * third) -> zoomOnDoubleClick.onDoubleClick(state, centroid)
            else -> {
                val forward = centroid.x > 2 * third
                onSkip(if (forward) OMNIA_SKIP_MILLIS else -OMNIA_SKIP_MILLIS)
                val previous = skipFeedback?.takeIf { it.forward == forward }
                skipFeedback = OmniaSkipFeedback(
                    forward = forward,
                    seconds = (previous?.seconds ?: 0) + (OMNIA_SKIP_MILLIS / 1000).toInt(),
                    id = ++nextFeedbackId,
                )
            }
        }
    }

    /** On the video: measures it (for the double-tap thirds) and ends a hold when the finger lifts, without taking the touches. */
    fun gestureModifier(): Modifier = Modifier
        .onSizeChanged { width = it.width }
        .pointerInput(Unit) {
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                do {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                } while (event.changes.any { it.pressed })
                endHold()
            }
        }

    internal companion object {
        val zoomOnDoubleClick = DoubleClickToZoomListener.cycle()

        fun loadSavedSpeed(context: Context): Float {
            val saved = context.applicationContext.getSharedPreferences(VIDEO_SPEED_PREFERENCES, Context.MODE_PRIVATE)
                .getFloat(VIDEO_SPEED_KEY, 1f)
            return if (saved in OMNIA_VIDEO_SPEEDS) saved else 1f
        }

        fun saveSpeed(context: Context, speed: Float) {
            if (speed !in OMNIA_VIDEO_SPEEDS) return
            context.applicationContext.getSharedPreferences(VIDEO_SPEED_PREFERENCES, Context.MODE_PRIVATE)
                .edit()
                .putFloat(VIDEO_SPEED_KEY, speed)
                .apply()
        }
    }
}

@Composable
fun rememberOmniaVideoExtras(player: Player): OmniaVideoExtras {
    val context = LocalContext.current
    val activity = context.findActivity()
    val extras = remember(player) {
        OmniaVideoExtras(
            player = player,
            activity = activity,
            initialSpeed = OmniaVideoExtras.loadSavedSpeed(context),
            onSpeedChanged = { OmniaVideoExtras.saveSpeed(context, it) },
        )
    }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                extras.isBuffering = playbackState == Player.STATE_BUFFERING && player.playWhenReady
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                extras.isBuffering = player.playbackState == Player.STATE_BUFFERING && playWhenReady
            }
        }
        player.addListener(listener)
        onDispose {
            player.removeListener(listener)
            extras.restore()
        }
    }
    val feedback = extras.skipFeedback
    LaunchedEffect(feedback) {
        if (feedback != null) {
            delay(800)
            extras.clearSkipFeedback(feedback.id)
        }
    }
    return extras
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
