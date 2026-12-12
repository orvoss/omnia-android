/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection

/** A response (or stream) longer than the reader allowed; the rest of it was not read. */
class OmniaResponseTooLargeException(val maxBytes: Long) : IOException("response larger than $maxBytes bytes")

/** Caps for reading HTTP answers, so a runaway response can't run the app out of memory. */
object OmniaReadLimits {
    /** Small JSON answers: errors, links, single objects. */
    const val SMALL_JSON_BYTES = 1L * 1024 * 1024

    /** Ordinary JSON answers (translations, Telegram extras, bridge provisioning). */
    const val JSON_BYTES = 4L * 1024 * 1024

    /** Large JSON answers (Matrix client API: account data, search, notifications, a chat's top messages). */
    const val LARGE_JSON_BYTES = 16L * 1024 * 1024

    /** Pictures and previews held in memory (Telegram avatars, comment photos and video previews). */
    const val IN_MEMORY_MEDIA_BYTES = 20L * 1024 * 1024

    /** Files streamed to disk (Telegram's own maximum file size, 2 GiB). */
    const val FILE_DOWNLOAD_BYTES = 2L * 1024 * 1024 * 1024
}

/** Throws [OmniaResponseTooLargeException] when the connection's declared `Content-Length` is over [maxBytes]. */
fun HttpURLConnection.requireDeclaredLengthAtMost(maxBytes: Long) {
    val declared = contentLengthLong
    if (declared > maxBytes) throw OmniaResponseTooLargeException(maxBytes)
}

/**
 * Reads at most [maxBytes] bytes, and throws [OmniaResponseTooLargeException] as soon as the stream turns out to be longer
 * (reading one byte past the cap, never the rest of the stream). Doesn't close the stream.
 */
fun InputStream.readBytesCapped(maxBytes: Long): ByteArray {
    require(maxBytes >= 0) { "maxBytes must not be negative" }
    val output = ByteArrayOutputStream(minOf(maxBytes, DEFAULT_BUFFER.toLong()).toInt().coerceAtLeast(32))
    copyToCapped(output, maxBytes)
    return output.toByteArray()
}

/** [readBytesCapped] decoded as UTF-8. */
fun InputStream.readTextCapped(maxBytes: Long): String = readBytesCapped(maxBytes).toString(Charsets.UTF_8)

/**
 * Copies at most [maxBytes] bytes to [output] and returns how many were copied; throws [OmniaResponseTooLargeException]
 * once more than [maxBytes] came (what came before was written). Closes neither stream.
 */
fun InputStream.copyToCapped(output: OutputStream, maxBytes: Long, bufferSize: Int = DEFAULT_BUFFER): Long {
    require(maxBytes >= 0) { "maxBytes must not be negative" }
    val buffer = ByteArray(bufferSize)
    var total = 0L
    while (true) {
        // Never ask for more than one byte past the cap, so an oversized stream isn't read any further.
        val want = minOf(buffer.size.toLong(), maxBytes - total + 1).toInt()
        val read = read(buffer, 0, want)
        if (read < 0) return total
        if (total + read > maxBytes) throw OmniaResponseTooLargeException(maxBytes)
        output.write(buffer, 0, read)
        total += read
    }
}

/** The connection's body (its error body for a non-2xx [code]) as text, at most [maxBytes]; empty when there is none. */
fun HttpURLConnection.readBodyCapped(code: Int, maxBytes: Long): String {
    val stream = (if (code in 200..299) inputStream else errorStream) ?: return ""
    requireDeclaredLengthAtMost(maxBytes)
    return stream.use { it.readTextCapped(maxBytes) }
}

/** The 2xx body as text, at most [maxBytes] (also checking `Content-Length` first). */
fun HttpURLConnection.readSuccessTextCapped(maxBytes: Long): String {
    requireDeclaredLengthAtMost(maxBytes)
    return inputStream.use { it.readTextCapped(maxBytes) }
}

/** The error body as text, at most [maxBytes], or null when there's none or it's too long. Never throws. */
fun HttpURLConnection.readErrorTextCapped(maxBytes: Long = OmniaReadLimits.SMALL_JSON_BYTES): String? = runCatching {
    errorStream?.use { it.readTextCapped(maxBytes) }
}.getOrNull()

private const val DEFAULT_BUFFER = 64 * 1024

/**
 * [value] as one RFC 3986 path segment: unreserved characters (and `:` and `@`, which are allowed in a segment and appear in
 * server names with ports and user ids) are kept, everything else is percent-encoded as UTF-8. Null for an empty value or a
 * dot segment (`.`, `..`), which a server or proxy would treat as moving up the path.
 */
fun omniaPathSegment(value: String): String? {
    if (value.isEmpty() || value == "." || value == "..") return null
    val bytes = value.toByteArray(Charsets.UTF_8)
    val out = StringBuilder(bytes.size + 8)
    for (byte in bytes) {
        val c = byte.toInt() and 0xFF
        val ch = c.toChar()
        if (c < 0x80 && (ch.isLetterOrDigit() || ch in SEGMENT_SAFE)) {
            out.append(ch)
        } else {
            out.append('%').append(HEX[c shr 4]).append(HEX[c and 0x0F])
        }
    }
    return out.toString()
}

private const val SEGMENT_SAFE = "-._~:@"
private const val HEX = "0123456789ABCDEF"

/**
 * The file at [path] when it is a regular file strictly inside [allowedDir], after resolving `..` and symlinks (both
 * sides canonical, compared with a trailing separator so `/cache/foo_evil` isn't inside `/cache/foo`); else null.
 * Blank paths, directories, missing files and anything outside [allowedDir] give null.
 */
fun omniaFileInside(path: String?, allowedDir: File): File? {
    if (path.isNullOrBlank() || '\u0000' in path) return null
    return runCatching {
        val dir = allowedDir.canonicalFile
        val file = File(path).canonicalFile
        val prefix = dir.path.trimEnd(File.separatorChar) + File.separator
        file.takeIf { it.path.startsWith(prefix) && it.isFile }
    }.getOrNull()
}
