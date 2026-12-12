/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.net.URLEncoder
import java.util.Locale

/** One GIF returned by KLIPY, in KLIPY's order. */
@Immutable
data class OmniaGif(
    val id: String,
    val title: String,
    /** Small animated preview (WebP if available, else GIF), loaded straight from `static.klipy.com`. */
    val previewUrl: String,
    val width: Int,
    val height: Int,
    /** The GIF file to download and send to the chat. */
    val sendUrl: String,
)

/** One page of GIFs from KLIPY. */
data class OmniaGifPage(
    val gifs: List<OmniaGif>,
    val hasNext: Boolean,
)

/**
 * Omnia: GIF search and download from KLIPY (matching `omnia-windows/core/src/gifs.rs`).
 *
 * Follows KLIPY's integration requirements: requests and media loads come straight from the app (no proxy),
 * results stay in KLIPY's order on their own, and the search box says "Search KLIPY".
 * Server-provided app key comes at runtime from `/_omnia/provision/client-config` ([OmniaServerConfigStore]).
 */
object OmniaGifs {
    private const val API = "https://api.klipy.com/api/v1"
    private const val MEDIA_HOST = "static.klipy.com"
    private const val MAX_SEND_BYTES = 6L * 1024L * 1024L
    private const val MAX_DOWNLOAD_BYTES = 20L * 1024L * 1024L
    private const val PER_PAGE = 30
    private const val MAX_CACHED_FILES = 20

    /** The KLIPY key cached at runtime from the server's client-config, cleaned, or null. */
    fun appKey(): String? = cleanKey(OmniaServerConfigStore.current.klipyKey).takeIf { it.isNotEmpty() }

    /**
     * A pasted KLIPY key without whitespace, line breaks or matching surrounding quotes (matching `clean_key` in
     * `omnia-windows/core/src/gifs.rs`).
     */
    fun cleanKey(raw: String): String {
        val trimmed = raw.trim()
        val unquoted = when {
            trimmed.length >= 2 && trimmed.first() == '"' && trimmed.last() == '"' -> trimmed.substring(1, trimmed.length - 1)
            trimmed.length >= 2 && trimmed.first() == '\'' && trimmed.last() == '\'' -> trimmed.substring(1, trimmed.length - 1)
            else -> trimmed
        }
        return unquoted.filterNot { it.isWhitespace() }
    }

    /**
     * The KLIPY key to use, as `resolve_key` in `omnia-windows/core/src/gifs.rs` picks it: the key built into the build
     * ([builtIn]) first, then the one the user [saved]. Cleaned; empty when there is neither.
     */
    fun resolveKey(builtIn: String, saved: String?): String {
        val built = cleanKey(builtIn)
        if (built.isNotEmpty()) return built
        return saved?.let(::cleanKey).orEmpty()
    }

    /** The key GIF search uses with the user's [saved] key (null: none), or null when GIFs have no key at all. */
    fun resolvedKey(saved: String?): String? = resolveKey(OmniaServerConfigStore.current.klipyKey, saved).takeIf { it.isNotEmpty() }

    /** Trending GIFs (`query` blank) or a search, page [page] (1-based). */
    suspend fun search(
        query: String,
        page: Int,
        customerId: String,
        locale: String? = Locale.getDefault().language,
        keyOverride: String? = null,
    ): Result<OmniaGifPage> = withContext(Dispatchers.IO) {
        val key = (keyOverride?.let(::cleanKey) ?: appKey())?.takeIf { it.isNotEmpty() }
            ?: return@withContext Result.failure(IllegalStateException("GIFs aren't set up in this build of omnia"))
        val trimmed = query.trim()
        val endpoint = if (trimmed.isEmpty()) "trending" else "search"
        val params = buildList {
            add("page=${page.coerceAtLeast(1)}")
            add("per_page=$PER_PAGE")
            if (trimmed.isNotEmpty()) add("q=${encode(trimmed)}")
            if (customerId.isNotEmpty()) add("customer_id=${encode(customerId)}")
            locale?.takeIf { it.length == 2 }?.let { add("locale=${encode(it.lowercase(Locale.ROOT))}") }
        }.joinToString("&")
        val url = "$API/${encode(key)}/gifs/$endpoint?$params"
        runCatching {
            val connection = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 8_000
                readTimeout = 20_000
            }
            try {
                val code = connection.responseCode
                if (code !in 200..299) error("KLIPY didn't answer (HTTP $code)")
                val body = connection.readSuccessTextCapped(OmniaReadLimits.JSON_BYTES)
                parse(body).getOrThrow()
            } finally {
                connection.disconnect()
            }
        }
    }

    /** Downloads a picked GIF (only from `static.klipy.com`) into [cacheDir] and validates its GIF header. */
    suspend fun downloadToCache(cacheDir: File, gif: OmniaGif): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val uri = URI(gif.sendUrl)
            if (uri.scheme != "https" || uri.host != MEDIA_HOST) {
                error("That GIF isn't from KLIPY")
            }
            val connection = (URL(gif.sendUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 10_000
                readTimeout = 45_000
            }
            val dir = File(cacheDir, "omnia-gifs").apply { mkdirs() }
            pruneCacheDir(dir)
            val file = File(dir, "${System.currentTimeMillis()}-${fileName(gif.title)}")
            val part = File(dir, "${file.name}.part")
            try {
                val code = connection.responseCode
                if (code !in 200..299) error("Couldn't download the GIF (HTTP $code)")
                if (connection.contentLengthLong > MAX_DOWNLOAD_BYTES) {
                    error("That GIF is too large to download")
                }
                val header = ByteArray(4)
                var headerRead = 0
                var total = 0L
                connection.inputStream.use { input ->
                    part.outputStream().use { output ->
                        val buffer = ByteArray(32 * 1024)
                        while (true) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            total += read
                            if (total > MAX_DOWNLOAD_BYTES) {
                                error("That GIF is too large to download")
                            }
                            if (headerRead < 4) {
                                val take = minOf(4 - headerRead, read)
                                System.arraycopy(buffer, 0, header, headerRead, take)
                                headerRead += take
                            }
                            output.write(buffer, 0, read)
                        }
                    }
                }
                if (headerRead < 4 ||
                    header[0] != 'G'.code.toByte() ||
                    header[1] != 'I'.code.toByte() ||
                    header[2] != 'F'.code.toByte() ||
                    header[3] != '8'.code.toByte()
                ) {
                    error("KLIPY didn't send a GIF")
                }
                if (!part.renameTo(file)) {
                    part.copyTo(file, overwrite = true)
                    part.delete()
                }
                file
            } catch (t: Throwable) {
                part.delete()
                throw t
            } finally {
                connection.disconnect()
            }
        }
    }

    internal fun parse(body: String): Result<OmniaGifPage> = runCatching {
        val root = Json.parseToJsonElement(body).jsonObject
        if (root["result"]?.jsonPrimitive?.booleanOrNull != true) error("KLIPY didn't answer")
        val data = root["data"] as? JsonObject ?: error("KLIPY didn't answer")
        val items = (data["data"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.let(::gifOf) }
        val hasNext = data["has_next"]?.jsonPrimitive?.booleanOrNull == true
        OmniaGifPage(gifs = items, hasNext = hasNext)
    }

    internal fun fileName(title: String): String {
        val sb = StringBuilder()
        for (c in title.trim()) {
            if (c.isLetterOrDigit()) {
                sb.append(c.lowercaseChar())
            } else if (sb.isNotEmpty() && sb.last() != '-') {
                sb.append('-')
            }
            if (sb.length >= 40) break
        }
        val clean = sb.toString().trimEnd('-')
        return "${clean.ifEmpty { "gif" }}.gif"
    }

    private data class MediaFile(val url: String, val width: Int, val height: Int, val size: Long)

    private fun gifOf(item: JsonObject): OmniaGif? {
        val sizes = item["file"] as? JsonObject ?: return null
        val preview = listOf("sm", "md", "xs").firstNotNullOfOrNull { sizeKey ->
            val formats = sizes[sizeKey] as? JsonObject ?: return@firstNotNullOfOrNull null
            mediaFile(formats["webp"]) ?: mediaFile(formats["gif"])
        } ?: return null
        val gifOfSize = { sizeKey: String -> (sizes[sizeKey] as? JsonObject)?.let { mediaFile(it["gif"]) } }
        val send = listOf("md", "hd", "sm")
            .mapNotNull(gifOfSize)
            .firstOrNull { it.size == 0L || it.size <= MAX_SEND_BYTES }
            ?: gifOfSize("sm")
            ?: gifOfSize("xs")
            ?: return null
        val slug = item["slug"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val id = item["id"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotEmpty() } ?: slug
        val rawTitle = item["title"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val title = rawTitle.trim().ifEmpty { slug.replace('-', ' ') }
        return OmniaGif(
            id = id,
            title = title,
            previewUrl = preview.url,
            width = preview.width,
            height = preview.height,
            sendUrl = send.url,
        )
    }

    private fun mediaFile(element: kotlinx.serialization.json.JsonElement?): MediaFile? {
        val obj = element as? JsonObject ?: return null
        val url = obj["url"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return null
        return MediaFile(
            url = url,
            width = obj["width"]?.jsonPrimitive?.intOrNull ?: 0,
            height = obj["height"]?.jsonPrimitive?.intOrNull ?: 0,
            size = obj["size"]?.jsonPrimitive?.longOrNull ?: 0L,
        )
    }

    private fun pruneCacheDir(dir: File) {
        val files = dir.listFiles()?.sortedByDescending { it.lastModified() } ?: return
        files.drop(MAX_CACHED_FILES).forEach { runCatching { it.delete() } }
    }

    private fun encode(value: String): String = URLEncoder.encode(value, "UTF-8").replace("+", "%20")
}
