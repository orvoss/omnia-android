/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.mediaviewer.impl.omnia

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import java.io.File

/**
 * Omnia: the parts of streamed videos already fetched from omnia's server, as stored there (encrypted media stays
 * encrypted), in the app's cache folder. The least recently watched go once it passes [MAX_BYTES]; Android may also
 * clear it when the phone is short of space.
 */
@OptIn(UnstableApi::class)
internal object OmniaVideoCache {
    private const val MAX_BYTES = 300L * 1024 * 1024

    // Only one SimpleCache may use a folder at a time.
    @Volatile private var cache: SimpleCache? = null

    fun get(context: Context): SimpleCache = cache ?: synchronized(this) {
        cache ?: SimpleCache(
            File(context.cacheDir, "omnia_video"),
            LeastRecentlyUsedCacheEvictor(MAX_BYTES),
            StandaloneDatabaseProvider(context),
        ).also { cache = it }
    }
}
