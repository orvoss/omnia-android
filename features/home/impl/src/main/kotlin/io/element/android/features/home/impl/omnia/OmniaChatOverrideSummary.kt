/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.home.impl.omnia

import io.element.android.features.home.impl.model.RoomListRoomSummary
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.omnia.OmniaChatOverride

/**
 * Omnia: this chat with the name and photo the owner gave it, if any. The avatar's id stays, so its colour does too.
 */
internal fun RoomListRoomSummary.withChatOverride(override: OmniaChatOverride?): RoomListRoomSummary {
    if (override == null) return this
    val newName = override.name ?: name
    val newAvatar = if (override.avatar != null || override.name != null) {
        avatarData.copy(
            name = override.name ?: avatarData.name,
            url = override.avatar ?: avatarData.url,
            // The saved thumbnail is of the real photo.
            thumbnail = if (override.avatar != null) null else avatarData.thumbnail,
        )
    } else {
        avatarData
    }
    return copy(name = newName, avatarData = newAvatar)
}

/** Omnia: the chats with their own names and photos applied, as set in [overrides] (keyed by the chat's main room). */
internal fun List<RoomListRoomSummary>.withChatOverrides(overrides: Map<RoomId, OmniaChatOverride>): List<RoomListRoomSummary> =
    if (overrides.isEmpty()) this else map { it.withChatOverride(overrides[it.roomId]) }
