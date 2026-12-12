/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.test.A_SESSION_ID
import io.element.android.libraries.matrix.test.FakeMatrixClient
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Before
import org.junit.Test

/** A write reads the server once (reusing a store's read just before it), keeps unknown keys, and never reuses stale reads. */
class OmniaServerAccountDataTest {
    private val type = "app.omnia.test"
    private val shape = OmniaJsonShape.Obj("rooms")
    private var now = 1_000L
    private val previousClock = OmniaServerAccountData.clock
    private val previousFetcher = OmniaServerAccountData.fetcher

    private var server = """{"rooms": ["!a:x"], "future": 1}"""
    private var gets = 0
    private val written = ArrayList<String>()

    private val client = FakeMatrixClient(
        getAccountDataLambda = { Result.success(null) },
        setAccountDataLambda = { _, content ->
            written += content
            server = content
            Result.success(Unit)
        },
    )

    @Before
    fun setUp() {
        OmniaServerAccountData.clock = { now }
        OmniaServerAccountData.fetcher = { _, _ ->
            gets++
            Result.success(server)
        }
    }

    @After
    fun tearDown() {
        OmniaServerAccountData.clock = previousClock
        OmniaServerAccountData.fetcher = previousFetcher
    }

    private fun json(text: String) = Json.parseToJsonElement(text)

    @Test
    fun `a write right after a read costs no second GET and keeps unknown keys`() = runTest {
        client.getServerOmniaAccountData(type)
        assertThat(client.setOmniaAccountData(type, """{"rooms": ["!b:x"]}""", shape).isSuccess).isTrue()
        assertThat(gets).isEqualTo(1)
        assertThat(json(written.single())).isEqualTo(json("""{"rooms": ["!b:x"], "future": 1}"""))
    }

    @Test
    fun `a write on its own reads the server once`() = runTest {
        client.setOmniaAccountData(type, """{"rooms": []}""", shape)
        assertThat(gets).isEqualTo(1)
        assertThat(json(written.single())).isEqualTo(json("""{"rooms": [], "future": 1}"""))
    }

    @Test
    fun `a read is used by one write only, so the next write reads again`() = runTest {
        client.getServerOmniaAccountData(type)
        client.setOmniaAccountData(type, """{"rooms": ["!b:x"]}""", shape)
        // Another device adds a key between the two writes.
        server = """{"rooms": ["!b:x"], "future": 1, "other": 2}"""
        client.setOmniaAccountData(type, """{"rooms": ["!c:x"]}""", shape)
        assertThat(gets).isEqualTo(2)
        assertThat(json(written.last())).isEqualTo(json("""{"rooms": ["!c:x"], "future": 1, "other": 2}"""))
    }

    @Test
    fun `an old read isn't reused`() = runTest {
        client.getServerOmniaAccountData(type)
        now += OmniaServerAccountData.WRITE_REUSE_MS + 1
        client.setOmniaAccountData(type, """{"rooms": []}""", shape)
        assertThat(gets).isEqualTo(2)
    }

    @Test
    fun `reads always ask the server`() = runTest {
        client.getServerOmniaAccountData(type)
        client.getServerOmniaAccountData(type)
        assertThat(gets).isEqualTo(2)
    }

    @Test
    fun `a failed write forgets the read`() = runTest {
        val failing = FakeMatrixClient(
            getAccountDataLambda = { Result.success(null) },
            setAccountDataLambda = { _, _ -> Result.failure(IllegalStateException("network")) },
        )
        failing.getServerOmniaAccountData(type)
        assertThat(failing.setOmniaAccountData(type, """{"rooms": []}""", shape).isFailure).isTrue()
        assertThat(OmniaServerAccountData.takeFreshForWrite(A_SESSION_ID, type)).isNull()
    }

    @Test
    fun `a GET in flight across an invalidation can't store what it read`() = runTest {
        val answer = CompletableDeferred<Result<String?>>()
        OmniaServerAccountData.fetcher = { _, _ -> answer.await() }
        val read = async { OmniaServerAccountData.fetch(A_SESSION_ID, type) }
        runCurrent()
        OmniaServerAccountData.invalidate(A_SESSION_ID, type)
        answer.complete(Result.success("""{"rooms": ["!stale:x"]}"""))
        read.await()
        assertThat(OmniaServerAccountData.takeFreshForWrite(A_SESSION_ID, type)).isNull()
    }

    @Test
    fun `a write's own content isn't reused for the next write`() = runTest {
        client.setOmniaAccountData(type, """{"rooms": []}""", shape)
        assertThat(OmniaServerAccountData.takeFreshForWrite(A_SESSION_ID, type)).isNull()
    }
}
