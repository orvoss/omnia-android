/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2023-2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.home.impl.omnia

import androidx.compose.runtime.Composable
import app.cash.turbine.TurbineTestContext
import com.google.common.truth.Truth.assertThat
import io.element.android.features.home.impl.model.RoomListRoomSummary
import io.element.android.features.home.impl.model.RoomSummaryDisplayType
import io.element.android.features.home.impl.model.createRoomListRoomSummary
import io.element.android.features.home.impl.roomlist.RoomListEvent
import io.element.android.libraries.architecture.Presenter
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.room.RoomNotificationMode
import io.element.android.libraries.omnia.OmniaMuteDuration
import io.element.android.tests.testutils.test
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.test.runTest
import org.junit.Test

class OmniaChatSelectionPresenterTest {
    private val roomA = RoomId("!a:server")
    private val roomB = RoomId("!b:server")
    private val roomC = RoomId("!c:server")

    private fun chat(
        roomId: RoomId,
        unread: Long = 0,
        isFavorite: Boolean = false,
        muted: Boolean = false,
        archived: Boolean = false,
        lowPriority: Boolean = false,
    ): RoomListRoomSummary = createRoomListRoomSummary(
        numberOfUnreadMessages = unread,
        isFavorite = isFavorite,
        userDefinedNotificationMode = RoomNotificationMode.MUTE.takeIf { muted },
    ).copy(id = roomId.value, roomId = roomId, isArchived = archived, isLowPriority = lowPriority)

    private class Harness(
        private val summaries: List<RoomListRoomSummary>,
        private val hidden: Set<RoomId> = emptySet(),
    ) {
        val dispatched = mutableListOf<RoomListEvent>()
        private val selection = OmniaChatSelectionPresenter()

        val presenter = object : Presenter<OmniaChatSelectionState> {
            @Composable
            override fun present() = selection.present(summaries, hidden) { dispatched += it }
        }
    }

    /** Selects [rooms] from the first state and returns the state with all of them selected. */
    private suspend fun TurbineTestContext<OmniaChatSelectionState>.select(rooms: List<RoomId>): OmniaChatSelectionState {
        awaitItem().eventSink(OmniaChatSelectionEvent.Enter(rooms.first()))
        var state = awaitItem()
        rooms.drop(1).forEach { room ->
            state.eventSink(OmniaChatSelectionEvent.Toggle(room))
            state = awaitItem()
        }
        return state
    }

    @Test
    fun `nothing is selected at first`() = runTest {
        Harness(listOf(chat(roomA))).presenter.test {
            val state = awaitItem()
            assertThat(state.isActive).isFalse()
            assertThat(state.count).isEqualTo(0)
        }
    }

    @Test
    fun `entering selects the chat, tapping toggles others and deselecting the last one ends it`() = runTest {
        Harness(listOf(chat(roomA), chat(roomB))).presenter.test {
            awaitItem().eventSink(OmniaChatSelectionEvent.Enter(roomA))
            awaitItem().let {
                assertThat(it.isActive).isTrue()
                assertThat(it.selected).containsExactly(roomA)
                it.eventSink(OmniaChatSelectionEvent.Toggle(roomB))
            }
            awaitItem().let {
                assertThat(it.selected).containsExactly(roomA, roomB)
                assertThat(it.count).isEqualTo(2)
                it.eventSink(OmniaChatSelectionEvent.Toggle(roomA))
            }
            awaitItem().let {
                assertThat(it.selected).containsExactly(roomB)
                it.eventSink(OmniaChatSelectionEvent.Toggle(roomB))
            }
            assertThat(awaitItem().isActive).isFalse()
        }
    }

    @Test
    fun `exit clears the selection without acting on the chats`() = runTest {
        val harness = Harness(listOf(chat(roomA), chat(roomB)))
        harness.presenter.test {
            select(listOf(roomA, roomB)).eventSink(OmniaChatSelectionEvent.Exit)
            assertThat(awaitItem().isActive).isFalse()
            assertThat(harness.dispatched).isEmpty()
        }
    }

    @Test
    fun `folders and invites can't be selected`() = runTest {
        val folder = chat(roomB).copy(omniaFolder = OmniaFolderRow(id = "f", chatCount = 1))
        val invite = chat(roomC).copy(displayType = RoomSummaryDisplayType.INVITE)
        Harness(listOf(chat(roomA), folder, invite)).presenter.test {
            val state = select(listOf(roomA))
            state.eventSink(OmniaChatSelectionEvent.Toggle(roomB))
            state.eventSink(OmniaChatSelectionEvent.Toggle(roomC))
            state.eventSink(OmniaChatSelectionEvent.Toggle(RoomId("!unknown:server")))
            expectNoEvents()
            assertThat(state.selected).containsExactly(roomA)
        }
    }

    @Test
    fun `select all selects every chat and a second time clears the selection`() = runTest {
        Harness(listOf(chat(roomA), chat(roomB), chat(roomC))).presenter.test {
            val first = awaitItem()
            assertThat(first.allSelected).isFalse()
            first.eventSink(OmniaChatSelectionEvent.SelectAll)
            val all = awaitItem()
            assertThat(all.selected).containsExactly(roomA, roomB, roomC)
            assertThat(all.allSelected).isTrue()
            all.eventSink(OmniaChatSelectionEvent.SelectAll)
            val none = awaitItem()
            assertThat(none.isActive).isFalse()
            assertThat(none.allSelected).isFalse()
        }
    }

    @Test
    fun `select all completes a partial selection`() = runTest {
        Harness(listOf(chat(roomA), chat(roomB), chat(roomC))).presenter.test {
            val partial = select(listOf(roomA))
            assertThat(partial.allSelected).isFalse()
            partial.eventSink(OmniaChatSelectionEvent.SelectAll)
            assertThat(awaitItem().selected).containsExactly(roomA, roomB, roomC)
        }
    }

    @Test
    fun `select all skips folders and invites`() = runTest {
        val folder = chat(roomB).copy(omniaFolder = OmniaFolderRow(id = "f", chatCount = 1))
        val invite = chat(roomC).copy(displayType = RoomSummaryDisplayType.INVITE)
        Harness(listOf(chat(roomA), folder, invite)).presenter.test {
            awaitItem().eventSink(OmniaChatSelectionEvent.SelectAll)
            val state = awaitItem()
            assertThat(state.selected).containsExactly(roomA)
            assertThat(state.allSelected).isTrue()
        }
    }

    @Test
    fun `select all does nothing when no chat can be selected`() = runTest {
        val folder = chat(roomA).copy(omniaFolder = OmniaFolderRow(id = "f", chatCount = 1))
        Harness(listOf(folder)).presenter.test {
            val state = awaitItem()
            state.eventSink(OmniaChatSelectionEvent.SelectAll)
            expectNoEvents()
            assertThat(state.allSelected).isFalse()
        }
    }

    @Test
    fun `a custom snooze time picked from the date and time picker is sent to every selected chat`() = runTest {
        val harness = Harness(listOf(chat(roomA).copy(name = "Alice"), chat(roomB).copy(name = "Bob")))
        harness.presenter.test {
            awaitItem().eventSink(OmniaChatSelectionEvent.SelectAll)
            val customAt = 1_893_456_000_000L
            awaitItem().eventSink(OmniaChatSelectionEvent.Snooze(customAt))
            assertThat(awaitItem().isActive).isFalse()
            assertThat(harness.dispatched).containsExactly(
                RoomListEvent.OmniaBatchSnooze(listOf(roomA to "Alice", roomB to "Bob"), customAt),
            )
        }
    }

    @Test
    fun `mark as read is offered when most selected chats are unread and applies to all of them`() = runTest {
        val harness = Harness(listOf(chat(roomA, unread = 2), chat(roomB, unread = 1), chat(roomC)))
        harness.presenter.test {
            val state = select(listOf(roomA, roomB, roomC))
            assertThat(state.markAsRead).isTrue()
            state.eventSink(OmniaChatSelectionEvent.ToggleRead)
            // The selection ends once the action runs.
            assertThat(awaitItem().isActive).isFalse()
            assertThat(harness.dispatched).containsExactly(
                RoomListEvent.MarkAsRead(roomA),
                RoomListEvent.MarkAsRead(roomB),
                RoomListEvent.MarkAsRead(roomC),
            ).inOrder()
        }
    }

    @Test
    fun `mark as unread is offered when most selected chats are read`() = runTest {
        val harness = Harness(listOf(chat(roomA), chat(roomB), chat(roomC, unread = 3)))
        harness.presenter.test {
            val state = select(listOf(roomA, roomB, roomC))
            assertThat(state.markAsRead).isFalse()
            state.eventSink(OmniaChatSelectionEvent.ToggleRead)
            awaitItem()
            assertThat(harness.dispatched).containsExactly(
                RoomListEvent.MarkAsUnread(roomA),
                RoomListEvent.MarkAsUnread(roomB),
                RoomListEvent.MarkAsUnread(roomC),
            ).inOrder()
        }
    }

    @Test
    fun `pin pins every chat when not all are pinned`() = runTest {
        val harness = Harness(listOf(chat(roomA, isFavorite = true), chat(roomB)))
        harness.presenter.test {
            val state = select(listOf(roomA, roomB))
            assertThat(state.allPinned).isFalse()
            state.eventSink(OmniaChatSelectionEvent.TogglePinned)
            awaitItem()
            assertThat(harness.dispatched).containsExactly(
                RoomListEvent.SetRoomIsFavorite(roomA, true),
                RoomListEvent.SetRoomIsFavorite(roomB, true),
            ).inOrder()
        }
    }

    @Test
    fun `pin unpins every chat when all are pinned`() = runTest {
        val harness = Harness(listOf(chat(roomA, isFavorite = true), chat(roomB, isFavorite = true)))
        harness.presenter.test {
            val state = select(listOf(roomA, roomB))
            assertThat(state.allPinned).isTrue()
            state.eventSink(OmniaChatSelectionEvent.TogglePinned)
            awaitItem()
            assertThat(harness.dispatched).containsExactly(
                RoomListEvent.SetRoomIsFavorite(roomA, false),
                RoomListEvent.SetRoomIsFavorite(roomB, false),
            ).inOrder()
        }
    }

    @Test
    fun `mute mutes every chat in one batch when not all are muted`() = runTest {
        val harness = Harness(listOf(chat(roomA, muted = true), chat(roomB)))
        harness.presenter.test {
            val state = select(listOf(roomA, roomB))
            assertThat(state.allMuted).isFalse()
            state.eventSink(OmniaChatSelectionEvent.ToggleMuted)
            awaitItem()
            assertThat(harness.dispatched).containsExactly(
                RoomListEvent.OmniaBatchMute(listOf(roomA, roomB), OmniaMuteDuration.Always),
            )
        }
    }

    @Test
    fun `timed mute dispatches a single batch mute with the chosen duration`() = runTest {
        val harness = Harness(listOf(chat(roomA), chat(roomB)))
        harness.presenter.test {
            select(listOf(roomA, roomB)).eventSink(OmniaChatSelectionEvent.Mute(OmniaMuteDuration.EightHours))
            awaitItem()
            assertThat(harness.dispatched).containsExactly(
                RoomListEvent.OmniaBatchMute(listOf(roomA, roomB), OmniaMuteDuration.EightHours),
            )
        }
    }

    @Test
    fun `mute unmutes every chat in one batch when all are muted`() = runTest {
        val harness = Harness(listOf(chat(roomA, muted = true), chat(roomB, muted = true)))
        harness.presenter.test {
            val state = select(listOf(roomA, roomB))
            assertThat(state.allMuted).isTrue()
            state.eventSink(OmniaChatSelectionEvent.Unmute)
            awaitItem()
            assertThat(harness.dispatched).containsExactly(RoomListEvent.OmniaBatchUnmute(listOf(roomA, roomB)))
        }
    }

    @Test
    fun `snooze snoozes every selected chat in one batch`() = runTest {
        val harness = Harness(listOf(chat(roomA).copy(name = "Alice"), chat(roomB).copy(name = "Bob")))
        harness.presenter.test {
            select(listOf(roomA, roomB)).eventSink(OmniaChatSelectionEvent.Snooze(123_456L))
            awaitItem()
            assertThat(harness.dispatched).containsExactly(
                RoomListEvent.OmniaBatchSnooze(listOf(roomA to "Alice", roomB to "Bob"), 123_456L),
            )
        }
    }

    @Test
    fun `archive archives every selected chat in one batch`() = runTest {
        val harness = Harness(listOf(chat(roomA), chat(roomB, archived = true)))
        harness.presenter.test {
            select(listOf(roomA, roomB)).eventSink(OmniaChatSelectionEvent.ToggleArchived)
            awaitItem()
            assertThat(harness.dispatched).containsExactly(
                RoomListEvent.OmniaBatchArchive(listOf(roomA, roomB), true),
            )
        }
    }

    @Test
    fun `archive unarchives every chat in one batch when all are archived`() = runTest {
        val harness = Harness(listOf(chat(roomA, archived = true), chat(roomB, archived = true)))
        harness.presenter.test {
            val state = select(listOf(roomA, roomB))
            assertThat(state.allArchived).isTrue()
            state.eventSink(OmniaChatSelectionEvent.ToggleArchived)
            awaitItem()
            assertThat(harness.dispatched).containsExactly(
                RoomListEvent.OmniaBatchArchive(listOf(roomA, roomB), false),
            )
        }
    }

    @Test
    fun `low priority applies to every selected chat`() = runTest {
        val harness = Harness(listOf(chat(roomA), chat(roomB, lowPriority = true)))
        harness.presenter.test {
            select(listOf(roomA, roomB)).eventSink(OmniaChatSelectionEvent.ToggleLowPriority)
            awaitItem()
            assertThat(harness.dispatched).containsExactly(
                RoomListEvent.SetRoomIsLowPriority(roomA, true),
                RoomListEvent.SetRoomIsLowPriority(roomB, true),
            ).inOrder()
        }
    }

    @Test
    fun `hide hides every selected chat in one batch when not all are hidden`() = runTest {
        val harness = Harness(listOf(chat(roomA), chat(roomB)), hidden = setOf(roomB))
        harness.presenter.test {
            select(listOf(roomA, roomB)).eventSink(OmniaChatSelectionEvent.ToggleHidden)
            awaitItem()
            assertThat(harness.dispatched).containsExactly(
                RoomListEvent.OmniaBatchHide(listOf(roomA, roomB), true),
            )
        }
    }

    @Test
    fun `move to folder sends all the selected chats at once`() = runTest {
        val harness = Harness(listOf(chat(roomA), chat(roomB)))
        harness.presenter.test {
            select(listOf(roomA, roomB)).eventSink(OmniaChatSelectionEvent.MoveToFolder)
            awaitItem()
            assertThat(harness.dispatched).containsExactly(RoomListEvent.OmniaMoveToFolder(listOf(roomA, roomB)))
        }
    }

    @Test
    fun `a merged chat counts as hidden when one of its rooms is`() = runTest {
        val merged = chat(roomA).copy(mergedRoomIds = persistentListOf(roomB))
        val harness = Harness(listOf(merged), hidden = setOf(roomB))
        harness.presenter.test {
            val state = select(listOf(roomA))
            assertThat(state.allHidden).isTrue()
            state.eventSink(OmniaChatSelectionEvent.ToggleHidden)
            awaitItem()
            assertThat(harness.dispatched).containsExactly(RoomListEvent.OmniaBatchHide(listOf(roomA), false))
        }
    }
}
