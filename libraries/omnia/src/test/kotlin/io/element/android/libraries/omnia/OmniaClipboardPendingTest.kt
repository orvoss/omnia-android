/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import android.content.ClipData
import android.content.Context
import android.net.Uri
import com.google.common.truth.Truth.assertThat
import com.sun.net.httpserver.HttpServer
import io.element.android.libraries.sessionstorage.test.aSessionData
import io.element.android.tests.testutils.robolectric.RobolectricTest
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.robolectric.RuntimeEnvironment
import java.io.File
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList

/** Clips that couldn't be sent are sent again later, and clips over a limit are reported instead of cut or dropped. */
class OmniaClipboardPendingTest : RobolectricTest() {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val received = CopyOnWriteArrayList<String>()
    private var answer = 200
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/_omnia/provision/relay") { exchange ->
            val body = exchange.requestBody.readBytes().decodeToString()
            if (answer == 200) received += body
            val reply = "{}".toByteArray()
            exchange.sendResponseHeaders(answer, reply.size.toLong())
            exchange.responseBody.use { it.write(reply) }
        }
        start()
    }
    private val session = aSessionData().copy(homeserverUrl = "http://127.0.0.1:${server.address.port}")

    @Before
    fun setUp() {
        OmniaClipboardRelay.setEnabled(context, true)
    }

    @After
    fun tearDown() {
        OmniaClipboardRelay.setEnabled(context, false)
        server.stop(0)
    }

    private fun text(text: String) = OmniaClipboardPayload.Text(text, OmniaClipboardRelay.sha256Hex(text))

    @Test
    fun `a clip that couldn't be sent is sent once the server answers`() = runTest {
        answer = 503
        assertThat(OmniaClipboardRelay.sendPayloadWithResult(context, session, text("pending one"))).isEqualTo(OmniaRelayResult.ServerError(503))
        assertThat(OmniaClipboardRelay.hasPendingClip()).isTrue()
        assertThat(OmniaClipboardRelay.status.value).isInstanceOf(OmniaClipboardStatus.Error::class.java)

        // Still down: kept for the next time.
        assertThat(OmniaClipboardRelay.recover(context, session)).isEqualTo(OmniaRelayResult.ServerError(503))
        assertThat(OmniaClipboardRelay.hasPendingClip()).isTrue()
        assertThat(OmniaClipboardRelay.status.value).isInstanceOf(OmniaClipboardStatus.Error::class.java)

        answer = 200
        assertThat(OmniaClipboardRelay.recover(context, session)).isEqualTo(OmniaRelayResult.Ok)
        assertThat(received.single()).contains("pending one")
        assertThat(OmniaClipboardRelay.hasPendingClip()).isFalse()
        assertThat(OmniaClipboardRelay.status.value).isInstanceOf(OmniaClipboardStatus.Healthy::class.java)
        assertThat(OmniaClipboardRelay.recover(context, session)).isNull()
    }

    @Test
    fun `a newer clip, copied or received, replaces the one waiting`() = runTest {
        answer = 503
        OmniaClipboardRelay.sendPayloadWithResult(context, session, text("older"))
        answer = 200
        assertThat(OmniaClipboardRelay.sendPayloadWithResult(context, session, text("newer"))).isEqualTo(OmniaRelayResult.Ok)
        assertThat(OmniaClipboardRelay.hasPendingClip()).isFalse()

        answer = 503
        OmniaClipboardRelay.sendPayloadWithResult(context, session, text("before receiving"))
        assertThat(OmniaClipboardRelay.hasPendingClip()).isTrue()
        OmniaClipboardRelay.markReceived("from the computer")
        assertThat(OmniaClipboardRelay.hasPendingClip()).isFalse()
        assertThat(received.single()).contains("newer")
    }

    @Test
    fun `a clip the server refuses isn't kept, nor is one after sending is turned off`() = runTest {
        answer = 400
        OmniaClipboardRelay.sendPayloadWithResult(context, session, text("refused"))
        assertThat(OmniaClipboardRelay.hasPendingClip()).isFalse()

        answer = 503
        OmniaClipboardRelay.sendPayloadWithResult(context, session, text("turned off"))
        OmniaClipboardRelay.setSendEnabled(context, false)
        try {
            assertThat(OmniaClipboardRelay.hasPendingClip()).isFalse()
        } finally {
            OmniaClipboardRelay.setSendEnabled(context, true)
        }
    }

    @Test
    fun `a waiting clip isn't kept past its age, its account or a newer clip`() {
        var now = 1_000L
        val pending = OmniaPendingClip { now }
        val generation = pending.startNew()
        val clip = OmniaPendingClip.Held(text("a"), "@a:x", generation, failedAt = now)
        assertThat(pending.hold(clip)).isTrue()
        assertThat(pending.take("@a:x")).isEqualTo(clip)
        assertThat(pending.isHolding).isFalse()

        // Put back after failing again, for the time left since it first failed.
        assertThat(pending.hold(clip)).isTrue()
        now += OmniaPendingClip.MAX_AGE_MS + 1
        assertThat(pending.take("@a:x")).isNull()

        val second = OmniaPendingClip.Held(text("b"), "@a:x", pending.startNew(), failedAt = now)
        pending.hold(second)
        assertThat(pending.take("@someone:else")).isNull()
        assertThat(pending.isHolding).isFalse()

        // Something newer was copied while it was being sent.
        val third = OmniaPendingClip.Held(text("c"), "@a:x", pending.startNew(), failedAt = now)
        pending.startNew()
        assertThat(pending.hold(third)).isFalse()
    }

    @Test
    fun `a text over the limit is reported, not cut or called sent`() = runTest {
        val long = "a".repeat(OmniaRelay.MAX_CLIPBOARD_CHARS + 1)
        val read = OmniaClipboardRelay.readClip(context, ClipData.newPlainText("", long))
        assertThat((read as OmniaClipboardRead.TooLarge).result).isEqualTo(OmniaRelayResult.TextTooLong)
        assertThat(OmniaClipboardRelay.sendPayloadWithResult(context, session, text(long))).isEqualTo(OmniaRelayResult.TextTooLong)
        assertThat(OmniaClipboardRelay.errorMessage(context, OmniaRelayResult.TextTooLong)).contains("100,000")
        assertThat(received).isEmpty()
        // Clipboard Sync itself is fine.
        assertThat(OmniaClipboardRelay.status.value).isInstanceOf(OmniaClipboardStatus.Healthy::class.java)

        val allowed = "a".repeat(OmniaRelay.MAX_CLIPBOARD_CHARS)
        assertThat(OmniaClipboardRelay.readClip(context, ClipData.newPlainText("", allowed))).isInstanceOf(OmniaClipboardRead.Ready::class.java)
    }

    @Test
    fun `copied files over the limit are reported once, not sent as their address`() {
        OmniaClipboardRelay.setMaxBlobSizeMb(context, 1)
        try {
            val files = (1..2).map { i ->
                // Not compressible, so the bundle is over the limit too.
                File(context.filesDir, "big$i.png").apply { writeBytes(kotlin.random.Random(i).nextBytes(1024 * 1024 + 1)) }
            }
            val clip = ClipData("", arrayOf("image/png"), ClipData.Item(Uri.fromFile(files[0])))
            val single = OmniaClipboardRelay.readClip(context, clip) as OmniaClipboardRead.TooLarge
            assertThat(single.result).isEqualTo(OmniaRelayResult.ServerError(413))
            assertThat(OmniaClipboardRelay.shouldReportTooLarge(single.key)).isTrue()
            assertThat(OmniaClipboardRelay.shouldReportTooLarge(single.key)).isFalse()

            clip.addItem(ClipData.Item(Uri.fromFile(files[1])))
            assertThat(OmniaClipboardRelay.readClip(context, clip)).isInstanceOf(OmniaClipboardRead.TooLarge::class.java)
            assertThat(OmniaClipboardRelay.zipCacheDir(context).listFiles().orEmpty().toList()).isEmpty()
        } finally {
            OmniaClipboardRelay.setMaxBlobSizeMb(context, OmniaClipboardRelay.MAX_CLIPBOARD_BLOB_MB)
        }
    }
}
