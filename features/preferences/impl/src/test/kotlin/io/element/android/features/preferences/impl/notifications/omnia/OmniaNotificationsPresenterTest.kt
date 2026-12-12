/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.preferences.impl.notifications.omnia

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.notificationsettings.NotificationSettingsService
import io.element.android.libraries.matrix.api.room.RoomNotificationMode
import io.element.android.libraries.matrix.api.roomlist.RoomSummary
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.matrix.test.notificationsettings.FakeNotificationSettingsService
import io.element.android.libraries.matrix.test.room.aRoomSummary
import io.element.android.libraries.matrix.test.roomlist.FakeDynamicRoomList
import io.element.android.libraries.matrix.test.roomlist.FakeRoomListService
import io.element.android.libraries.omnia.OmniaMuteScheduler
import io.element.android.libraries.omnia.OmniaMutedUntil
import io.element.android.libraries.omnia.OmniaNetwork
import io.element.android.libraries.omnia.OmniaNetworkNotifications
import io.element.android.libraries.omnia.OmniaNotifyLevel
import io.element.android.libraries.omnia.OmniaRoomFacts
import io.element.android.libraries.omnia.OmniaRoomIndex
import io.element.android.tests.testutils.consumeItemsUntilPredicate
import io.element.android.tests.testutils.test
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Test

class OmniaNotificationsPresenterTest {
    private val whatsAppRoom = RoomId("!wa:example.com")
    private val mutedRoom = RoomId("!muted:example.com")
    private val timedRoom = RoomId("!timed:example.com")

    // Far in the future (2096), so the timed mute isn't due by the real clock.
    private val later = 4_000_000_000_000L

    private class RecordingNotificationSettings : NotificationSettingsService by FakeNotificationSettingsService() {
        val restored = mutableListOf<RoomId>()

        override suspend fun restoreDefaultRoomNotificationMode(roomId: RoomId): Result<Unit> {
            restored += roomId
            return Result.success(Unit)
        }
    }

    private class FakeRoomIndex(rooms: Map<RoomId, OmniaRoomFacts>) : OmniaRoomIndex {
        override val rooms: StateFlow<Map<RoomId, OmniaRoomFacts>> = MutableStateFlow(rooms)
        override suspend fun refresh() = Unit
    }

    private class Setup(
        val presenter: OmniaNotificationsPresenter,
        val settings: RecordingNotificationSettings,
        val written: MutableMap<String, String>,
    )

    private fun TestScope.setup(
        networkLevels: String? = null,
        timedMutes: String? = null,
        rooms: Map<RoomId, OmniaRoomFacts> = emptyMap(),
        summaries: List<RoomSummary> = emptyList(),
    ): Setup {
        val settings = RecordingNotificationSettings()
        val written = mutableMapOf<String, String>()
        val client = FakeMatrixClient(
            notificationSettingsService = settings,
            roomListService = FakeRoomListService(createRoomListLambda = { FakeDynamicRoomList(summaries = MutableStateFlow(summaries)) }),
            getAccountDataLambda = { type ->
                Result.success(
                    when (type) {
                        OmniaNetworkNotifications.EVENT_TYPE -> networkLevels
                        OmniaMutedUntil.EVENT_TYPE -> timedMutes
                        else -> null
                    }
                )
            },
            setAccountDataLambda = { type, content ->
                written[type] = content
                Result.success(Unit)
            },
        )
        val presenter = OmniaNotificationsPresenter(
            networkNotifications = OmniaNetworkNotifications(client, backgroundScope),
            roomIndex = FakeRoomIndex(rooms),
            mutedUntil = OmniaMutedUntil(
                client = client,
                scheduler = object : OmniaMuteScheduler {
                    override fun schedule(sessionId: SessionId, mutes: Map<RoomId, Long>) = Unit
                },
                sessionCoroutineScope = backgroundScope,
            ),
            matrixClient = client,
        )
        return Setup(presenter, settings, written)
    }

    @Test
    fun `present - lists the networks with chats, in order, with their levels`() = runTest {
        val setup = setup(
            networkLevels = """{"networks": {"telegram": "mentions"}}""",
            rooms = mapOf(
                whatsAppRoom to OmniaRoomFacts(OmniaNetwork.WhatsApp, 1L),
                RoomId("!other:example.com") to OmniaRoomFacts(null, 2L),
            ),
        )
        setup.presenter.test {
            val state = consumeItemsUntilPredicate { it.networks.size == 2 }.last()
            assertThat(state.networks).containsExactly(
                OmniaNotificationsState.Network(OmniaNetwork.WhatsApp, OmniaNotifyLevel.All),
                OmniaNotificationsState.Network(OmniaNetwork.Telegram, OmniaNotifyLevel.MentionsOnly),
            ).inOrder()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `present - choosing a level is stored in account data`() = runTest {
        val setup = setup(rooms = mapOf(whatsAppRoom to OmniaRoomFacts(OmniaNetwork.WhatsApp, 1L)))
        setup.presenter.test {
            val initial = consumeItemsUntilPredicate { it.networks.isNotEmpty() }.last()
            initial.eventSink(OmniaNotificationsEvent.SetNetworkLevel(OmniaNetwork.WhatsApp, OmniaNotifyLevel.Off))
            val updated = consumeItemsUntilPredicate { state -> state.networks.any { it.level == OmniaNotifyLevel.Off } }.last()
            assertThat(updated.networks.single().level).isEqualTo(OmniaNotifyLevel.Off)
            assertThat(setup.written[OmniaNetworkNotifications.EVENT_TYPE]).contains("\"whatsapp\":\"off\"")
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `present - lists the chats muted from the chat list with when a timed mute ends`() = runTest {
        val setup = setup(
            timedMutes = """{"rooms": {"${timedRoom.value}": $later}}""",
            summaries = listOf(
                aRoomSummary(roomId = timedRoom, name = "Work", userDefinedNotificationMode = RoomNotificationMode.MUTE),
                aRoomSummary(roomId = mutedRoom, name = "Family", userDefinedNotificationMode = RoomNotificationMode.MUTE),
                aRoomSummary(roomId = whatsAppRoom, name = "Not muted", userDefinedNotificationMode = RoomNotificationMode.ALL_MESSAGES),
            ),
        )
        setup.presenter.test {
            val state = consumeItemsUntilPredicate { it.mutedChats.size == 2 && it.mutedChats.any { chat -> chat.until == later } }.last()
            assertThat(state.mutedChats).containsExactly(
                OmniaNotificationsState.MutedChat(timedRoom, "Work", until = later),
                OmniaNotificationsState.MutedChat(mutedRoom, "Family", until = null),
            ).inOrder()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `present - timed mutes come first, soonest end first, then the always mutes by name`() = runTest {
        val soon = RoomId("!soon:example.com")
        val alphaAlways = RoomId("!alpha:example.com")
        val zuluAlways = RoomId("!zulu:example.com")
        val setup = setup(
            timedMutes = """{"rooms": {"${timedRoom.value}": ${later + 1_000}, "${soon.value}": $later}}""",
            summaries = listOf(
                aRoomSummary(roomId = zuluAlways, name = "zulu", userDefinedNotificationMode = RoomNotificationMode.MUTE),
                aRoomSummary(roomId = timedRoom, name = "Aardvark", userDefinedNotificationMode = RoomNotificationMode.MUTE),
                aRoomSummary(roomId = alphaAlways, name = "Alpha", userDefinedNotificationMode = RoomNotificationMode.MUTE),
                aRoomSummary(roomId = soon, name = "Zebra", userDefinedNotificationMode = RoomNotificationMode.MUTE),
            ),
        )
        setup.presenter.test {
            val state = consumeItemsUntilPredicate { state -> state.mutedChats.count { it.until != null } == 2 }.last()
            assertThat(state.mutedChats.map { it.roomId }).containsExactly(soon, timedRoom, alphaAlways, zuluAlways).inOrder()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `present - searching filters the muted chats ignoring case and clearing restores them`() = runTest {
        val setup = setup(
            summaries = listOf(
                aRoomSummary(roomId = timedRoom, name = "Work Team", userDefinedNotificationMode = RoomNotificationMode.MUTE),
                aRoomSummary(roomId = mutedRoom, name = "Family", userDefinedNotificationMode = RoomNotificationMode.MUTE),
            ),
        )
        setup.presenter.test {
            val initial = consumeItemsUntilPredicate { it.mutedChats.size == 2 }.last()
            assertThat(initial.mutedSearchQuery).isEmpty()
            initial.eventSink(OmniaNotificationsEvent.SearchMuted("wORK"))
            val filtered = consumeItemsUntilPredicate { it.mutedSearchQuery == "wORK" }.last()
            assertThat(filtered.mutedChats.map { it.roomId }).containsExactly(timedRoom)
            filtered.eventSink(OmniaNotificationsEvent.SearchMuted("nothing like it"))
            val none = consumeItemsUntilPredicate { it.mutedSearchQuery == "nothing like it" }.last()
            assertThat(none.mutedChats).isEmpty()
            none.eventSink(OmniaNotificationsEvent.SearchMuted(""))
            val restored = consumeItemsUntilPredicate { it.mutedSearchQuery.isEmpty() && it.mutedChats.size == 2 }.last()
            assertThat(restored.mutedChats.map { it.roomId }).containsExactly(mutedRoom, timedRoom)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `present - unmuting a chat restores its default mode and drops its timed mute`() = runTest {
        val setup = setup(
            timedMutes = """{"rooms": {"${timedRoom.value}": $later}}""",
            summaries = listOf(aRoomSummary(roomId = timedRoom, name = "Work", userDefinedNotificationMode = RoomNotificationMode.MUTE)),
        )
        setup.presenter.test {
            val state = consumeItemsUntilPredicate { it.mutedChats.any { chat -> chat.until == later } }.last()
            state.eventSink(OmniaNotificationsEvent.Unmute(timedRoom))
            consumeItemsUntilPredicate { it.mutedChats.none { chat -> chat.until != null } }
            assertThat(setup.settings.restored).containsExactly(timedRoom)
            assertThat(setup.written[OmniaMutedUntil.EVENT_TYPE]).doesNotContain(timedRoom.value)
            cancelAndIgnoreRemainingEvents()
        }
    }
}
