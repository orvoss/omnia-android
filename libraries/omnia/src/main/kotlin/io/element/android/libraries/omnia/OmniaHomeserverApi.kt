/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import io.element.android.libraries.sessionstorage.api.SessionData
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** A homeserver's answer: its HTTP status and JSON body (null if it wasn't a JSON object). */
data class OmniaHomeserverResponse(val code: Int, val body: JsonObject?) {
    val isSuccess get() = code in 200..299
}

/**
 * Omnia: calls the session's homeserver directly, for Matrix APIs the SDK doesn't wrap (delayed events, unredacted
 * content, server-side search), with the session's access token.
 */
object OmniaHomeserverApi {
    suspend fun request(
        session: SessionData,
        method: String,
        path: String,
        body: JsonObject? = null,
        readTimeoutMs: Int = 15_000,
        maxResponseBytes: Long = OmniaReadLimits.LARGE_JSON_BYTES,
    ): OmniaHomeserverResponse = withContext(Dispatchers.IO) {
        val connection = (URL(session.homeserverUrl.trimEnd('/') + path).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 5_000
            readTimeout = readTimeoutMs
            setRequestProperty("Authorization", "Bearer ${session.accessToken}")
            if (body != null) {
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
            }
        }
        try {
            if (body != null) connection.outputStream.use { it.write(body.toString().toByteArray()) }
            val code = connection.responseCode
            val text = connection.readBodyCapped(code, maxResponseBytes)
            OmniaHomeserverResponse(code, runCatching { Json.parseToJsonElement(text).jsonObject }.getOrNull())
        } finally {
            connection.disconnect()
        }
    }

    /** Uploads raw bytes to [path] with [contentType] and reads the JSON response. */
    suspend fun uploadBinary(
        session: SessionData,
        path: String,
        contentType: String,
        bytes: ByteArray,
        readTimeoutMs: Int = 60_000,
        maxResponseBytes: Long = OmniaReadLimits.SMALL_JSON_BYTES,
    ): OmniaHomeserverResponse = withContext(Dispatchers.IO) {
        val connection = (URL(session.homeserverUrl.trimEnd('/') + path).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 10_000
            readTimeout = readTimeoutMs
            doOutput = true
            setFixedLengthStreamingMode(bytes.size)
            setRequestProperty("Authorization", "Bearer ${session.accessToken}")
            setRequestProperty("Content-Type", contentType)
        }
        try {
            connection.outputStream.use { it.write(bytes) }
            val code = connection.responseCode
            val text = connection.readBodyCapped(code, maxResponseBytes)
            OmniaHomeserverResponse(code, runCatching { Json.parseToJsonElement(text).jsonObject }.getOrNull())
        } finally {
            connection.disconnect()
        }
    }

    /**
     * Uploads [file] to [path] with [contentType], streamed from the disk in fixed-length mode (the file is never held in
     * memory, nor buffered by [HttpURLConnection]), and reads the JSON response.
     */
    suspend fun uploadFile(
        session: SessionData,
        path: String,
        contentType: String,
        file: File,
        readTimeoutMs: Int = 60_000,
        maxResponseBytes: Long = OmniaReadLimits.SMALL_JSON_BYTES,
    ): OmniaHomeserverResponse = withContext(Dispatchers.IO) {
        val length = file.length()
        val connection = (URL(session.homeserverUrl.trimEnd('/') + path).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 10_000
            readTimeout = readTimeoutMs
            doOutput = true
            setFixedLengthStreamingMode(length)
            setRequestProperty("Authorization", "Bearer ${session.accessToken}")
            setRequestProperty("Content-Type", contentType)
        }
        try {
            connection.outputStream.use { output -> file.inputStream().use { input -> input.copyTo(output, 64 * 1024) } }
            val code = connection.responseCode
            val text = connection.readBodyCapped(code, maxResponseBytes)
            OmniaHomeserverResponse(code, runCatching { Json.parseToJsonElement(text).jsonObject }.getOrNull())
        } finally {
            connection.disconnect()
        }
    }

    /** Downloads a binary response from [path] directly into [targetFile], failing if it exceeds [maxBytes]. */
    suspend fun downloadBinary(
        session: SessionData,
        path: String,
        targetFile: File,
        maxBytes: Int,
        readTimeoutMs: Int = 60_000,
    ): Boolean = withContext(Dispatchers.IO) {
        val connection = (URL(session.homeserverUrl.trimEnd('/') + path).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 10_000
            readTimeout = readTimeoutMs
            setRequestProperty("Authorization", "Bearer ${session.accessToken}")
        }
        try {
            val code = connection.responseCode
            if (code !in 200..299) return@withContext false
            val declaredLength = connection.contentLengthLong
            if (declaredLength > maxBytes) return@withContext false
            targetFile.parentFile?.mkdirs()
            val total = connection.inputStream.use { input ->
                targetFile.outputStream().use { output -> input.copyToCapped(output, maxBytes.toLong()) }
            }
            if (total <= 0L) {
                targetFile.delete()
                false
            } else {
                true
            }
        } catch (_: Throwable) {
            // Too large, cut off or failed: never leave a partial file behind.
            targetFile.delete()
            false
        } finally {
            if (!targetFile.exists() || targetFile.length() == 0L || targetFile.length() > maxBytes) {
                targetFile.delete()
            }
            connection.disconnect()
        }
    }
}
