/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import android.content.Context
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.element.android.libraries.designsystem.theme.OmniaVsCodeColors
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.di.annotations.ApplicationContext
import io.element.android.libraries.di.annotations.SessionCoroutineScope
import io.element.android.libraries.matrix.api.MatrixClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import timber.log.Timber

/** An import that would make the synced list longer than [OmniaSyncedThemes.MAX_THEMES]. */
class OmniaTooManyThemesException : Exception("More than ${OmniaSyncedThemes.MAX_THEMES} themes")

/**
 * The themes imported on this phone before they synced (`OmniaThemeLibrary`), moved to the synced list once. A flag kept
 * on the device makes sure it happens only once, so a theme removed on another device isn't brought back.
 */
interface OmniaThemeMoveOver {
    /** The themes still to move over, or null once they have been. */
    fun pending(): List<OmniaVsCodeColors>?

    /** Remembers (on this device) that they've been moved. */
    fun markDone()
}

/** Nothing to move over (for tests). */
object NoOmniaThemeMoveOver : OmniaThemeMoveOver {
    override fun pending(): List<OmniaVsCodeColors>? = null

    override fun markDone() = Unit
}

@SingleIn(SessionScope::class)
@ContributesBinding(SessionScope::class)
class DefaultOmniaThemeMoveOver(
    @ApplicationContext private val context: Context,
) : OmniaThemeMoveOver {
    private val prefs get() = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    override fun pending(): List<OmniaVsCodeColors>? {
        if (prefs.getBoolean(KEY_MOVED, false)) return null
        return OmniaThemeLibrary(context).list()
    }

    override fun markDone() {
        prefs.edit().putBoolean(KEY_MOVED, true).apply()
    }

    private companion object {
        const val PREFS = "omnia_themes_sync"
        const val KEY_MOVED = "local_themes_moved"
    }
}

/**
 * The VS Code colour themes the user imported, from any device, so every device offers the same ones.
 *
 * Stored in the user's account data `app.omnia.themes` as `{"themes": [<theme>, ...]}`, each theme in
 * [OmniaVsCodeColors.toJsonObject]'s form (the same as `appearance`'s `theme`, with `dark` for a theme with a dark
 * half). Names are unique (trimmed); the stored order is kept and new themes go at the end. The themes that come with
 * omnia ([OmniaBuiltInThemes]) are never listed. The selected theme stays `appearance`'s `theme`.
 */
@Inject
@SingleIn(SessionScope::class)
class OmniaSyncedThemes(
    private val client: MatrixClient,
    private val moveOver: OmniaThemeMoveOver,
    @SessionCoroutineScope
    sessionCoroutineScope: CoroutineScope,
) {
    private val _themes = MutableStateFlow<List<OmniaVsCodeColors>>(emptyList())

    /** In the stored order; the picker sorts them by name. */
    val themes: StateFlow<List<OmniaVsCodeColors>> = _themes

    private val mutex = Mutex()

    private var loaded = false

    // When this phone last changed it: a refresh soon after could read the old value back before sync catches up.
    @Volatile
    private var lastWriteAt = 0L

    init {
        sessionCoroutineScope.launch {
            mutex.withLock {
                if (ensureLoadedLocked()) moveLocalThemesOverLocked()
            }
        }
    }

    private suspend fun ensureLoadedLocked(preferServer: Boolean = false): Boolean {
        if (preferServer) {
            client.getServerOmniaAccountData(EVENT_TYPE).onSuccess { content ->
                loaded = true
                _themes.value = content?.let(::parse).orEmpty()
                return true
            }
        }
        if (loaded) return true
        return runCatching { client.getAccountData(EVENT_TYPE).getOrThrow() }
            .onSuccess { content ->
                loaded = true
                if (content != null) _themes.value = parse(content)
            }
            .onFailure { Timber.w(it, "Could not load the omnia themes") }
            .isSuccess
    }

    /** Reloads from account data, which another omnia client may have changed (server-first when reachable). */
    suspend fun refresh(): Unit = mutex.withLock {
        val settle = System.currentTimeMillis() - lastWriteAt < WRITE_SETTLE_MS
        client.getLatestOmniaAccountData(EVENT_TYPE, writeSettleActive = settle).onSuccess { content ->
            loaded = true
            _themes.value = content?.let(::parse).orEmpty()
        }
    }

    /**
     * Adds [imported] (built-in names are skipped), replacing the themes of the same name. Fails with
     * [OmniaTooManyThemesException], changing nothing, if the list would pass [MAX_THEMES].
     */
    suspend fun import(imported: List<OmniaVsCodeColors>): Result<Unit> = update { current ->
        withImported(current, imported) ?: throw OmniaTooManyThemesException()
    }

    /** Removes the theme called [name] from every device. */
    suspend fun remove(name: String): Result<Unit> = update { current -> current.filterNot { it.name == name.trim() } }

    private suspend fun moveLocalThemesOverLocked() {
        val local = moveOver.pending() ?: return
        val moved = withMovedOver(_themes.value, local)
        if (moved == _themes.value) {
            moveOver.markDone()
            return
        }
        val previousWriteAt = lastWriteAt
        lastWriteAt = System.currentTimeMillis()
        client.setOmniaAccountData(EVENT_TYPE, serialize(moved), SHAPE)
            .onSuccess {
                _themes.value = moved
                moveOver.markDone()
            }
            // Not marked: it's tried again the next time omnia starts.
            .onFailure {
                lastWriteAt = previousWriteAt
                Timber.w(it, "Could not move this phone's themes to the synced list")
            }
    }

    private suspend fun update(change: (List<OmniaVsCodeColors>) -> List<OmniaVsCodeColors>): Result<Unit> = mutex.withLock {
        ensureLoadedLocked(preferServer = true)
        val previous = _themes.value
        val previousWriteAt = lastWriteAt
        val updated = try {
            change(previous)
        } catch (e: OmniaTooManyThemesException) {
            return@withLock Result.failure(e)
        }
        lastWriteAt = System.currentTimeMillis()
        _themes.value = updated
        client.setOmniaAccountData(EVENT_TYPE, serialize(updated), SHAPE).onFailure {
            if (_themes.value == updated) _themes.value = previous
            lastWriteAt = previousWriteAt
        }
    }

    companion object {
        val EVENT_TYPE: String get() = OmniaNamespace.type("themes")

        /** The most themes the list holds (each is a few KB). */
        const val MAX_THEMES = 100

        /** What this app writes: anything else in the stored event, and in a theme (matched by name), is kept. */
        internal val SHAPE = OmniaJsonShape.Obj(
            "themes",
            fields = mapOf(
                "themes" to OmniaJsonShape.ListOf(
                    item = OmniaJsonShape.Obj(
                        "name",
                        "type",
                        "colors",
                        "tokens",
                        "dark",
                        fields = mapOf("dark" to OmniaJsonShape.Obj("name", "type", "colors", "tokens")),
                    ),
                    id = { item -> runCatching { item["name"]?.jsonPrimitive?.contentOrNull }.getOrNull()?.trim() },
                ),
            ),
        )

        /** The listed themes: malformed ones and built-in names are skipped, and the first of a name wins. */
        internal fun parse(content: String): List<OmniaVsCodeColors> {
            val entries = runCatching { Json.parseToJsonElement(content).jsonObject["themes"] as? JsonArray }.getOrNull() ?: return emptyList()
            val result = LinkedHashMap<String, OmniaVsCodeColors>()
            for (entry in entries) {
                val theme = (entry as? JsonObject)?.let(OmniaVsCodeColors::fromJsonObject) ?: continue
                val name = theme.name.trim()
                if (name.isEmpty() || OmniaBuiltInThemes.isBuiltIn(theme.copy(name = name)) || name in result) continue
                result[name] = theme.copy(name = name)
            }
            return result.values.toList()
        }

        internal fun serialize(themes: List<OmniaVsCodeColors>): String = buildJsonObject {
            put("themes", JsonArray(themes.map { it.toJsonObject() }))
        }.toString()

        /**
         * [current] with [imported] added at the end, or in place of the theme of the same name (built-in names are
         * skipped, and the last of a name in [imported] wins); null if that would pass [MAX_THEMES].
         */
        internal fun withImported(current: List<OmniaVsCodeColors>, imported: List<OmniaVsCodeColors>): List<OmniaVsCodeColors>? {
            val result = LinkedHashMap<String, OmniaVsCodeColors>()
            current.forEach { result[it.name.trim()] = it }
            for (theme in imported) {
                val name = theme.name.trim()
                if (name.isEmpty() || OmniaBuiltInThemes.isBuiltIn(theme.copy(name = name))) continue
                result[name] = theme.copy(name = name)
            }
            return result.values.toList().takeIf { it.size <= MAX_THEMES }
        }

        /**
         * The synced list with this phone's [local] themes it doesn't have yet at the end (a listed theme wins, so a
         * stale local copy never replaces it); what doesn't fit under [MAX_THEMES] is left out.
         */
        internal fun withMovedOver(synced: List<OmniaVsCodeColors>, local: List<OmniaVsCodeColors>): List<OmniaVsCodeColors> {
            val names = synced.map { it.name.trim() }.toMutableSet()
            val result = synced.toMutableList()
            for (theme in local) {
                val name = theme.name.trim()
                if (result.size >= MAX_THEMES) break
                if (name.isEmpty() || OmniaBuiltInThemes.isBuiltIn(theme.copy(name = name)) || !names.add(name)) continue
                result += theme.copy(name = name)
            }
            return result
        }
    }
}
