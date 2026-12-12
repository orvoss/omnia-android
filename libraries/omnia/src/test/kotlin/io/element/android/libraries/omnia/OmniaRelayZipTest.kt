/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import com.google.common.truth.Truth.assertThat
import com.sun.net.httpserver.HttpServer
import io.element.android.libraries.sessionstorage.test.aSessionData
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.net.InetSocketAddress
import java.util.zip.ZipFile

/** Multi-file clipboard bundles are packed into a temporary file, not memory, and uploaded straight from it. */
class OmniaRelayZipTest {
    @get:Rule
    val folder = TemporaryFolder()

    private fun source(name: String, bytes: ByteArray?) = OmniaZipSource(name = { name }, open = { bytes?.let(::ByteArrayInputStream) })

    @Test
    fun `a bundle is packed into a file in the folder`() {
        val dir = folder.newFolder("zip")
        val payload = OmniaClipboardRelay.packStreamsAsZipFile(
            dir = dir,
            entries = listOf(source("photo.jpg", "first".toByteArray()), source("photo.jpg", "second".toByteArray()), source("empty.txt", ByteArray(0))),
            maxBytes = 1024 * 1024,
            isImageBundle = true,
        )!!
        val file = payload.file!!
        assertThat(file.parentFile).isEqualTo(dir)
        assertThat(payload.bytes).isEmpty()
        assertThat(payload.size).isEqualTo(file.length())
        assertThat(payload.name).isEqualTo("clipboard_3_files.zip")
        assertThat(payload.fileCount).isEqualTo(3)
        assertThat(payload.isImageBundle).isTrue()
        assertThat(payload.sha256).isEqualTo(OmniaClipboardRelay.sha256File(file))
        ZipFile(file).use { zip ->
            assertThat(zip.entries().toList().map { it.name }).containsExactly("photo.jpg", "photo (1).jpg", "empty.txt").inOrder()
            assertThat(zip.getInputStream(zip.getEntry("photo (1).jpg")).readBytes()).isEqualTo("second".toByteArray())
        }
    }

    @Test
    fun `too big or unreadable bundles leave no file behind`() {
        val dir = folder.newFolder("zip")
        val random = kotlin.random.Random(1)
        assertThat(
            OmniaClipboardRelay.packStreamsAsZipFile(dir, listOf(source("big.bin", random.nextBytes(4096))), maxBytes = 512)
        ).isNull()
        assertThat(
            OmniaClipboardRelay.packStreamsAsZipFile(dir, listOf(source("a.txt", "a".toByteArray()), source("gone.txt", null)), maxBytes = 1024)
        ).isNull()
        assertThat(dir.listFiles()!!.toList()).isEmpty()
    }

    @Test
    fun `bundles never sent are deleted once stale`() {
        val dir = folder.newFolder("zip")
        val now = System.currentTimeMillis()
        val stale = dir.resolve("clipboard_old.zip").apply {
            writeText("old")
            setLastModified(now - OmniaClipboardRelay.STALE_ZIP_MS - 1_000)
        }
        val recent = dir.resolve("clipboard_recent.zip").apply { writeText("recent") }
        val payload = OmniaClipboardRelay.packStreamsAsZipFile(dir, listOf(source("a.txt", "a".toByteArray())), maxBytes = 1024, now = now)!!
        assertThat(stale.exists()).isFalse()
        assertThat(recent.exists()).isTrue()
        assertThat(payload.file!!.exists()).isTrue()
    }

    @Test
    fun `a file is uploaded in fixed-length mode, streamed from the disk`() = runTest {
        val file = folder.newFile("bundle.zip").apply { writeBytes(ByteArray(200_000) { it.toByte() }) }
        var contentLength: String? = null
        var transferEncoding: String? = null
        var received: ByteArray? = null
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/_omnia/provision/relay/blob") { exchange ->
                contentLength = exchange.requestHeaders.getFirst("Content-Length")
                transferEncoding = exchange.requestHeaders.getFirst("Transfer-Encoding")
                received = exchange.requestBody.readBytes()
                val answer = """{"blob_id": "b1", "size": ${received!!.size}}""".toByteArray()
                exchange.sendResponseHeaders(200, answer.size.toLong())
                exchange.responseBody.use { it.write(answer) }
            }
            start()
        }
        try {
            val session = aSessionData().copy(homeserverUrl = "http://127.0.0.1:${server.address.port}")
            val result = OmniaRelay.uploadBlob(session, file, "application/zip", maxBytes = OmniaRelay.MAX_CLIPBOARD_BLOB_BYTES)
            assertThat(result).isInstanceOf(OmniaRelayBlobResult.Ok::class.java)
            assertThat((result as OmniaRelayBlobResult.Ok).blob.size).isEqualTo(200_000L)
            assertThat(contentLength).isEqualTo("200000")
            assertThat(transferEncoding).isNull()
            assertThat(received).isEqualTo(file.readBytes())
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `an empty or too big file isn't uploaded`() = runTest {
        val session = aSessionData()
        val empty = folder.newFile("empty.zip")
        assertThat(OmniaRelay.uploadBlob(session, empty, "application/zip")).isEqualTo(OmniaRelayBlobResult.Error(OmniaRelayResult.ServerError(413)))
        val big = folder.newFile("big.zip").apply { writeBytes(ByteArray(2048)) }
        assertThat(OmniaRelay.uploadBlob(session, big, "application/zip", maxBytes = 1024))
            .isEqualTo(OmniaRelayBlobResult.Error(OmniaRelayResult.ServerError(413)))
    }
}
