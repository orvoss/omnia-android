/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2024, 2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.home.impl.search

import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import io.element.android.features.home.impl.datasource.RoomListRoomSummaryFactory
import io.element.android.features.home.impl.model.RoomListRoomSummary
import io.element.android.features.home.impl.omnia.withChatOverrides
import io.element.android.libraries.core.coroutine.CoroutineDispatchers
import io.element.android.libraries.matrix.api.roomlist.RoomList
import io.element.android.libraries.matrix.api.roomlist.RoomListFilter
import io.element.android.libraries.matrix.api.roomlist.RoomListService
import io.element.android.libraries.matrix.api.roomlist.updateVisibleRange
import io.element.android.libraries.omnia.OmniaChatOverrides
import io.element.android.libraries.omnia.OmniaFolders
import io.element.android.libraries.omnia.OmniaGoneRooms
import io.element.android.libraries.omnia.OmniaHidden
import io.element.android.libraries.omnia.OmniaMergedChats
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn

private const val PAGE_SIZE = 30

@AssistedInject
class RoomListSearchDataSource(
    @Assisted coroutineScope: CoroutineScope,
    roomListService: RoomListService,
    coroutineDispatchers: CoroutineDispatchers,
    roomSummaryFactory: RoomListRoomSummaryFactory,
    // Omnia: hidden chats don't show in search.
    private val omniaHidden: OmniaHidden,
    private val omniaChatOverrides: OmniaChatOverrides,
    private val omniaFolders: OmniaFolders,
    private val omniaMergedChats: OmniaMergedChats,
    private val omniaGoneRooms: OmniaGoneRooms,
) {
    @AssistedFactory
    interface Factory {
        fun create(coroutineScope: CoroutineScope): RoomListSearchDataSource
    }

    private val roomList = roomListService.createRoomList(
        pageSize = PAGE_SIZE,
        source = RoomList.Source.All,
        coroutineScope = coroutineScope
    )

    val loadingState = roomList.loadingState

    val roomSummaries: Flow<ImmutableList<RoomListRoomSummary>> = combine(
        roomList.summaries,
        combine(omniaHidden.hidden, omniaGoneRooms.gone, ::Pair),
        omniaFolders.folders,
        omniaMergedChats.chats,
        omniaChatOverrides.overrides,
    ) { roomSummaries, (hidden, gone), folders, mergedChats, chatOverrides ->
        roomSummaries
            .filterNot { summary ->
                summary.roomId in gone ||
                    OmniaHidden.isHidden(
                        hidden,
                        folders,
                        OmniaMergedChats.roomsMergedWith(mergedChats, summary.roomId).ifEmpty { listOf(summary.roomId) },
                    )
            }
            .map(roomSummaryFactory::create)
            // Omnia: chats show the names and photos the owner gave them.
            .withChatOverrides(chatOverrides)
            .toImmutableList()
    }
        .flowOn(coroutineDispatchers.computation)

    suspend fun updateVisibleRange(visibleRange: IntRange) {
        roomList.updateVisibleRange(visibleRange)
    }

    suspend fun setSearchQuery(searchQuery: String, additionalFilters: RoomListFilter?) = coroutineScope {
        val filter = if (searchQuery.isBlank()) {
            RoomListFilter.None
        } else {
            // Omnia: also finds chats by the names the owner gave them.
            val nameFilter = omniaNameFilter(searchQuery)
            if (additionalFilters != null) {
                RoomListFilter.all(additionalFilters, nameFilter)
            } else {
                nameFilter
            }
        }
        roomList.updateFilter(filter)
    }

    private fun omniaNameFilter(searchQuery: String): RoomListFilter {
        val query = searchQuery.omniaNormalizedForSearch()
        val renamed = omniaChatOverrides.overrides.value
            .filter { (_, override) -> override.name?.omniaNormalizedForSearch()?.contains(query) == true }
            .keys.toList()
        val byName = RoomListFilter.NormalizedMatchRoomName(searchQuery)
        return if (renamed.isEmpty()) byName else RoomListFilter.any(byName, RoomListFilter.Identifiers(renamed))
    }
}

/** Omnia: lower case without accents, like the SDK's room name matching. */
private fun String.omniaNormalizedForSearch(): String =
    java.text.Normalizer.normalize(trim(), java.text.Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "").lowercase()
