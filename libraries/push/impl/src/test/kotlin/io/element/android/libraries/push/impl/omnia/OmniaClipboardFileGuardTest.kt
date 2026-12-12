/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.push.impl.omnia

import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

/** The clipboard notification's Copy / Save / Open only act on files in the relayed clipboard's cache folder. */
class OmniaClipboardFileGuardTest {
    @get:Rule
    val temp = TemporaryFolder()

    private fun guard(path: String?, dir: File) = OmniaCopyClipboardReceiver.clipboardFileIn(path, dir)

    @Test
    fun `a received file in the clipboard cache is accepted`() {
        val dir = temp.newFolder("cache", "omnia_clipboard")
        val file = File(dir, "1700000000000_photo.png").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        assertThat(guard(file.absolutePath, dir)).isEqualTo(file.canonicalFile)
    }

    @Test
    fun `traversal out of the clipboard cache is refused`() {
        val dir = temp.newFolder("cache", "omnia_clipboard")
        File(temp.root, "cache/secret.db").writeText("s")
        File(temp.root, "shared_prefs.xml").writeText("s")
        assertThat(guard("${dir.absolutePath}/../secret.db", dir)).isNull()
        assertThat(guard("${dir.absolutePath}/../../shared_prefs.xml", dir)).isNull()
    }

    @Test
    fun `a symlink out of the clipboard cache is refused`() {
        val dir = temp.newFolder("cache", "omnia_clipboard")
        val outside = File(temp.root, "files_secret.txt").apply { writeText("s") }
        val link = File(dir, "evil.png")
        Files.createSymbolicLink(link.toPath(), outside.toPath())
        assertThat(guard(link.absolutePath, dir)).isNull()
    }

    @Test
    fun `a sibling folder with the same prefix is refused`() {
        val dir = temp.newFolder("cache", "omnia_clipboard")
        val sibling = temp.newFolder("cache", "omnia_clipboard_zip")
        val file = File(sibling, "a.zip").apply { writeText("z") }
        assertThat(guard(file.absolutePath, dir)).isNull()
    }

    @Test
    fun `missing or empty paths are refused`() {
        val dir = temp.newFolder("cache", "omnia_clipboard")
        assertThat(guard(null, dir)).isNull()
        assertThat(guard("", dir)).isNull()
        assertThat(guard(File(dir, "gone.png").absolutePath, dir)).isNull()
        assertThat(guard(dir.absolutePath, dir)).isNull()
    }
}
