/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.home.impl.omnia

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import io.element.android.libraries.androidutils.bitmap.rotateToExifMetadataOrientation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.io.ByteArrayOutputStream

private const val MAX_SIZE_PX = 512
private const val JPEG_QUALITY = 85

/**
 * Omnia: the picked image at [uri] shrunk to about [MAX_SIZE_PX] pixels and encoded as a JPEG, ready to upload as a
 * chat's photo, turned upright by its EXIF orientation; null if it can't be read.
 */
internal suspend fun readOmniaChatPhoto(context: Context, uri: Uri): ByteArray? = withContext(Dispatchers.IO) {
    try {
        val resolver = context.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sampleSize = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sampleSize * 2) >= MAX_SIZE_PX) sampleSize *= 2
        val options = BitmapFactory.Options().apply { inSampleSize = sampleSize }
        val orientation = runCatching {
            resolver.openInputStream(uri)?.use { ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL) }
        }.getOrNull() ?: ExifInterface.ORIENTATION_NORMAL
        val decoded = resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
        val bitmap = decoded?.rotateToExifMetadataOrientation(orientation)?.also { if (it !== decoded) decoded.recycle() }
        if (bitmap == null) {
            null
        } else {
            val bytes = ByteArrayOutputStream().use { out ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
                out.toByteArray()
            }
            bitmap.recycle()
            bytes
        }
    } catch (e: Exception) {
        Timber.w(e, "Could not read the chosen chat photo")
        null
    }
}
