/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import io.element.android.libraries.matrix.api.room.JoinedRoom
import io.element.android.libraries.matrix.api.room.RoomInfo
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

/**
 * [room], whose [RoomInfo] has the name and photo the owner gave the chat ([OmniaChatOverrides]), if any, so the chat
 * screen's header and the room details show them. Nothing is sent to the room or its network.
 */
fun omniaOverriddenRoom(room: JoinedRoom, overrides: OmniaChatOverrides): JoinedRoom {
    val infoFlow = combine(room.roomInfoFlow, overrides.overrides) { info, all -> info.withOverride(all[room.roomId]) }
        .stateIn(
            scope = room.roomCoroutineScope,
            started = SharingStarted.Eagerly,
            initialValue = room.roomInfoFlow.value.withOverride(overrides.overrides.value[room.roomId]),
        )
    return OmniaOverriddenRoom(room, infoFlow)
}

internal fun RoomInfo.withOverride(override: OmniaChatOverride?): RoomInfo {
    if (override == null) return this
    return copy(name = override.name ?: name, avatarUrl = override.avatar ?: avatarUrl)
}

private class OmniaOverriddenRoom(
    room: JoinedRoom,
    override val roomInfoFlow: StateFlow<RoomInfo>,
) : JoinedRoom by room {
    // Delegation would otherwise answer from the real room's info.
    override fun info(): RoomInfo = roomInfoFlow.value

    override fun isDm() = roomInfoFlow.value.isDm
}
