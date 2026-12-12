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
import io.element.android.libraries.di.annotations.SessionCoroutineScope
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.RoomId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import timber.log.Timber
import kotlin.math.roundToInt

/**
 * A chat's theme, like Google Messages': the colour its bubbles, background and buttons are made from
 * ([OmniaChatPalette]), and optionally a photo shown behind the messages (whose own colour [color] then is).
 */
data class OmniaChatTheme(
    /** ARGB, opaque. */
    val color: Int,
    /** An `mxc://` URL on omnia's homeserver. */
    val wallpaper: String? = null,
    /** How dark the photo is made so messages stay readable: 0f (as it is) to 0.6f; only meaningful with a [wallpaper]. */
    val dim: Float = 0f,
)

/**
 * Chat themes picked from a chat's ⋮ menu, in omnia only.
 *
 * Stored in the user's account data, so every omnia client shows the same, as
 * `{"rooms": {"<room id>": {"color": "#RRGGBB", "wallpaper": "mxc://...", "dim": 0.3}}}` (`wallpaper` may be missing;
 * `dim`, 0 to 0.6, the black scrim over the photo, only with a `wallpaper`, and missing when 0). A merged chat's theme
 * is keyed by its main room.
 */
@Inject
@SingleIn(SessionScope::class)
class OmniaChatThemes(
    private val client: MatrixClient,
    @SessionCoroutineScope
    sessionCoroutineScope: CoroutineScope,
) {
    private val _themes = MutableStateFlow<Map<RoomId, OmniaChatTheme>>(emptyMap())
    val themes: StateFlow<Map<RoomId, OmniaChatTheme>> = _themes

    private val mutex = Mutex()

    private var loaded = false

    // When this phone last changed it: a refresh soon after could read the old value back before sync catches up.
    @Volatile
    private var lastWriteAt = 0L

    init {
        sessionCoroutineScope.launch {
            mutex.withLock { ensureLoadedLocked() }
        }
    }

    private suspend fun ensureLoadedLocked(preferServer: Boolean = false) {
        if (preferServer) {
            client.getServerOmniaAccountData(EVENT_TYPE).onSuccess { content ->
                loaded = true
                _themes.value = content?.let(::parse).orEmpty()
                return
            }
        }
        if (loaded) return
        runCatching { client.getAccountData(EVENT_TYPE).getOrThrow() }
            .onSuccess { content ->
                loaded = true
                if (content != null) _themes.value = parse(content)
            }
            .onFailure { Timber.w(it, "Could not load the omnia chat themes") }
    }

    /** Reloads from account data, which another omnia client may have changed (server-first when reachable). */
    suspend fun refresh(): Unit = mutex.withLock {
        val settle = System.currentTimeMillis() - lastWriteAt < WRITE_SETTLE_MS
        client.getLatestOmniaAccountData(EVENT_TYPE, writeSettleActive = settle).onSuccess { content ->
            loaded = true
            _themes.value = content?.let(::parse).orEmpty()
        }
    }

    /** Gives the chat a theme of [color], without a photo (so without a dim either). */
    suspend fun setColor(roomId: RoomId, color: Int): Result<Unit> = update { it + (roomId to OmniaChatTheme(color = opaque(color))) }

    /**
     * Uploads [data] (an image of [mimeType]) and makes it the chat's background, with a theme of [color] (the photo's).
     * A photo replacing another one keeps its dim.
     */
    suspend fun setPhoto(roomId: RoomId, color: Int, mimeType: String, data: ByteArray): Result<Unit> {
        return client.uploadMedia(mimeType, data).fold(
            onSuccess = { mxcUrl ->
                update {
                    val keptDim = it[roomId]?.takeIf { previous -> previous.wallpaper != null }?.dim ?: 0f
                    it + (roomId to OmniaChatTheme(color = opaque(color), wallpaper = mxcUrl, dim = normalizeDim(keptDim)))
                }
            },
            onFailure = { Result.failure(it) },
        )
    }

    /** Dims the chat's photo by [dim] (0f..0.6f), keeping its colour and photo; nothing changes for a chat without a photo. */
    suspend fun setDim(roomId: RoomId, dim: Float): Result<Unit> = update { themes ->
        val theme = themes[roomId]
        if (theme?.wallpaper == null) themes else themes + (roomId to theme.copy(dim = normalizeDim(dim)))
    }

    /** Back to omnia's own colours. */
    suspend fun reset(roomId: RoomId): Result<Unit> = update { it - roomId }

    private suspend fun update(change: (Map<RoomId, OmniaChatTheme>) -> Map<RoomId, OmniaChatTheme>): Result<Unit> = mutex.withLock {
        ensureLoadedLocked(preferServer = true)
        val previous = _themes.value
        val previousWriteAt = lastWriteAt
        val updated = change(previous)
        lastWriteAt = System.currentTimeMillis()
        _themes.value = updated
        client.setOmniaAccountData(EVENT_TYPE, serialize(updated), SHAPE).onFailure {
            _themes.value = previous
            lastWriteAt = previousWriteAt
        }
    }

    companion object {
        val EVENT_TYPE: String get() = OmniaNamespace.type("chat_themes")

        /** The picker's colours, Google Messages' theme colours: blue, teal, green, yellow, orange, red, pink, purple, grey. */
        val PRESETS: List<Int> = listOf(
            0xFF1A73E8, 0xFF00897B, 0xFF1E8E3E, 0xFFF9AB00, 0xFFE8710A, 0xFFD93025, 0xFFE52592, 0xFF9334E6, 0xFF5F6368,
        ).map { it.toInt() }

        /** What this app writes: anything else in the stored event is kept. */
        internal val SHAPE = OmniaJsonShape.Obj(
            "rooms",
            fields = mapOf("rooms" to OmniaJsonShape.MapOf(OmniaJsonShape.Obj("color", "wallpaper", "dim"))),
        )

        /** The most a photo can be dimmed. */
        const val MAX_DIM = 0.6f

        private fun opaque(color: Int) = color or 0xFF000000.toInt()

        /** `#RRGGBB` (the `#` and surrounding spaces are optional) to an opaque ARGB colour; null for anything else. */
        fun parseColor(text: String): Int? {
            val hex = text.trim().removePrefix("#")
            if (hex.length != 6 || !hex.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) return null
            return hex.toInt(16).let(::opaque)
        }

        /** [dim] as it is stored: 0f for null, NaN or less than 0f, else at most [MAX_DIM], in whole percents. */
        fun normalizeDim(dim: Float?): Float {
            if (dim == null || !dim.isFinite() || dim <= 0f) return 0f
            return (dim.coerceIn(0f, MAX_DIM) * 100f).roundToInt() / 100f
        }

        internal fun formatColor(color: Int) = "#%06X".format(color and 0xFFFFFF)

        internal fun parse(content: String): Map<RoomId, OmniaChatTheme> {
            val rooms = runCatching { Json.parseToJsonElement(content).jsonObject["rooms"] as? JsonObject }.getOrNull() ?: return emptyMap()
            val result = LinkedHashMap<RoomId, OmniaChatTheme>()
            for ((key, value) in rooms) {
                val fields = value as? JsonObject ?: continue
                fun string(field: String) = runCatching { fields[field]?.jsonPrimitive?.contentOrNull }.getOrNull()?.takeIf { it.isNotBlank() }
                val color = string("color")?.let(::parseColor) ?: continue
                val roomId = runCatching { RoomId(key) }.getOrNull() ?: continue
                val wallpaper = string("wallpaper")?.takeIf { it.startsWith("mxc://") }
                // A number only (not "0.3"), and only with a photo.
                val rawDim = (fields["dim"] as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull
                val dim = if (wallpaper != null && rawDim != null && rawDim.isFinite() && rawDim > 0.0) {
                    rawDim.coerceIn(0.0, MAX_DIM.toDouble()).toFloat()
                } else {
                    0f
                }
                result[roomId] = OmniaChatTheme(color = color, wallpaper = wallpaper, dim = dim)
            }
            return result
        }

        internal fun serialize(themes: Map<RoomId, OmniaChatTheme>): String {
            return buildJsonObject {
                put(
                    "rooms",
                    buildJsonObject {
                        themes.forEach { (roomId, theme) ->
                            put(
                                roomId.value,
                                buildJsonObject {
                                    put("color", formatColor(theme.color))
                                    theme.wallpaper?.let { wallpaper ->
                                        put("wallpaper", wallpaper)
                                        val dim = normalizeDim(theme.dim)
                                        if (dim > 0f) put("dim", (dim.coerceIn(0f, MAX_DIM) * 100f).roundToInt() / 100.0)
                                    }
                                }
                            )
                        }
                    }
                )
            }.toString()
        }
    }
}
