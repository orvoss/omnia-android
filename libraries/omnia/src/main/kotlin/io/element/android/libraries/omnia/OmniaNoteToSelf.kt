/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.createroom.CreateRoomParameters
import io.element.android.libraries.matrix.api.createroom.RoomPreset
import io.element.android.libraries.matrix.api.roomdirectory.RoomVisibility
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import timber.log.Timber
import java.io.ByteArrayOutputStream

/**
 * "Note to self", like Beeper's: a room with only the user in it (unencrypted, like every new omnia room), for moving messages, files and links
 * between devices. Made once, by the first Omnia client to start; its room is kept in account data
 * (`{"room": "<room id>"}`) so every client uses the same one. Once the room has synced, it is pinned and given a
 * bookmark picture, once (`"set_up": true`), so unpinning or changing the picture sticks.
 */
@Inject
@SingleIn(SessionScope::class)
class OmniaNoteToSelf(
    private val client: MatrixClient,
) {
    private val mutex = Mutex()
    private var done = false

    /** Makes the room unless account data already names one. Only when account data could be read, to avoid doubles. */
    suspend fun ensure(): Unit = mutex.withLock {
        if (done) return@withLock
        // Server first: a stale local cache that hasn't synced another client's room yet would make a second one.
        val content = client.getLatestOmniaAccountData(EVENT_TYPE, writeSettleActive = false).getOrElse {
            Timber.w(it, "Could not read the Omnia note to self")
            return@withLock
        }
        parse(content)?.let { existing ->
            done = isSetUp(content) || setUp(existing)
            return@withLock
        }
        val roomId = client.createRoom(
            CreateRoomParameters(
                name = NAME,
                topic = TOPIC,
                isEncrypted = false,
                visibility = RoomVisibility.Private,
                preset = RoomPreset.PRIVATE_CHAT,
            )
        ).getOrElse {
            Timber.w(it, "Could not create the Omnia note to self")
            return@withLock
        }
        client.setOmniaAccountData(EVENT_TYPE, serialize(roomId), SHAPE)
            .onFailure { Timber.w(it, "Could not save the Omnia note to self") }
        // Usually not synced yet; set up on a later call.
        done = setUp(roomId)
    }

    /** Pins the room and gives it its picture; false while the room hasn't synced, to try again later. */
    private suspend fun setUp(roomId: RoomId): Boolean {
        val room = client.getJoinedRoom(roomId) ?: return false
        room.use {
            it.setIsFavorite(true).onFailure { e -> Timber.w(e, "Could not pin the Omnia note to self") }
            if (it.info().avatarUrl == null) {
                runCatching { noteToSelfAvatarPng() }
                    .mapCatching { png -> it.updateAvatar("image/png", png).getOrThrow() }
                    .onFailure { e -> Timber.w(e, "Could not set the Omnia note to self's picture") }
            }
        }
        return client.setOmniaAccountData(EVENT_TYPE, serialize(roomId, setUp = true), SHAPE).isSuccess
    }

    companion object {
        val EVENT_TYPE: String get() = OmniaNamespace.type("note_to_self")

        /** What this app writes: anything else in the stored event is kept. */
        internal val SHAPE = OmniaJsonShape.Obj("room", "set_up")
        private const val NAME = "Note to self"
        private const val TOPIC = "Only you are in this chat. Send yourself messages, files and links to move them between devices."

        internal fun parse(content: String?): RoomId? {
            val json = content?.let { runCatching { Json.parseToJsonElement(it).jsonObject }.getOrNull() } ?: return null
            return runCatching { json["room"]?.jsonPrimitive?.contentOrNull?.let(::RoomId) }.getOrNull()
        }

        internal fun isSetUp(content: String?): Boolean = runCatching {
            Json.parseToJsonElement(content!!).jsonObject["set_up"]?.jsonPrimitive?.booleanOrNull == true
        }.getOrDefault(false)

        internal fun serialize(roomId: RoomId, setUp: Boolean = false): String = buildJsonObject {
            put("room", roomId.value)
            if (setUp) put("set_up", true)
        }.toString()
    }
}

/** A white bookmark on omnia's purple, as a PNG. */
private fun noteToSelfAvatarPng(): ByteArray {
    val size = 256
    val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    canvas.drawColor(0xFF7B5CF5.toInt())
    val bookmark = Path().apply {
        moveTo(88f, 64f)
        lineTo(168f, 64f)
        lineTo(168f, 192f)
        lineTo(128f, 160f)
        lineTo(88f, 192f)
        close()
    }
    canvas.drawPath(bookmark, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.WHITE })
    return ByteArrayOutputStream().use { out ->
        bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        bitmap.recycle()
        out.toByteArray()
    }
}
