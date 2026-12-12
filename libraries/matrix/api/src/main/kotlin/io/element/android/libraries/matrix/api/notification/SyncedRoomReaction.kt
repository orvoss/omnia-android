/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.matrix.api.notification

import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.UserId

/**
 * Omnia: a decrypted `m.reaction` event arriving through sync, used to raise local reaction notifications in
 * encrypted rooms (where Synapse's MSC3664 `reaction_to_me` push rule cannot inspect encrypted content).
 */
data class SyncedRoomReaction(
    val roomId: RoomId,
    val eventId: EventId,
    val senderId: UserId,
    val timestamp: Long,
    val reactedEventId: EventId,
    val key: String,
)

/**
 * Omnia: a timeline event loaded (and decrypted) locally by the SDK, paired with its sender.
 */
data class LoadedRoomEvent(
    val senderId: UserId,
    val content: NotificationContent,
)
