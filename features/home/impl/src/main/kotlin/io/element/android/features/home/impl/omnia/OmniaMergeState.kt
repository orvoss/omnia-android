/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.home.impl.omnia

import io.element.android.features.home.impl.model.RoomListRoomSummary
import io.element.android.libraries.matrix.api.core.RoomId
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf

/** Omnia: the picker for the chat to merge [chat] with, shown while [chat] isn't null. */
data class OmniaMergeState(
    val chat: RoomListRoomSummary?,
    val query: String,
    /** Chats that are probably the same person (same name or phone number). */
    val suggestions: ImmutableList<RoomListRoomSummary>,
    val otherChats: ImmutableList<RoomListRoomSummary>,
    val eventSink: (OmniaMergeEvent) -> Unit,
    /** The rooms already in [chat], when it's a merged chat; each can be taken out. */
    val mergedRooms: ImmutableList<RoomListRoomSummary> = persistentListOf(),
    /** "Find chats to merge" ([OmniaMergeReviewSheet]). */
    val review: OmniaMergeReviewState = OmniaMergeReviewState.Closed,
) {
    companion object {
        val Hidden = OmniaMergeState(chat = null, query = "", suggestions = persistentListOf(), otherChats = persistentListOf(), eventSink = {})
    }
}

sealed interface OmniaMergeEvent {
    data class Open(val roomId: RoomId) : OmniaMergeEvent
    data object Close : OmniaMergeEvent
    data class UpdateQuery(val query: String) : OmniaMergeEvent
    data class MergeWith(val roomId: RoomId) : OmniaMergeEvent
    data class TakeOut(val roomId: RoomId) : OmniaMergeEvent
}
