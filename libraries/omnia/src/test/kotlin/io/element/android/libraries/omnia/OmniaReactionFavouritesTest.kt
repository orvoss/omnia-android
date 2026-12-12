/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.test.FakeMatrixClient
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Test

class OmniaReactionFavouritesTest {
    @Test
    fun `keeps emojis typed on the keyboard, one per character as shown`() {
        assertThat(omniaEmojisIn("👍abc ❤️1😂")).containsExactly("👍", "❤️", "😂").inOrder()
        assertThat(omniaEmojisIn("👨‍👩‍👧")).containsExactly("👨‍👩‍👧")
        assertThat(omniaEmojisIn("👍🏽")).containsExactly("👍🏽")
        assertThat(omniaEmojisIn("1️⃣")).containsExactly("1️⃣")
        assertThat(omniaEmojisIn("hello")).isEmpty()
    }

    @Test
    fun `reads back what it writes`() {
        val favourites = listOf("🔥", "👍🏽", "❤️")
        assertThat(AccountDataOmniaReactionFavourites.parse(AccountDataOmniaReactionFavourites.serialize(favourites)))
            .isEqualTo(favourites)
        assertThat(AccountDataOmniaReactionFavourites.parse("{}")).isNull()
    }

    @Test
    fun `a malformed entry is skipped, keeping the valid ones`() {
        assertThat(AccountDataOmniaReactionFavourites.parse("""{"favourites": ["🔥", {"x": 1}, 3, ["👍"], "", " ", null, "❤️", "🔥"]}"""))
            .containsExactly("🔥", "❤️")
            .inOrder()
    }

    @Test
    fun `defaults are only used when there is nothing usable at the top level`() {
        listOf(null, "", "not json", "[]", "3", """{"favourites": "👍"}""", """{"favourites": {}}""", """{"favourites": []}""", """{"favourites": [1, {}]}""")
            .forEach { content -> assertThat(AccountDataOmniaReactionFavourites.parse(content)).isNull() }
    }

    @Test
    fun `refresh reads the server first and keeps valid entries next to malformed ones`() = runTest {
        val client = FakeMatrixClient(getAccountDataLambda = { Result.success("""{"favourites": ["👍"]}""") })
        val store = AccountDataOmniaReactionFavourites(client)
        withServerAccountData({ Result.success("""{"favourites": ["🔥", {"bad": true}, "😂"]}""") }) {
            store.refresh()
        }
        assertThat(store.favourites()).containsExactly("🔥", "😂").inOrder()
    }

    @Test
    fun `refresh falls back to the local cache when the server can't be reached`() = runTest {
        val client = FakeMatrixClient(getAccountDataLambda = { Result.success("""{"favourites": ["🙏"]}""") })
        val store = AccountDataOmniaReactionFavourites(client)
        withServerAccountData({ Result.failure(Exception("offline")) }) { store.refresh() }
        assertThat(store.favourites()).containsExactly("🙏")
    }

    @Test
    fun `writing keeps keys another client added since this phone last read it`() = runTest {
        var written: String? = null
        val client = FakeMatrixClient(
            getAccountDataLambda = { Result.success("""{"favourites": ["👍"]}""") },
            setAccountDataLambda = { _, content ->
                written = content
                Result.success(Unit)
            },
        )
        val store = AccountDataOmniaReactionFavourites(client)
        withServerAccountData({ Result.success("""{"favourites": ["👍"], "skin_tone": "medium"}""") }) {
            assertThat(store.set(listOf("🔥", "❤️")).isSuccess).isTrue()
        }
        assertThat(Json.parseToJsonElement(written!!)).isEqualTo(Json.parseToJsonElement("""{"favourites": ["🔥", "❤️"], "skin_tone": "medium"}"""))
        assertThat(store.favourites()).containsExactly("🔥", "❤️").inOrder()
    }

    @Test
    fun `a failed write is undone`() = runTest {
        val client = FakeMatrixClient(
            getAccountDataLambda = { Result.success(null) },
            setAccountDataLambda = { _, _ -> Result.failure(Exception("network")) },
        )
        val store = AccountDataOmniaReactionFavourites(client)
        assertThat(store.set(listOf("🔥")).isFailure).isTrue()
        assertThat(store.favourites()).isEqualTo(AccountDataOmniaReactionFavourites.DEFAULT)
    }

    @Test
    fun `writes are serialised, so a refresh can't interleave with one`() = runTest {
        val release = CompletableDeferred<Unit>()
        var serverReads = 0
        val client = FakeMatrixClient(
            getAccountDataLambda = { Result.success(null) },
            setAccountDataLambda = { _, _ -> Result.success(Unit) },
        )
        val store = AccountDataOmniaReactionFavourites(client)
        val previous = OmniaServerAccountData.fetcher
        OmniaServerAccountData.fetcher = { _, _ ->
            serverReads++
            release.await()
            Result.success(null)
        }
        try {
            val write = async { store.set(listOf("🔥")) }
            testScheduler.advanceUntilIdle()
            val refresh = async { store.refresh() }
            testScheduler.advanceUntilIdle()
            // The write holds the lock while it reads the server; the refresh waits for it.
            assertThat(serverReads).isEqualTo(1)
            release.complete(Unit)
            write.await()
            refresh.await()
            assertThat(serverReads).isEqualTo(2)
        } finally {
            OmniaServerAccountData.fetcher = previous
        }
    }
}
