/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.home.impl.omnia

import com.google.common.truth.Truth.assertThat
import io.element.android.features.home.impl.FakeDateTimeObserver
import io.element.android.features.home.impl.datasource.RoomListDataSource
import io.element.android.features.home.impl.datasource.aRoomListRoomSummaryFactory
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.omnia.NoOmniaMessageScheduler
import io.element.android.libraries.omnia.OmniaBridgeAccount
import io.element.android.libraries.omnia.OmniaBridgeException
import io.element.android.libraries.omnia.OmniaBridgeLogins
import io.element.android.libraries.omnia.OmniaGoneRooms
import io.element.android.libraries.omnia.OmniaLinkState
import io.element.android.libraries.omnia.OmniaLoginFlow
import io.element.android.libraries.omnia.OmniaLoginStep
import io.element.android.libraries.omnia.OmniaNetwork
import io.element.android.libraries.omnia.OmniaRoomIndex
import io.element.android.libraries.omnia.OmniaTelegramExtras
import io.element.android.services.analytics.test.FakeAnalyticsService
import io.element.android.tests.testutils.test
import io.element.android.tests.testutils.testCoroutineDispatchers
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Test

private class FakeAccountsBridgeLogins(
    var accountsByBridge: MutableMap<String, List<OmniaBridgeAccount>> = mutableMapOf(),
    var availableBridges: Set<String>? = setOf("whatsapp", "discord"),
    var flowsByBridge: Map<String, List<OmniaLoginFlow>> = mapOf(
        "whatsapp" to listOf(OmniaLoginFlow("phone", "Phone", ""), OmniaLoginFlow("qr", "QR", "")),
    ),
) : OmniaBridgeLogins {
    val loggedOutAccounts = mutableListOf<Pair<String, String>>()
    var cacheCleared = 0

    override suspend fun available(): Set<String>? = availableBridges
    override fun clearCache() {
        cacheCleared++
    }

    override suspend fun accounts(bridge: String): Result<List<OmniaBridgeAccount>> =
        Result.success(accountsByBridge[bridge].orEmpty())

    override suspend fun logOutAccount(bridge: String, loginId: String): Result<Unit> {
        loggedOutAccounts += bridge to loginId
        accountsByBridge[bridge] = accountsByBridge[bridge].orEmpty().filterNot { it.id == loginId }
        return Result.success(Unit)
    }

    override suspend fun flows(bridge: String) = Result.success(flowsByBridge[bridge].orEmpty())
    override suspend fun start(bridge: String, flowId: String) = Result.failure<OmniaLoginStep>(OmniaBridgeException("not used"))
    override suspend fun submitUserInput(bridge: String, loginId: String, stepId: String, values: Map<String, String>) =
        Result.failure<OmniaLoginStep>(OmniaBridgeException("not used"))

    override suspend fun submitCookies(bridge: String, loginId: String, stepId: String, values: Map<String, String>) =
        Result.failure<OmniaLoginStep>(OmniaBridgeException("not used"))

    override suspend fun waitDisplay(bridge: String, loginId: String, stepId: String) =
        Result.failure<OmniaLoginStep>(OmniaBridgeException("not used"))

    override suspend fun cancelStep(bridge: String, loginId: String, stepId: String) =
        Result.failure<OmniaLoginStep>(OmniaBridgeException("not used"))

    override suspend fun cancelLogin(bridge: String, loginId: String) = Result.success(Unit)
    override suspend fun discordToken(token: String) = Result.success(Unit)
}

class OmniaAccountsPresenterTest {
    private fun TestScope.createPresenter(bridgeLogins: OmniaBridgeLogins): OmniaAccountsPresenter {
        val client = FakeMatrixClient()
        val roomListDataSource = RoomListDataSource(
            roomListService = client.roomListService,
            roomListRoomSummaryFactory = aRoomListRoomSummaryFactory(),
            coroutineDispatchers = testCoroutineDispatchers(),
            notificationSettingsService = client.notificationSettingsService,
            sessionCoroutineScope = backgroundScope,
            dateTimeObserver = FakeDateTimeObserver(),
            analyticsService = FakeAnalyticsService(),
            omnia = OmniaRoomListArranger(
                roomListService = client.roomListService,
                coroutineDispatchers = testCoroutineDispatchers(),
                sessionCoroutineScope = backgroundScope,
                omniaFilter = OmniaRoomListFilter(),
                omniaArchive = anOmniaArchive(),
                omniaMergedChats = anOmniaMergedChats(),
                omniaFolders = anOmniaFolders(),
                omniaHidden = anOmniaHidden(),
                omniaContacts = anOmniaContacts(),
                omniaChatOverrides = anOmniaChatOverrides(),
                omniaReminders = anOmniaReminders(),
                omniaTranslations = NoOmniaTranslations,
                omniaMessageTimes = InMemoryOmniaMessageTimes(),
                omniaMessageScheduler = NoOmniaMessageScheduler,
                omniaRoomIndex = OmniaRoomIndex.None,
                omniaGoneRooms = OmniaGoneRooms.None,
                omniaTelegramExtras = OmniaTelegramExtras.None,
                omniaChatsSentIn = OmniaChatsSentIn.None,
                omniaTyping = OmniaChatListTyping.None,
            ),
        )
        return OmniaAccountsPresenter(
            client = client,
            roomListDataSource = roomListDataSource,
            networkNotifications = anOmniaNetworkNotifications(),
            serviceStatus = anOmniaServiceStatus(),
            bridgeLogins = bridgeLogins,
        )
    }

    @Test
    fun `managing a network loads live accounts in-app without opening a bot chat`() = runTest {
        val accountA = OmniaBridgeAccount(id = "61400", name = "+61 400", state = OmniaLinkState.Connected)
        val accountB = OmniaBridgeAccount(id = "61411", name = "Work", state = OmniaLinkState.NeedsLogin, message = "Expired")
        val bridgeLogins = FakeAccountsBridgeLogins(
            accountsByBridge = mutableMapOf("whatsapp" to listOf(accountA, accountB)),
        )
        createPresenter(bridgeLogins).test {
            val initial = awaitItem()
            initial.eventSink(OmniaAccountsEvent.ShowNetwork(OmniaNetwork.WhatsApp))

            var loaded: OmniaAccountsState
            do {
                loaded = awaitItem()
            } while (loaded.networkAccounts !is OmniaAccountsState.NetworkAccounts.Loaded)

            assertThat(loaded.isShown).isTrue()
            assertThat(loaded.managingNetwork).isEqualTo(OmniaNetwork.WhatsApp)
            assertThat(loaded.openRoom).isNull()
            assertThat((loaded.networkAccounts as OmniaAccountsState.NetworkAccounts.Loaded).accounts)
                .containsExactly(accountA, accountB).inOrder()

            // Logging out one specific account removes only that account and reloads the list.
            loaded.eventSink(OmniaAccountsEvent.LogOut(OmniaNetwork.WhatsApp, accountId = "61411", accountName = "Work"))
            val confirming = awaitItem()
            assertThat(confirming.logOut?.accountId).isEqualTo("61411")
            assertThat(confirming.logOut?.accountName).isEqualTo("Work")

            confirming.eventSink(OmniaAccountsEvent.ConfirmLogOut)
            var afterLogOut: OmniaAccountsState
            do {
                afterLogOut = awaitItem()
            } while (afterLogOut.logOut != null || (afterLogOut.networkAccounts as? OmniaAccountsState.NetworkAccounts.Loaded)?.accounts?.size != 1)

            assertThat(bridgeLogins.loggedOutAccounts).containsExactly("whatsapp" to "61411")
            assertThat((afterLogOut.networkAccounts as OmniaAccountsState.NetworkAccounts.Loaded).accounts)
                .containsExactly(accountA)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `logging in always opens the in-app login window rather than redirecting to a bot`() = runTest {
        val bridgeLogins = FakeAccountsBridgeLogins(availableBridges = emptySet())
        createPresenter(bridgeLogins).test {
            val initial = awaitItem()
            initial.eventSink(OmniaAccountsEvent.LogIn(OmniaNetwork.WhatsApp))

            var state: OmniaAccountsState
            do {
                state = awaitItem()
            } while (state.login?.content !is OmniaLoginContent.Flows)

            assertThat(state.openRoom).isNull()
            assertThat(state.login?.network).isEqualTo(OmniaNetwork.WhatsApp)
            cancelAndIgnoreRemainingEvents()
        }
    }
}
