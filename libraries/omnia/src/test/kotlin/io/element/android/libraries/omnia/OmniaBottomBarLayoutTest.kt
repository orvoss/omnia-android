/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.test.FakeMatrixClient
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Test

class OmniaBottomBarLayoutTest {
    private val all = setOf("inbox", "archive", "reminders", "low_priority", "hidden")

    @Test
    fun `parses the list in order, skipping blanks, repeats and non-strings`() {
        assertThat(OmniaBottomBarLayout.parse("""{"views": ["archive", "inbox", "", "archive", 3, {"a": 1}]}"""))
            .containsExactly("archive", "inbox").inOrder()
        assertThat(OmniaBottomBarLayout.parse("""{"views": []}""")).isEmpty()
        assertThat(OmniaBottomBarLayout.parse("{}")).isNull()
        assertThat(OmniaBottomBarLayout.parse("not json")).isNull()
        val list = listOf("reminders", "inbox")
        assertThat(OmniaBottomBarLayout.parse(OmniaBottomBarLayout.serialize(list))).isEqualTo(list)
    }

    @Test
    fun `ids another client added keep their place`() {
        val stored = listOf("inbox", "stories", "archive", "calls")
        // Moving archive first: "stories" still follows inbox, "calls" still follows archive.
        assertThat(OmniaBottomBarLayout.withKnown(stored, listOf("archive", "inbox"), all))
            .containsExactly("archive", "calls", "inbox", "stories").inOrder()
        // Two unknown ids in a row keep their order.
        assertThat(OmniaBottomBarLayout.withKnown(listOf("inbox", "x", "y"), listOf("inbox"), all)).containsExactly("inbox", "x", "y").inOrder()
        // One at the front stays at the front; one after a removed id goes after the id before that.
        assertThat(OmniaBottomBarLayout.withKnown(listOf("x", "inbox", "archive", "y"), listOf("inbox"), all))
            .containsExactly("x", "inbox", "y").inOrder()
        assertThat(OmniaBottomBarLayout.withKnown(null, listOf("inbox"), all)).containsExactly("inbox")
    }

    @Test
    fun `setKnown keeps ids another device added since this phone last read the list`() = runTest {
        var written: String? = null
        val client = FakeMatrixClient(
            getAccountDataLambda = { Result.success("""{"views": ["inbox", "archive"]}""") },
            setAccountDataLambda = { _, content ->
                written = content
                Result.success(Unit)
            },
        )
        val layout = OmniaBottomBarLayout(client)
        layout.refresh()
        assertThat(layout.views.value).containsExactly("inbox", "archive").inOrder()

        // The desktop has since added its own "calendar" list after the inbox, and a key this app doesn't know.
        withServerAccountData({ Result.success("""{"views": ["inbox", "calendar", "archive"], "compact": true}""") }) {
            layout.setKnown(listOf("archive", "inbox", "reminders"), all)
        }

        assertThat(layout.views.value).containsExactly("archive", "inbox", "calendar", "reminders").inOrder()
        assertThat(Json.parseToJsonElement(written!!))
            .isEqualTo(Json.parseToJsonElement("""{"views": ["archive", "inbox", "calendar", "reminders"], "compact": true}"""))
    }

    @Test
    fun `setKnown falls back to the list it last read when the server can't be reached`() = runTest {
        var written: String? = null
        val client = FakeMatrixClient(
            getAccountDataLambda = { Result.success("""{"views": ["inbox", "x"]}""") },
            setAccountDataLambda = { _, content ->
                written = content
                Result.success(Unit)
            },
        )
        val layout = OmniaBottomBarLayout(client)
        layout.refresh()
        withServerAccountData({ Result.failure(Exception("offline")) }) {
            layout.setKnown(listOf("archive", "inbox"), all)
        }
        assertThat(OmniaBottomBarLayout.parse(written!!)).containsExactly("archive", "inbox", "x").inOrder()
    }

    @Test
    fun `a failed write restores the previous list`() = runTest {
        val client = FakeMatrixClient(
            getAccountDataLambda = { Result.success("""{"views": ["inbox"]}""") },
            setAccountDataLambda = { _, _ -> Result.failure(Exception("network")) },
        )
        val layout = OmniaBottomBarLayout(client)
        layout.refresh()
        assertThat(layout.setKnown(listOf("archive"), all).isFailure).isTrue()
        assertThat(layout.views.value).containsExactly("inbox")
    }
}
