/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2023-2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.matrix.impl.media

import io.element.android.libraries.core.coroutine.CoroutineDispatchers
import io.element.android.libraries.core.extensions.mapFailure
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.core.mimetype.MimeTypes.ensureDefaultSubtype
import io.element.android.libraries.matrix.api.media.MatrixMediaLoader
import io.element.android.libraries.matrix.api.media.MediaFile
import io.element.android.libraries.matrix.api.media.MediaSource
import io.element.android.libraries.matrix.impl.exception.mapClientException
import io.element.android.libraries.omnia.OmniaKeptMedia
import kotlinx.coroutines.withContext
import org.matrix.rustcomponents.sdk.Client
import org.matrix.rustcomponents.sdk.use
import java.io.File

class RustMediaLoader(
    private val baseCacheDirectory: File,
    dispatchers: CoroutineDispatchers,
    private val innerClient: Client,
) : MatrixMediaLoader {
    private val mediaDispatcher = dispatchers.io.limitedParallelism(32)
    private val cacheDirectory
        get() = File(baseCacheDirectory, "temp/media").apply {
            if (!exists()) mkdirs() // Must always ensure that this directory exists because "Clear cache" does not restart an app's process.
        }

    override suspend fun loadMediaContent(source: MediaSource): Result<ByteArray> =
        withContext(mediaDispatcher) {
            keptMedia.read(source)?.let { return@withContext Result.success(it) }
            runCatchingExceptions {
                source.toRustMediaSource().use { source ->
                    innerClient.getMediaContent(source)
                }
            }.mapFailure { it.mapClientException() }
                .onSuccess { keptMedia.save(source, it) }
                .omniaOrKept(source)
        }

    override suspend fun loadMediaThumbnail(
        source: MediaSource,
        width: Long,
        height: Long
    ): Result<ByteArray> =
        withContext(mediaDispatcher) {
            keptMedia.read(source)?.let { return@withContext Result.success(it) }
            runCatchingExceptions {
                source.toRustMediaSource().use { mediaSource ->
                    innerClient.getMediaThumbnail(
                        mediaSource = mediaSource,
                        width = width.toULong(),
                        height = height.toULong()
                    )
                }
            }.mapFailure { it.mapClientException() }
                // An encrypted file has no server thumbnail: this is the whole file.
                .onSuccess { if (source.json != null) keptMedia.save(source, it) }
                .omniaOrKept(source)
        }

    override suspend fun downloadMediaFile(
        source: MediaSource,
        mimeType: String?,
        filename: String?,
        useCache: Boolean,
    ): Result<MediaFile> =
        withContext(mediaDispatcher) {
            omniaKeptFile(source, filename)?.let { return@withContext Result.success(it) }
            runCatchingExceptions {
                source.toRustMediaSource().use { mediaSource ->
                    val mediaFile = innerClient.getMediaFile(
                        mediaSource = mediaSource,
                        filename = filename,
                        // Fallback to a default mime type based on the main type, so that the SDK can create a file with the correct extension.
                        mimeType = mimeType.ensureDefaultSubtype(),
                        useCache = useCache,
                        tempDir = cacheDirectory.path,
                    )
                    RustMediaFile(mediaFile)
                }
            }.onSuccess { keptMedia.save(source, File(it.path())) }
        }

    // Omnia: a file kept on the phone (OmniaKeptMedia), copied to the temp folder.
    private fun omniaKeptFile(source: MediaSource, filename: String?): MediaFile? {
        val bytes = keptMedia.read(source) ?: return null
        val folder = File(cacheDirectory, "omnia-kept-${System.nanoTime()}").apply { mkdirs() }
        return OmniaKeptMediaFile(File(folder, filename?.takeIf { '/' !in it } ?: "media").apply { writeBytes(bytes) })
    }

    // Omnia: the copy kept on the phone (OmniaKeptMedia), instead of downloading it again, or when the server no longer has it.
    private val keptMedia = OmniaKeptMedia.inCache(baseCacheDirectory)

    private fun Result<ByteArray>.omniaOrKept(source: MediaSource): Result<ByteArray> =
        recoverCatching { error -> keptMedia.read(source) ?: throw error }
}

/** Omnia: a kept file copied to the temp folder; deleted when closed, like the SDK's. */
private class OmniaKeptMediaFile(private val file: File) : MediaFile {
    override fun path(): String = file.path
    override fun persist(path: String): Boolean = file.renameTo(File(path))
    override fun close() {
        file.delete()
        file.parentFile?.delete()
    }
}
