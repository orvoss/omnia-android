/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.preferences.impl.notifications.omnia

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import dev.zacsweers.metro.Inject
import io.element.android.libraries.architecture.Presenter
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.room.RoomNotificationMode
import io.element.android.libraries.omnia.OmniaMutedUntil
import io.element.android.libraries.omnia.OmniaNetwork
import io.element.android.libraries.omnia.OmniaNetworkNotifications
import io.element.android.libraries.omnia.OmniaNotifyLevel
import io.element.android.libraries.omnia.OmniaRoomIndex
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.launch
import timber.log.Timber

/**
 * Omnia's part of the notification settings: the per network levels (account data, [OmniaNetworkNotifications]) and the
 * chats muted from the chat list ([OmniaMutedUntil] and rooms whose mode is mute).
 */
@Inject
class OmniaNotificationsPresenter(
    private val networkNotifications: OmniaNetworkNotifications,
    private val roomIndex: OmniaRoomIndex,
    private val mutedUntil: OmniaMutedUntil,
    private val matrixClient: MatrixClient,
) : Presenter<OmniaNotificationsState> {
    @Composable
    override fun present(): OmniaNotificationsState {
        val coroutineScope = rememberCoroutineScope()
        val levels by networkNotifications.levels.collectAsState()
        val rooms by roomIndex.rooms.collectAsState()
        val timedMutes by mutedUntil.mutedUntil.collectAsState()
        var mutedSearchQuery by remember { mutableStateOf("") }
        val summaries by remember { matrixClient.roomListService.allRooms.summaries }.collectAsState(initial = emptyList())

        // Another Omnia client may have changed them.
        LaunchedEffect(Unit) {
            launch { roomIndex.refresh() }
            launch { networkNotifications.refresh() }
            launch { mutedUntil.refresh() }
        }

        // The networks the user has chats on, and any whose level isn't the default, so it can be changed back.
        val networksWithChats = rooms.values.mapNotNull { it.network }.toSet()
        val networks = OmniaNetwork.entries
            .filter { it in networksWithChats || it in levels }
            .map { OmniaNotificationsState.Network(it, levels[it] ?: OmniaNotifyLevel.All) }

        val query = mutedSearchQuery.trim()
        val mutedChats = summaries
            .filter { it.info.userDefinedNotificationMode == RoomNotificationMode.MUTE }
            .map { OmniaNotificationsState.MutedChat(it.roomId, it.info.name ?: it.roomId.value, timedMutes[it.roomId]) }
            .filter { query.isEmpty() || it.name.contains(query, ignoreCase = true) }
            // Timed mutes first, the one ending soonest on top; then the ones muted "always", by name.
            .sortedWith(compareBy<OmniaNotificationsState.MutedChat>({ it.until == null }, { it.until ?: 0L }, { it.name.lowercase() }))

        fun handleEvent(event: OmniaNotificationsEvent) {
            when (event) {
                is OmniaNotificationsEvent.SetNetworkLevel -> coroutineScope.launch {
                    networkNotifications.set(event.network, event.level).onFailure { Timber.e(it, "Could not save notification settings") }
                }
                is OmniaNotificationsEvent.Unmute -> coroutineScope.launch {
                    mutedUntil.unmute(listOf(event.roomId)).onFailure { Timber.e(it, "Could not unmute ${event.roomId}") }
                }
                is OmniaNotificationsEvent.SearchMuted -> mutedSearchQuery = event.query
            }
        }

        return OmniaNotificationsState(
            networks = networks.toImmutableList(),
            mutedChats = mutedChats.toImmutableList(),
            mutedSearchQuery = mutedSearchQuery,
            eventSink = ::handleEvent,
        )
    }
}
