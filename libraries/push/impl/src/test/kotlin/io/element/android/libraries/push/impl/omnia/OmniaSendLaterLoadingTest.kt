/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.push.impl.omnia

import android.content.Context
import androidx.core.content.edit
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.test.FakeMatrixClientProvider
import io.element.android.libraries.sessionstorage.test.InMemorySessionStore
import io.element.android.tests.testutils.robolectric.RobolectricTest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Test
import org.robolectric.RuntimeEnvironment

/** The send later list is read in the background, not by the scheduler's constructor (on the main thread, at start). */
class OmniaSendLaterLoadingTest : RobolectricTest() {
    @Test
    fun `the saved list is loaded off the constructor's thread`() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val at = System.currentTimeMillis() + 24 * 60 * 60 * 1000L
        context.getSharedPreferences("omnia_send_later", Context.MODE_PRIVATE).edit(commit = true) {
            // Held by the server (a delay ID), so nothing is handed to WorkManager.
            putString(
                "scheduled",
                """[{"id": "m1", "session": "@alice:x", "room": "!room:x", "body": "Hi", "at": $at, "delay_id": "d1"}]""",
            )
        }
        // A real-time scope: the server-held message's removal waits a day, so it never runs here.
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val scheduler = WorkManagerOmniaMessageScheduler(context, FakeMatrixClientProvider(), InMemorySessionStore(), scope)
            val loaded = withTimeout(5_000) { scheduler.scheduled.first { it.isNotEmpty() } }
            assertThat(loaded.map { it.id }).containsExactly("m1")
            assertThat(loaded.single().delayId).isEqualTo("d1")
        } finally {
            scope.cancel()
        }
    }
}
