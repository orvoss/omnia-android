/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.test.FakeMatrixClient
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Test

class OmniaAccountDataKeepTest {
    private fun json(text: String) = Json.parseToJsonElement(text)

    private fun merged(stored: String?, content: String, shape: OmniaJsonShape) = json(OmniaAccountDataKeep.merged(stored, content, shape))

    @Test
    fun `unknown top-level keys are kept, known ones follow the new content`() {
        val result = merged(
            stored = """{"rooms": ["!old:x"], "folders": ["f"], "colour": "red"}""",
            content = """{"rooms": ["!new:x"], "folders": []}""",
            shape = OmniaHidden.SHAPE,
        )
        assertThat(result).isEqualTo(json("""{"rooms": ["!new:x"], "folders": [], "colour": "red"}"""))
    }

    @Test
    fun `a known key the app leaves out is removed`() {
        val result = merged("""{"room": "!a:x", "set_up": true}""", """{"room": "!a:x"}""", OmniaNoteToSelf.SHAPE)
        assertThat(result).isEqualTo(json("""{"room": "!a:x"}"""))
    }

    @Test
    fun `list items keep their unknown keys, matched by id`() {
        val result = merged(
            stored = """{"folders": [{"id": "a", "name": "A", "rooms": [], "muted": false, "pinned": true, "icon": "🐱"},
                                     {"id": "b", "name": "B", "rooms": [], "muted": false, "icon": "🐶"}]}""",
            content = """{"folders": [{"id": "b", "name": "Bee", "rooms": [], "muted": true},
                                      {"id": "a", "name": "A", "rooms": [], "muted": false}]}""",
            shape = OmniaFolders.SHAPE,
        )
        assertThat(result).isEqualTo(
            json(
                """{"folders": [{"id": "b", "name": "Bee", "rooms": [], "muted": true, "icon": "🐶"},
                                {"id": "a", "name": "A", "rooms": [], "muted": false, "icon": "🐱"}]}"""
            )
        )
    }

    @Test
    fun `merged chats are matched by their main room`() {
        val result = merged(
            stored = """{"chats": [{"rooms": ["!a:x", "!b:x"], "label": "home"}]}""",
            content = """{"chats": [{"rooms": ["!a:x", "!b:x", "!c:x"]}]}""",
            shape = OmniaMergedChats.SHAPE,
        )
        assertThat(result).isEqualTo(json("""{"chats": [{"rooms": ["!a:x", "!b:x", "!c:x"], "label": "home"}]}"""))
    }

    @Test
    fun `map entries keep their unknown keys, and removed ids stay removed`() {
        val result = merged(
            stored = """{"rooms": {"!a:x": {"name": "Mum", "colour": "red"}, "!b:x": {"name": "Dad"}}}""",
            content = """{"rooms": {"!a:x": {"name": "Mother"}}}""",
            shape = OmniaChatOverrides.SHAPE,
        )
        assertThat(result).isEqualTo(json("""{"rooms": {"!a:x": {"name": "Mother", "colour": "red"}}}"""))
    }

    @Test
    fun `networks this app doesn't know keep their level`() {
        val result = merged(
            stored = """{"networks": {"telegram": "off", "bluesky": "mentions"}}""",
            content = """{"networks": {}}""",
            shape = OmniaNetworkNotifications.SHAPE,
        )
        assertThat(result).isEqualTo(json("""{"networks": {"bluesky": "mentions"}}"""))
    }

    @Test
    fun `unreadable stored content is replaced`() {
        assertThat(merged("not json", """{"favourites": []}""", AccountDataOmniaReactionFavourites.SHAPE)).isEqualTo(json("""{"favourites": []}"""))
        assertThat(merged(null, """{"favourites": []}""", AccountDataOmniaReactionFavourites.SHAPE)).isEqualTo(json("""{"favourites": []}"""))
        assertThat(merged("[1]", """{"favourites": []}""", AccountDataOmniaReactionFavourites.SHAPE)).isEqualTo(json("""{"favourites": []}"""))
    }

    @Test
    fun `a store's write keeps what a newer client added`() = runTest {
        var written: String? = null
        val client = FakeMatrixClient(
            getAccountDataLambda = { Result.success("""{"rooms": [], "folders": [], "future": 1}""") },
            setAccountDataLambda = { _, content ->
                written = content
                Result.success(Unit)
            },
        )
        val hidden = OmniaHidden(client, backgroundScope)
        hidden.setRoomsHidden(listOf(RoomId("!a:example.com")), hidden = true)
        assertThat(json(written!!)).isEqualTo(json("""{"rooms": ["!a:example.com"], "folders": [], "future": 1}"""))
    }

    @Test
    fun `a failed read before writing refuses the write instead of stripping unknown keys`() = runTest {
        var wrote = false
        val client = FakeMatrixClient(
            getAccountDataLambda = { Result.failure(IllegalStateException("offline")) },
            setAccountDataLambda = { _, _ ->
                wrote = true
                Result.success(Unit)
            },
        )
        val result = client.setOmniaAccountData(OmniaHidden.EVENT_TYPE, """{"rooms": [], "folders": []}""", OmniaHidden.SHAPE)
        assertThat(result.isFailure).isTrue()
        assertThat(wrote).isFalse()
    }

    @Test
    fun `server-first writes merge fresh cross-device edits before writing`() = runTest {
        var written: String? = null
        val client = FakeMatrixClient(
            // Local SDK cache is stale (empty), while server already has !desktop:x hidden.
            getAccountDataLambda = { Result.success("""{"rooms": [], "folders": []}""") },
            setAccountDataLambda = { _, content ->
                written = content
                Result.success(Unit)
            },
        )
        val previousFetcher = OmniaServerAccountData.fetcher
        try {
            OmniaServerAccountData.fetcher = { _, _ ->
                Result.success("""{"rooms": ["!desktop:example.com"], "folders": [], "future": 2}""")
            }
            val hidden = OmniaHidden(client, backgroundScope)
            hidden.setRoomsHidden(listOf(RoomId("!phone:example.com")), hidden = true)
            assertThat(json(written!!)).isEqualTo(
                json("""{"rooms": ["!desktop:example.com", "!phone:example.com"], "folders": [], "future": 2}""")
            )
        } finally {
            OmniaServerAccountData.fetcher = previousFetcher
        }
    }

    @Test
    fun `writing before init loads does not wipe existing account data, and a failed write rolls back`() = runTest {
        val existing = RoomId("!old:example.com")
        val added = RoomId("!new:example.com")
        var stored = """{"rooms": ["${existing.value}"], "folders": []}"""
        var failWrite = false
        val client = FakeMatrixClient(
            getAccountDataLambda = { Result.success(stored) },
            setAccountDataLambda = { _, content ->
                if (failWrite) {
                    Result.failure(IllegalStateException("network"))
                } else {
                    stored = content
                    Result.success(Unit)
                }
            },
        )
        // Write immediately without running backgroundScope's init coroutine first.
        val hidden = OmniaHidden(client, backgroundScope)
        assertThat(hidden.setRoomsHidden(listOf(added), hidden = true).isSuccess).isTrue()
        assertThat(hidden.hidden.value.rooms).containsExactly(existing, added)

        failWrite = true
        assertThat(hidden.setRoomsHidden(listOf(existing), hidden = false).isFailure).isTrue()
        assertThat(hidden.hidden.value.rooms).containsExactly(existing, added)
    }
}
