/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.concurrent.Executor

class OmniaTranslationDiskCacheTest {
    @get:Rule
    val folder = TemporaryFolder()

    // Runs the cache's file work at once, on the test's thread.
    private val direct = Executor { it.run() }

    @Test
    fun `translations last between launches without storing the original`() {
        val file = folder.newFile("cache.jsonl")
        val hello = OmniaTranslated("Hello \"there\"\nfriend", "fr", OmniaTranslationEngine.Telegram)
        OmniaTranslationDiskCache(file, writer = direct).put("en\u0000Bonjour", hello)
        assertThat(OmniaTranslationDiskCache(file).get("en\u0000Bonjour")).isEqualTo(hello)
        assertThat(OmniaTranslationDiskCache(file).get("en\u0000Salut")).isNull()
        assertThat(file.readText()).doesNotContain("Bonjour")
    }

    @Test
    fun `keeps the newest entries and compacts the file`() {
        val file = folder.newFile("cache.jsonl")
        val cache = OmniaTranslationDiskCache(file, maxEntries = 3, writer = direct)
        (1..10).forEach { cache.put("key$it", OmniaTranslated("text$it", null)) }
        val reloaded = OmniaTranslationDiskCache(file, maxEntries = 3)
        assertThat(reloaded.get("key1")).isNull()
        assertThat(reloaded.get("key10")?.text).isEqualTo("text10")
        assertThat(reloaded.get("key8")?.text).isEqualTo("text8")
        assertThat(file.readLines().size).isAtMost(6)
    }

    @Test
    fun `bad lines are skipped`() {
        val file = folder.newFile("cache.jsonl")
        file.writeText("not json\n{\"k\":\"x\"}\n")
        assertThat(OmniaTranslationDiskCache(file).get("anything")).isNull()
    }

    @Test
    fun `nothing touches the file on the caller's thread`() {
        val file = folder.newFile("cache.jsonl")
        val hello = OmniaTranslated("Hello", "fr")
        OmniaTranslationDiskCache(file, writer = direct).put("en\u0000Bonjour", hello)
        val queued = ArrayList<Runnable>()
        val cache = OmniaTranslationDiskCache(file, writer = { queued += it })
        cache.preload()
        // Not loaded yet: memory only, no blocking read.
        assertThat(cache.isLoaded).isFalse()
        assertThat(cache.getIfLoaded("en\u0000Bonjour")).isNull()
        // A put before loading is saved on the writer too.
        cache.put("en\u0000Salut", OmniaTranslated("Hi", "fr"))
        assertThat(file.readLines()).hasSize(1)
        queued.toList().forEach { it.run() }
        assertThat(cache.isLoaded).isTrue()
        assertThat(cache.getIfLoaded("en\u0000Bonjour")).isEqualTo(hello)
        assertThat(cache.getIfLoaded("en\u0000Salut")?.text).isEqualTo("Hi")
        assertThat(file.readLines()).hasSize(2)
    }

    @Test
    fun `a put once loaded is in memory at once and saved on the writer`() {
        val file = folder.newFile("cache.jsonl")
        val queued = ArrayList<Runnable>()
        val cache = OmniaTranslationDiskCache(file, writer = { queued += it })
        cache.get("anything")
        cache.put("key", OmniaTranslated("text", null))
        assertThat(cache.getIfLoaded("key")?.text).isEqualTo("text")
        assertThat(file.readText()).isEmpty()
        queued.forEach { it.run() }
        assertThat(OmniaTranslationDiskCache(file, writer = direct).get("key")?.text).isEqualTo("text")
    }

    @Test
    fun `awaitLoaded reads the file off the caller's thread`() = runTest {
        val file = folder.newFile("cache.jsonl")
        OmniaTranslationDiskCache(file, writer = direct).put("key", OmniaTranslated("text", null))
        val cache = OmniaTranslationDiskCache(file, writer = { error("the writer isn't needed to load") })
        cache.awaitLoaded()
        assertThat(cache.getIfLoaded("key")?.text).isEqualTo("text")
    }
}
