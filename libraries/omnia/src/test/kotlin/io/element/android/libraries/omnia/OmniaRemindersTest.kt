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
import io.element.android.libraries.matrix.test.FakeMatrixClient
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

class OmniaRemindersTest {
    private val a = RoomId("!a:example.com")
    private val b = RoomId("!b:example.com")

    @Test
    fun `reminders survive being stored`() {
        val reminders = listOf(OmniaReminder(a, 1_000, "Alice"), OmniaReminder(b, 2_000, null))
        assertThat(OmniaReminders.parse(OmniaReminders.serialize(reminders)).values).containsExactlyElementsIn(reminders)
        assertThat(OmniaReminders.parse("not json")).isEmpty()
    }

    @Test
    fun `setting and clearing a reminder reschedules and stores them, dropping old ones`() = runTest {
        var stored: String? = """{"reminders":{"${b.value}":{"at":1}}}"""
        val scheduled = mutableListOf<List<OmniaReminder>>()
        val reminders = OmniaReminders(
            client = FakeMatrixClient(
                getAccountDataLambda = { Result.success(stored) },
                setAccountDataLambda = { _, content ->
                    stored = content
                    Result.success(Unit)
                },
            ),
            scheduler = object : OmniaReminderScheduler {
                override fun schedule(sessionId: SessionId, reminders: List<OmniaReminder>) {
                    scheduled.add(reminders)
                }
            },
            sessionCoroutineScope = backgroundScope,
        )
        runCurrent()
        assertThat(scheduled.last()).containsExactly(OmniaReminder(b, 1, null))

        val now = 100L * 24 * 60 * 60 * 1000
        reminders.set(a, "Alice", now + 1_000, now = now)
        // b is long past, so it's dropped.
        assertThat(scheduled.last()).containsExactly(OmniaReminder(a, now + 1_000, "Alice"))
        assertThat(OmniaReminders.parse(stored!!).keys).containsExactly(a)

        reminders.set(a, "Alice", null, now = now)
        assertThat(scheduled.last()).isEmpty()
    }

    @Test
    fun `a snooze survives being stored and hides the chat until its time or a newer message`() {
        val snooze = OmniaReminder(a, at = 5_000, name = "Alice", snoozedAt = 1_000)
        val returned = OmniaReminder(b, at = 2_000, name = null, snoozedAt = 500, returned = true)
        assertThat(OmniaReminders.parse(OmniaReminders.serialize(listOf(snooze, returned))).values).containsExactly(snooze, returned)
        assertThat(snooze.hidesChat(latestMessageAt = 900, now = 2_000)).isTrue()
        assertThat(snooze.hidesChat(latestMessageAt = 1_500, now = 2_000)).isFalse()
        assertThat(snooze.hidesChat(latestMessageAt = 900, now = 6_000)).isFalse()
        assertThat(returned.hidesChat(latestMessageAt = null, now = 0)).isFalse()
        assertThat(OmniaReminder(a, 5_000, null).hidesChat(null, 0)).isFalse()
    }
}
