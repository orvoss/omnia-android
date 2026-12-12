/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Test
import java.io.File

class OmniaGifsTest {
    @Test
    fun `parses KLIPY response in order, skips ads, and caps send size at 6 MB`() {
        val json = """
            {
              "result": true,
              "data": {
                "data": [
                  {
                    "id": 8041071659142944,
                    "slug": "hello-hi-662",
                    "title": "Hello",
                    "type": "gif",
                    "file": {
                      "hd": { "gif": { "url": "https://static.klipy.com/hd.gif", "width": 498, "height": 498, "size": 4001918 } },
                      "md": {
                        "gif": { "url": "https://static.klipy.com/md.gif", "width": 498, "height": 498, "size": 3721260 },
                        "webp": { "url": "https://static.klipy.com/md.webp", "width": 498, "height": 498, "size": 1 }
                      },
                      "sm": {
                        "gif": { "url": "https://static.klipy.com/sm.gif", "width": 220, "height": 220, "size": 314884 },
                        "webp": { "url": "https://static.klipy.com/sm.webp", "width": 220, "height": 220, "size": 80118 }
                      },
                      "xs": { "gif": { "url": "https://static.klipy.com/xs.gif", "width": 90, "height": 90, "size": 71468 } }
                    }
                  },
                  { "id": "ad-1", "type": "ad" },
                  {
                    "id": 2,
                    "slug": "big-wave",
                    "title": "",
                    "file": {
                      "hd": { "gif": { "url": "https://static.klipy.com/2hd.gif", "width": 498, "height": 300, "size": 9000000 } },
                      "md": { "gif": { "url": "https://static.klipy.com/2md.gif", "width": 498, "height": 300, "size": 7000000 } },
                      "sm": { "gif": { "url": "https://static.klipy.com/2sm.gif", "width": 220, "height": 132, "size": 900000 } }
                    }
                  }
                ],
                "has_next": true
              }
            }
        """.trimIndent()

        val page = OmniaGifs.parse(json).getOrThrow()
        assertThat(page.hasNext).isTrue()
        assertThat(page.gifs).hasSize(2)
        assertThat(page.gifs[0]).isEqualTo(
            OmniaGif(
                id = "8041071659142944",
                title = "Hello",
                previewUrl = "https://static.klipy.com/sm.webp",
                width = 220,
                height = 220,
                sendUrl = "https://static.klipy.com/md.gif",
            )
        )
        assertThat(page.gifs[1]).isEqualTo(
            OmniaGif(
                id = "2",
                title = "big wave",
                previewUrl = "https://static.klipy.com/2sm.gif",
                width = 220,
                height = 132,
                sendUrl = "https://static.klipy.com/2sm.gif",
            )
        )
    }

    @Test
    fun `cleanKey trims whitespace and line breaks`() {
        assertThat(OmniaGifs.cleanKey("  abc123  ")).isEqualTo("abc123")
        assertThat(OmniaGifs.cleanKey("abc123\n")).isEqualTo("abc123")
        assertThat(OmniaGifs.cleanKey("\tabc\r\n123 \n")).isEqualTo("abc123")
        assertThat(OmniaGifs.cleanKey("abc 123")).isEqualTo("abc123")
    }

    @Test
    fun `cleanKey strips matching surrounding quotes`() {
        assertThat(OmniaGifs.cleanKey("\"abc123\"")).isEqualTo("abc123")
        assertThat(OmniaGifs.cleanKey("'abc123'")).isEqualTo("abc123")
        assertThat(OmniaGifs.cleanKey("  \"abc123\"\n")).isEqualTo("abc123")
        assertThat(OmniaGifs.cleanKey("\" abc 123 \"")).isEqualTo("abc123")
    }

    @Test
    fun `cleanKey keeps mismatched or lone quotes`() {
        assertThat(OmniaGifs.cleanKey("\"abc123'")).isEqualTo("\"abc123'")
        assertThat(OmniaGifs.cleanKey("\"abc123")).isEqualTo("\"abc123")
        assertThat(OmniaGifs.cleanKey("\"")).isEqualTo("\"")
        assertThat(OmniaGifs.cleanKey("a\"b")).isEqualTo("a\"b")
    }

    @Test
    fun `cleanKey of a blank or empty key is empty`() {
        assertThat(OmniaGifs.cleanKey("")).isEmpty()
        assertThat(OmniaGifs.cleanKey("   \n\t ")).isEmpty()
        assertThat(OmniaGifs.cleanKey("\"\"")).isEmpty()
        assertThat(OmniaGifs.cleanKey("'  '")).isEmpty()
    }

    @Test
    fun `resolveKey prefers the built-in key, as the desktop app does`() {
        assertThat(OmniaGifs.resolveKey(builtIn = "builtin", saved = "saved")).isEqualTo("builtin")
        assertThat(OmniaGifs.resolveKey(builtIn = "  \"builtin\"\n", saved = "saved")).isEqualTo("builtin")
    }

    @Test
    fun `resolveKey falls back to the saved key when there is no built-in key`() {
        assertThat(OmniaGifs.resolveKey(builtIn = "", saved = "saved")).isEqualTo("saved")
        assertThat(OmniaGifs.resolveKey(builtIn = "  ", saved = " 'saved' \n")).isEqualTo("saved")
        assertThat(OmniaGifs.resolveKey(builtIn = "\"\"", saved = "saved")).isEqualTo("saved")
    }

    @Test
    fun `resolveKey is empty when neither key is usable`() {
        assertThat(OmniaGifs.resolveKey(builtIn = "", saved = null)).isEmpty()
        assertThat(OmniaGifs.resolveKey(builtIn = " ", saved = "  ")).isEmpty()
        assertThat(OmniaGifs.resolveKey(builtIn = "", saved = "\"\"")).isEmpty()
    }

    @Test
    fun `the key store resolves like the desktop app and cleans what is saved`() {
        val keys = InMemoryOmniaGifKeys()
        assertThat(keys.resolved()).isNull()
        assertThat(keys.hasBuiltInKey).isFalse()
        keys.savedKey = " \"saved\" \n"
        assertThat(keys.savedKey).isEqualTo("saved")
        assertThat(keys.resolved()).isEqualTo("saved")
        keys.savedKey = "  "
        assertThat(keys.savedKey).isNull()
        assertThat(keys.resolved()).isNull()

        val withBuiltIn = InMemoryOmniaGifKeys(builtIn = "builtin", saved = "saved")
        assertThat(withBuiltIn.hasBuiltInKey).isTrue()
        assertThat(withBuiltIn.resolved()).isEqualTo("builtin")
    }

    @Test
    fun `the key's status says where it comes from`() {
        assertThat(omniaGifKeyStatus(hasBuiltIn = false, hasSaved = false)).isEqualTo(OmniaGifKeyStatus.NotSet)
        assertThat(omniaGifKeyStatus(hasBuiltIn = false, hasSaved = true)).isEqualTo(OmniaGifKeyStatus.Saved)
        assertThat(omniaGifKeyStatus(hasBuiltIn = true, hasSaved = true)).isEqualTo(OmniaGifKeyStatus.BuiltIn)
        assertThat(omniaGifKeyStatus(hasBuiltIn = true, hasSaved = false)).isEqualTo(OmniaGifKeyStatus.BuiltIn)
    }

    @Test
    fun `fileName sanitizes title and download rejects non-KLIPY hosts`() = runTest {
        assertThat(OmniaGifs.fileName("Hello, World!!")).isEqualTo("hello-world.gif")
        assertThat(OmniaGifs.fileName("   ")).isEqualTo("gif.gif")

        val rejected = OmniaGifs.downloadToCache(
            cacheDir = File(System.getProperty("java.io.tmpdir")),
            gif = OmniaGif("1", "evil", "https://example.com/a.gif", 10, 10, "https://example.com/a.gif"),
        )
        assertThat(rejected.isFailure).isTrue()
    }
}
