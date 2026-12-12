/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.preferences.impl.notifications.omnia

import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.omnia.OmniaNetwork
import io.element.android.libraries.omnia.OmniaNotifyLevel
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf

/** Omnia's part of [io.element.android.features.preferences.impl.notifications.NotificationSettingsState]. */
data class OmniaNotificationsState(
    val networks: ImmutableList<Network>,
    /** The muted chats matching [mutedSearchQuery]: timed mutes first, soonest end first, then the "always" ones by name. */
    val mutedChats: ImmutableList<MutedChat>,
    val mutedSearchQuery: String = "",
    val eventSink: (OmniaNotificationsEvent) -> Unit,
) {
    data class Network(val network: OmniaNetwork, val level: OmniaNotifyLevel)

    /** A chat muted from the chat list; [until] is when a timed mute ends, null for "always". */
    data class MutedChat(val roomId: RoomId, val name: String, val until: Long?)

    companion object {
        /** For previews and tests that don't care about omnia's part. */
        val Empty = OmniaNotificationsState(persistentListOf(), persistentListOf(), eventSink = {})
    }
}

sealed interface OmniaNotificationsEvent {
    data class SetNetworkLevel(val network: OmniaNetwork, val level: OmniaNotifyLevel) : OmniaNotificationsEvent
    data class Unmute(val roomId: RoomId) : OmniaNotificationsEvent

    /** Filters the muted chats to the ones whose name contains [query] (ignoring case); blank shows them all. */
    data class SearchMuted(val query: String) : OmniaNotificationsEvent
}
