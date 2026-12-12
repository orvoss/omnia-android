/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.test.timeline.aMessageContent
import io.element.android.libraries.sessionstorage.test.InMemorySessionStore
import io.element.android.libraries.sessionstorage.test.aSessionData
import io.element.android.tests.testutils.robolectric.RobolectricTest
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Test
import org.robolectric.RuntimeEnvironment
import java.io.File
import kotlin.coroutines.CoroutineContext

/** SharedPreferences work done off the caller's thread, and the clipboard relay's temporary bundles. */
class OmniaOffMainAndRelayChannelsTest : RobolectricTest() {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val previousPersist = OmniaAdFilter.persistDispatcher

    @After
    fun tearDown() {
        OmniaAdFilter.persistDispatcher = previousPersist
        OmniaAdFilter.set(OmniaAdSettings())
        OmniaAdFilter.clearRecentlyHiddenForTest()
    }

    @Test
    fun `recently hidden ads are read and saved on the persist dispatcher, a burst in one write`() = runTest {
        val stored = listOf(OmniaHiddenAd("\$old", "Chan", "Old ad", OmniaAdReason.Reported, 1L))
        val prefs = context.getSharedPreferences("omnia_ad_filter", Context.MODE_PRIVATE)
        prefs.edit(commit = true) { putString("recently_hidden_ads", OmniaAdFilter.serializeRecentlyHidden(stored)) }
        val dispatcher = CountingDispatcher(StandardTestDispatcher(testScheduler))
        OmniaAdFilter.persistDispatcher = dispatcher
        OmniaAdFilter.loadRecentlyHidden(context)
        // The caller doesn't wait for the disk.
        assertThat(OmniaAdFilter.recentlyHidden.value).isEmpty()
        // An ad hidden before the list has loaded is kept, and saved with it.
        OmniaAdFilter.noteHidden(EventId("\$early"), "Chan", aMessageContent(body = "Early #ad"), OmniaAdReason.Marked("#ad"))
        testScheduler.advanceUntilIdle()
        assertThat(OmniaAdFilter.recentlyHidden.value.map { it.eventId }).containsExactly("\$early", "\$old").inOrder()
        assertThat(saved(prefs)).containsExactly("\$early", "\$old").inOrder()

        dispatcher.count = 0
        repeat(3) { i -> OmniaAdFilter.noteHidden(EventId("\$h$i"), "Chan", aMessageContent(body = "Ad $i"), OmniaAdReason.Reported) }
        // Nothing saved on the caller's thread, and one save queued for the burst.
        assertThat(saved(prefs)).containsExactly("\$early", "\$old").inOrder()
        assertThat(dispatcher.count).isEqualTo(1)
        testScheduler.advanceUntilIdle()
        assertThat(saved(prefs)).containsExactly("\$h2", "\$h1", "\$h0", "\$early", "\$old").inOrder()
    }

    private fun saved(prefs: SharedPreferences) =
        OmniaAdFilter.parseRecentlyHidden(prefs.getString("recently_hidden_ads", null).orEmpty()).map { it.eventId }

    private class CountingDispatcher(private val inner: CoroutineDispatcher) : CoroutineDispatcher() {
        var count = 0

        override fun dispatch(context: CoroutineContext, block: Runnable) {
            count++
            inner.dispatch(context, block)
        }
    }

    @Test
    fun `telegram's linked pairs are read in the background`() = runTest {
        context.getSharedPreferences("omnia_telegram", Context.MODE_PRIVATE).edit(commit = true) {
            putString("linked_pairs", """{"pairs": [{"channel": "!channel:x", "group": "!group:x"}]}""")
        }
        val extras = OmniaServerTelegramExtras(InMemorySessionStore(), backgroundScope, context)
        val loaded = withContext(Dispatchers.Default) {
            withTimeout(5_000) { extras.linkedGroups.first { it.isNotEmpty() } }
        }
        assertThat(loaded).containsExactly(RoomId("!group:x"), RoomId("!channel:x"))
    }

    @Test
    fun `a bundle that isn't sent at all is deleted too`() = runTest {
        val bundle = File(OmniaClipboardRelay.zipCacheDir(context).apply { mkdirs() }, "clipboard_x.zip").apply { writeText("zip") }
        OmniaClipboardRelay.setSendEnabled(context, false)
        try {
            val payload = OmniaClipboardPayload.FilePayload(mime = "application/zip", name = "b.zip", sha256 = "abc", file = bundle)
            assertThat(OmniaClipboardRelay.sendPayloadWithResult(context, aSessionData(), payload)).isEqualTo(OmniaRelayResult.Ok)
            assertThat(bundle.exists()).isFalse()
        } finally {
            OmniaClipboardRelay.setSendEnabled(context, true)
        }
    }
}
