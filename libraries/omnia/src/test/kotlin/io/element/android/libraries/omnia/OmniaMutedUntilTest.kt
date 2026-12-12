/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.notificationsettings.NotificationSettingsService
import io.element.android.libraries.matrix.api.room.RoomNotificationMode
import io.element.android.libraries.matrix.api.room.RoomNotificationSettings
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.matrix.test.notificationsettings.FakeNotificationSettingsService
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

class OmniaMutedUntilTest {
    private val a = RoomId("!a:example.com")
    private val b = RoomId("!b:example.com")
    private val c = RoomId("!c:example.com")

    // Far in the future (2096), so what is set up with it isn't due by the real clock.
    private val later = 4_000_000_000_000L
    private val evenLater = later + 1_000

    /** A fake whose rooms are muted, as a room with a timed mute is. */
    private fun mutedSettings() = FakeNotificationSettingsService(initialRoomMode = RoomNotificationMode.MUTE, initialRoomModeIsDefault = false)

    /** Records which rooms were muted and which went back to the default. A room not in [modes] is muted. */
    private class RecordingNotificationSettings(
        val modes: MutableMap<RoomId, RoomNotificationMode> = mutableMapOf(),
    ) : NotificationSettingsService by FakeNotificationSettingsService() {
        val muted = mutableListOf<RoomId>()
        val restored = mutableListOf<RoomId>()

        override suspend fun getRoomNotificationSettings(roomId: RoomId, isEncrypted: Boolean, isOneToOne: Boolean): Result<RoomNotificationSettings> {
            val mode = modes[roomId]
            return Result.success(RoomNotificationSettings(mode = mode ?: RoomNotificationMode.MUTE, isDefault = false))
        }

        override suspend fun muteRoom(roomId: RoomId): Result<Unit> {
            muted += roomId
            modes[roomId] = RoomNotificationMode.MUTE
            return Result.success(Unit)
        }

        override suspend fun restoreDefaultRoomNotificationMode(roomId: RoomId): Result<Unit> {
            restored += roomId
            modes[roomId] = RoomNotificationMode.ALL_MESSAGES
            return Result.success(Unit)
        }
    }

    private class Setup(
        val mutes: OmniaMutedUntil,
        val settings: RecordingNotificationSettings,
        val scheduled: MutableList<Map<RoomId, Long>>,
        val stored: () -> String?,
    )

    private fun TestScope.setup(initial: String? = null): Setup {
        var stored = initial
        val settings = RecordingNotificationSettings()
        val scheduled = mutableListOf<Map<RoomId, Long>>()
        val mutes = OmniaMutedUntil(
            client = FakeMatrixClient(
                notificationSettingsService = settings,
                getAccountDataLambda = { Result.success(stored) },
                setAccountDataLambda = { _, content ->
                    stored = content
                    Result.success(Unit)
                },
            ),
            scheduler = object : OmniaMuteScheduler {
                override fun schedule(sessionId: SessionId, mutes: Map<RoomId, Long>) {
                    scheduled += mutes
                }
            },
            sessionCoroutineScope = backgroundScope,
        )
        runCurrent()
        return Setup(mutes, settings, scheduled) { stored }
    }

    @Test
    fun `mutes survive being stored`() {
        val mutes = mapOf(a to 1_000L, b to 2_000L)
        assertThat(OmniaMutedUntil.parse(OmniaMutedUntil.serialize(mutes))).isEqualTo(mutes)
        assertThat(OmniaMutedUntil.parse("not json")).isEmpty()
    }

    @Test
    fun `durations end at the right time, always never`() {
        assertThat(OmniaMuteDuration.OneHour.until(now = 10)).isEqualTo(10 + 60 * 60 * 1000L)
        assertThat(OmniaMuteDuration.EightHours.until(now = 0)).isEqualTo(8 * 60 * 60 * 1000L)
        assertThat(OmniaMuteDuration.OneWeek.until(now = 0)).isEqualTo(7 * 24 * 60 * 60 * 1000L)
        assertThat(OmniaMuteDuration.Always.until(now = 10)).isNull()
    }

    @Test
    fun `a timed mute mutes every room, stores when it ends and schedules the alarm`() = runTest {
        val setup = setup()
        setup.mutes.mute(listOf(a, b), until = 5_000L)
        assertThat(setup.settings.muted).containsExactly(a, b)
        assertThat(setup.mutes.mutedUntil.value).containsExactly(a, 5_000L, b, 5_000L)
        assertThat(OmniaMutedUntil.parse(setup.stored()!!)).containsExactly(a, 5_000L, b, 5_000L)
        assertThat(setup.scheduled.last()).containsExactly(a, 5_000L, b, 5_000L)
    }

    @Test
    fun `muting always mutes but lists no end, and takes a timed mute's end away`() = runTest {
        val setup = setup(initial = """{"rooms":{"${a.value}":$later}}""")
        setup.mutes.mute(listOf(a), until = null)
        assertThat(setup.settings.muted).containsExactly(a)
        assertThat(setup.mutes.mutedUntil.value).isEmpty()
        assertThat(OmniaMutedUntil.parse(setup.stored()!!)).isEmpty()
    }

    @Test
    fun `unmuting restores the default and forgets the end`() = runTest {
        val setup = setup(initial = """{"rooms":{"${a.value}":$later,"${b.value}":$evenLater}}""")
        setup.mutes.unmute(listOf(a))
        assertThat(setup.settings.restored).containsExactly(a)
        assertThat(setup.mutes.mutedUntil.value).containsExactly(b, evenLater)
        assertThat(setup.scheduled.last()).containsExactly(b, evenLater)
    }

    @Test
    fun `expiring restores the default of the mutes that are due only`() = runTest {
        val setup = setup(initial = """{"rooms":{"${a.value}":1000,"${b.value}":$later,"${c.value}":2000}}""")
        // Setting up ended nothing that was in the future, but a and c were due long ago (the real clock).
        assertThat(setup.settings.restored).containsExactly(a, c)
        assertThat(setup.mutes.mutedUntil.value).containsExactly(b, later)
        assertThat(OmniaMutedUntil.parse(setup.stored()!!)).containsExactly(b, later)
    }

    @Test
    fun `expiring with the clock at a given time ends only what is due then`() = runTest {
        val settings = RecordingNotificationSettings()
        var stored: String? = """{"rooms":{"${a.value}":1000,"${b.value}":3000}}"""
        val client = FakeMatrixClient(
            notificationSettingsService = settings,
            getAccountDataLambda = { Result.success(stored) },
            setAccountDataLambda = { _, content ->
                stored = content
                Result.success(Unit)
            },
        )
        val remaining = OmniaMuteExpiry.expire(client, now = 2_000L)
        assertThat(remaining).containsExactly(b, 3_000L)
        assertThat(settings.restored).containsExactly(a)
        assertThat(OmniaMutedUntil.parse(stored!!)).containsExactly(b, 3_000L)
    }

    @Test
    fun `a mute that can't be ended stays listed to try again`() = runTest {
        var stored: String? = """{"rooms":{"${a.value}":1000}}"""
        val failing = object : NotificationSettingsService by mutedSettings() {
            override suspend fun restoreDefaultRoomNotificationMode(roomId: RoomId) = Result.failure<Unit>(IllegalStateException("offline"))
        }
        val client = FakeMatrixClient(
            notificationSettingsService = failing,
            getAccountDataLambda = { Result.success(stored) },
            setAccountDataLambda = { _, content ->
                stored = content
                Result.success(Unit)
            },
        )
        assertThat(OmniaMuteExpiry.expire(client, now = 2_000L)).containsExactly(a, 1_000L)
        assertThat(OmniaMutedUntil.parse(stored!!)).containsExactly(a, 1_000L)
    }

    @Test
    fun `a due room that is still muted is restored and forgotten`() = runTest {
        val settings = RecordingNotificationSettings(mutableMapOf(a to RoomNotificationMode.MUTE))
        var stored: String? = """{"rooms":{"${a.value}":1000}}"""
        val client = FakeMatrixClient(
            notificationSettingsService = settings,
            getAccountDataLambda = { Result.success(stored) },
            setAccountDataLambda = { _, content ->
                stored = content
                Result.success(Unit)
            },
        )
        assertThat(OmniaMuteExpiry.expire(client, now = 2_000L)).isEmpty()
        assertThat(settings.restored).containsExactly(a)
        assertThat(OmniaMutedUntil.parse(stored!!)).isEmpty()
    }

    @Test
    fun `a due room the user set to another mode keeps it and is forgotten`() = runTest {
        val settings = RecordingNotificationSettings(
            mutableMapOf(a to RoomNotificationMode.MENTIONS_AND_KEYWORDS_ONLY, b to RoomNotificationMode.ALL_MESSAGES),
        )
        var stored: String? = """{"rooms":{"${a.value}":1000,"${b.value}":1000,"${c.value}":$later}}"""
        val client = FakeMatrixClient(
            notificationSettingsService = settings,
            getAccountDataLambda = { Result.success(stored) },
            setAccountDataLambda = { _, content ->
                stored = content
                Result.success(Unit)
            },
        )
        assertThat(OmniaMuteExpiry.expire(client, now = 2_000L)).containsExactly(c, later)
        assertThat(settings.restored).isEmpty()
        assertThat(settings.modes[a]).isEqualTo(RoomNotificationMode.MENTIONS_AND_KEYWORDS_ONLY)
        assertThat(settings.modes[b]).isEqualTo(RoomNotificationMode.ALL_MESSAGES)
        assertThat(OmniaMutedUntil.parse(stored!!)).containsExactly(c, later)
    }

    @Test
    fun `expireDue restores a still muted room but leaves one the user changed`() = runTest {
        val setup = setup(initial = """{"rooms":{"${a.value}":$later,"${b.value}":$later,"${c.value}":$later}}""")
        setup.settings.modes[b] = RoomNotificationMode.MENTIONS_AND_KEYWORDS_ONLY
        setup.settings.modes[c] = RoomNotificationMode.ALL_MESSAGES
        setup.mutes.expireDue(now = later + 1)
        assertThat(setup.settings.restored).containsExactly(a)
        assertThat(setup.settings.modes[b]).isEqualTo(RoomNotificationMode.MENTIONS_AND_KEYWORDS_ONLY)
        assertThat(setup.settings.modes[c]).isEqualTo(RoomNotificationMode.ALL_MESSAGES)
        assertThat(setup.mutes.mutedUntil.value).isEmpty()
        assertThat(OmniaMutedUntil.parse(setup.stored()!!)).isEmpty()
    }

    @Test
    fun `a mute whose mode can't be checked stays listed to try again`() = runTest {
        var stored: String? = """{"rooms":{"${a.value}":1000}}"""
        val unreadable = object : NotificationSettingsService by mutedSettings() {
            override suspend fun getRoomNotificationSettings(roomId: RoomId, isEncrypted: Boolean, isOneToOne: Boolean) =
                Result.failure<RoomNotificationSettings>(IllegalStateException("offline"))
        }
        val client = FakeMatrixClient(
            notificationSettingsService = unreadable,
            getAccountDataLambda = { Result.success(stored) },
            setAccountDataLambda = { _, content ->
                stored = content
                Result.success(Unit)
            },
        )
        assertThat(OmniaMuteExpiry.expire(client, now = 2_000L)).containsExactly(a, 1_000L)
        assertThat(OmniaMutedUntil.parse(stored!!)).containsExactly(a, 1_000L)
    }

    @Test
    fun `mute ends show just the time today and the date later`() {
        val noon = java.util.Calendar.getInstance().apply { set(2023, 10, 14, 12, 0, 0) }.timeInMillis
        assertThat(formatOmniaMuteEnd(noon + 60_000, noon)).isNotEqualTo(formatOmniaTime(noon + 60_000))
        val later = noon + 3 * 24 * 60 * 60 * 1000L
        assertThat(formatOmniaMuteEnd(later, noon)).isEqualTo(formatOmniaTime(later))
    }

    @Test
    fun `expireDue keeps a freshly muted room even when the SDK cache is still stale`() = runTest {
        val settings = RecordingNotificationSettings()
        val staleStored = """{"rooms":{"${a.value}":1000}}"""
        var lastWritten: String? = null
        val mutes = OmniaMutedUntil(
            client = FakeMatrixClient(
                notificationSettingsService = settings,
                // Simulates SDK cache not yet reflecting a recent write before sync echoes it back.
                getAccountDataLambda = { Result.success(staleStored) },
                setAccountDataLambda = { _, content ->
                    lastWritten = content
                    Result.success(Unit)
                },
            ),
            scheduler = object : OmniaMuteScheduler {
                override fun schedule(sessionId: SessionId, mutes: Map<RoomId, Long>) = Unit
            },
            sessionCoroutineScope = backgroundScope,
        )
        runCurrent()
        // Mute b until the far future, and c until 5000; SDK cache still returns staleStored.
        mutes.mute(listOf(b), until = later)
        mutes.mute(listOf(c), until = 5_000L)
        mutes.expireDue(now = 6_000L)
        assertThat(mutes.mutedUntil.value).containsExactly(b, later)
        assertThat(OmniaMutedUntil.parse(lastWritten!!)).containsExactly(b, later)
    }

    @Test
    fun `partial unmute failure returns failure while dropping the room that succeeded`() = runTest {
        var stored: String? = """{"rooms":{"${a.value}":$later,"${b.value}":$later}}"""
        val partial = object : NotificationSettingsService by mutedSettings() {
            override suspend fun restoreDefaultRoomNotificationMode(roomId: RoomId) =
                if (roomId == a) Result.success(Unit) else Result.failure(IllegalStateException("failed"))
        }
        val mutes = OmniaMutedUntil(
            client = FakeMatrixClient(
                notificationSettingsService = partial,
                getAccountDataLambda = { Result.success(stored) },
                setAccountDataLambda = { _, content ->
                    stored = content
                    Result.success(Unit)
                },
            ),
            scheduler = object : OmniaMuteScheduler {
                override fun schedule(sessionId: SessionId, mutes: Map<RoomId, Long>) = Unit
            },
            sessionCoroutineScope = backgroundScope,
        )
        runCurrent()
        assertThat(mutes.unmute(listOf(a, b)).isFailure).isTrue()
        assertThat(mutes.mutedUntil.value).containsExactly(b, later)
    }
}
