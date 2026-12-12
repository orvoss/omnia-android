/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.startchat.impl.omnia

import com.google.common.truth.Truth.assertThat
import io.element.android.features.startchat.impl.FakeStartChatNavigator
import io.element.android.libraries.matrix.api.core.RoomIdOrAlias
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.omnia.OmniaBridgeContact
import io.element.android.libraries.omnia.OmniaBridgeException
import io.element.android.libraries.omnia.OmniaBridgeLogins
import io.element.android.libraries.omnia.OmniaNetwork
import io.element.android.libraries.omnia.OmniaNewChatError
import io.element.android.libraries.omnia.OmniaServiceStatus
import io.element.android.tests.testutils.test
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class OmniaNewChatPresenterTest {
    private val ann = OmniaBridgeContact("1", "Ann Lee", null, listOf("+61400111222"), null, null)
    private val bob = OmniaBridgeContact("2", "Bob Stone", null, listOf("+61400333444"), null, "!bob:omnia.test")

    @Test
    fun `no networks are offered when the server has no provisioning`() = runTest {
        val presenter = createPresenter(logins = FakeLogins(available = null))
        presenter.test {
            assertThat(awaitUntil { it.networks != null }.networks).isEmpty()
        }
    }

    @Test
    fun `a single network is chosen at once and its contacts are listed`() = runTest {
        val presenter = createPresenter(logins = FakeLogins(available = setOf("whatsapp", "discord"), contacts = listOf(ann, bob)))
        presenter.test {
            val state = awaitUntil { it.network != null && it.people.size == 2 }
            assertThat(state.networks).containsExactly(OmniaNetwork.WhatsApp)
            assertThat(state.backGoesToNetworks).isFalse()
        }
    }

    @Test
    fun `with several networks the user picks one`() = runTest {
        val presenter = createPresenter(logins = FakeLogins(available = setOf("whatsapp", "telegram")))
        presenter.test {
            val list = awaitUntil { it.networks != null }
            assertThat(list.networks).containsExactly(OmniaNetwork.WhatsApp, OmniaNetwork.Telegram).inOrder()
            assertThat(list.network).isNull()
            list.eventSink(OmniaNewChatEvent.SelectNetwork(OmniaNetwork.Telegram))
            val picked = awaitUntil { it.network == OmniaNetwork.Telegram }
            assertThat(picked.backGoesToNetworks).isTrue()
            picked.eventSink(OmniaNewChatEvent.SelectNetwork(null))
            assertThat(awaitUntil { it.network == null }.query).isEmpty()
        }
    }

    @Test
    fun `typing filters the contacts and searches after a pause`() = runTest {
        val searched = mutableListOf<String>()
        val presenter = createPresenter(
            logins = FakeLogins(available = setOf("whatsapp"), contacts = listOf(ann, bob), search = { searched += it; listOf(ann.copy(id = "9", name = "Ann Other")) }),
        )
        presenter.test {
            awaitUntil { it.people.size == 2 }.eventSink(OmniaNewChatEvent.UpdateQuery("ann"))
            val typing = awaitUntil { it.query == "ann" }
            assertThat(typing.people.map { it.name }).containsExactly("Ann Lee")
            advanceTimeBy(SEARCH_DEBOUNCE_MS + 10)
            val result = awaitUntil { it.people.size == 2 && !it.isSearching }
            assertThat(result.people.map { it.name }).containsExactly("Ann Lee", "Ann Other").inOrder()
            assertThat(searched).containsExactly("ann")
        }
    }

    @Test
    fun `typed text starts a chat and opens its room`() = runTest {
        val created = mutableListOf<String>()
        val opened = mutableListOf<RoomIdOrAlias>()
        val done = CompletableDeferred<Unit>()
        val presenter = createPresenter(
            logins = FakeLogins(available = setOf("whatsapp"), createDm = { created += it; Result.success(bob.copy(dmRoomMxid = "!new:omnia.test")) }),
            navigator = FakeStartChatNavigator(openRoomLambda = { id, _ -> opened += id; done.complete(Unit) }),
        )
        presenter.test {
            awaitUntil { it.network != null }.eventSink(OmniaNewChatEvent.UpdateQuery("+61 (400) 111-222"))
            awaitUntil { it.query.isNotEmpty() }.eventSink(OmniaNewChatEvent.StartWithTyped)
            done.await()
            assertThat(created).containsExactly("+61400111222")
            assertThat(opened.single().identifier).isEqualTo("!new:omnia.test")
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `a contact that already has a chat opens it without creating one`() = runTest {
        val created = mutableListOf<String>()
        val opened = mutableListOf<RoomIdOrAlias>()
        val done = CompletableDeferred<Unit>()
        val presenter = createPresenter(
            logins = FakeLogins(available = setOf("whatsapp"), contacts = listOf(bob), createDm = { created += it; Result.failure(IllegalStateException()) }),
            navigator = FakeStartChatNavigator(openRoomLambda = { id, _ -> opened += id; done.complete(Unit) }),
        )
        presenter.test {
            awaitUntil { it.people.isNotEmpty() }.eventSink(OmniaNewChatEvent.StartWith(bob))
            done.await()
            assertThat(created).isEmpty()
            assertThat(opened.single().identifier).isEqualTo("!bob:omnia.test")
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `a bridge error is shown and can be dismissed`() = runTest {
        val presenter = createPresenter(
            logins = FakeLogins(
                available = setOf("whatsapp"),
                createDm = { Result.failure(OmniaBridgeException("No such user", errcode = "M_NOT_FOUND", status = 404)) },
            ),
        )
        presenter.test {
            awaitUntil { it.network != null }.eventSink(OmniaNewChatEvent.UpdateQuery("+1"))
            awaitUntil { it.query == "+1" }.eventSink(OmniaNewChatEvent.StartWithTyped)
            val failed = awaitUntil { it.error != null }
            assertThat(failed.error).isEqualTo(OmniaNewChatError.NotFound)
            assertThat(failed.isStarting).isFalse()
            failed.eventSink(OmniaNewChatEvent.DismissError)
            assertThat(awaitUntil { it.error == null }.query).isEqualTo("+1")
        }
    }

    private suspend fun app.cash.turbine.ReceiveTurbine<OmniaNewChatState>.awaitUntil(
        predicate: (OmniaNewChatState) -> Boolean,
    ): OmniaNewChatState {
        while (true) {
            val state = awaitItem()
            if (predicate(state)) return state
        }
    }

    private fun TestScope.createPresenter(
        logins: OmniaBridgeLogins,
        navigator: FakeStartChatNavigator = FakeStartChatNavigator(),
    ) = OmniaNewChatPresenter(
        navigator = navigator,
        bridgeLogins = logins,
        serviceStatus = OmniaServiceStatus(
            client = FakeMatrixClient(getAccountDataLambda = { Result.success(null) }),
            sessionCoroutineScope = backgroundScope,
        ),
    )
}

private class FakeLogins(
    private val available: Set<String>?,
    private val contacts: List<OmniaBridgeContact> = emptyList(),
    private val search: (String) -> List<OmniaBridgeContact> = { emptyList() },
    private val createDm: (String) -> Result<OmniaBridgeContact> = { Result.failure(OmniaBridgeException("not available")) },
) : OmniaBridgeLogins by OmniaBridgeLogins.None {
    override suspend fun available() = available
    override suspend fun contacts(bridge: String) = Result.success(contacts)
    override suspend fun searchUsers(bridge: String, query: String) = Result.success(search(query))
    override suspend fun createDm(bridge: String, identifier: String) = createDm(identifier)
}
