/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.search.MessageSearchPaginationState
import io.element.android.libraries.matrix.api.search.MessageSearchResult
import io.element.android.libraries.matrix.api.timeline.item.event.ProfileDetails
import io.element.android.libraries.matrix.test.search.FakeMessageSearch
import io.element.android.libraries.matrix.test.search.FakeMessageSearchService
import io.element.android.libraries.matrix.test.timeline.aMessageContent
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class OmniaChatSearchTest {
    private fun result(room: String, id: String, timestamp: Long) = MessageSearchResult(
        roomId = RoomId(room),
        eventId = EventId("\$$id"),
        senderId = UserId("@a:server"),
        senderProfile = ProfileDetails.Unavailable,
        content = aMessageContent(body = "text $id"),
        timestamp = timestamp,
    )

    @Test
    fun `the rooms of a merged chat are searched together`() = runTest(UnconfinedTestDispatcher()) {
        val one = FakeMessageSearch()
        val two = FakeMessageSearch()
        val search = OmniaMultiRoomMessageSearch(listOf(one, two), backgroundScope)

        assertThat(search.setQuery("hello").isSuccess).isTrue()
        assertThat(one.lastQuery).isEqualTo("hello")
        assertThat(two.lastQuery).isEqualTo("hello")

        one.emitResults(listOf(result("!1:s", "a", 10), result("!1:s", "dup", 5)).toImmutableList())
        two.emitResults(listOf(result("!2:s", "b", 20), result("!1:s", "dup", 5)).toImmutableList())
        assertThat(search.results.value.map { it.eventId.value }).containsExactly("\$a", "\$dup", "\$b")
    }

    @Test
    fun `paging goes on until every room has no more`() = runTest(UnconfinedTestDispatcher()) {
        val one = FakeMessageSearch()
        val two = FakeMessageSearch()
        val search = OmniaMultiRoomMessageSearch(listOf(one, two), backgroundScope)

        one.emitPaginationState(MessageSearchPaginationState.Idle(endReached = true))
        assertThat(search.paginationState.value).isEqualTo(MessageSearchPaginationState.Idle(endReached = false))
        search.paginate()
        // Only the room that has more is asked.
        assertThat(one.paginateCallCount).isEqualTo(0)
        assertThat(two.paginateCallCount).isEqualTo(1)

        two.emitPaginationState(MessageSearchPaginationState.Loading)
        assertThat(search.paginationState.value).isEqualTo(MessageSearchPaginationState.Loading)
        two.emitPaginationState(MessageSearchPaginationState.Idle(endReached = true))
        assertThat(search.paginationState.value).isEqualTo(MessageSearchPaginationState.Idle(endReached = true))
    }

    @Test
    fun `one room failing doesn't fail the search of a merged chat`() = runTest(UnconfinedTestDispatcher()) {
        val broken = FakeMessageSearch(setQueryResult = { Result.failure(IllegalStateException("no")) })
        val fine = FakeMessageSearch()
        val search = OmniaMultiRoomMessageSearch(listOf(broken, fine), backgroundScope)
        assertThat(search.setQuery("x").isSuccess).isTrue()
        val allBroken = OmniaMultiRoomMessageSearch(listOf(broken), backgroundScope)
        assertThat(allBroken.setQuery("x").isFailure).isTrue()
    }

    @Test
    fun `without the phone's index only the server is searched`() = runTest(UnconfinedTestDispatcher()) {
        val service = FakeMessageSearchService()
        val server = object : OmniaServerSearch {
            val asked = mutableListOf<RoomId?>()
            override suspend fun search(query: String, roomId: RoomId?, nextBatch: String?): OmniaServerSearchPage {
                asked += roomId
                return OmniaServerSearchPage(listOf(result(roomId!!.value, "from-server", 1)), nextBatch = null)
            }
        }
        val search = omniaChatMessageSearch(service, localAvailable = false, server = server, scope = backgroundScope, roomIds = listOf(RoomId("!1:s")))
        assertThat(search.setQuery("hello").isSuccess).isTrue()
        assertThat(service.createMessageSearchCallCount).isEqualTo(0)
        assertThat(server.asked).containsExactly(RoomId("!1:s"))
        assertThat(search.results.value.map { it.eventId.value }).containsExactly("\$from-server")
        assertThat(search.paginationState.value).isEqualTo(MessageSearchPaginationState.Idle(endReached = true))
    }

    @Test
    fun `with the index each room gets its own search, scoped to the room`() = runTest(UnconfinedTestDispatcher()) {
        val service = FakeMessageSearchService()
        omniaChatMessageSearch(service, localAvailable = true, server = OmniaServerSearch.None, scope = backgroundScope, roomIds = listOf(RoomId("!1:s"), RoomId("!2:s")))
        assertThat(service.createMessageSearchCallCount).isEqualTo(2)
        assertThat(service.lastRoomId).isEqualTo(RoomId("!2:s"))
    }
}
