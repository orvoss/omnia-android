/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.push.impl.omnia

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.notification.LoadedRoomEvent
import io.element.android.libraries.matrix.api.notification.NotificationContent
import io.element.android.libraries.matrix.api.notification.SyncedRoomReaction
import io.element.android.libraries.matrix.api.room.CurrentUserMembership
import io.element.android.libraries.matrix.api.room.RoomInfo
import io.element.android.libraries.matrix.api.room.RoomNotificationMode
import io.element.android.libraries.matrix.api.timeline.item.event.TextMessageType
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.matrix.test.notificationsettings.FakeNotificationSettingsService
import io.element.android.libraries.matrix.test.room.FakeBaseRoom
import io.element.android.libraries.matrix.test.room.aRoomInfo
import io.element.android.libraries.matrix.test.room.aRoomSummary
import io.element.android.libraries.matrix.test.roomlist.FakeDynamicRoomList
import io.element.android.libraries.matrix.test.roomlist.FakeRoomListService
import io.element.android.libraries.push.impl.notifications.OMNIA_REACTION_EVENT_TYPE
import io.element.android.libraries.push.impl.notifications.model.NotifiableEvent
import io.element.android.libraries.push.impl.notifications.model.NotifiableMessageEvent
import io.element.android.libraries.push.impl.push.OnNotifiableEventReceived
import io.element.android.libraries.pushstore.test.userpushstore.FakeUserPushStore
import io.element.android.libraries.pushstore.test.userpushstore.FakeUserPushStoreFactory
import io.element.android.services.toolbox.api.strings.StringProvider
import io.element.android.services.toolbox.test.systemclock.FakeSystemClock
import io.element.android.tests.testutils.testCoroutineDispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test
import io.element.android.libraries.omnia.R as OmniaR

@OptIn(ExperimentalCoroutinesApi::class)
class OmniaEncryptedReactionWatcherTest {
    private val selfId = SessionId("@me:example.com")
    private val aliceId = UserId("@whatsapp_1:example.com")
    private val bobId = UserId("@bob:example.com")
    private val encryptedRoomId = RoomId("!enc:example.com")
    private val plainRoomId = RoomId("!plain:example.com")
    private val mutedRoomId = RoomId("!muted:example.com")
    private val myMessageId = EventId("\$my_msg")
    private val otherMessageId = EventId("\$other_msg")

    private fun testStringProvider() = object : StringProvider {
        override fun getString(resId: Int): String = ""
        override fun getString(resId: Int, vararg formatArgs: Any?): String = when (resId) {
            OmniaR.string.omnia_notification_reacted_text -> "Reacted ${formatArgs[0]} to “${formatArgs[1]}”"
            OmniaR.string.omnia_notification_reacted_photo -> "Reacted ${formatArgs[0]} to your photo"
            else -> formatArgs.joinToString()
        }
        override fun getQuantityString(resId: Int, quantity: Int, vararg formatArgs: Any?): String = ""
        override fun getSimpleQuantityString(resIdForOne: Int, resIdForOthers: Int, quantity: Int, vararg formatArgs: Any?): String = ""
    }

    @Test
    fun `notifies on encrypted room reaction to own message and skips plain, muted, old, own, and duplicate reactions`() = runTest {
        val now = 1_700_000_000_000L
        val clock = FakeSystemClock(epochMillisResult = now)
        val encryptedInfo = aRoomInfo(
            id = encryptedRoomId,
            name = "Alice (WA)",
            isEncrypted = true,
            isDirect = true,
            isDm = false,
            currentUserMembership = CurrentUserMembership.JOINED,
        )
        val plainInfo = aRoomInfo(
            id = plainRoomId,
            name = "Plain",
            isEncrypted = false,
            currentUserMembership = CurrentUserMembership.JOINED,
        )
        val mutedInfo = aRoomInfo(
            id = mutedRoomId,
            name = "Muted",
            isEncrypted = true,
            userDefinedNotificationMode = RoomNotificationMode.MUTE,
            currentUserMembership = CurrentUserMembership.JOINED,
        )
        val allRooms = FakeDynamicRoomList(pageSize = Int.MAX_VALUE).apply {
            summaries.value = listOf(
                aRoomSummary(info = encryptedInfo),
                aRoomSummary(info = plainInfo),
                aRoomSummary(info = mutedInfo),
            )
        }
        val roomListService = FakeRoomListService(allRooms = allRooms)

        val reactionsByRoom = mapOf(
            encryptedRoomId to MutableSharedFlow<SyncedRoomReaction>(),
            plainRoomId to MutableSharedFlow<SyncedRoomReaction>(),
            mutedRoomId to MutableSharedFlow<SyncedRoomReaction>(),
        )
        val roomInfos: Map<RoomId, RoomInfo> = mapOf(
            encryptedRoomId to encryptedInfo,
            plainRoomId to plainInfo,
            mutedRoomId to mutedInfo,
        )
        val events = mapOf(
            myMessageId to LoadedRoomEvent(
                senderId = selfId,
                content = NotificationContent.MessageLike.RoomMessage(
                    senderId = selfId,
                    messageType = TextMessageType(body = "see you at 5", formatted = null),
                ),
            ),
            otherMessageId to LoadedRoomEvent(
                senderId = bobId,
                content = NotificationContent.MessageLike.RoomMessage(
                    senderId = bobId,
                    messageType = TextMessageType(body = "someone else", formatted = null),
                ),
            ),
        )
        val notificationSettingsService = FakeNotificationSettingsService(
            initialRoomMode = RoomNotificationMode.ALL_MESSAGES,
            initialRoomModeIsDefault = false,
        )
        val baseClient = FakeMatrixClient(
            sessionId = selfId,
            roomListService = roomListService,
            notificationSettingsService = notificationSettingsService,
            sessionCoroutineScope = backgroundScope,
        ).apply {
            givenGetRoomResult(
                encryptedRoomId,
                FakeBaseRoom(
                    sessionId = selfId,
                    roomId = encryptedRoomId,
                    userDisplayNameResult = { Result.success("Alice (WA)") },
                    userAvatarUrlResult = { Result.success("mxc://s/alice") },
                ),
            )
        }
        val client = object : MatrixClient by baseClient {
            override suspend fun getRoomInfo(roomId: RoomId): Result<RoomInfo?> = Result.success(roomInfos[roomId])

            override fun observeRoomReactions(roomId: RoomId): Flow<SyncedRoomReaction> =
                reactionsByRoom[roomId] ?: error("Unexpected room $roomId")

            override suspend fun loadRoomEvent(roomId: RoomId, eventId: EventId): Result<LoadedRoomEvent?> =
                Result.success(events[eventId])
        }

        val received = mutableListOf<NotifiableEvent>()
        val watcher = DefaultOmniaEncryptedReactionWatcher(
            onNotifiableEventReceived = object : OnNotifiableEventReceived {
                override fun onNotifiableEventsReceived(notifiableEvents: List<NotifiableEvent>) {
                    received += notifiableEvents
                }
            },
            stringProvider = testStringProvider(),
            userPushStoreFactory = FakeUserPushStoreFactory { FakeUserPushStore() },
            systemClock = clock,
            dispatchers = testCoroutineDispatchers(useUnconfinedTestDispatcher = true),
        )

        watcher.watch(client)
        // Calling watch twice for the same client is idempotent.
        watcher.watch(client)
        runCurrent()

        // 1. Valid reaction to own message in encrypted room -> notifies.
        val valid = SyncedRoomReaction(
            roomId = encryptedRoomId,
            eventId = EventId("\$r1"),
            senderId = aliceId,
            timestamp = now + 1_000L,
            reactedEventId = myMessageId,
            key = "❤️",
        )
        reactionsByRoom.getValue(encryptedRoomId).emit(valid)
        advanceTimeBy(100)
        advanceUntilIdle()

        assertThat(received).hasSize(1)
        val notif = received.single() as NotifiableMessageEvent
        assertThat(notif.roomId).isEqualTo(encryptedRoomId)
        assertThat(notif.eventId).isEqualTo(EventId("\$r1"))
        assertThat(notif.senderId).isEqualTo(aliceId)
        assertThat(notif.senderDisambiguatedDisplayName).isEqualTo("Alice")
        assertThat(notif.roomName).isEqualTo("Alice")
        assertThat(notif.roomIsDm).isTrue()
        assertThat(notif.type).isEqualTo(OMNIA_REACTION_EVENT_TYPE)
        assertThat(notif.body).isEqualTo("Reacted ❤️ to “see you at 5”")
        assertThat(notif.noisy).isTrue()

        // 2. Duplicate reaction event ID -> ignored.
        reactionsByRoom.getValue(encryptedRoomId).emit(valid)
        // 3. Own reaction -> ignored.
        reactionsByRoom.getValue(encryptedRoomId).emit(valid.copy(eventId = EventId("\$r2"), senderId = selfId))
        // 4. Reaction from before session started -> ignored.
        reactionsByRoom.getValue(encryptedRoomId).emit(valid.copy(eventId = EventId("\$r3"), timestamp = now - 1L))
        // 5. Reaction to someone else's message -> ignored.
        reactionsByRoom.getValue(encryptedRoomId).emit(valid.copy(eventId = EventId("\$r4"), reactedEventId = otherMessageId))
        // 6. Reaction in muted encrypted room -> ignored.
        reactionsByRoom.getValue(mutedRoomId).emit(valid.copy(roomId = mutedRoomId, eventId = EventId("\$r5")))
        // 7. Unencrypted room is never subscribed -> ignored.
        reactionsByRoom.getValue(plainRoomId).emit(valid.copy(roomId = plainRoomId, eventId = EventId("\$r6")))
        // 8. Reaction older than TOO_OLD_MS -> ignored.
        clock.epochMillisResult = now + DefaultOmniaEncryptedReactionWatcher.TOO_OLD_MS + 5_000L
        reactionsByRoom.getValue(encryptedRoomId).emit(valid.copy(eventId = EventId("\$r7"), timestamp = now + 1_000L))
        advanceTimeBy(100)
        advanceUntilIdle()

        assertThat(received).hasSize(1)
    }
}
