/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.media.MediaSource
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.nio.file.Files

class OmniaSafeIoTest {
    @get:Rule
    val temp = TemporaryFolder()

    /** Counts what was read, to show an oversized stream isn't read to its end. */
    private class CountingStream(size: Int) : InputStream() {
        private val inner = ByteArrayInputStream(ByteArray(size) { (it % 251).toByte() })
        var read = 0L
            private set

        override fun read(): Int = inner.read().also { if (it >= 0) read++ }

        override fun read(b: ByteArray, off: Int, len: Int): Int = inner.read(b, off, len).also { if (it > 0) read += it }
    }

    @Test
    fun `a stream under the cap is read whole`() {
        val bytes = CountingStream(1000).readBytesCapped(4096)
        assertThat(bytes.size).isEqualTo(1000)
        assertThat(bytes[999]).isEqualTo((999 % 251).toByte())
    }

    @Test
    fun `a stream exactly at the cap is read whole`() {
        assertThat(CountingStream(200_000).readBytesCapped(200_000).size).isEqualTo(200_000)
        assertThat(ByteArray(0).inputStream().readBytesCapped(0)).isEmpty()
    }

    @Test
    fun `a stream past the cap fails without reading the rest`() {
        val stream = CountingStream(10 * 1024 * 1024)
        val error = assertThrows(OmniaResponseTooLargeException::class.java) { stream.readBytesCapped(100_000) }
        assertThat(error.maxBytes).isEqualTo(100_000)
        // At most one byte past the cap.
        assertThat(stream.read).isAtMost(100_001L)
    }

    @Test
    fun `one byte over the cap fails`() {
        assertThrows(OmniaResponseTooLargeException::class.java) { CountingStream(65_537).readBytesCapped(65_536) }
    }

    @Test
    fun `text is decoded as UTF-8 and capped by bytes`() {
        val text = "héllo ✨"
        assertThat(text.toByteArray().inputStream().readTextCapped(64)).isEqualTo(text)
        assertThrows(OmniaResponseTooLargeException::class.java) { text.toByteArray().inputStream().readTextCapped(3) }
    }

    @Test
    fun `copying to disk stops at the cap`() {
        val output = ByteArrayOutputStream()
        assertThat(CountingStream(5000).copyToCapped(output, 5000, bufferSize = 1024)).isEqualTo(5000)
        assertThat(output.size()).isEqualTo(5000)
        val stream = CountingStream(1_000_000)
        assertThrows(OmniaResponseTooLargeException::class.java) { stream.copyToCapped(ByteArrayOutputStream(), 4096, bufferSize = 1024) }
        assertThat(stream.read).isAtMost(4097L)
    }

    @Test
    fun `path segments are percent-encoded`() {
        assertThat(omniaPathSegment("example.com")).isEqualTo("example.com")
        assertThat(omniaPathSegment("AbC-12_x.y~z")).isEqualTo("AbC-12_x.y~z")
        // Ports and user ids keep their ':' and '@'.
        assertThat(omniaPathSegment("example.org:8448")).isEqualTo("example.org:8448")
        assertThat(omniaPathSegment("a/b")).isEqualTo("a%2Fb")
        assertThat(omniaPathSegment("a?b=c")).isEqualTo("a%3Fb%3Dc")
        assertThat(omniaPathSegment("a#b")).isEqualTo("a%23b")
        assertThat(omniaPathSegment("100%")).isEqualTo("100%25")
        assertThat(omniaPathSegment("a b")).isEqualTo("a%20b")
        assertThat(omniaPathSegment("a+b&c")).isEqualTo("a%2Bb%26c")
        assertThat(omniaPathSegment("..%2F")).isEqualTo("..%252F")
        assertThat(omniaPathSegment("é")).isEqualTo("%C3%A9")
        assertThat(omniaPathSegment("a\nb")).isEqualTo("a%0Ab")
    }

    @Test
    fun `empty and dot segments are rejected`() {
        assertThat(omniaPathSegment("")).isNull()
        assertThat(omniaPathSegment(".")).isNull()
        assertThat(omniaPathSegment("..")).isNull()
        // Not a dot segment: kept.
        assertThat(omniaPathSegment("...")).isEqualTo("...")
    }

    @Test
    fun `media stream URLs encode the server and media id`() {
        fun urlOf(mxc: String) = omniaStreamOf(MediaSource(mxc), "https://hs.example/", "token")?.url
        assertThat(urlOf("mxc://example.com/AbCdEf123")).isEqualTo("https://hs.example/_omnia/media/example.com/AbCdEf123")
        assertThat(urlOf("mxc://example.org:8448/id")).isEqualTo("https://hs.example/_omnia/media/example.org:8448/id")
        // MediaSource drops an mxc URL's '#fragment' itself; a '?' stays part of the id.
        assertThat(urlOf("mxc://server/a?b#c")).isEqualTo("https://hs.example/_omnia/media/server/a%3Fb")
        assertThat(urlOf("mxc://server/a?b=c&d")).isEqualTo("https://hs.example/_omnia/media/server/a%3Fb%3Dc%26d")
        assertThat(urlOf("mxc://server/a%2F b")).isEqualTo("https://hs.example/_omnia/media/server/a%252F%20b")
        assertThat(urlOf("mxc://ser ver?x/id")).isEqualTo("https://hs.example/_omnia/media/ser%20ver%3Fx/id")
    }

    @Test
    fun `media stream URLs refuse traversal and malformed ids`() {
        fun urlOf(mxc: String) = omniaStreamOf(MediaSource(mxc), "https://hs.example", "token")?.url
        listOf(
            "mxc://../id",
            "mxc://./id",
            "mxc://server/..",
            "mxc://server/.",
            "mxc://server/a/b",
            "mxc://server/../../_matrix/client",
            "mxc://server/",
            "mxc:///id",
            "mxc://server",
            "https://server/id",
        ).forEach { assertThat(urlOf(it)).isNull() }
    }

    @Test
    fun `files inside the allowed folder are accepted`() {
        val dir = temp.newFolder("omnia_clipboard")
        val file = File(dir, "123_photo.png").apply { writeText("x") }
        assertThat(omniaFileInside(file.absolutePath, dir)).isEqualTo(file.canonicalFile)
        // A path that wanders but ends up inside is fine.
        assertThat(omniaFileInside("${dir.absolutePath}/../omnia_clipboard/123_photo.png", dir)).isEqualTo(file.canonicalFile)
    }

    @Test
    fun `traversal out of the allowed folder is refused`() {
        val dir = temp.newFolder("omnia_clipboard")
        val secret = temp.newFile("secret.txt").apply { writeText("s") }
        assertThat(omniaFileInside("${dir.absolutePath}/../secret.txt", dir)).isNull()
        assertThat(omniaFileInside(secret.absolutePath, dir)).isNull()
    }

    @Test
    fun `a sibling folder sharing the name's prefix is refused`() {
        val dir = temp.newFolder("foo")
        val evil = temp.newFolder("foo_evil")
        val file = File(evil, "a.png").apply { writeText("x") }
        assertThat(omniaFileInside(file.absolutePath, dir)).isNull()
    }

    @Test
    fun `a symlink pointing outside is refused`() {
        val dir = temp.newFolder("omnia_clipboard")
        val outside = temp.newFile("outside.txt").apply { writeText("s") }
        val link = File(dir, "link.txt")
        Files.createSymbolicLink(link.toPath(), outside.toPath())
        assertThat(omniaFileInside(link.absolutePath, dir)).isNull()
        // A symlinked folder out of it too.
        val outsideDir = temp.newFolder("elsewhere")
        File(outsideDir, "b.txt").writeText("s")
        Files.createSymbolicLink(File(dir, "sub").toPath(), outsideDir.toPath())
        assertThat(omniaFileInside("${dir.absolutePath}/sub/b.txt", dir)).isNull()
    }

    @Test
    fun `missing, blank, directory and the folder itself are refused`() {
        val dir = temp.newFolder("omnia_clipboard")
        val sub = File(dir, "sub").apply { mkdirs() }
        assertThat(omniaFileInside(null, dir)).isNull()
        assertThat(omniaFileInside("", dir)).isNull()
        assertThat(omniaFileInside("   ", dir)).isNull()
        assertThat(omniaFileInside(File(dir, "missing.png").absolutePath, dir)).isNull()
        assertThat(omniaFileInside(sub.absolutePath, dir)).isNull()
        assertThat(omniaFileInside(dir.absolutePath, dir)).isNull()
        assertThat(omniaFileInside("${dir.absolutePath}/a\u0000.png", dir)).isNull()
    }
}
