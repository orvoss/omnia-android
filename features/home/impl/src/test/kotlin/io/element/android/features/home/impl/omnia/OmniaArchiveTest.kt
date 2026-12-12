/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.home.impl.omnia

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.notificationsettings.NotificationSettingsService
import io.element.android.libraries.matrix.test.A_ROOM_ID
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.omnia.OmniaChatOverrides
import io.element.android.libraries.omnia.OmniaContacts
import io.element.android.libraries.omnia.OmniaFolders
import io.element.android.libraries.omnia.OmniaHidden
import io.element.android.libraries.omnia.OmniaMergedChats
import io.element.android.libraries.omnia.OmniaMuteScheduler
import io.element.android.libraries.omnia.OmniaMutedUntil
import io.element.android.libraries.omnia.OmniaNetworkNotifications
import io.element.android.libraries.omnia.OmniaReminder
import io.element.android.libraries.omnia.OmniaReminderScheduler
import io.element.android.libraries.omnia.OmniaReminders
import io.element.android.libraries.omnia.OmniaServiceStatus
import io.element.android.libraries.omnia.OmniaTranslated
import io.element.android.libraries.omnia.OmniaTranslationEngine
import io.element.android.libraries.omnia.OmniaTranslations
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

class OmniaArchiveTest {
    @Test
    fun `archived chats stay hidden until a newer message arrives`() {
        assertThat(OmniaArchive.isHidden(archivedAt = null, latestEventTimestamp = 5)).isFalse()
        assertThat(OmniaArchive.isHidden(archivedAt = 10, latestEventTimestamp = 5)).isTrue()
        assertThat(OmniaArchive.isHidden(archivedAt = 10, latestEventTimestamp = null)).isTrue()
        assertThat(OmniaArchive.isHidden(archivedAt = 10, latestEventTimestamp = 11)).isFalse()
    }

    @Test
    fun `account data round trips and bad entries are skipped`() {
        val archived = mapOf(A_ROOM_ID to 42L)
        assertThat(OmniaArchive.parse(OmniaArchive.serialize(archived))).isEqualTo(archived)
        assertThat(OmniaArchive.parse("""{"rooms": {"not a room id": 1, "!a:b.c": "x", "!d:e.f": 7}}""")).isEqualTo(mapOf(RoomId("!d:e.f") to 7L))
        assertThat(OmniaArchive.parse("not json")).isEmpty()
    }

    @Test
    fun `archiving loads, updates and saves the account data`() = runTest {
        val saved = mutableListOf<Pair<String, String>>()
        val archive = OmniaArchive(
            client = FakeMatrixClient(
                getAccountDataLambda = { Result.success("""{"rooms": {"!old:e.f": 1}}""") },
                setAccountDataLambda = { type, content ->
                    saved.add(type to content)
                    Result.success(Unit)
                },
            ),
            sessionCoroutineScope = backgroundScope,
        )
        runCurrent()
        assertThat(archive.archived.value).containsExactly(RoomId("!old:e.f"), 1L)
        archive.setArchived(A_ROOM_ID, archived = true, now = 99)
        assertThat(archive.archived.value).containsEntry(A_ROOM_ID, 99L)
        assertThat(saved.single().first).isEqualTo(OmniaArchive.EVENT_TYPE)
        archive.setArchived(RoomId("!old:e.f"), archived = false)
        assertThat(archive.archived.value.keys).containsExactly(A_ROOM_ID)
    }

    @Test
    fun `archiving before init runs preserves existing archived rooms and rolls back on failure`() = runTest {
        val old = RoomId("!old:e.f")
        var stored = """{"rooms": {"${old.value}": 1}}"""
        var failWrite = false
        val archive = OmniaArchive(
            client = FakeMatrixClient(
                getAccountDataLambda = { Result.success(stored) },
                setAccountDataLambda = { _, content ->
                    if (failWrite) {
                        Result.failure(IllegalStateException("offline"))
                    } else {
                        stored = content
                        Result.success(Unit)
                    }
                },
            ),
            sessionCoroutineScope = backgroundScope,
        )
        assertThat(archive.setArchived(A_ROOM_ID, archived = true, now = 99).isSuccess).isTrue()
        assertThat(archive.archived.value).containsExactly(old, 1L, A_ROOM_ID, 99L)

        failWrite = true
        assertThat(archive.setArchived(old, archived = false).isFailure).isTrue()
        assertThat(archive.archived.value).containsExactly(old, 1L, A_ROOM_ID, 99L)
    }
}

/** An [OmniaArchive] with nothing archived, for tests that don't use the archive. */
fun TestScope.anOmniaArchive() = OmniaArchive(
    client = FakeMatrixClient(
        getAccountDataLambda = { Result.success(null) },
        setAccountDataLambda = { _, _ -> Result.success(Unit) },
    ),
    sessionCoroutineScope = backgroundScope,
)

/** An [OmniaReminders] with no reminders, for tests that don't use them. */
fun TestScope.anOmniaReminders() = OmniaReminders(
    client = FakeMatrixClient(
        getAccountDataLambda = { Result.success(null) },
        setAccountDataLambda = { _, _ -> Result.success(Unit) },
    ),
    scheduler = object : OmniaReminderScheduler {
        override fun schedule(sessionId: SessionId, reminders: List<OmniaReminder>) = Unit
    },
    sessionCoroutineScope = backgroundScope,
)

/** An [OmniaHidden] with nothing hidden, for tests that don't hide chats. */
fun TestScope.anOmniaHidden() = OmniaHidden(
    client = FakeMatrixClient(
        getAccountDataLambda = { Result.success(null) },
        setAccountDataLambda = { _, _ -> Result.success(Unit) },
    ),
    sessionCoroutineScope = backgroundScope,
)

/** An [OmniaChatOverrides] with no renamed or re-photoed chats, for tests that don't use them. */
fun TestScope.anOmniaChatOverrides() = OmniaChatOverrides(
    client = FakeMatrixClient(
        getAccountDataLambda = { Result.success(null) },
        setAccountDataLambda = { _, _ -> Result.success(Unit) },
    ),
    sessionCoroutineScope = backgroundScope,
)

/** An [OmniaFolders] with no folders, for tests that don't use folders. */
fun TestScope.anOmniaFolders() = OmniaFolders(
    client = FakeMatrixClient(
        getAccountDataLambda = { Result.success(null) },
        setAccountDataLambda = { _, _ -> Result.success(Unit) },
    ),
    sessionCoroutineScope = backgroundScope,
)

/** An [OmniaMergedChats] with no merged chats, for tests that don't use merges. */
fun TestScope.anOmniaMergedChats() = OmniaMergedChats(
    client = FakeMatrixClient(
        getAccountDataLambda = { Result.success(null) },
        setAccountDataLambda = { _, _ -> Result.success(Unit) },
    ),
    sessionCoroutineScope = backgroundScope,
)

/** Translation switched off, for tests that don't use it. */
object NoOmniaTranslations : OmniaTranslations {
    override val translatedRooms = MutableStateFlow(emptySet<String>())
    override val lastEngine = MutableStateFlow<OmniaTranslationEngine?>(null)
    override var geminiKey: String? = null
    override val targetLanguage = "en"
    override fun setRoomTranslated(roomId: String, translated: Boolean) = Unit
    override suspend fun detectLanguage(texts: List<String>): String? = null
    override suspend fun translate(texts: List<String>, target: String): List<OmniaTranslated?> = texts.map { null }
    override fun cachedTranslation(text: String): String? = null
    override fun outgoingLanguage(roomId: String): String? = null
    override fun setOutgoingLanguage(roomId: String, language: String?) = Unit
}

/** Message times kept in memory, with nothing to look up. */
class InMemoryOmniaMessageTimes : OmniaMessageTimes {
    private val times = mutableMapOf<RoomId, Long>()
    override val changes = MutableStateFlow(0)
    override fun record(roomId: RoomId, time: Long) {
        times[roomId] = time
    }

    override fun timeOf(roomId: RoomId, latestEventTime: Long?): Long? = times[roomId]
}

/** Network notification settings with nothing set. */
fun TestScope.anOmniaNetworkNotifications() = OmniaNetworkNotifications(
    client = FakeMatrixClient(
        getAccountDataLambda = { Result.success(null) },
        setAccountDataLambda = { _, _ -> Result.success(Unit) },
    ),
    sessionCoroutineScope = backgroundScope,
)

/** No status from the server. */
fun TestScope.anOmniaServiceStatus() = OmniaServiceStatus(
    client = FakeMatrixClient(getAccountDataLambda = { Result.success(null) }),
    sessionCoroutineScope = backgroundScope,
)

/**
 * An [OmniaMutedUntil] with no timed mutes, for tests that don't use them. It mutes through [notificationSettingsService],
 * but keeps its own account data, as a test's client may not have any.
 */
fun TestScope.anOmniaMutedUntil(
    notificationSettingsService: NotificationSettingsService,
    scheduled: MutableList<Map<RoomId, Long>> = mutableListOf(),
    stored: MutableStateFlow<String?> = MutableStateFlow(null),
) = OmniaMutedUntil(
    client = FakeMatrixClient(
        notificationSettingsService = notificationSettingsService,
        getAccountDataLambda = { Result.success(stored.value) },
        setAccountDataLambda = { _, content ->
            stored.value = content
            Result.success(Unit)
        },
    ),
    scheduler = object : OmniaMuteScheduler {
        override fun schedule(sessionId: SessionId, mutes: Map<RoomId, Long>) {
            scheduled.add(mutes)
        }
    },
    sessionCoroutineScope = backgroundScope,
)

/** An [OmniaContacts] with no contacts, for tests that don't correct the People list. */
fun TestScope.anOmniaContacts() = OmniaContacts(
    client = FakeMatrixClient(
        getAccountDataLambda = { Result.success(null) },
        setAccountDataLambda = { _, _ -> Result.success(Unit) },
    ),
    sessionCoroutineScope = backgroundScope,
)
