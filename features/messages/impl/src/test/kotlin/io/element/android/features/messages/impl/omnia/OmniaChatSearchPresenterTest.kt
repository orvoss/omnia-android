/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.messages.impl.omnia

import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import app.cash.molecule.RecompositionMode
import app.cash.molecule.moleculeFlow
import app.cash.turbine.ReceiveTurbine
import app.cash.turbine.test
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.search.MessageSearchPaginationState
import io.element.android.libraries.matrix.api.search.MessageSearchResult
import io.element.android.libraries.matrix.api.timeline.item.event.ProfileDetails
import io.element.android.libraries.matrix.test.search.FakeMessageSearch
import io.element.android.libraries.matrix.test.timeline.aMessageContent
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.test.runTest
import org.junit.Test

class OmniaChatSearchPresenterTest {
    private val me = UserId("@me:server")

    private fun result(id: String, sender: String, body: String, timestamp: Long) = MessageSearchResult(
        roomId = RoomId("!room:server"),
        eventId = EventId("\$$id"),
        senderId = UserId(sender),
        senderProfile = ProfileDetails.Ready("Name of $id", false, null, null),
        content = aMessageContent(body = body),
        timestamp = timestamp,
    )

    private suspend fun ReceiveTurbine<OmniaChatSearchState>.awaitState(predicate: (OmniaChatSearchState) -> Boolean): OmniaChatSearchState {
        while (true) {
            val item = awaitItem()
            if (predicate(item)) return item
        }
    }

    @Test
    fun `no search is made until the screen opens, and it is closed with the screen`() = runTest {
        val search = FakeMessageSearch()
        var created = 0
        moleculeFlow(RecompositionMode.Immediate) {
            presentOmniaChatSearch(createSearch = {
                created++
                search
            }, isMe = { it == me }, debounceMillis = 0)
        }.test {
            val initial = awaitItem()
            assertThat(initial.isShown).isFalse()
            assertThat(created).isEqualTo(0)
            initial.eventSink(OmniaChatSearchEvent.Open)
            val opened = awaitState { it.isShown }
            assertThat(opened.results).isEmpty()
            assertThat(opened.isLoading).isFalse()
            // Nothing is asked of the SDK for an empty field.
            assertThat(search.setQueryCallCount).isEqualTo(0)
            opened.eventSink(OmniaChatSearchEvent.Close)
            awaitState { !it.isShown }
            assertThat(created).isEqualTo(1)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `typing searches and shows the results newest first, the user's own as empty names`() = runTest {
        val search = FakeMessageSearch()
        moleculeFlow(RecompositionMode.Immediate) {
            presentOmniaChatSearch(createSearch = { search }, isMe = { it == me }, debounceMillis = 0)
        }.test {
            awaitItem().eventSink(OmniaChatSearchEvent.Open)
            val opened = awaitState { it.isShown }
            opened.queryState.setTextAndPlaceCursorAtEnd("dinner ")
            awaitState { it.query == "dinner" }
            assertThat(search.lastQuery).isEqualTo("dinner")
            search.emitResults(
                listOf(
                    result("old", "@ann:server", "dinner on Friday", 10),
                    result("mine", me.value, "dinner sounds good", 30),
                    result("new", "@bob:server", "Dinner at 7", 20),
                ).toImmutableList()
            )
            search.emitPaginationState(MessageSearchPaginationState.Idle(endReached = true))
            val found = awaitState { it.results.size == 3 }
            assertThat(found.results.map { it.eventId.value }).containsExactly("\$mine", "\$new", "\$old").inOrder()
            assertThat(found.results.first().senderName).isEmpty()
            assertThat(found.results[1].senderName).isEqualTo("Name of new")
            assertThat(found.results[1].body).isEqualTo("Dinner at 7")
            assertThat(found.isLoading).isFalse()
            assertThat(found.failed).isFalse()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `no results at the end of the search is not loading`() = runTest {
        val search = FakeMessageSearch()
        moleculeFlow(RecompositionMode.Immediate) {
            presentOmniaChatSearch(createSearch = { search }, isMe = { false }, debounceMillis = 0)
        }.test {
            awaitItem().eventSink(OmniaChatSearchEvent.Open)
            awaitState { it.isShown }.queryState.setTextAndPlaceCursorAtEnd("nothing")
            search.emitPaginationState(MessageSearchPaginationState.Idle(endReached = true))
            val none = awaitState { it.query == "nothing" && !it.isLoading }
            assertThat(none.results).isEmpty()
            assertThat(none.failed).isFalse()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `a failed search is reported`() = runTest {
        val search = FakeMessageSearch(setQueryResult = { Result.failure(IllegalStateException("no index")) })
        moleculeFlow(RecompositionMode.Immediate) {
            presentOmniaChatSearch(createSearch = { search }, isMe = { false }, debounceMillis = 0)
        }.test {
            awaitItem().eventSink(OmniaChatSearchEvent.Open)
            awaitState { it.isShown }.queryState.setTextAndPlaceCursorAtEnd("x")
            val failed = awaitState { it.failed }
            assertThat(failed.isLoading).isFalse()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `clearing the field clears the results and closing forgets the query`() = runTest {
        val search = FakeMessageSearch()
        moleculeFlow(RecompositionMode.Immediate) {
            presentOmniaChatSearch(createSearch = { search }, isMe = { false }, debounceMillis = 0)
        }.test {
            awaitItem().eventSink(OmniaChatSearchEvent.Open)
            val opened = awaitState { it.isShown }
            opened.queryState.setTextAndPlaceCursorAtEnd("hello")
            awaitState { it.query == "hello" }
            search.emitResults(listOf(result("a", "@ann:server", "hello", 1)).toImmutableList())
            search.emitPaginationState(MessageSearchPaginationState.Idle(endReached = true))
            awaitState { it.results.size == 1 }
            opened.queryState.setTextAndPlaceCursorAtEnd("")
            val cleared = awaitState { it.query == "" }
            assertThat(cleared.results).isEmpty()
            assertThat(search.lastQuery).isEqualTo("")
            cleared.eventSink(OmniaChatSearchEvent.Close)
            val closed = awaitState { !it.isShown }
            assertThat(closed.queryState.text.toString()).isEmpty()
            assertThat(closed.query.orEmpty()).isEmpty()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `few results ask for more pages until the end`() = runTest {
        val search = FakeMessageSearch()
        moleculeFlow(RecompositionMode.Immediate) {
            presentOmniaChatSearch(createSearch = { search }, isMe = { false }, debounceMillis = 0)
        }.test {
            awaitItem().eventSink(OmniaChatSearchEvent.Open)
            awaitState { it.isShown }.queryState.setTextAndPlaceCursorAtEnd("rare")
            awaitState { it.query == "rare" }
            // The SDK's room filter leaves few results per page, so the presenter pages on its own.
            awaitState { search.paginateCallCount >= 1 }
            assertThat(search.paginateCallCount).isAtLeast(1)
            cancelAndIgnoreRemainingEvents()
        }
    }
}
