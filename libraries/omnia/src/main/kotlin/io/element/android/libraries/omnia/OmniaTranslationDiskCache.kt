/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import timber.log.Timber
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.Executor
import java.util.concurrent.Executors

/**
 * Omnia: translations kept between launches, so a chat isn't translated again every time the app starts. One JSON
 * object per line in [file] (app-private storage, not backed up), keyed by a hash of the target language and the
 * original text, so the originals aren't stored. Keeps the newest [maxEntries]; the file is rewritten when it grows past
 * twice that.
 *
 * The file is only touched off the caller's thread: [preload] reads it on [writer], [awaitLoaded] on [Dispatchers.IO],
 * and [put] updates memory at once but appends on [writer] (one thread, so lines keep their order). Once loaded,
 * [getIfLoaded] answers from memory without blocking.
 */
internal class OmniaTranslationDiskCache(
    private val file: File,
    private val maxEntries: Int = 4000,
    private val writer: Executor = defaultWriter(),
) {
    // Set once, by load(); reads and changes of the map itself hold `this`.
    @Volatile
    private var entries: LinkedHashMap<String, OmniaTranslated>? = null

    // Held while the file is read or written; guards linesInFile.
    private val fileLock = Any()
    private var linesInFile = 0

    val isLoaded: Boolean get() = entries != null

    /** Blocking: loads the file if it isn't yet. For background threads (and tests); the UI uses [getIfLoaded]. */
    fun get(key: String): OmniaTranslated? {
        val map = load()
        val hash = hash(key)
        return synchronized(this) { map[hash] }
    }

    /** From memory only: null until the file has been loaded (never blocks on the disk). */
    fun getIfLoaded(key: String): OmniaTranslated? {
        val map = entries ?: return null
        val hash = hash(key)
        return synchronized(this) { map[hash] }
    }

    /** Loads the file on [Dispatchers.IO] if it isn't yet. */
    suspend fun awaitLoaded() {
        if (entries == null) withContext(Dispatchers.IO) { load() }
    }

    /** Keeps [value] in memory now (when loaded) and saves it on [writer]. */
    fun put(key: String, value: OmniaTranslated) {
        val hash = hash(key)
        val map = entries
        if (map != null) remember(map, hash, value)
        writer.execute {
            val loaded = map ?: load().also { remember(it, hash, value) }
            save(loaded, hash, value)
        }
    }

    /** Reads the file on [writer], e.g. at start, so the first look-up doesn't. */
    fun preload() {
        writer.execute { load() }
    }

    private fun remember(map: LinkedHashMap<String, OmniaTranslated>, hash: String, value: OmniaTranslated) = synchronized(this) {
        map.remove(hash)
        map[hash] = value
        trim(map)
    }

    private fun save(map: LinkedHashMap<String, OmniaTranslated>, hash: String, value: OmniaTranslated) = synchronized(fileLock) {
        runCatching {
            if (linesInFile >= maxEntries * 2) {
                rewrite(synchronized(this) { LinkedHashMap(map) })
            } else {
                file.appendText(encode(hash, value) + "\n")
                linesInFile++
            }
        }.onFailure { Timber.w(it, "Could not save a translation") }
    }

    private fun load(): LinkedHashMap<String, OmniaTranslated> {
        entries?.let { return it }
        return synchronized(fileLock) {
            entries ?: run {
                val read = LinkedHashMap<String, OmniaTranslated>()
                var lines = 0
                runCatching {
                    if (file.exists()) {
                        file.forEachLine { line ->
                            lines++
                            decode(line)?.let { (hash, value) ->
                                read.remove(hash)
                                read[hash] = value
                            }
                        }
                    }
                }.onFailure { Timber.w(it, "Could not read saved translations") }
                trim(read)
                linesInFile = lines
                entries = read
                read
            }
        }
    }

    private fun trim(entries: LinkedHashMap<String, OmniaTranslated>) {
        val iterator = entries.keys.iterator()
        while (entries.size > maxEntries && iterator.hasNext()) {
            iterator.next()
            iterator.remove()
        }
    }

    private fun rewrite(entries: Map<String, OmniaTranslated>) {
        val temp = File(file.path + ".tmp")
        temp.bufferedWriter().use { writer -> entries.forEach { (hash, value) -> writer.appendLine(encode(hash, value)) } }
        temp.renameTo(file)
        linesInFile = entries.size
    }

    companion object {
        private fun defaultWriter(): Executor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "omnia-translations").apply { isDaemon = true }
        }

        internal fun hash(key: String): String =
            MessageDigest.getInstance("SHA-256").digest(key.toByteArray()).joinToString("") { "%02x".format(it) }

        internal fun encode(hash: String, value: OmniaTranslated): String = buildJsonObject {
            put("k", hash)
            put("t", value.text)
            value.sourceLanguage?.let { put("s", it) }
            value.engine?.let { put("e", it.name) }
        }.toString()

        internal fun decode(line: String): Pair<String, OmniaTranslated>? = runCatching {
            val json = Json.parseToJsonElement(line).jsonObject
            val hash = json["k"]!!.jsonPrimitive.content
            val text = json["t"]!!.jsonPrimitive.content
            val engine = json["e"]?.jsonPrimitive?.contentOrNull?.let { name -> OmniaTranslationEngine.entries.firstOrNull { it.name == name } }
            hash to OmniaTranslated(text = text, sourceLanguage = json["s"]?.jsonPrimitive?.contentOrNull, engine = engine)
        }.getOrNull()
    }
}
