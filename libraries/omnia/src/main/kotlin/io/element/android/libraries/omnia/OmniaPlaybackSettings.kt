/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import androidx.compose.runtime.staticCompositionLocalOf
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.di.annotations.SessionCoroutineScope
import io.element.android.libraries.matrix.api.MatrixClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import timber.log.Timber
import kotlin.math.round

/**
 * Omnia: synced playback volume and mute state (`app.omnia.playback`,
 * `{"volume": 0.8, "muted": false}`). Videos respect [muted]; audio and voice messages play at [volume] even when muted.
 */
data class OmniaPlaybackState(
    /** 0f..1f. */
    val volume: Float = 1f,
    val muted: Boolean = false,
) {
    /** Effective ExoPlayer volume for videos. */
    val videoVolume: Float get() = if (muted) 0f else volume

    /** Effective ExoPlayer volume for audio and voice messages (never muted by [muted]). */
    val audioVolume: Float get() = volume
}

/**
 * Synced playback preferences for the current session.
 */
interface OmniaPlaybackSettings {
    val state: StateFlow<OmniaPlaybackState>

    suspend fun refresh()

    suspend fun set(volume: Float = state.value.volume, muted: Boolean = state.value.muted): Result<Unit>

    /** Fire-and-forget update from UI controls (updates [state] immediately and persists to account data). */
    fun update(volume: Float = state.value.volume, muted: Boolean = state.value.muted)

    companion object {
        val EVENT_TYPE: String get() = OmniaNamespace.type("playback")

        /** What this app writes: unknown keys in the stored event are preserved. */
        internal val SHAPE = OmniaJsonShape.Obj("volume", "muted")

        /** Fallback for previews and unit tests without a session-scoped store. */
        val None: OmniaPlaybackSettings = InMemoryOmniaPlaybackSettings()

        fun parse(content: String?): OmniaPlaybackState {
            if (content.isNullOrBlank()) return OmniaPlaybackState()
            val obj = runCatching { Json.parseToJsonElement(content).jsonObject }.getOrNull() ?: return OmniaPlaybackState()
            val rawVolume = (obj["volume"] as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull
            val volume = if (rawVolume != null && rawVolume.isFinite()) {
                rawVolume.coerceIn(0.0, 1.0).toFloat()
            } else {
                1f
            }
            val mutedPrimitive = obj["muted"] as? JsonPrimitive
            val muted = mutedPrimitive?.booleanOrNull ?: when (mutedPrimitive?.takeIf { it.isString }?.contentOrNull?.lowercase()) {
                "true" -> true
                "false" -> false
                else -> false
            }
            return OmniaPlaybackState(volume = volume, muted = muted)
        }

        fun serialize(state: OmniaPlaybackState): String {
            val clamped = if (state.volume.isFinite()) state.volume.toDouble().coerceIn(0.0, 1.0) else 1.0
            val rounded = round(clamped * 100.0) / 100.0
            return buildJsonObject {
                put("volume", rounded)
                put("muted", state.muted)
            }.toString()
        }

        /**
         * The state to write when a caller that last saw [base] asks for [volume] and [muted], given the server's [latest]
         * (null: couldn't be read): a field the caller left as it was in [base] takes [latest]'s value.
         */
        internal fun mergedChange(base: OmniaPlaybackState, latest: OmniaPlaybackState?, volume: Float, muted: Boolean): OmniaPlaybackState {
            val requestedVolume = if (volume.isFinite()) volume.coerceIn(0f, 1f) else base.volume
            val source = latest ?: base
            return OmniaPlaybackState(
                volume = if (requestedVolume != base.volume) requestedVolume else source.volume,
                muted = if (muted != base.muted) muted else source.muted,
            )
        }

        /** Next state when tapping a video's mute button: preserves the stored volume, or restores 1f if volume was 0. */
        fun toggledMute(current: OmniaPlaybackState): OmniaPlaybackState {
            val nextMuted = !current.muted
            val nextVolume = if (!nextMuted && current.volume <= 0f) 1f else current.volume
            return OmniaPlaybackState(volume = nextVolume, muted = nextMuted)
        }
    }
}

private class InMemoryOmniaPlaybackSettings : OmniaPlaybackSettings {
    private val _state = MutableStateFlow(OmniaPlaybackState())
    override val state: StateFlow<OmniaPlaybackState> = _state.asStateFlow()

    override suspend fun refresh() = Unit

    override suspend fun set(volume: Float, muted: Boolean): Result<Unit> {
        update(volume, muted)
        return Result.success(Unit)
    }

    override fun update(volume: Float, muted: Boolean) {
        val nextVolume = if (volume.isFinite()) volume.coerceIn(0f, 1f) else _state.value.volume
        _state.value = OmniaPlaybackState(volume = nextVolume, muted = muted)
    }
}

/** CompositionLocal providing the active session's [OmniaPlaybackSettings] to media views. */
val LocalOmniaPlayback = staticCompositionLocalOf<OmniaPlaybackSettings> { OmniaPlaybackSettings.None }

@SingleIn(SessionScope::class)
@ContributesBinding(SessionScope::class)
class AccountDataOmniaPlaybackSettings(
    private val client: MatrixClient,
    @SessionCoroutineScope
    private val sessionCoroutineScope: CoroutineScope,
) : OmniaPlaybackSettings {
    private val _state = MutableStateFlow(OmniaPlaybackState())
    override val state: StateFlow<OmniaPlaybackState> = _state.asStateFlow()

    private val mutex = Mutex()

    @Volatile
    private var lastWriteAt = 0L

    init {
        sessionCoroutineScope.launch { refresh() }
    }

    override suspend fun refresh(): Unit = mutex.withLock {
        val settle = System.currentTimeMillis() - lastWriteAt < WRITE_SETTLE_MS
        client.getLatestOmniaAccountData(OmniaPlaybackSettings.EVENT_TYPE, writeSettleActive = settle).onSuccess { content ->
            if (content != null) {
                _state.value = OmniaPlaybackSettings.parse(content)
            }
        }
    }

    override suspend fun set(volume: Float, muted: Boolean): Result<Unit> = write(base = _state.value, volume = volume, muted = muted)

    override fun update(volume: Float, muted: Boolean) {
        val base = _state.value
        val nextVolume = if (volume.isFinite()) volume.coerceIn(0f, 1f) else base.volume
        _state.value = OmniaPlaybackState(volume = nextVolume, muted = muted)
        sessionCoroutineScope.launch { write(base, nextVolume, muted) }
    }

    /**
     * Writes the fields that differ from [base] (what the caller saw) over what the server has now, so a change to the
     * other field from another device since this phone last read it isn't undone.
     */
    private suspend fun write(base: OmniaPlaybackState, volume: Float, muted: Boolean): Result<Unit> = mutex.withLock {
        val previousWriteAt = lastWriteAt
        val latest = client.getServerOmniaAccountData(OmniaPlaybackSettings.EVENT_TYPE).getOrNull()?.let(OmniaPlaybackSettings::parse)
        val next = OmniaPlaybackSettings.mergedChange(base = base, latest = latest, volume = volume, muted = muted)
        lastWriteAt = System.currentTimeMillis()
        _state.value = next
        client.setOmniaAccountData(
            eventType = OmniaPlaybackSettings.EVENT_TYPE,
            content = OmniaPlaybackSettings.serialize(next),
            shape = OmniaPlaybackSettings.SHAPE,
        ).onFailure {
            Timber.w(it, "Could not save the omnia playback settings")
            // Undone unless a newer change has already replaced it.
            if (_state.value == next) _state.value = base
            lastWriteAt = previousWriteAt
        }
    }
}
