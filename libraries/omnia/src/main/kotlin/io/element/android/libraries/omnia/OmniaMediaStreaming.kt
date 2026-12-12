/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import android.content.Context
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.di.annotations.ApplicationContext
import io.element.android.libraries.di.annotations.SessionCoroutineScope
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.media.MediaSource
import io.element.android.libraries.sessionstorage.api.SessionStore
import io.element.android.libraries.sessionstorage.api.observer.SessionListener
import io.element.android.libraries.sessionstorage.api.observer.SessionObserver
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import timber.log.Timber
import java.math.BigInteger
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.util.Base64
import java.util.concurrent.atomic.AtomicLong
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Videos played while they download. Synapse ignores Range requests, so the media viewer would otherwise wait for a
 * whole video before playing it; omnia's server serves parts of its stored media at `$homeserver/_omnia/media/<server>/<id>`
 * (omnia-server's `media` service). Encrypted media comes as stored and is decrypted as it plays (AES-CTR can start at
 * any block). The player keeps the parts it fetched, still encrypted, in its video cache (mediaviewer's OmniaVideoCache).
 */
class OmniaStream(
    /** The https URL of the (possibly encrypted) file, served with Range support. */
    val url: String,
    val accessToken: String,
    /** The AES-256-CTR key and initial counter of an encrypted file, null when it isn't encrypted. */
    val key: ByteArray?,
    val iv: ByteArray?,
) {
    val isEncrypted get() = key != null && iv != null

    /** A cipher that decrypts from byte [blockIndex] * 16 of the file. */
    fun cipherAtBlock(blockIndex: Long): Cipher = omniaCtrCipher(key!!, iv!!, blockIndex)
}

interface OmniaMediaStreams {
    /** A `omnia-stream:` URI the media viewer's player plays [source] from, or null when it must be downloaded first. */
    suspend fun streamUri(source: MediaSource): String?

    /** No streaming (tests, previews). */
    object None : OmniaMediaStreams {
        override suspend fun streamUri(source: MediaSource): String? = null
    }

    companion object {
        const val SCHEME = "omnia-stream"
        private val nextId = AtomicLong()
        private val streams = object : LinkedHashMap<String, OmniaStream>() {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, OmniaStream>?) = size > 200
        }

        private var ownerSessionKey: String? = null

        /** The stream behind a URI made by [streamUri] (the player's data source looks it up). */
        fun streamFor(uri: String): OmniaStream? = synchronized(streams) { streams[uri] }

        /** Clears cached stream credentials (e.g. on sign-out or session switch). */
        fun clear() = synchronized(streams) {
            streams.clear()
            ownerSessionKey = null
        }

        /** Clears cached stream credentials if they belong to [userId] (or have no recorded owner). */
        internal fun clearForUser(userId: String) = synchronized(streams) {
            val owner = ownerSessionKey
            if (owner == null || owner.startsWith("$userId:")) {
                streams.clear()
                ownerSessionKey = null
            }
        }

        internal fun register(stream: OmniaStream, sessionKey: String? = null): String {
            val uri = "$SCHEME://${nextId.incrementAndGet()}"
            synchronized(streams) {
                if (sessionKey != null && ownerSessionKey != null && ownerSessionKey != sessionKey) {
                    streams.clear()
                }
                if (sessionKey != null) ownerSessionKey = sessionKey
                streams[uri] = stream
            }
            return uri
        }
    }
}

@SingleIn(SessionScope::class)
@ContributesBinding(SessionScope::class)
class OmniaServerMediaStreams(
    @ApplicationContext private val context: Context,
    private val client: MatrixClient,
    private val sessionStore: SessionStore,
    private val sessionObserver: SessionObserver,
    @SessionCoroutineScope sessionCoroutineScope: CoroutineScope,
) : OmniaMediaStreams {
    @Volatile
    private var mediaServiceAvailableFor: String? = null

    private val sessionListener = object : SessionListener {
        override suspend fun onSessionDeleted(userId: String, wasLastSession: Boolean) {
            if (userId == client.sessionId.value) {
                mediaServiceAvailableFor = null
                OmniaMediaStreams.clearForUser(userId)
            }
        }
    }

    init {
        sessionObserver.addListener(sessionListener)
        sessionCoroutineScope.coroutineContext[Job]?.invokeOnCompletion {
            sessionObserver.removeListener(sessionListener)
            mediaServiceAvailableFor = null
            OmniaMediaStreams.clearForUser(client.sessionId.value)
        }
    }

    override suspend fun streamUri(source: MediaSource): String? = withContext(Dispatchers.IO) {
        // Kept on the phone already (a short video, OmniaKeptMedia): the usual download plays it from there.
        if (OmniaKeptMedia.inCache(context.cacheDir).has(source)) return@withContext null
        val session = sessionStore.getSession(client.sessionId.value) ?: return@withContext null
        val stream = omniaStreamOf(source, session.homeserverUrl, session.accessToken) ?: return@withContext null
        val homeserverBase = session.homeserverUrl.trimEnd('/')
        val server = source.safeUrl.removePrefix("mxc://").substringBefore('/')
        val isOwnServerMedia = isOmniaOwnServerMedia(server, userId = session.userId, homeserverUrl = homeserverBase)

        // For media in this server's own Synapse store, skip the per-video HEAD round-trip once the media service has
        // answered GET / once this session. That removes a full TLS + Tailscale RTT before ExoPlayer even opens the
        // stream. Bridges' direct media (<bridge>-media.<server>) and other servers' media are still probed: the
        // service being up doesn't mean the bridge or remote server can still serve that file.
        val available = if (isOwnServerMedia && mediaServiceAvailableFor == homeserverBase) {
            true
        } else if (isOwnServerMedia) {
            probeHealth(homeserverBase, session.accessToken).also { ok ->
                if (ok) mediaServiceAvailableFor = homeserverBase
            }
        } else {
            probeHead(stream)
        }
        if (available) OmniaMediaStreams.register(stream, sessionKey = "${session.userId}:${session.deviceId}") else null
    }

    private fun probeHealth(homeserverBase: String, accessToken: String): Boolean = runCatching {
        val connection = (URL("$homeserverBase/_omnia/media/").openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 5_000
            readTimeout = 5_000
            setRequestProperty("Authorization", "Bearer $accessToken")
        }
        try {
            connection.responseCode == 200
        } finally {
            connection.disconnect()
        }
    }
        .onFailure { Timber.w(it, "Media streaming health check failed") }
        .getOrDefault(false)

    private fun probeHead(stream: OmniaStream): Boolean = runCatching {
        val connection = (URL(stream.url).openConnection() as HttpURLConnection).apply {
            requestMethod = "HEAD"
            connectTimeout = 5_000
            readTimeout = 5_000
            setRequestProperty("Authorization", "Bearer ${stream.accessToken}")
        }
        try {
            connection.responseCode == 200
        } finally {
            connection.disconnect()
        }
    }
        .onFailure { Timber.w(it, "Media streaming isn't available") }
        .getOrDefault(false)
}

/**
 * Whether an `mxc://` [mxcServer] names media in the user's own homeserver's store: the Matrix server name (the domain
 * of [userId], e.g. `example.com`, which differs from the homeserver's host when delegated), or the host of
 * [homeserverUrl] for servers named after their host. Exact matches only: subdomains like a bridge's direct media
 * server (`instagram-media.example.com`) are other servers.
 */
fun isOmniaOwnServerMedia(mxcServer: String, userId: String, homeserverUrl: String): Boolean {
    val server = mxcServer.trim().lowercase()
    if (server.isEmpty()) return false
    val serverName = userId.substringAfter(':', "").lowercase()
    val host = runCatching { URI(homeserverUrl.trimEnd('/')).host }.getOrNull()?.lowercase()
    return server == serverName || (host != null && server == host)
}

/** The stream of [source] from omnia's server at [homeserverUrl], or null if it isn't an `mxc://` file this can play. */
fun omniaStreamOf(source: MediaSource, homeserverUrl: String, accessToken: String): OmniaStream? {
    val mxc = source.safeUrl.removePrefix("mxc://").takeIf { it != source.safeUrl } ?: return null
    val server = mxc.substringBefore('/')
    val mediaId = mxc.substringAfter('/', "")
    if ('/' in mediaId) return null
    // Each part is one path segment: percent-encoded, and empty or dot segments ("." / "..") rejected.
    val serverSegment = omniaPathSegment(server) ?: return null
    val mediaSegment = omniaPathSegment(mediaId) ?: return null
    val url = homeserverUrl.trimEnd('/') + "/_omnia/media/$serverSegment/$mediaSegment"
    val file = source.json?.takeIf { it.trimStart().startsWith("{") }
        ?.let { runCatching { Json.parseToJsonElement(it).jsonObject }.getOrNull() }
        ?: return OmniaStream(url, accessToken, key = null, iv = null)
    return encryptedStream(file, url, accessToken)
}

private fun encryptedStream(file: JsonObject, url: String, accessToken: String): OmniaStream? {
    val jwk = file["key"] as? JsonObject ?: return null
    if (jwk["alg"]?.jsonPrimitive?.contentOrNull?.let { it != "A256CTR" } == true) return null
    val key = jwk["k"]?.jsonPrimitive?.contentOrNull?.let(::decodeBase64) ?: return null
    val iv = file["iv"]?.jsonPrimitive?.contentOrNull?.let(::decodeBase64) ?: return null
    if (key.size != 32 || iv.size != 16) return null
    return OmniaStream(url, accessToken, key, iv)
}

/** Unpadded standard or URL-safe base64, as Matrix uses both. */
private fun decodeBase64(value: String): ByteArray? = runCatching {
    Base64.getDecoder().decode(value.replace('-', '+').replace('_', '/').trimEnd('='))
}.getOrNull()

private val COUNTER_MODULUS = BigInteger.ONE.shiftLeft(128)

/** AES-256-CTR (as Matrix encrypts attachments) starting at block [blockIndex]: the counter is [iv] + [blockIndex]. */
fun omniaCtrCipher(key: ByteArray, iv: ByteArray, blockIndex: Long): Cipher {
    val counter = BigInteger(1, iv).add(BigInteger.valueOf(blockIndex)).mod(COUNTER_MODULUS).toByteArray()
    val block = ByteArray(16)
    // toByteArray may add a sign byte or be shorter than 16: right-align the low 16 bytes.
    val length = minOf(counter.size, 16)
    System.arraycopy(counter, counter.size - length, block, 16 - length, length)
    return Cipher.getInstance("AES/CTR/NoPadding").apply {
        init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(block))
    }
}
