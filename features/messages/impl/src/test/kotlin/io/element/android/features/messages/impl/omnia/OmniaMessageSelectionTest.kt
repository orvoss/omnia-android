/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2023-2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.messages.impl.omnia

import app.cash.molecule.RecompositionMode
import app.cash.molecule.moleculeFlow
import app.cash.turbine.test
import com.google.common.truth.Truth.assertThat
import io.element.android.features.messages.impl.UserEventPermissions
import io.element.android.features.messages.impl.timeline.SelectionAction
import io.element.android.features.messages.impl.timeline.SelectionState
import io.element.android.features.messages.impl.timeline.TimelineEvent
import io.element.android.features.messages.impl.timeline.aTimelineItemEvent
import io.element.android.features.messages.impl.timeline.aTimelineState
import io.element.android.features.messages.impl.timeline.canApplyTo
import io.element.android.features.messages.impl.timeline.model.TimelineItem
import io.element.android.features.messages.impl.timeline.model.event.aTimelineItemImageContent
import io.element.android.features.messages.impl.timeline.model.event.aTimelineItemRedactedContent
import io.element.android.features.messages.impl.timeline.model.event.aTimelineItemStateEventContent
import io.element.android.features.messages.impl.timeline.model.event.aTimelineItemTextContent
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.UniqueId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.omnia.OmniaChatFeatures
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentSetOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.test.runTest
import org.junit.Test

class OmniaMessageSelectionTest {
    private val alice = UserId("@alice:server")
    private val bob = UserId("@bob:server")
    private val noLimits: (TimelineItem.Event) -> OmniaChatFeatures? = { null }

    private fun permissions(own: Boolean = true, other: Boolean = false) = UserEventPermissions.DEFAULT.copy(canRedactOwn = own, canRedactOther = other)

    private fun text(id: String, sender: UserId = alice, body: String = "text $id", mine: Boolean = false, at: Long = 0) =
        aTimelineItemEvent(
            eventId = EventId("\$$id"),
            senderId = sender,
            senderDisplayName = sender.value.substringAfter('@').substringBefore(':').replaceFirstChar { it.uppercase() },
            isMine = mine,
            content = aTimelineItemTextContent(body = body),
        ).copy(sentTimeMillis = at)

    @Test
    fun `only sent messages with real content can be selected`() {
        assertThat(text("a").omniaCanBeSelected()).isTrue()
        assertThat(aTimelineItemEvent(content = aTimelineItemImageContent()).omniaCanBeSelected()).isTrue()
        assertThat(aTimelineItemEvent(eventId = EventId("\$x"), content = aTimelineItemStateEventContent()).omniaCanBeSelected()).isFalse()
        assertThat(aTimelineItemEvent(eventId = EventId("\$x"), content = aTimelineItemRedactedContent()).omniaCanBeSelected()).isFalse()
        // Not sent yet: no event id.
        assertThat(text("a").copy(eventId = null).omniaCanBeSelected()).isFalse()
        assertThat(SelectionAction.Select.canApplyTo(text("a"))).isTrue()
        assertThat(SelectionAction.Select.canApplyTo(text("a").copy(eventId = null))).isFalse()
    }

    @Test
    fun `selected messages come oldest first, also from groups`() {
        val old = text("old", at = 1)
        val middle = text("middle", at = 2)
        val newest = text("newest", at = 3)
        val unselected = text("other", at = 4)
        val items = listOf(
            unselected,
            newest,
            TimelineItem.GroupedEvents(UniqueId("g"), persistentListOf(middle, old), persistentListOf()),
        )
        val ids = setOf(old.eventId!!, middle.eventId!!, newest.eventId!!)
        assertThat(omniaSelectedEvents(items, ids).map { it.eventId }).containsExactly(old.eventId, middle.eventId, newest.eventId).inOrder()
        assertThat(omniaSelectedEvents(items, emptySet())).isEmpty()
    }

    @Test
    fun `copying one sender's messages joins the texts`() {
        val events = listOf(text("a", body = "hello", at = 1), text("b", body = "world", at = 2))
        assertThat(omniaCopyTextOf(events)).isEqualTo("hello\nworld")
    }

    @Test
    fun `copying several senders' messages names each sender`() {
        val events = listOf(text("a", alice, "hello", at = 1), text("b", bob, "hi there", at = 2), text("c", alice, "bye", at = 3))
        assertThat(omniaCopyTextOf(events)).isEqualTo("Alice: hello\nBob: hi there\nAlice: bye")
    }

    @Test
    fun `copying uses a caption and skips messages without text`() {
        val image = aTimelineItemEvent(eventId = EventId("\$img"), senderId = alice, content = aTimelineItemImageContent(caption = "a caption"))
        val noCaption = aTimelineItemEvent(eventId = EventId("\$img2"), senderId = alice, content = aTimelineItemImageContent())
        assertThat(omniaCopyTextOf(listOf(image, noCaption, text("a", body = "text")))).isEqualTo("a caption\ntext")
        assertThat(omniaCopyTextOf(listOf(noCaption))).isEmpty()
    }

    @Test
    fun `nothing is available without a selection`() {
        val availability = omniaSelectionAvailability(emptyList(), permissions(), noLimits)
        assertThat(availability).isEqualTo(OmniaSelectionAvailability(canCopy = false, canForward = false, canDelete = false))
    }

    @Test
    fun `copy needs at least one message with text, forward needs every message and delete at least one`() {
        val image = aTimelineItemEvent(eventId = EventId("\$img"), isMine = true, content = aTimelineItemImageContent())
        val mine = text("a", mine = true)
        val state = aTimelineItemEvent(eventId = EventId("\$st"), isMine = true, content = aTimelineItemStateEventContent())

        omniaSelectionAvailability(listOf(image), permissions(), noLimits).let {
            assertThat(it.canCopy).isFalse()
            assertThat(it.canForward).isTrue()
            assertThat(it.canDelete).isTrue()
        }
        omniaSelectionAvailability(listOf(image, mine), permissions(), noLimits).let {
            assertThat(it.canCopy).isTrue()
            assertThat(it.canForward).isTrue()
            assertThat(it.canDelete).isTrue()
        }
        // A state event can't be forwarded, so it takes that away from the whole selection; it can't be removed either, but
        // delete only skips it.
        omniaSelectionAvailability(listOf(mine, state), permissions(), noLimits).let {
            assertThat(it.canCopy).isTrue()
            assertThat(it.canForward).isFalse()
            assertThat(it.canDelete).isTrue()
            assertThat(it.removableEventIds).containsExactly(mine.eventId)
        }
    }

    @Test
    fun `delete follows the user's permissions on each message`() {
        val mine = text("a", mine = true)
        val theirs = text("b", sender = bob)
        assertThat(omniaSelectionAvailability(listOf(mine), permissions(own = true, other = false), noLimits).canDelete).isTrue()
        assertThat(omniaSelectionAvailability(listOf(mine, theirs), permissions(own = true, other = true), noLimits).canDelete).isTrue()
        assertThat(omniaSelectionAvailability(listOf(mine), permissions(own = false, other = true), noLimits).canDelete).isFalse()
        assertThat(omniaSelectionAvailability(listOf(theirs), permissions(own = true, other = false), noLimits).canDelete).isFalse()
    }

    @Test
    fun `a mixed selection can be deleted but only removes the messages that can be removed`() {
        val mine = text("a", mine = true, at = 1)
        val theirs = text("b", sender = bob, at = 2)
        val mineToo = text("c", mine = true, at = 3)
        val availability = omniaSelectionAvailability(listOf(mine, theirs, mineToo), permissions(own = true, other = false), noLimits)
        assertThat(availability.canDelete).isTrue()
        assertThat(availability.removableCount).isEqualTo(2)
        assertThat(availability.removableEventIds).containsExactly(mine.eventId, mineToo.eventId).inOrder()
    }

    @Test
    fun `when every selected message can be removed they are all removable`() {
        val first = text("a", mine = true, at = 1)
        val second = text("b", mine = true, at = 2)
        val availability = omniaSelectionAvailability(listOf(first, second), permissions(), noLimits)
        assertThat(availability.canDelete).isTrue()
        assertThat(availability.removableCount).isEqualTo(2)
        assertThat(availability.removableEventIds).containsExactly(first.eventId, second.eventId).inOrder()
    }

    @Test
    fun `when no selected message can be removed delete is unavailable`() {
        val theirs = text("a", sender = bob, at = 1)
        val alsoTheirs = text("b", sender = alice, at = 2)
        val availability = omniaSelectionAvailability(listOf(theirs, alsoTheirs), permissions(own = true, other = false), noLimits)
        assertThat(availability.canDelete).isFalse()
        assertThat(availability.removableCount).isEqualTo(0)
        assertThat(availability.removableEventIds).isEmpty()
    }

    @Test
    fun `delete follows what each message's network can delete`() {
        val whatsApp = text("a", mine = true)
        val signal = text("b", mine = true)
        val cannotDelete = OmniaChatFeatures(delete = 0)
        val canDelete = OmniaChatFeatures(delete = 1)
        val featuresOf: (TimelineItem.Event) -> OmniaChatFeatures? = { if (it === signal) cannotDelete else canDelete }
        assertThat(omniaSelectionAvailability(listOf(whatsApp), permissions(), featuresOf).canDelete).isTrue()
        assertThat(omniaSelectionAvailability(listOf(signal), permissions(), featuresOf).canDelete).isFalse()
        // One message in a chat that can't delete is skipped in a merged chat's selection; the other is still removed.
        val merged = omniaSelectionAvailability(listOf(whatsApp, signal), permissions(), featuresOf)
        assertThat(merged.canDelete).isTrue()
        assertThat(merged.removableEventIds).containsExactly(whatsApp.eventId)
    }

    @Test
    fun `a message kept from the phone's copy can't be deleted`() {
        val kept = text("a", mine = true).copy(omniaDeleted = true)
        assertThat(omniaSelectionAvailability(listOf(kept), permissions(), noLimits).canDelete).isFalse()
    }

    private fun selectionOf(vararg events: TimelineItem.Event, action: SelectionAction = SelectionAction.Select) = SelectionState.Active(
        action = action,
        selectedEventIds = events.mapNotNull { it.eventId }.toSet().let { ids -> persistentSetOf<EventId>().addAll(ids) },
    )

    @Test
    fun `the selection state is null unless the general selection is active`() = runTest {
        val message = text("a", mine = true)
        val items = persistentListOf<TimelineItem>(message)
        listOf(SelectionState.Disabled, selectionOf(message, action = SelectionAction.Forward)).forEach { selection ->
            moleculeFlow(RecompositionMode.Immediate) {
                presentOmniaMessageSelection(
                    timelineState = aTimelineState(timelineItems = items, selectionState = selection),
                    permissions = permissions(),
                    featuresOf = noLimits,
                    refreshFeatures = {},
                    onCopy = {},
                    onForward = {},
                    onDelete = {},
                )
            }.test {
                assertThat(awaitItem()).isNull()
            }
        }
    }

    @Test
    fun `copy gives the texts oldest first and leaves selection mode`() = runTest {
        val first = text("a", alice, "hello", at = 1)
        val second = text("b", bob, "hi", at = 2)
        val timelineEvents = mutableListOf<TimelineEvent>()
        val copied = mutableListOf<String>()
        moleculeFlow(RecompositionMode.Immediate) {
            presentOmniaMessageSelection(
                timelineState = aTimelineState(
                    timelineItems = listOf<TimelineItem>(second, first).toImmutableList(),
                    selectionState = selectionOf(first, second),
                    eventSink = { timelineEvents += it },
                ),
                permissions = permissions(),
                featuresOf = noLimits,
                refreshFeatures = {},
                onCopy = { copied += it },
                onForward = {},
                onDelete = {},
            )
        }.test {
            val state = consumeItemsUntilSelection()
            assertThat(state.selectedCount).isEqualTo(2)
            state.eventSink(OmniaMessageSelectionEvent.Copy)
            assertThat(copied).containsExactly("Alice: hello\nBob: hi")
            assertThat(timelineEvents).containsExactly(TimelineEvent.ExitSelectionMode)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `forward gives the selected ids oldest first when every message can be forwarded`() = runTest {
        val first = text("a", at = 1)
        val second = text("b", at = 2)
        val state = aTimelineItemEvent(eventId = EventId("\$st"), content = aTimelineItemStateEventContent())
        val forwarded = mutableListOf<List<EventId>>()
        fun present(vararg selected: TimelineItem.Event) = moleculeFlow(RecompositionMode.Immediate) {
            presentOmniaMessageSelection(
                timelineState = aTimelineState(
                    timelineItems = listOf<TimelineItem>(state, second, first).toImmutableList(),
                    selectionState = selectionOf(*selected),
                ),
                permissions = permissions(),
                featuresOf = noLimits,
                refreshFeatures = {},
                onCopy = {},
                onForward = { forwarded += it },
                onDelete = {},
            )
        }
        present(first, second).test {
            consumeItemsUntilSelection().eventSink(OmniaMessageSelectionEvent.Forward)
        }
        assertThat(forwarded).containsExactly(listOf(first.eventId, second.eventId))
        forwarded.clear()
        // A state event is selected: it can't be forwarded, so the action does nothing.
        present(first, state).test {
            val selection = consumeItemsUntilSelection()
            assertThat(selection.canForward).isFalse()
            selection.eventSink(OmniaMessageSelectionEvent.Forward)
        }
        assertThat(forwarded).isEmpty()
    }

    @Test
    fun `delete asks first, then removes every selected message and leaves selection mode`() = runTest {
        val first = text("a", mine = true, at = 1)
        val second = text("b", mine = true, at = 2)
        val timelineEvents = mutableListOf<TimelineEvent>()
        val deleted = mutableListOf<List<EventId>>()
        moleculeFlow(RecompositionMode.Immediate) {
            presentOmniaMessageSelection(
                timelineState = aTimelineState(
                    timelineItems = listOf<TimelineItem>(second, first).toImmutableList(),
                    selectionState = selectionOf(first, second),
                    eventSink = { timelineEvents += it },
                ),
                permissions = permissions(),
                featuresOf = noLimits,
                refreshFeatures = {},
                onCopy = {},
                onForward = {},
                onDelete = { deleted += it },
            )
        }.test {
            val state = consumeItemsUntilSelection()
            assertThat(state.canDelete).isTrue()
            assertThat(state.confirmingDelete).isFalse()
            state.eventSink(OmniaMessageSelectionEvent.Delete)
            val confirming = awaitItem()!!
            assertThat(confirming.confirmingDelete).isTrue()
            assertThat(deleted).isEmpty()
            // Cancelling keeps the selection.
            confirming.eventSink(OmniaMessageSelectionEvent.CancelDelete)
            val cancelled = awaitItem()!!
            assertThat(cancelled.confirmingDelete).isFalse()
            assertThat(timelineEvents).isEmpty()
            cancelled.eventSink(OmniaMessageSelectionEvent.Delete)
            awaitItem()!!.eventSink(OmniaMessageSelectionEvent.ConfirmDelete)
            assertThat(deleted).containsExactly(listOf(first.eventId!!, second.eventId!!))
            assertThat(timelineEvents).containsExactly(TimelineEvent.ExitSelectionMode)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `delete only removes the messages that can be removed when the selection is mixed`() = runTest {
        val mine = text("a", mine = true, at = 1)
        val theirs = text("b", sender = bob, at = 2)
        val timelineEvents = mutableListOf<TimelineEvent>()
        val deleted = mutableListOf<List<EventId>>()
        moleculeFlow(RecompositionMode.Immediate) {
            presentOmniaMessageSelection(
                timelineState = aTimelineState(
                    timelineItems = listOf<TimelineItem>(theirs, mine).toImmutableList(),
                    selectionState = selectionOf(mine, theirs),
                    eventSink = { timelineEvents += it },
                ),
                permissions = permissions(own = true, other = false),
                featuresOf = noLimits,
                refreshFeatures = {},
                onCopy = {},
                onForward = {},
                onDelete = { deleted += it },
            )
        }.test {
            val state = consumeItemsUntilSelection()
            assertThat(state.selectedCount).isEqualTo(2)
            assertThat(state.removableCount).isEqualTo(1)
            assertThat(state.canDelete).isTrue()
            state.eventSink(OmniaMessageSelectionEvent.Delete)
            val confirming = awaitItem()!!
            assertThat(confirming.confirmingDelete).isTrue()
            confirming.eventSink(OmniaMessageSelectionEvent.ConfirmDelete)
            assertThat(deleted).containsExactly(listOf(mine.eventId!!))
            assertThat(timelineEvents).containsExactly(TimelineEvent.ExitSelectionMode)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `delete does nothing when no selected message can be removed`() = runTest {
        val theirs = text("a", sender = bob, at = 1)
        val alsoTheirs = text("b", sender = alice, at = 2)
        val deleted = mutableListOf<List<EventId>>()
        moleculeFlow(RecompositionMode.Immediate) {
            presentOmniaMessageSelection(
                timelineState = aTimelineState(
                    timelineItems = listOf<TimelineItem>(alsoTheirs, theirs).toImmutableList(),
                    selectionState = selectionOf(theirs, alsoTheirs),
                ),
                permissions = permissions(own = true, other = false),
                featuresOf = noLimits,
                refreshFeatures = {},
                onCopy = {},
                onForward = {},
                onDelete = { deleted += it },
            )
        }.test {
            val state = consumeItemsUntilSelection()
            assertThat(state.canDelete).isFalse()
            assertThat(state.removableCount).isEqualTo(0)
            state.eventSink(OmniaMessageSelectionEvent.Delete)
            state.eventSink(OmniaMessageSelectionEvent.ConfirmDelete)
            expectNoEvents()
            assertThat(deleted).isEmpty()
        }
    }

    /** The state once the features have been refreshed (an earlier one is emitted before that). */
    private suspend fun app.cash.turbine.TurbineTestContext<OmniaMessageSelectionState?>.consumeItemsUntilSelection(): OmniaMessageSelectionState {
        var item = awaitItem()
        while (item == null) item = awaitItem()
        return item
    }
}
