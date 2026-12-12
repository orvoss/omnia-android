/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.roomdetails.impl.omnia

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import dev.zacsweers.metro.Inject
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.room.JoinedRoom
import io.element.android.libraries.matrix.api.room.RoomInfo
import io.element.android.libraries.omnia.OmniaChatInfo
import io.element.android.libraries.omnia.OmniaChatOverrides
import io.element.android.libraries.omnia.OmniaHidden
import io.element.android.libraries.omnia.OmniaMergedChats
import io.element.android.libraries.omnia.OmniaOpenInApp
import io.element.android.libraries.omnia.OmniaRoomIndex
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.launch

/**
 * Omnia: the chat's networks, who it's with, where to open it, and whether it's hidden or renamed, for the chat info
 * screen. [room] is the chat's main room (already wrapped by `omniaOverriddenRoom`, so its info has the chat's own name
 * and photo); a merged chat's other rooms are looked up.
 */
@Inject
class OmniaDetailsPresenter(
    private val client: MatrixClient,
    private val roomIndex: OmniaRoomIndex,
    private val mergedChats: OmniaMergedChats,
    private val hidden: OmniaHidden,
    private val overrides: OmniaChatOverrides,
) {
    @Composable
    fun present(room: JoinedRoom, roomInfo: RoomInfo): OmniaDetailsState {
        val merged by mergedChats.chats.collectAsState()
        val rooms = remember(merged, room.roomId) {
            OmniaMergedChats.roomsMergedWith(merged, room.roomId).ifEmpty { listOf(room.roomId) }
        }
        val index by roomIndex.rooms.collectAsState()
        LaunchedEffect(Unit) { roomIndex.refresh() }

        val otherInfos by produceState<Map<RoomId, RoomInfo?>>(emptyMap(), rooms) {
            value = (rooms - room.roomId).associateWith { client.getRoomInfo(it).getOrNull() }
        }
        val infos = remember(otherInfos, room.roomId, roomInfo) { otherInfos + (room.roomId to roomInfo) }

        val networks = remember(rooms, index, infos) { OmniaChatInfo.networksOf(rooms, index, infos).toImmutableList() }
        val identifier = remember(rooms, networks, roomInfo) {
            if (rooms.size == 1) OmniaChatInfo.identifierOf(networks.singleOrNull(), roomInfo) else null
        }
        val openInApps = remember(rooms, index, infos) {
            rooms.mapNotNull { id ->
                OmniaChatInfo.networkOf(index[id], infos[id])?.let { OmniaChatInfo.openInApp(it, infos[id]) }
            }.distinctBy(OmniaOpenInApp::network).toImmutableList()
        }

        val hiddenItems by hidden.hidden.collectAsState()
        val chatOverrides by overrides.overrides.collectAsState()

        return OmniaDetailsState(
            networks = networks,
            identifier = identifier,
            openInApps = openInApps,
            isHidden = rooms.any { it in hiddenItems.rooms },
            hasCustomName = chatOverrides[room.roomId]?.name != null,
            rooms = rooms.toImmutableList(),
            currentName = chatOverrides[room.roomId]?.name ?: roomInfo.name,
            eventSink = { event ->
                // Use the session scope so navigating back immediately doesn't cancel the account-data write.
                when (event) {
                    is OmniaDetailsEvent.SetHidden -> client.sessionCoroutineScope.launch { hidden.setRoomsHidden(rooms, event.hidden) }
                    // A merged chat's override is keyed by its main room, which is [room].
                    is OmniaDetailsEvent.Rename -> client.sessionCoroutineScope.launch { overrides.setName(room.roomId, event.name) }
                }
            },
        )
    }
}
