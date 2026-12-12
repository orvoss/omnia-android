/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import io.element.android.libraries.matrix.api.media.MediaSource
import io.element.android.libraries.matrix.api.timeline.item.event.ImageMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.MessageType
import io.element.android.libraries.matrix.api.timeline.item.event.StickerMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.VideoMessageType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import timber.log.Timber
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.CipherOutputStream
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days

/**
 * Omnia: photos (and short videos, and videos' thumbnails) of recent messages, downloaded as soon as the message is kept
 * ([OmniaKeptMessages]), so a deleted message's media still shows if its bridge also deletes the file from the server.
 * Files are kept as the server stores them (still encrypted; [read] decrypts with the message's key), in the cache folder,
 * for [keepFor] and at most [maxBytes] in all (oldest dropped first). One download serves both: `RustMediaLoader` shows a
 * kept file instead of downloading it, and [save]s what the chat downloads first (the message's media is [want]ed as it's
 * kept and only fetched a little later, if the chat hasn't loaded it by then).
 */
class OmniaKeptMedia internal constructor(
    private val dir: File,
    private val maxBytes: Long = 500L * 1024 * 1024,
    private val keepFor: Duration = OMNIA_KEPT_MEDIA_FOR,
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 },
    private val runPrune: (Runnable) -> Unit = { pruneScope.launch { it.run() } },
) {
    // What's been saved since the last prune; guarded by `this` (the prune's own lock).
    private var lastPruneAt: Long? = null
    private var savesSincePrune = 0
    private var bytesSincePrune = 0L
    private var pruneQueued = false

    /** The media of recently kept messages not kept yet, with the most each file may be. */
    private val wanted = object : LinkedHashMap<String, Long>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Long>?) = size > 2000
    }

    /** Marks what's worth keeping of [type], so a download of it by the chat is [save]d. False if there's nothing to keep. */
    fun want(type: MessageType): Boolean {
        val sources = sourcesOf(type).filterNot { fileOf(it.first).exists() }
        synchronized(wanted) { sources.forEach { (source, limit) -> wanted[source.safeUrl] = limit } }
        return sources.isNotEmpty()
    }

    /** Downloads what's worth keeping of [type] from omnia's server, unless it's kept already. Blocks: not on the main thread. */
    fun fetchFor(type: MessageType, homeserverUrl: String, accessToken: String) {
        sourcesOf(type).forEach { (source, limit) -> fetch(source, limit, homeserverUrl, accessToken) }
    }

    /** Keeps [plain], the decrypted file of [source] the app just downloaded, if [source] is [want]ed. */
    fun save(source: MediaSource, plain: ByteArray) {
        val limit = synchronized(wanted) { wanted[source.safeUrl] } ?: return
        if (plain.size > limit) return
        val target = fileOf(source)
        if (target.exists()) return
        runCatching {
            val stream = omniaStreamOf(source, "https://omnia", "") ?: return
            val part = partFileOf(target)
            dir.mkdirs()
            try {
                part.outputStream().use { rawOut ->
                    if (stream.isEncrypted) {
                        // AES-CTR encrypts as it decrypts; stream to disk to avoid doubling peak heap.
                        CipherOutputStream(rawOut, stream.cipherAtBlock(0)).use { cipherOut ->
                            cipherOut.write(plain)
                        }
                    } else {
                        rawOut.write(plain)
                    }
                }
                if (!part.renameTo(target)) part.delete()
            } catch (t: Throwable) {
                part.delete()
                throw t
            }
        }.onFailure { Timber.w(it, "Could not keep media") }
        if (target.exists()) {
            synchronized(wanted) { wanted.remove(source.safeUrl) }
            pruneSoon(target.length())
        }
    }

    /** Like [save], streaming directly from a downloaded file without buffering the whole file in memory. */
    fun save(source: MediaSource, plain: File) {
        val limit = synchronized(wanted) { wanted[source.safeUrl] } ?: return
        val length = plain.length()
        if (length <= 0L || length > limit) return
        val target = fileOf(source)
        if (target.exists()) return
        runCatching {
            val stream = omniaStreamOf(source, "https://omnia", "") ?: return
            val part = partFileOf(target)
            dir.mkdirs()
            try {
                plain.inputStream().use { input ->
                    part.outputStream().use { rawOut ->
                        val out = if (stream.isEncrypted) CipherOutputStream(rawOut, stream.cipherAtBlock(0)) else rawOut
                        out.use { sink ->
                            val buffer = ByteArray(64 * 1024)
                            var written = 0L
                            while (true) {
                                val read = input.read(buffer)
                                if (read < 0) break
                                written += read
                                if (written > limit) return@runCatching
                                sink.write(buffer, 0, read)
                            }
                        }
                    }
                }
                if (!part.renameTo(target)) part.delete()
            } finally {
                if (part.exists()) part.delete()
            }
        }.onFailure { Timber.w(it, "Could not keep media") }
        if (target.exists()) {
            synchronized(wanted) { wanted.remove(source.safeUrl) }
            pruneSoon(target.length())
        }
    }

    /** Whether [source] is kept. */
    fun has(source: MediaSource): Boolean = fileOf(source).isFile

    /** The decrypted file of [source], if kept. */
    fun read(source: MediaSource): ByteArray? {
        val file = fileOf(source).takeIf { it.isFile } ?: return null
        return runCatching {
            val bytes = file.readBytes()
            val stream = omniaStreamOf(source, "https://omnia", "") ?: return null
            if (stream.isEncrypted) stream.cipherAtBlock(0).doFinal(bytes) else bytes
        }.onFailure { Timber.w(it, "Could not read kept media") }.getOrNull()
    }

    /**
     * After a file of [bytes] was kept: [prune]s, in the background, only when it's due ([PRUNE_EVERY_MS] since the last
     * one, [PRUNE_EVERY_SAVES] files or a tenth of [maxBytes] since), not after every file (listing the folder each time).
     * The folder can go a little past [maxBytes] in between.
     */
    internal fun pruneSoon(bytes: Long) {
        val due = synchronized(this) {
            savesSincePrune++
            bytesSincePrune += bytes
            val last = lastPruneAt
            val isDue = last == null || clock() - last >= PRUNE_EVERY_MS || savesSincePrune >= PRUNE_EVERY_SAVES ||
                bytesSincePrune >= maxBytes / 10
            (isDue && !pruneQueued).also { if (it) pruneQueued = true }
        }
        if (due) runPrune(Runnable { prune() })
    }

    /** Drops files older than [keepFor], then the oldest until the rest fit in [maxBytes]. Blocks: lists the folder. */
    @Synchronized
    fun prune(now: Long = System.currentTimeMillis()) {
        lastPruneAt = clock()
        savesSincePrune = 0
        bytesSincePrune = 0L
        pruneQueued = false
        val files = dir.listFiles()?.filter { it.isFile }?.sortedByDescending { it.lastModified() } ?: return
        var total = 0L
        files.forEach { file ->
            if (file.name.endsWith(".part")) {
                // Another download's, unless it was left behind.
                if (file.lastModified() < now - 60 * 60 * 1000L) file.delete()
                return@forEach
            }
            val tooOld = file.lastModified() < now - keepFor.inWholeMilliseconds
            if (tooOld || total + file.length() > maxBytes) {
                file.delete()
            } else {
                total += file.length()
            }
        }
    }

    internal fun fileOf(source: MediaSource): File = File(dir, sha256(source.safeUrl))

    private fun partFileOf(target: File) = File(dir, "${target.name}.${System.nanoTime()}.part")

    private fun fetch(source: MediaSource, limit: Long, homeserverUrl: String, accessToken: String) {
        val target = fileOf(source)
        if (target.exists()) return
        val stream = omniaStreamOf(source, homeserverUrl, accessToken) ?: return
        val part = partFileOf(target)
        runCatching {
            dir.mkdirs()
            val connection = (URL(stream.url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000
                readTimeout = 30_000
                setRequestProperty("Authorization", "Bearer ${stream.accessToken}")
            }
            try {
                if (connection.responseCode != 200) return@runCatching
                if (connection.contentLengthLong > limit) return@runCatching
                var written = 0L
                connection.inputStream.use { input ->
                    part.outputStream().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            written += read
                            if (written > limit) return@runCatching
                            output.write(buffer, 0, read)
                        }
                    }
                }
                part.renameTo(target)
            } finally {
                connection.disconnect()
                part.delete()
            }
        }.onFailure { Timber.w(it, "Could not keep media") }
        if (target.exists()) {
            synchronized(wanted) { wanted.remove(source.safeUrl) }
            pruneSoon(target.length())
        }
    }

    companion object {
        internal const val PRUNE_EVERY_MS = 5 * 60 * 1000L
        internal const val PRUNE_EVERY_SAVES = 50

        private val pruneScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        private const val PHOTO_LIMIT = 30L * 1024 * 1024
        private const val THUMBNAIL_LIMIT = 2L * 1024 * 1024
        internal const val VIDEO_LIMIT = 10L * 1024 * 1024

        private val instances = ConcurrentHashMap<String, OmniaKeptMedia>()

        /** The kept media in the app's cache folder [cacheDir]. */
        fun inCache(cacheDir: File): OmniaKeptMedia {
            val dir = File(cacheDir, "omnia_kept_media")
            return instances.getOrPut(dir.path) { OmniaKeptMedia(dir) }
        }

        /** What's kept of a message, with the most each file may be: photos, and videos' thumbnails, and short videos. */
        internal fun sourcesOf(type: MessageType): List<Pair<MediaSource, Long>> = when (type) {
            is ImageMessageType -> listOfNotNull(type.source to PHOTO_LIMIT, type.info?.thumbnailSource?.let { it to THUMBNAIL_LIMIT })
            is StickerMessageType -> listOf(type.source to THUMBNAIL_LIMIT)
            is VideoMessageType -> listOfNotNull(
                type.info?.thumbnailSource?.let { it to THUMBNAIL_LIMIT },
                (type.source to VIDEO_LIMIT).takeIf { (type.info?.size ?: 0L) <= VIDEO_LIMIT },
            )
            else -> emptyList()
        }

        private fun sha256(value: String): String =
            MessageDigest.getInstance("SHA-256").digest(value.toByteArray()).joinToString("") { "%02x".format(it) }
    }
}

/** Kept media is dropped once it's this old (counted from when it was downloaded). */
val OMNIA_KEPT_MEDIA_FOR = 7.days
