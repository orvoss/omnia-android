/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.media.MediaSource
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.sessionstorage.test.InMemorySessionStore
import io.element.android.libraries.sessionstorage.test.observer.FakeSessionObserver
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Test
import java.io.File
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.random.Random

class OmniaMediaStreamingTest {
    private val key = Random(1).nextBytes(32)

    @After
    fun tearDown() {
        OmniaMediaStreams.clear()
    }

    private fun encrypt(plain: ByteArray, iv: ByteArray): ByteArray =
        Cipher.getInstance("AES/CTR/NoPadding").apply {
            init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(iv))
        }.doFinal(plain)

    @Test
    fun `own server media is the Matrix server name or the homeserver's host, not bridges' direct media`() {
        val userId = "@alice:example.com"
        val homeserver = "https://matrix.example.net:8448/"
        // Delegated server name: mxc ids carry the server name, not the homeserver's host.
        assertThat(isOmniaOwnServerMedia("example.com", userId, homeserver)).isTrue()
        assertThat(isOmniaOwnServerMedia("Example.Com", userId, homeserver)).isTrue()
        // A server named after its host.
        assertThat(isOmniaOwnServerMedia("matrix.example.net", userId, homeserver)).isTrue()
        assertThat(isOmniaOwnServerMedia("matrix.example.org", "@a:matrix.example.org", "https://matrix.example.org")).isTrue()
        // Bridges' direct media and other servers are probed separately.
        listOf(
            "instagram-media.example.com",
            "telegram-media.example.com",
            "meta-media.example.com",
            "matrix.org",
            "evilexample.com",
            "",
        ).forEach { server ->
            assertThat(isOmniaOwnServerMedia(server, userId, homeserver)).isFalse()
        }
        assertThat(isOmniaOwnServerMedia("example.com", "not-a-user-id", "not a url")).isFalse()
    }

    @Test
    fun `decrypting from any block matches decrypting the whole file`() {
        val plain = Random(2).nextBytes(10_000)
        // A counter about to carry into its high bytes, as well as Matrix's usual zero low half.
        for (iv in listOf(Random(3).nextBytes(8) + ByteArray(8), ByteArray(15) { -1 } + byteArrayOf(-3))) {
            val encrypted = encrypt(plain, iv)
            // As the player's data source does: start at the block holding the first wanted byte and drop the rest.
            for (position in listOf(0, 16, 1_000, 4_096, 9_999)) {
                val start = position - position % 16
                val part = omniaCtrCipher(key, iv, start / 16L).update(encrypted, start, encrypted.size - start)
                assertThat(part.copyOfRange(position - start, part.size)).isEqualTo(plain.copyOfRange(position, plain.size))
            }
        }
    }

    @Test
    fun `an encrypted source streams from omnia's server with its key`() {
        val iv = Random(4).nextBytes(8) + ByteArray(8)
        val k = Base64.getUrlEncoder().withoutPadding().encodeToString(key)
        val ivText = Base64.getEncoder().withoutPadding().encodeToString(iv)
        val json = """{"url":"mxc://example.org/abcDEF123","key":{"kty":"oct","alg":"A256CTR","k":"$k","ext":true},"iv":"$ivText",""" +
            """"hashes":{"sha256":"x"},"v":"v2"}"""
        val stream = omniaStreamOf(MediaSource("mxc://example.org/abcDEF123", json), "https://hs.example:8448/", "token")!!
        assertThat(stream.url).isEqualTo("https://hs.example:8448/_omnia/media/example.org/abcDEF123")
        assertThat(stream.isEncrypted).isTrue()
        assertThat(stream.key).isEqualTo(key)
        assertThat(stream.iv).isEqualTo(iv)
    }

    @Test
    fun `a plain source streams unencrypted, and other URLs don't stream`() {
        val plain = omniaStreamOf(MediaSource("mxc://example.org/abcDEF123", "\"mxc://example.org/abcDEF123\""), "https://hs", "t")!!
        assertThat(plain.isEncrypted).isFalse()
        assertThat(plain.url).isEqualTo("https://hs/_omnia/media/example.org/abcDEF123")
        assertThat(omniaStreamOf(MediaSource("https://example.org/video.mp4"), "https://hs", "t")).isNull()
        assertThat(omniaStreamOf(MediaSource("mxc://example.org"), "https://hs", "t")).isNull()
    }

    @Test
    fun `clearForUser wipes streams for the signed-out user without touching another user's streams`() {
        val stream = OmniaStream("https://hs/_omnia/media/s/1", "secret-token", key, Random(5).nextBytes(16))
        val uri = OmniaMediaStreams.register(stream, sessionKey = "@alice:hs:DEV1")
        assertThat(OmniaMediaStreams.streamFor(uri)).isSameInstanceAs(stream)

        OmniaMediaStreams.clearForUser("@bob:hs")
        assertThat(OmniaMediaStreams.streamFor(uri)).isSameInstanceAs(stream)

        OmniaMediaStreams.clearForUser("@alice:hs")
        assertThat(OmniaMediaStreams.streamFor(uri)).isNull()
    }

    @Test
    fun `sign-out and scope teardown clear cached stream credentials and remove listener`() = runTest {
        val sessionObserver = FakeSessionObserver()
        val sessionScope = CoroutineScope(Job())
        val client = FakeMatrixClient(sessionId = SessionId("@alice:hs"))
        val context = FakeCacheContext(File(System.getProperty("java.io.tmpdir") ?: "/tmp"))
        OmniaServerMediaStreams(
            context = context,
            client = client,
            sessionStore = InMemorySessionStore(),
            sessionObserver = sessionObserver,
            sessionCoroutineScope = sessionScope,
        )
        assertThat(sessionObserver.listeners).hasSize(1)

        val stream1 = OmniaStream("https://hs/_omnia/media/s/1", "tok1", key, Random(6).nextBytes(16))
        val uri1 = OmniaMediaStreams.register(stream1, sessionKey = "@alice:hs:DEV1")
        sessionObserver.onSessionDeleted("@alice:hs")
        assertThat(OmniaMediaStreams.streamFor(uri1)).isNull()

        val stream2 = OmniaStream("https://hs/_omnia/media/s/2", "tok2", key, Random(7).nextBytes(16))
        val uri2 = OmniaMediaStreams.register(stream2, sessionKey = "@alice:hs:DEV1")
        sessionScope.cancel()
        assertThat(OmniaMediaStreams.streamFor(uri2)).isNull()
        assertThat(sessionObserver.listeners).isEmpty()
    }
}

private class FakeCacheContext(private val dir: File) : android.content.ContextWrapper(null) {
    override fun getCacheDir(): File = dir
}
