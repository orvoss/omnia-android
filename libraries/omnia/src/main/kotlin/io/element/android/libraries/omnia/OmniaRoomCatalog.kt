/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.RoomId

/**
 * A read-only snapshot of a session's Omnia chat metadata (hidden chats/folders, merged chats, custom names/photos,
 * and the server's room map), for AppScope screens like Share / Forward that work across sessions without a
 * SessionScope DI graph.
 */
data class OmniaRoomCatalog(
    val hidden: OmniaHiddenItems = OmniaHiddenItems(),
    val folders: List<OmniaFolder> = emptyList(),
    val mergedChats: List<List<RoomId>> = emptyList(),
    val chatOverrides: Map<RoomId, OmniaChatOverride> = emptyMap(),
    val roomIndex: Map<RoomId, OmniaRoomFacts> = emptyMap(),
) {
    companion object {
        suspend fun load(client: MatrixClient): OmniaRoomCatalog {
            suspend fun read(type: String): String? = runCatching { client.getAccountData(type).getOrNull() }.getOrNull()
            return OmniaRoomCatalog(
                hidden = read(OmniaHidden.EVENT_TYPE)?.let(OmniaHidden::parse) ?: OmniaHiddenItems(),
                folders = read(OmniaFolders.EVENT_TYPE)?.let(OmniaFolders::parse).orEmpty(),
                mergedChats = read(OmniaMergedChats.EVENT_TYPE)?.let(OmniaMergedChats::parse).orEmpty(),
                chatOverrides = read(OmniaChatOverrides.EVENT_TYPE)?.let(OmniaChatOverrides::parse).orEmpty(),
                roomIndex = read(AccountDataOmniaRoomIndex.EVENT_TYPE)?.let(AccountDataOmniaRoomIndex::parse).orEmpty(),
            )
        }
    }
}
