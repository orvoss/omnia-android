/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.search.MessageSearch
import io.element.android.libraries.matrix.api.search.MessageSearchPaginationState
import io.element.android.libraries.matrix.api.search.MessageSearchResult
import io.element.android.libraries.matrix.api.search.MessageSearchService
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

/**
 * Omnia: message search inside one chat ([roomIds] are its rooms: a merged chat has several). Each room is searched on
 * the phone's index (when [localAvailable]; else only on the server) and on omnia's server ([server]), and the
 * results of all rooms are put together. [scope] is the lifetime of the search, as for
 * [MessageSearchService.createMessageSearch].
 */
fun omniaChatMessageSearch(
    service: MessageSearchService,
    localAvailable: Boolean,
    server: OmniaServerSearch,
    scope: CoroutineScope,
    roomIds: List<RoomId>,
): MessageSearch {
    val perRoom = roomIds.distinct().map { roomId ->
        val local = if (localAvailable) service.createMessageSearch(scope, roomId) else OmniaNoLocalMessageSearch
        local.withOmniaServerSearch(server, scope, roomId)
    }
    return perRoom.singleOrNull() ?: OmniaMultiRoomMessageSearch(perRoom, scope)
}

/** The phone's search when it has no index: never finds anything, so the server's results stand alone. */
internal object OmniaNoLocalMessageSearch : MessageSearch {
    override val results: StateFlow<ImmutableList<MessageSearchResult>> = MutableStateFlow(persistentListOf())
    override val paginationState: StateFlow<MessageSearchPaginationState> = MutableStateFlow(MessageSearchPaginationState.Idle(endReached = true))
    override suspend fun setQuery(query: String): Result<Unit> = Result.success(Unit)
    override suspend fun paginate(): Result<Unit> = Result.success(Unit)
}

/** Several searches (one per room of a merged chat) as one: their results together, each paged on its own. */
internal class OmniaMultiRoomMessageSearch(
    private val parts: List<MessageSearch>,
    scope: CoroutineScope,
) : MessageSearch {
    init {
        require(parts.isNotEmpty()) { "No search to combine" }
    }

    override val results: StateFlow<ImmutableList<MessageSearchResult>> = combine(parts.map { it.results }) { all ->
        all.asSequence().flatMap { it.asSequence() }.distinctBy { it.eventId }.toList().toImmutableList()
    }.stateIn(scope, SharingStarted.Eagerly, persistentListOf())

    override val paginationState: StateFlow<MessageSearchPaginationState> = combine(parts.map { it.paginationState }) { all ->
        if (all.any { it is MessageSearchPaginationState.Loading }) {
            MessageSearchPaginationState.Loading
        } else {
            MessageSearchPaginationState.Idle(endReached = all.all { (it as MessageSearchPaginationState.Idle).endReached })
        }
    }.stateIn(scope, SharingStarted.Eagerly, MessageSearchPaginationState.Idle(endReached = false))

    override suspend fun setQuery(query: String): Result<Unit> = coroutineScope {
        // One room failing doesn't fail the search while another answers.
        val answers = parts.map { part -> async { part.setQuery(query) } }.awaitAll()
        answers.firstOrNull { it.isSuccess } ?: answers.first()
    }

    override suspend fun paginate(): Result<Unit> = coroutineScope {
        val answers = parts
            .filter { (it.paginationState.value as? MessageSearchPaginationState.Idle)?.endReached == false }
            .map { part -> async { part.paginate() } }
            .awaitAll()
        answers.firstOrNull { it.isSuccess } ?: answers.firstOrNull() ?: Result.success(Unit)
    }
}
