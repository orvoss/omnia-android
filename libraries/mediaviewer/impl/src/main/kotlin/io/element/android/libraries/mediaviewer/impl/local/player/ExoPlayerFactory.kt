/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2024, 2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.mediaviewer.impl.local.player

import androidx.annotation.OptIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import io.element.android.libraries.mediaviewer.impl.omnia.OmniaStreamingDataSource

@OptIn(UnstableApi::class)
@Composable
fun rememberExoPlayer(forAudioOnly: Boolean): ExoPlayer {
    return if (LocalInspectionMode.current) {
        remember {
            ExoPlayerForPreview()
        }
    } else {
        val context = LocalContext.current
        remember {
            if (forAudioOnly) {
                // Required for media3-exoplayer-midi to decode MIDI samples produced by DefaultExtractorsFactory.
                val renderersFactory = DefaultRenderersFactory(context)
                    .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)
                ExoPlayer.Builder(context, renderersFactory).build()
            } else {
                // Omnia: videos from omnia's server play while they download, and are cached (OmniaStreamingDataSource).
                // Tuned LoadControl starts playback after 500 ms (vs default 2.5 s) and recovers from seeks in 1 s
                // (vs default 5 s) while buffering up to 50 s ahead so playback stays smooth.
                val dataSourceFactory = OmniaStreamingDataSource.Factory(context, DefaultDataSource.Factory(context))
                val loadControl = DefaultLoadControl.Builder()
                    .setBufferDurationsMs(
                        15_000, // minBufferMs
                        50_000, // maxBufferMs
                        500, // bufferForPlaybackMs
                        1_000, // bufferForPlaybackAfterRebufferMs
                    )
                    .build()
                ExoPlayer.Builder(context)
                    .setLoadControl(loadControl)
                    .setMediaSourceFactory(DefaultMediaSourceFactory(dataSourceFactory))
                    .build()
            }
        }
    }
}
