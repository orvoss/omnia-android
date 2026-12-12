/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import timber.log.Timber

/** What a received clipboard item holds. */
enum class OmniaClipboardHistoryKind { Text, Image, File }

/**
 * One received clipboard item kept in [OmniaClipboardHistory]. [textContent] is set for text items and [filePath] (a file in
 * the clipboard cache folder, which can be pruned later) for images and files.
 */
data class OmniaClipboardHistoryItem(
    val id: Long,
    val kind: OmniaClipboardHistoryKind,
    val preview: String,
    val senderDevice: String? = null,
    val timestampMs: Long,
    val textContent: String? = null,
    val filePath: String? = null,
    val fileName: String? = null,
    val mimeType: String? = null,
    val sha256: String = "",
) {
    /** Two items with the same key are the same clip: recording one again replaces the older entry. */
    internal val dedupKey: String
        get() = when (kind) {
            OmniaClipboardHistoryKind.Text -> "text:${textContent.orEmpty()}"
            else -> if (sha256.isNotBlank()) "${kind.name}:$sha256" else "${kind.name}:${filePath ?: fileName ?: preview}"
        }
}

/**
 * Omnia: bounded newest-first ring of the last [capacity] (default [MAX_ITEMS]) clipboard items received from other devices, so
 * back-to-back copies aren't lost before pasting or saving (the desktop app's `ClipboardHistory`). Copying the same clip again moves
 * it to the front instead of adding a duplicate. It is pure Kotlin; [OmniaClipboardHistoryStore] keeps the app's one instance on disk.
 */
class OmniaClipboardHistory(capacity: Int = MAX_ITEMS) {
    private val capacity = capacity.coerceAtLeast(1)
    private val lock = Any()
    private var nextId = 1L
    private val state = MutableStateFlow<List<OmniaClipboardHistoryItem>>(emptyList())

    /** The items, newest first, for Compose to observe. */
    val itemsFlow: StateFlow<List<OmniaClipboardHistoryItem>> = state.asStateFlow()

    /** Adds a received item at the front (replacing an older copy of the same clip, evicting the oldest if full) and returns it. */
    fun record(
        kind: OmniaClipboardHistoryKind,
        preview: String,
        senderDevice: String?,
        timestampMs: Long,
        textContent: String? = null,
        filePath: String? = null,
        fileName: String? = null,
        mimeType: String? = null,
        sha256: String = "",
    ): OmniaClipboardHistoryItem = synchronized(lock) {
        val item = OmniaClipboardHistoryItem(
            id = nextId++,
            kind = kind,
            preview = preview,
            senderDevice = senderDevice,
            timestampMs = timestampMs,
            textContent = textContent,
            filePath = filePath,
            fileName = fileName,
            mimeType = mimeType,
            sha256 = sha256,
        )
        state.value = (listOf(item) + state.value.filter { it.dedupKey != item.dedupKey }).take(capacity)
        item
    }

    /** A snapshot of the items, newest first. */
    fun items(): List<OmniaClipboardHistoryItem> = state.value

    fun clear() {
        synchronized(lock) { state.value = emptyList() }
    }

    /** The items as JSON, newest first, for [restore]. */
    fun toJson(): String = encode(state.value)

    /** Replaces the items with those in [json] (as [toJson] wrote them); unreadable JSON leaves them unchanged. Returns whether it read. */
    fun restore(json: String): Boolean {
        val decoded = decode(json) ?: return false
        synchronized(lock) {
            val restored = decoded.distinctBy { it.dedupKey }.take(capacity)
            state.value = restored
            nextId = (restored.maxOfOrNull { it.id } ?: 0L) + 1L
        }
        return true
    }

    companion object {
        /** Same capacity as the desktop app's ring. */
        const val MAX_ITEMS = 8

        internal fun encode(items: List<OmniaClipboardHistoryItem>): String = buildJsonArray {
            items.forEach { item ->
                add(
                    buildJsonObject {
                        put("id", item.id)
                        put("kind", item.kind.name)
                        put("preview", item.preview)
                        put("senderDevice", item.senderDevice)
                        put("timestampMs", item.timestampMs)
                        put("textContent", item.textContent)
                        put("filePath", item.filePath)
                        put("fileName", item.fileName)
                        put("mimeType", item.mimeType)
                        put("sha256", item.sha256)
                    }
                )
            }
        }.toString()

        /** The items in [json], or null if it isn't a JSON array. Entries that can't be read are skipped. */
        internal fun decode(json: String): List<OmniaClipboardHistoryItem>? {
            val array: JsonArray = runCatching { Json.parseToJsonElement(json).jsonArray }.getOrNull() ?: return null
            return array.mapNotNull { element -> runCatching { decodeItem(element.jsonObject) }.getOrNull() }
        }

        private fun decodeItem(obj: JsonObject): OmniaClipboardHistoryItem? {
            fun string(key: String): String? = obj[key]?.jsonPrimitive?.takeIf { it.isString }?.contentOrNull
            val id = obj["id"]?.jsonPrimitive?.longOrNull ?: return null
            val kind = OmniaClipboardHistoryKind.entries.firstOrNull { it.name == string("kind") } ?: return null
            return OmniaClipboardHistoryItem(
                id = id,
                kind = kind,
                preview = string("preview").orEmpty(),
                senderDevice = string("senderDevice"),
                timestampMs = obj["timestampMs"]?.jsonPrimitive?.longOrNull ?: 0L,
                textContent = string("textContent"),
                filePath = string("filePath"),
                fileName = string("fileName"),
                mimeType = string("mimeType"),
                sha256 = string("sha256").orEmpty(),
            )
        }
    }
}

/** The app's one [OmniaClipboardHistory], kept in its own SharedPreferences file so it survives the app being closed. */
object OmniaClipboardHistoryStore {
    private const val PREFERENCES = "omnia_clipboard_history"
    private const val KEY_ITEMS = "items"

    private val history = OmniaClipboardHistory()
    private var hydrated = false

    @Synchronized
    private fun hydrate(context: Context) {
        if (hydrated) return
        hydrated = true
        val stored = runCatching {
            context.applicationContext.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).getString(KEY_ITEMS, null)
        }.getOrNull()
        if (!stored.isNullOrBlank()) history.restore(stored)
    }

    private fun persist(context: Context) {
        runCatching {
            context.applicationContext.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
                .edit { putString(KEY_ITEMS, history.toJson()) }
        }.onFailure { Timber.w(it, "Could not save recent clipboard items") }
    }

    /** The recent items, newest first, loading the saved ones the first time. */
    fun items(context: Context): StateFlow<List<OmniaClipboardHistoryItem>> {
        hydrate(context)
        return history.itemsFlow
    }

    /** Records a received item. With a null [context] it is kept for this run only. */
    fun record(
        context: Context?,
        kind: OmniaClipboardHistoryKind,
        preview: String,
        senderDevice: String?,
        timestampMs: Long = System.currentTimeMillis(),
        textContent: String? = null,
        filePath: String? = null,
        fileName: String? = null,
        mimeType: String? = null,
        sha256: String = "",
    ) {
        if (context != null) hydrate(context)
        history.record(kind, preview, senderDevice, timestampMs, textContent, filePath, fileName, mimeType, sha256)
        if (context != null) persist(context)
    }

    fun clear(context: Context) {
        hydrate(context)
        history.clear()
        persist(context)
    }
}
