/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.matrix.api.MatrixClient
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import java.text.BreakIterator

/** The reactions shown first in a message's menu, set by the user. */
interface OmniaReactionFavouritesProvider {
    /** The favourites, or null to keep Element's suggested and recent emojis (tests). */
    fun favourites(): List<String>?

    /** Re-reads them from account data, which another omnia client may have changed. */
    suspend fun refresh()

    suspend fun set(favourites: List<String>): Result<Unit>

    object None : OmniaReactionFavouritesProvider {
        override fun favourites(): List<String>? = null
        override suspend fun refresh() = Unit
        override suspend fun set(favourites: List<String>): Result<Unit> = Result.success(Unit)
    }
}

/** Kept in account data `app.omnia.reactions`, `{"favourites": ["👍", ...]}`, so every omnia client shares them. */
@SingleIn(SessionScope::class)
@ContributesBinding(SessionScope::class)
class AccountDataOmniaReactionFavourites(
    private val client: MatrixClient,
) : OmniaReactionFavouritesProvider {
    @Volatile
    private var current: List<String> = DEFAULT

    private val mutex = Mutex()

    @Volatile
    private var lastWriteAt = 0L

    override fun favourites(): List<String> = current

    /** Reloads them, from the server when reachable (another omnia client may have changed them), else the local cache. */
    override suspend fun refresh(): Unit = mutex.withLock {
        val settle = System.currentTimeMillis() - lastWriteAt < WRITE_SETTLE_MS
        client.getLatestOmniaAccountData(EVENT_TYPE, writeSettleActive = settle).onSuccess { content -> current = parse(content) ?: DEFAULT }
    }

    override suspend fun set(favourites: List<String>): Result<Unit> = mutex.withLock {
        val previous = current
        val previousWriteAt = lastWriteAt
        lastWriteAt = System.currentTimeMillis()
        current = favourites
        // setOmniaAccountData reads the server's latest event first, so keys a newer client added survive the write.
        client.setOmniaAccountData(EVENT_TYPE, serialize(favourites), SHAPE).onFailure {
            current = previous
            lastWriteAt = previousWriteAt
        }
    }

    companion object {
        val EVENT_TYPE: String get() = OmniaNamespace.type("reactions")

        /** What this app writes: anything else in the stored event is kept. */
        internal val SHAPE = OmniaJsonShape.Obj("favourites")
        val DEFAULT = listOf("👍", "❤️", "😂", "😮", "😢", "🙏")

        /**
         * The stored favourites, in order and without repeats; malformed entries (numbers, objects, blanks) are skipped.
         * Null (use [DEFAULT]) when there's no event, it isn't an object, `favourites` is missing or not a list, or no
         * entry in it is usable.
         */
        fun parse(content: String?): List<String>? {
            if (content.isNullOrBlank()) return null
            val json = runCatching { Json.parseToJsonElement(content) }.getOrNull() as? JsonObject ?: return null
            val list = json["favourites"] as? JsonArray ?: return null
            return list
                .mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.contentOrNull?.takeIf(String::isNotBlank) }
                .distinct()
                .ifEmpty { null }
        }

        fun serialize(favourites: List<String>): String = buildJsonObject {
            put("favourites", JsonArray(favourites.map(::JsonPrimitive)))
        }.toString()
    }
}

/** The emojis typed in [text] (e.g. from the keyboard's emoji panel), one per character as shown; letters and digits left out. */
fun omniaEmojisIn(text: String): List<String> {
    val iterator = BreakIterator.getCharacterInstance()
    iterator.setText(text)
    val emojis = mutableListOf<String>()
    var start = iterator.first()
    var end = iterator.next()
    while (end != BreakIterator.DONE) {
        val grapheme = text.substring(start, end)
        if (isEmoji(grapheme)) emojis += grapheme
        start = end
        end = iterator.next()
    }
    return emojis
}

private fun isEmoji(grapheme: String): Boolean {
    // Keycaps (1️⃣, #️⃣) start with a digit or symbol.
    if (grapheme.contains('⃣')) return true
    val first = grapheme.codePointAt(0)
    return first >= 0x80 && !Character.isLetterOrDigit(first) && !Character.isWhitespace(first) && !Character.isSpaceChar(first)
}
