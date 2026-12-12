/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.roomselect.impl.omnia

import androidx.compose.runtime.Immutable
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.room.RoomInfo
import io.element.android.libraries.matrix.api.roomlist.RoomListFilter
import io.element.android.libraries.matrix.ui.model.SelectRoomInfo
import io.element.android.libraries.omnia.OmniaChatInfo
import io.element.android.libraries.omnia.OmniaChatOverride
import io.element.android.libraries.omnia.OmniaFolder
import io.element.android.libraries.omnia.OmniaHiddenIndex
import io.element.android.libraries.omnia.OmniaHiddenItems
import io.element.android.libraries.omnia.OmniaMergedChats
import io.element.android.libraries.omnia.OmniaNetwork
import io.element.android.libraries.omnia.OmniaRoomCatalog
import io.element.android.libraries.omnia.OmniaRoomFacts
import java.text.Normalizer

private const val WHATSAPP_STATUS_ROOM_NAME = "WhatsApp Status Broadcast"

/** Omnia: bridged network badge and subtitle for a row in the Share / Forward room picker. */
@Immutable
data class OmniaRoomSelectMeta(
    val network: OmniaNetwork? = null,
    val subtitle: String? = null,
)

/**
 * Omnia: account-data snapshot for [io.element.android.libraries.roomselect.impl.RoomSelectSearchDataSource]:
 * hides hidden chats/folders and the WhatsApp Status room, applies custom names/photos (and makes them searchable),
 * provides network badges and clean subtitles, and orders rooms by latest real message time.
 */
internal class OmniaRoomSelectData(
    hidden: OmniaHiddenItems = OmniaHiddenItems(),
    folders: List<OmniaFolder> = emptyList(),
    private val mergedChats: List<List<RoomId>> = emptyList(),
    private val chatOverrides: Map<RoomId, OmniaChatOverride> = emptyMap(),
    private val roomIndex: Map<RoomId, OmniaRoomFacts> = emptyMap(),
) {
    private val hiddenIndex = OmniaHiddenIndex(hidden, folders)

    private fun chatRooms(roomId: RoomId): List<RoomId> =
        OmniaMergedChats.roomsMergedWith(mergedChats, roomId).ifEmpty { listOf(roomId) }

    fun isExcluded(info: RoomInfo): Boolean {
        if (hiddenIndex.isHidden(chatRooms(info.id))) return true
        val network = OmniaChatInfo.networkOf(roomIndex[info.id], info)
        if (network == OmniaNetwork.WhatsApp && info.name == WHATSAPP_STATUS_ROOM_NAME) return true
        return false
    }

    fun applyOverride(info: SelectRoomInfo): SelectRoomInfo {
        val override = chatOverrides[info.roomId] ?: chatOverrides[chatRooms(info.roomId).first()] ?: return info
        return info.copy(
            name = override.name ?: info.name,
            avatarUrl = override.avatar ?: info.avatarUrl,
        )
    }

    fun metaFor(info: RoomInfo): OmniaRoomSelectMeta? {
        val network = OmniaChatInfo.networkOf(roomIndex[info.id], info) ?: return null
        val identifier = OmniaChatInfo.identifierOf(network, info)
        val subtitle = OmniaChatInfo.subtitleOf(listOf(network), identifier)
        return OmniaRoomSelectMeta(network = network, subtitle = subtitle)
    }

    fun lastMessageTime(roomId: RoomId): Long? = roomIndex[roomId]?.lastMessage

    fun nameFilter(searchQuery: String): RoomListFilter {
        val normalized = searchQuery.normalizedForSearch()
        val byName = RoomListFilter.NormalizedMatchRoomName(searchQuery)
        if (normalized.isEmpty() || chatOverrides.isEmpty()) return byName
        val matchingRooms = buildSet {
            chatOverrides.forEach { (roomId, override) ->
                if (override.name?.normalizedForSearch()?.contains(normalized) == true) {
                    addAll(chatRooms(roomId))
                }
            }
        }
        return if (matchingRooms.isEmpty()) {
            byName
        } else {
            RoomListFilter.any(byName, RoomListFilter.Identifiers(matchingRooms.toList()))
        }
    }

    companion object {
        val Empty = OmniaRoomSelectData()

        suspend fun load(client: MatrixClient): OmniaRoomSelectData {
            val catalog = OmniaRoomCatalog.load(client)
            return OmniaRoomSelectData(
                hidden = catalog.hidden,
                folders = catalog.folders,
                mergedChats = catalog.mergedChats,
                chatOverrides = catalog.chatOverrides,
                roomIndex = catalog.roomIndex,
            )
        }
    }
}

private fun String.normalizedForSearch(): String =
    Normalizer.normalize(trim(), Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "").lowercase()
