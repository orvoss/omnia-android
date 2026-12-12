/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.matrix.api.MatrixClient
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.putJsonArray

/**
 * The lists the user put in the bottom bar, in the bar's order, shared by every omnia device. Account data
 * `app.omnia.bottom_bar`, `{"views": ["inbox", "archive", ...]}`. The ids are the clients' (home impl's
 * `OmniaView`); a client keeps ids it doesn't know where they are when it rewrites the list ([withKnown]).
 */
@Inject
@SingleIn(SessionScope::class)
class OmniaBottomBarLayout(
    private val client: MatrixClient,
) {
    // Null until account data has a list: each device then shows its own (the one it kept before syncing, or the default).
    private val _views = MutableStateFlow<List<String>?>(null)
    val views: StateFlow<List<String>?> = _views

    private val mutex = Mutex()

    @Volatile
    private var lastWriteAt = 0L

    /** Reads it (the home screen does once it shows, then omnia's live sync whenever it changes). */
    suspend fun refresh(): Unit = mutex.withLock {
        val settle = System.currentTimeMillis() - lastWriteAt < WRITE_SETTLE_MS
        client.getLatestOmniaAccountData(EVENT_TYPE, writeSettleActive = settle).onSuccess { content ->
            if (content != null) parse(content)?.let { _views.value = it }
        }
    }

    /** Stores exactly [views] (keys other than `views` in the stored event are kept). */
    suspend fun set(views: List<String>): Result<Unit> = mutex.withLock { writeLocked(views) }

    /**
     * Stores this client's own ids [known] (in their new order) out of the ids [all] it can show, keeping the ids it
     * doesn't know where they are in the list the server has now ([withKnown]), not in the copy this phone last read:
     * another device may have changed the list since.
     */
    suspend fun setKnown(known: List<String>, all: Set<String>): Result<Unit> = mutex.withLock {
        val latest = client.getServerOmniaAccountData(EVENT_TYPE).fold(
            onSuccess = { content -> content?.let(::parse) },
            onFailure = { _views.value },
        )
        writeLocked(withKnown(latest, known, all))
    }

    private suspend fun writeLocked(views: List<String>): Result<Unit> {
        val previous = _views.value
        val previousWriteAt = lastWriteAt
        lastWriteAt = System.currentTimeMillis()
        _views.value = views
        return client.setOmniaAccountData(EVENT_TYPE, serialize(views), SHAPE).onFailure {
            _views.value = previous
            lastWriteAt = previousWriteAt
        }
    }

    companion object {
        val EVENT_TYPE: String get() = OmniaNamespace.type("bottom_bar")

        /** What this app writes: anything else in the stored event is kept. */
        internal val SHAPE = OmniaJsonShape.Obj("views")

        /** The ids in order, without blanks or repeats; null when the event has no `views` list. */
        fun parse(content: String): List<String>? {
            val json = runCatching { Json.parseToJsonElement(content).jsonObject }.getOrNull() ?: return null
            val views = json["views"] as? JsonArray ?: return null
            return views.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.contentOrNull?.takeIf(String::isNotBlank) }.distinct()
        }

        fun serialize(views: List<String>): String = buildJsonObject {
            putJsonArray("views") { views.forEach { add(it) } }
        }.toString()

        /**
         * The list to store when this client's own ids are now [known] (in their new order), out of [all] it can
         * show: ids in [stored] that this client doesn't know stay at their place (after the id they followed).
         */
        fun withKnown(stored: List<String>?, known: List<String>, all: Set<String>): List<String> {
            if (stored == null) return known
            val result = known.toMutableList()
            // The id each unknown one goes after: the last id before it that's still in the list (none: the front).
            var previous: String? = null
            for (id in stored) {
                if (id in all) {
                    if (id in result) previous = id
                    continue
                }
                if (id in result) continue
                result.add((previous?.let { result.indexOf(it) } ?: -1) + 1, id)
                previous = id
            }
            return result.distinct()
        }
    }
}
