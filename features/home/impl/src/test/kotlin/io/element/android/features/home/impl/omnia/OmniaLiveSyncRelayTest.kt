/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.home.impl.omnia

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.DeviceId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.todevice.CustomToDeviceMessage
import io.element.android.libraries.matrix.test.FakeMatrixClient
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
import io.element.android.libraries.omnia.OmniaRelay
import io.element.android.libraries.omnia.OmniaRelayReceiver
import io.element.android.libraries.omnia.OmniaReportedAds
import io.element.android.libraries.omnia.OmniaRoomIndex
import io.element.android.libraries.omnia.OmniaServiceStatus
import io.element.android.libraries.omnia.OmniaSyncedThemes
import io.element.android.libraries.omnia.OmniaTelegramExtras
import io.element.android.services.appnavstate.test.FakeAppForegroundStateService
import io.element.android.tests.testutils.testCoroutineDispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class OmniaLiveSyncRelayTest {
    @Test
    fun `to-device relay events dispatch other devices' items and ignore own device or other users`() = runTest {
        val toDevice = MutableSharedFlow<CustomToDeviceMessage>()
        val selfId = SessionId("@me:example.com")
        val baseClient = FakeMatrixClient(
            sessionId = selfId,
            deviceId = DeviceId("PHONE_DEV"),
            getAccountDataLambda = { Result.success(null) },
        )
        val client = object : MatrixClient by baseClient {
            override fun customToDeviceMessages(eventTypes: List<String>): Flow<CustomToDeviceMessage> =
                toDevice.filter { it.eventType in eventTypes }
        }
        val received = mutableListOf<Triple<String, String, String?>>()
        val receiver = OmniaRelayReceiver { userId, itemId, senderDeviceId ->
            received += Triple(userId, itemId, senderDeviceId)
            true
        }

        OmniaLiveSync(
            archive = OmniaArchive(client, backgroundScope),
            folders = OmniaFolders(client, backgroundScope),
            hidden = OmniaHidden(client, backgroundScope),
            contacts = OmniaContacts(client, backgroundScope),
            chatOverrides = OmniaChatOverrides(client, backgroundScope),
            chatThemes = OmniaChatThemes(client, backgroundScope),
            syncedThemes = OmniaSyncedThemes(client, NoOmniaThemeMoveOver, backgroundScope),
            mergedChats = OmniaMergedChats(client, backgroundScope),
            reminders = anOmniaReminders(),
            mutedUntil = anOmniaMutedUntil(client.notificationSettingsService),
            noteToSelf = OmniaNoteToSelf(client),
            networkNotifications = OmniaNetworkNotifications(client, backgroundScope),
            serviceStatus = OmniaServiceStatus(client, backgroundScope),
            appearanceSync = object : OmniaAppearanceSync {
                override suspend fun refresh() = Unit
            },
            chatFeatures = OmniaChatFeaturesProvider.None,
            reactionFavourites = OmniaReactionFavouritesProvider.None,
            roomIndex = OmniaRoomIndex.None,
            reportedAds = OmniaReportedAds(client, backgroundScope),
            messageScheduler = NoOmniaMessageScheduler,
            telegramExtras = OmniaTelegramExtras.None,
            bottomBarLayout = OmniaBottomBarLayout(client),
            playbackSettings = OmniaPlaybackSettings.None,
            relayReceiver = receiver,
            encryptedReactionWatcher = OmniaEncryptedReactionWatcher.None,
            client = client,
            appForegroundStateService = FakeAppForegroundStateService(initialForegroundValue = false),
            sessionCoroutineScope = backgroundScope,
            coroutineDispatchers = testCoroutineDispatchers(useUnconfinedTestDispatcher = true),
        )
        runCurrent()

        // Other user's message must be ignored.
        toDevice.emit(
            CustomToDeviceMessage(
                eventType = OmniaRelay.TO_DEVICE_TYPE,
                senderId = UserId("@stranger:example.com"),
                content = """{"id":"bad-1","kind":"clipboard","device":"WIN_DEV"}""",
                isEncrypted = false,
            )
        )
        // Own device's echo must be ignored.
        toDevice.emit(
            CustomToDeviceMessage(
                eventType = OmniaRelay.TO_DEVICE_TYPE,
                senderId = selfId,
                content = """{"id":"echo-1","kind":"clipboard","device":"PHONE_DEV"}""",
                isEncrypted = false,
            )
        )
        // Valid announcement from another device of the same user is dispatched.
        toDevice.emit(
            CustomToDeviceMessage(
                eventType = OmniaRelay.TO_DEVICE_TYPE,
                senderId = selfId,
                content = """{"id":"clip-42","kind":"clipboard","device":"WIN_DEV"}""",
                isEncrypted = false,
            )
        )
        runCurrent()

        assertThat(received).containsExactly(Triple(selfId.value, "clip-42", "WIN_DEV"))
    }
}
