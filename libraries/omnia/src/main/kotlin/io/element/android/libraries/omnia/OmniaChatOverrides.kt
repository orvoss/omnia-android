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
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import timber.log.Timber

/** A chat's own name and/or photo, shown instead of the real ones in omnia only (nothing is sent to the network). */
data class OmniaChatOverride(
    val name: String? = null,
    /** An `mxc://` URL on omnia's homeserver. */
    val avatar: String? = null,
)

/**
 * Chat names and photos set by the owner, in omnia only: the bridged network never sees them.
 *
 * Stored in the user's account data, so every omnia client shows the same, as
 * `{"rooms": {"<room id>": {"name": "...", "avatar": "mxc://..."}}}` (either field may be missing). A merged chat's
 * override is keyed by its main room.
 */
@Inject
@SingleIn(SessionScope::class)
class OmniaChatOverrides(
    private val client: MatrixClient,
    @SessionCoroutineScope
    sessionCoroutineScope: CoroutineScope,
) {
    private val _overrides = MutableStateFlow<Map<RoomId, OmniaChatOverride>>(emptyMap())
    val overrides: StateFlow<Map<RoomId, OmniaChatOverride>> = _overrides

    private val mutex = Mutex()

    private var loaded = false

    // When this phone last changed it: a refresh soon after could read the old value back before sync catches up.
    @Volatile
    private var lastWriteAt = 0L

    /** Reloads from account data, which another omnia client may have changed (server-first when reachable). */
    suspend fun refresh(): Unit = mutex.withLock {
        val settle = System.currentTimeMillis() - lastWriteAt < WRITE_SETTLE_MS
        client.getLatestOmniaAccountData(EVENT_TYPE, writeSettleActive = settle).onSuccess { content ->
            loaded = true
            _overrides.value = content?.let(::parse).orEmpty().also { OmniaNotificationRules.invalidate() }
        }
    }

    init {
        sessionCoroutineScope.launch {
            mutex.withLock { ensureLoadedLocked() }
        }
    }

    private suspend fun ensureLoadedLocked(preferServer: Boolean = false) {
        if (preferServer) {
            client.getServerOmniaAccountData(EVENT_TYPE).onSuccess { content ->
                loaded = true
                _overrides.value = content?.let(::parse).orEmpty().also { OmniaNotificationRules.invalidate() }
                return
            }
        }
        if (loaded) return
        client.getAccountData(EVENT_TYPE)
            .onSuccess { content ->
                loaded = true
                if (content != null) _overrides.value = parse(content).also { OmniaNotificationRules.invalidate() }
            }
            .onFailure { Timber.w(it, "Could not load the omnia chat names and photos") }
    }

    /** Sets the chat's name, or goes back to the real one when [name] is null or blank. */
    suspend fun setName(roomId: RoomId, name: String?): Result<Unit> = update {
        withOverride(it, roomId) { current -> current.copy(name = name?.trim()?.takeIf { n -> n.isNotEmpty() }) }
    }

    /** Sets the chat's photo (an `mxc://` URL), or goes back to the real one when [mxcUrl] is null. */
    suspend fun setAvatar(roomId: RoomId, mxcUrl: String?): Result<Unit> = update {
        withOverride(it, roomId) { current -> current.copy(avatar = mxcUrl?.takeIf { u -> u.isNotBlank() }) }
    }

    /** Uploads [data] (an image of [mimeType]) to the homeserver and makes it the chat's photo. */
    suspend fun uploadAvatar(roomId: RoomId, mimeType: String, data: ByteArray): Result<Unit> {
        return client.uploadMedia(mimeType, data).fold(
            onSuccess = { mxcUrl -> setAvatar(roomId, mxcUrl) },
            onFailure = { Result.failure(it) },
        )
    }

    private suspend fun update(change: (Map<RoomId, OmniaChatOverride>) -> Map<RoomId, OmniaChatOverride>): Result<Unit> = mutex.withLock {
        ensureLoadedLocked(preferServer = true)
        val previous = _overrides.value
        val previousWriteAt = lastWriteAt
        val updated = change(previous)
        lastWriteAt = System.currentTimeMillis()
        _overrides.value = updated.also { OmniaNotificationRules.invalidate() }
        client.setOmniaAccountData(EVENT_TYPE, serialize(updated), SHAPE).onFailure {
            _overrides.value = previous.also { OmniaNotificationRules.invalidate() }
            lastWriteAt = previousWriteAt
        }
    }

    companion object {
        val EVENT_TYPE: String get() = OmniaNamespace.type("chat_overrides")

        /** What this app writes: anything else in the stored event is kept. */
        internal val SHAPE = OmniaJsonShape.Obj("rooms", fields = mapOf("rooms" to OmniaJsonShape.MapOf(OmniaJsonShape.Obj("name", "avatar"))))

        /** [overrides] with [roomId]'s entry changed by [change]; the entry is removed when it ends up with neither name nor photo. */
        internal fun withOverride(
            overrides: Map<RoomId, OmniaChatOverride>,
            roomId: RoomId,
            change: (OmniaChatOverride) -> OmniaChatOverride,
        ): Map<RoomId, OmniaChatOverride> {
            val changed = change(overrides[roomId] ?: OmniaChatOverride())
            return if (changed.name == null && changed.avatar == null) overrides - roomId else overrides + (roomId to changed)
        }

        internal fun parse(content: String): Map<RoomId, OmniaChatOverride> {
            val rooms = runCatching { Json.parseToJsonElement(content).jsonObject["rooms"] as? JsonObject }.getOrNull() ?: return emptyMap()
            val result = LinkedHashMap<RoomId, OmniaChatOverride>()
            for ((key, value) in rooms) {
                val fields = value as? JsonObject ?: continue
                fun string(field: String) = runCatching { fields[field]?.jsonPrimitive?.contentOrNull }.getOrNull()?.takeIf { it.isNotBlank() }
                val override = OmniaChatOverride(name = string("name"), avatar = string("avatar"))
                if (override.name == null && override.avatar == null) continue
                val roomId = runCatching { RoomId(key) }.getOrNull() ?: continue
                result[roomId] = override
            }
            return result
        }

        internal fun serialize(overrides: Map<RoomId, OmniaChatOverride>): String {
            return buildJsonObject {
                put(
                    "rooms",
                    buildJsonObject {
                        overrides.forEach { (roomId, override) ->
                            put(
                                roomId.value,
                                buildJsonObject {
                                    override.name?.let { put("name", it) }
                                    override.avatar?.let { put("avatar", it) }
                                }
                            )
                        }
                    }
                )
            }.toString()
        }
    }
}

/** The chat's own name, if the owner gave it one. */
fun OmniaChatOverrides.nameFor(roomId: RoomId): String? = overrides.value[roomId]?.name

/** The chat's own photo (an `mxc://` URL), if the owner gave it one. */
fun OmniaChatOverrides.avatarFor(roomId: RoomId): String? = overrides.value[roomId]?.avatar
