/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.mediaviewer.impl.omnia

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.HttpUtil
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.cache.CacheDataSource
import io.element.android.libraries.omnia.OmniaMediaStreams
import okhttp3.ConnectionPool
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher

/**
 * Omnia: plays `omnia-stream:` URIs ([OmniaMediaStreams]) straight from omnia's server, fetching only the parts the
 * player asks for (Range requests) and decrypting them as they come; anything else goes to [fallback]. The parts
 * fetched are kept in [OmniaVideoCache] (still encrypted), so watching again or seeking back doesn't fetch them again.
 */
@OptIn(UnstableApi::class)
class OmniaStreamingDataSource(
    private val context: Context,
    private val fallback: DataSource,
) : DataSource {
    class Factory(private val context: Context, private val fallback: DataSource.Factory) : DataSource.Factory {
        override fun createDataSource(): DataSource = OmniaStreamingDataSource(context.applicationContext, fallback.createDataSource())
    }

    private val listeners = mutableListOf<TransferListener>()
    private var current: DataSource? = null
    private var uri: Uri? = null
    private var cipher: Cipher? = null

    override fun addTransferListener(transferListener: TransferListener) {
        listeners += transferListener
        fallback.addTransferListener(transferListener)
    }

    override fun open(dataSpec: DataSpec): Long {
        uri = dataSpec.uri
        if (dataSpec.uri.scheme != OmniaMediaStreams.SCHEME) {
            current = fallback
            return fallback.open(dataSpec)
        }
        val stream = OmniaMediaStreams.streamFor(dataSpec.uri.toString())
            ?: throw IOException("This video's stream has expired")
        val httpFactory = DataSource.Factory { OkHttpRangeDataSource(sharedHttpClient, stream.accessToken) }
        // Keyed by the file's URL, the same each time the video is opened (the omnia-stream: URI isn't).
        val http = CacheDataSource.Factory()
            .setCache(OmniaVideoCache.get(context))
            .setUpstreamDataSourceFactory(httpFactory)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
            .createDataSource()
        listeners.forEach(http::addTransferListener)
        current = http
        if (!stream.isEncrypted) {
            return http.open(dataSpec.buildUpon().setUri(stream.url).build())
        }
        // CTR decrypts from any 16-byte block: fetch from the block holding the first wanted byte and drop the rest.
        val skip = (dataSpec.position % 16).toInt()
        val start = dataSpec.position - skip
        val length = if (dataSpec.length == C.LENGTH_UNSET.toLong()) C.LENGTH_UNSET.toLong() else dataSpec.length + skip
        val opened = http.open(dataSpec.buildUpon().setUri(stream.url).setPosition(start).setLength(length).build())
        cipher = stream.cipherAtBlock(start / 16)
        discard(skip)
        return if (opened == C.LENGTH_UNSET.toLong()) opened else opened - skip
    }

    private fun discard(count: Int) {
        val buffer = ByteArray(16)
        var left = count
        while (left > 0) {
            val read = read(buffer, 0, left)
            if (read == C.RESULT_END_OF_INPUT) throw IOException("The video ended early")
            left -= read
        }
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        val source = current ?: throw IOException("Not open")
        val read = source.read(buffer, offset, length)
        val cipher = cipher
        if (read > 0 && cipher != null) {
            cipher.update(buffer, offset, read, buffer, offset)
        }
        return read
    }

    override fun getUri(): Uri? = uri

    override fun getResponseHeaders(): Map<String, List<String>> = current?.responseHeaders.orEmpty()

    override fun close() {
        try {
            current?.close()
        } finally {
            current = null
            cipher = null
        }
    }

    companion object {
        // Shared across seeks and players so Range requests multiplex over HTTP/2 and reuse warm TLS sockets.
        private val sharedHttpClient: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectionPool(ConnectionPool(6, 5, TimeUnit.MINUTES))
                .connectTimeout(8, TimeUnit.SECONDS)
                .readTimeout(20, TimeUnit.SECONDS)
                .retryOnConnectionFailure(true)
                .build()
        }
    }
}

/**
 * Lightweight OkHttp-backed [BaseDataSource] for HTTP Range requests so ExoPlayer gets HTTP/2 multiplexing and
 * persistent TLS connection reuse instead of HttpURLConnection's per-seek reconnect overhead.
 */
@OptIn(UnstableApi::class)
private class OkHttpRangeDataSource(
    private val client: OkHttpClient,
    private val accessToken: String,
) : BaseDataSource(true) {
    private var dataSpec: DataSpec? = null
    private var response: Response? = null
    private var responseUri: Uri? = null
    private var inputStream: InputStream? = null
    private var opened = false
    private var bytesToRead = 0L
    private var bytesRead = 0L

    override fun open(dataSpec: DataSpec): Long {
        this.dataSpec = dataSpec
        bytesRead = 0L
        bytesToRead = 0L
        transferInitializing(dataSpec)

        val requestBuilder = Request.Builder()
            .url(dataSpec.uri.toString())
            .header("Authorization", "Bearer $accessToken")
        dataSpec.httpRequestHeaders.forEach { (name, value) -> requestBuilder.header(name, value) }
        HttpUtil.buildRangeRequestHeader(dataSpec.position, dataSpec.length)?.let { range ->
            requestBuilder.header("Range", range)
        }
        if (!dataSpec.isFlagSet(DataSpec.FLAG_ALLOW_GZIP)) {
            requestBuilder.header("Accept-Encoding", "identity")
        }

        val response = try {
            client.newCall(requestBuilder.get().build()).execute()
        } catch (e: IOException) {
            throw HttpDataSource.HttpDataSourceException.createForIOException(
                e,
                dataSpec,
                HttpDataSource.HttpDataSourceException.TYPE_OPEN,
            )
        }

        this.response = response
        this.responseUri = Uri.parse(response.request.url.toString())
        val responseCode = response.code
        val headers = response.headers.toMultimap()

        if (responseCode < 200 || responseCode > 299) {
            if (responseCode == 416) {
                val documentSize = HttpUtil.getDocumentSize(response.header("Content-Range"))
                if (dataSpec.position == documentSize) {
                    opened = true
                    transferStarted(dataSpec)
                    return 0L
                }
            }
            closeConnectionQuietly()
            val cause = if (responseCode == 416) {
                DataSourceException(PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE)
            } else {
                null
            }
            throw HttpDataSource.InvalidResponseCodeException(
                responseCode,
                response.message,
                cause,
                headers,
                dataSpec,
                ByteArray(0),
            )
        }

        val body = response.body
        val stream = body.byteStream()
        inputStream = stream

        val bytesToSkip = if (responseCode == 200 && dataSpec.position != 0L) dataSpec.position else 0L
        bytesToRead = if (dataSpec.length != C.LENGTH_UNSET.toLong()) {
            dataSpec.length
        } else {
            val contentLength = body.contentLength()
            if (contentLength != -1L) contentLength - bytesToSkip else C.LENGTH_UNSET.toLong()
        }

        opened = true
        transferStarted(dataSpec)

        if (bytesToSkip > 0L) {
            try {
                skipFully(stream, bytesToSkip)
            } catch (e: IOException) {
                close()
                throw HttpDataSource.HttpDataSourceException.createForIOException(
                    e,
                    dataSpec,
                    HttpDataSource.HttpDataSourceException.TYPE_OPEN,
                )
            }
        }

        return bytesToRead
    }

    private fun skipFully(stream: InputStream, count: Long) {
        val skipBuffer = ByteArray(4096)
        var remaining = count
        while (remaining > 0L) {
            val read = stream.read(skipBuffer, 0, minOf(remaining, skipBuffer.size.toLong()).toInt())
            if (read == -1) {
                throw DataSourceException(PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE)
            }
            remaining -= read
        }
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        val toRead = if (bytesToRead != C.LENGTH_UNSET.toLong()) {
            val remaining = bytesToRead - bytesRead
            if (remaining == 0L) return C.RESULT_END_OF_INPUT
            minOf(length.toLong(), remaining).toInt()
        } else {
            length
        }
        val read = try {
            inputStream?.read(buffer, offset, toRead) ?: C.RESULT_END_OF_INPUT
        } catch (e: IOException) {
            val spec = dataSpec ?: throw e
            throw HttpDataSource.HttpDataSourceException.createForIOException(
                e,
                spec,
                HttpDataSource.HttpDataSourceException.TYPE_READ,
            )
        }
        if (read == -1) return C.RESULT_END_OF_INPUT
        bytesRead += read
        bytesTransferred(read)
        return read
    }

    override fun getUri(): Uri? = responseUri ?: dataSpec?.uri

    override fun getResponseHeaders(): Map<String, List<String>> = response?.headers?.toMultimap().orEmpty()

    override fun close() {
        if (opened) {
            opened = false
            transferEnded()
        }
        closeConnectionQuietly()
        dataSpec = null
    }

    private fun closeConnectionQuietly() {
        try {
            inputStream?.close()
        } catch (_: IOException) {
            // Ignore close errors.
        }
        inputStream = null
        response?.close()
        response = null
        responseUri = null
    }
}
