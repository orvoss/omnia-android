/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.home.impl.omnia

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.todevice.CustomToDeviceMessage
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.omnia.AccountDataOmniaRoomIndex
import io.element.android.libraries.omnia.NoOmniaMessageScheduler
import io.element.android.libraries.omnia.NoOmniaThemeMoveOver
import io.element.android.libraries.omnia.OmniaAppearanceSync
import io.element.android.libraries.omnia.OmniaBottomBarLayout
import io.element.android.libraries.omnia.OmniaChatFeaturesProvider
import io.element.android.libraries.omnia.OmniaChatOverrides
import io.element.android.libraries.omnia.OmniaChatThemes
import io.element.android.libraries.omnia.OmniaContacts
import io.element.android.libraries.omnia.OmniaEncryptedReactionWatcher
import io.element.android.libraries.omnia.OmniaFolders
import io.element.android.libraries.omnia.OmniaHidden
import io.element.android.libraries.omnia.OmniaMergedChats
import io.element.android.libraries.omnia.OmniaNetworkNotifications
import io.element.android.libraries.omnia.OmniaNoteToSelf
import io.element.android.libraries.omnia.OmniaPlaybackSettings
import io.element.android.libraries.omnia.OmniaReactionFavouritesProvider
import io.element.android.libraries.omnia.OmniaRelayReceiver
import io.element.android.libraries.omnia.OmniaReportedAds
import io.element.android.libraries.omnia.OmniaRoomFacts
import io.element.android.libraries.omnia.OmniaRoomIndex
import io.element.android.libraries.omnia.OmniaServiceStatus
import io.element.android.libraries.omnia.OmniaSyncedThemes
import io.element.android.libraries.omnia.OmniaTelegramExtras
import io.element.android.services.appnavstate.test.FakeAppForegroundStateService
import io.element.android.tests.testutils.testCoroutineDispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class OmniaLiveSyncRefreshTest {
    @Test
    fun `refreshAll runs the stores side by side, a few at a time, and a failure doesn't stop the rest`() = runTest {
        var running = 0
        var mostAtOnce = 0
        val done = mutableListOf<String>()
        val refreshers = (1..12).associate { n ->
            "type$n" to suspend {
                running++
                mostAtOnce = maxOf(mostAtOnce, running)
                // A server that answers slowly.
                delay(5_000)
                running--
                if (n == 3) error("unreachable")
                done += "type$n"
            }
        }

        refreshAll(refreshers)

        // 12 stores of 5 s each: one after another is 60 s; six at a time is 10 s.
        assertThat(currentTime).isEqualTo(10_000)
        assertThat(mostAtOnce).isEqualTo(REFRESH_CONCURRENCY)
        assertThat(done).hasSize(11)
        assertThat(done).doesNotContain("type3")
    }

    @Test
    fun `a burst of pokes reads its store from the server once, not again after 2 and 5 seconds`() = runTest {
        val toDevice = MutableSharedFlow<CustomToDeviceMessage>()
        val selfId = SessionId("@me:example.com")
        val baseClient = FakeMatrixClient(sessionId = selfId, getAccountDataLambda = { Result.success(null) })
        val client = object : MatrixClient by baseClient {
            override fun customToDeviceMessages(eventTypes: List<String>): Flow<CustomToDeviceMessage> =
                toDevice.filter { it.eventType in eventTypes }
        }
        var refreshes = 0
        val roomIndex = object : OmniaRoomIndex {
            override val rooms: StateFlow<Map<RoomId, OmniaRoomFacts>> = MutableStateFlow(emptyMap())
            override suspend fun refresh() {
                refreshes++
            }
        }
        anOmniaLiveSync(client, roomIndex, backgroundScope)
        runCurrent()

        // A burst, as when the pokes queued while the phone was offline arrive together.
        repeat(20) {
            toDevice.emit(
                CustomToDeviceMessage(
                    eventType = "app.omnia.account_data",
                    senderId = selfId,
                    content = """{"type":"${AccountDataOmniaRoomIndex.EVENT_TYPE}"}""",
                    isEncrypted = false,
                )
            )
            runCurrent()
        }
        assertThat(refreshes).isEqualTo(0)
        advanceTimeBy(251)
        assertThat(refreshes).isEqualTo(1)

        advanceTimeBy(10_000)
        advanceUntilIdle()
        assertThat(refreshes).isEqualTo(1)

        // A poke for a type omnia doesn't have is ignored.
        toDevice.emit(
            CustomToDeviceMessage(
                eventType = "app.omnia.account_data",
                senderId = selfId,
                content = """{"type":"app.omnia.unknown"}""",
                isEncrypted = false,
            )
        )
        advanceTimeBy(251)
        assertThat(refreshes).isEqualTo(1)
    }

    private fun kotlinx.coroutines.test.TestScope.anOmniaLiveSync(
        client: MatrixClient,
        roomIndex: OmniaRoomIndex,
        scope: kotlinx.coroutines.CoroutineScope,
    ) = OmniaLiveSync(
        archive = OmniaArchive(client, scope),
        folders = OmniaFolders(client, scope),
        hidden = OmniaHidden(client, scope),
        contacts = OmniaContacts(client, scope),
        chatOverrides = OmniaChatOverrides(client, scope),
        chatThemes = OmniaChatThemes(client, scope),
        syncedThemes = OmniaSyncedThemes(client, NoOmniaThemeMoveOver, scope),
        mergedChats = OmniaMergedChats(client, scope),
        reminders = anOmniaReminders(),
        mutedUntil = anOmniaMutedUntil(client.notificationSettingsService),
        noteToSelf = OmniaNoteToSelf(client),
        networkNotifications = OmniaNetworkNotifications(client, scope),
        serviceStatus = OmniaServiceStatus(client, scope),
        appearanceSync = object : OmniaAppearanceSync {
            override suspend fun refresh() = Unit
        },
        chatFeatures = OmniaChatFeaturesProvider.None,
        reactionFavourites = OmniaReactionFavouritesProvider.None,
        roomIndex = roomIndex,
        reportedAds = OmniaReportedAds(client, scope),
        messageScheduler = NoOmniaMessageScheduler,
        telegramExtras = OmniaTelegramExtras.None,
        bottomBarLayout = OmniaBottomBarLayout(client),
        playbackSettings = OmniaPlaybackSettings.None,
        relayReceiver = OmniaRelayReceiver { _, _, _ -> true },
        encryptedReactionWatcher = OmniaEncryptedReactionWatcher.None,
        client = client,
        appForegroundStateService = FakeAppForegroundStateService(initialForegroundValue = false),
        sessionCoroutineScope = scope,
        coroutineDispatchers = testCoroutineDispatchers(useUnconfinedTestDispatcher = true),
    )
}
