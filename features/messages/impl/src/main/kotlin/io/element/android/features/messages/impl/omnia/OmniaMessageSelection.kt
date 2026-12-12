/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2023-2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.messages.impl.omnia

import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.features.messages.impl.UserEventPermissions
import io.element.android.features.messages.impl.actionlist.omniaCanRemove
import io.element.android.features.messages.impl.timeline.SelectionAction
import io.element.android.features.messages.impl.timeline.SelectionState
import io.element.android.features.messages.impl.timeline.TimelineEvent
import io.element.android.features.messages.impl.timeline.TimelineState
import io.element.android.features.messages.impl.timeline.model.TimelineItem
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemLegacyCallInviteContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemRedactedContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemRtcNotificationContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemStateContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemTextBasedContent
import io.element.android.features.messages.impl.timeline.model.event.canBeForwarded
import io.element.android.features.messages.impl.timeline.model.event.captionOrNull
import io.element.android.libraries.designsystem.components.dialogs.ConfirmationDialog
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.IconButton
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.designsystem.theme.components.TopAppBar
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.omnia.OmniaChatFeatures
import io.element.android.libraries.ui.strings.CommonPlurals
import io.element.android.libraries.ui.strings.CommonStrings
import io.element.android.libraries.omnia.R as OmniaR

/**
 * Omnia: what can be done with the messages selected from a message's menu ("Select"). Upstream's selection mode only
 * forwards; this one also copies and deletes, so each action says whether it applies to the whole selection.
 */
data class OmniaMessageSelectionState(
    val selectedCount: Int,
    /** At least one selected message has text (or a caption) to copy. */
    val canCopy: Boolean,
    /** Every selected message can be forwarded. */
    val canForward: Boolean,
    /** At least one selected message can be removed for everyone (permissions, content and what the network allows). */
    val canDelete: Boolean,
    /** How many of the selected messages can be removed; the others are skipped by Delete. */
    val removableCount: Int,
    /** The "Delete N messages?" dialog is shown. */
    val confirmingDelete: Boolean,
    val eventSink: (OmniaMessageSelectionEvent) -> Unit,
)

sealed interface OmniaMessageSelectionEvent {
    data object Copy : OmniaMessageSelectionEvent
    data object Forward : OmniaMessageSelectionEvent

    /** Asks for confirmation. */
    data object Delete : OmniaMessageSelectionEvent
    data object ConfirmDelete : OmniaMessageSelectionEvent
    data object CancelDelete : OmniaMessageSelectionEvent
}

/** Whether a message can be part of the general selection: sent, and not a state change, a removed message or a call notice. */
internal fun TimelineItem.Event.omniaCanBeSelected(): Boolean = isRemote && when (content) {
    is TimelineItemStateContent,
    is TimelineItemRedactedContent,
    is TimelineItemRtcNotificationContent,
    is TimelineItemLegacyCallInviteContent -> false
    else -> true
}

/** The selected messages, oldest first (the timeline lists the newest first; groups of removed messages are looked into). */
internal fun omniaSelectedEvents(items: List<TimelineItem>, selected: Set<EventId>): List<TimelineItem.Event> {
    if (selected.isEmpty()) return emptyList()
    return items
        .flatMap { item ->
            when (item) {
                is TimelineItem.Event -> listOf(item)
                is TimelineItem.GroupedEvents -> item.events
                is TimelineItem.Virtual -> emptyList()
            }
        }
        .filter { it.eventId in selected }
        .sortedBy { it.sentTimeMillis }
}

/** The text copying [event] gives: its body, or a file's or album's caption; null if it has none. */
internal fun omniaCopyTextOf(event: TimelineItem.Event): String? {
    val text = when (val content = event.content) {
        is TimelineItemTextBasedContent -> content.body
        else -> content.captionOrNull()
    }
    return text?.takeIf { it.isNotBlank() }
}

/**
 * The text copying [events] (oldest first) gives: one line per message with text, each starting "Sender: " when the
 * selection has several senders.
 */
internal fun omniaCopyTextOf(events: List<TimelineItem.Event>): String {
    val withText = events.mapNotNull { event -> omniaCopyTextOf(event)?.let { event to it } }
    val severalSenders = withText.map { (event, _) -> event.senderId }.distinct().size > 1
    return withText.joinToString("\n") { (event, text) -> if (severalSenders) "${event.safeSenderName}: $text" else text }
}

/** What the selection ([events]) allows. [featuresOf] gives the limits of the network a message is in (a merged chat has several). */
internal fun omniaSelectionAvailability(
    events: List<TimelineItem.Event>,
    permissions: UserEventPermissions,
    featuresOf: (TimelineItem.Event) -> OmniaChatFeatures?,
): OmniaSelectionAvailability {
    if (events.isEmpty()) return OmniaSelectionAvailability(canCopy = false, canForward = false, canDelete = false)
    val removable = events.filter { omniaCanRemove(it, permissions, featuresOf(it)) }
    return OmniaSelectionAvailability(
        canCopy = events.any { omniaCopyTextOf(it) != null },
        canForward = events.all { it.isRemote && it.content.canBeForwarded() },
        // Delete skips the messages that can't be removed, so one removable message is enough.
        canDelete = removable.isNotEmpty(),
        removableEventIds = removable.mapNotNull { it.eventId },
    )
}

internal data class OmniaSelectionAvailability(
    val canCopy: Boolean,
    val canForward: Boolean,
    val canDelete: Boolean,
    /** The selected messages Delete removes (oldest first); the others are skipped. */
    val removableEventIds: List<EventId> = emptyList(),
) {
    val removableCount: Int get() = removableEventIds.size
}

/**
 * Omnia: the state of the general selection ([SelectionAction.Select]), null while there is none. [onCopy] puts the text on
 * the clipboard, [onForward] opens the forward screen, [onDelete] removes the messages (it routes to each message's own room
 * in a merged chat, as the timeline does); copying and deleting leave selection mode.
 */
@Composable
internal fun presentOmniaMessageSelection(
    timelineState: TimelineState,
    permissions: UserEventPermissions,
    featuresOf: (TimelineItem.Event) -> OmniaChatFeatures?,
    refreshFeatures: suspend () -> Unit,
    onCopy: (String) -> Unit,
    onForward: (List<EventId>) -> Unit,
    onDelete: (List<EventId>) -> Unit,
): OmniaMessageSelectionState? {
    val selection = timelineState.selectionState as? SelectionState.Active
    val active = selection?.action == SelectionAction.Select
    var confirmingDelete by remember(active) { mutableStateOf(false) }
    // What the network allows is read from the server's room features, which can change while the chat is open.
    LaunchedEffect(active) {
        if (active) refreshFeatures()
    }
    if (!active || selection == null) return null
    val events = omniaSelectedEvents(timelineState.timelineItems, selection.selectedEventIds)
    val availability = omniaSelectionAvailability(events, permissions, featuresOf)

    fun handleEvent(event: OmniaMessageSelectionEvent) {
        when (event) {
            OmniaMessageSelectionEvent.Copy -> if (availability.canCopy) {
                onCopy(omniaCopyTextOf(events))
                timelineState.eventSink(TimelineEvent.ExitSelectionMode)
            }
            OmniaMessageSelectionEvent.Forward -> if (availability.canForward) {
                onForward(events.mapNotNull { it.eventId })
            }
            OmniaMessageSelectionEvent.Delete -> confirmingDelete = availability.canDelete
            OmniaMessageSelectionEvent.CancelDelete -> confirmingDelete = false
            OmniaMessageSelectionEvent.ConfirmDelete -> {
                confirmingDelete = false
                if (availability.canDelete) {
                    onDelete(availability.removableEventIds)
                    timelineState.eventSink(TimelineEvent.ExitSelectionMode)
                }
            }
        }
    }

    return OmniaMessageSelectionState(
        selectedCount = events.size,
        canCopy = availability.canCopy,
        canForward = availability.canForward,
        canDelete = availability.canDelete,
        removableCount = availability.removableCount,
        confirmingDelete = confirmingDelete,
        eventSink = ::handleEvent,
    )
}

/** Omnia: the selection's top bar: close, "N selected", and copy, forward and delete (greyed out when they don't apply; delete skips what can't be removed). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun OmniaMessageSelectionTopBar(
    state: OmniaMessageSelectionState,
    onCloseClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    TopAppBar(
        modifier = modifier,
        title = {
            Text(
                text = pluralStringResource(CommonPlurals.common_selected_count, state.selectedCount, state.selectedCount),
                modifier = Modifier.semantics {
                    heading()
                    liveRegion = LiveRegionMode.Polite
                },
            )
        },
        navigationIcon = {
            IconButton(onClick = onCloseClick) {
                Icon(imageVector = CompoundIcons.Close(), contentDescription = stringResource(CommonStrings.action_close))
            }
        },
        actions = {
            IconButton(onClick = { state.eventSink(OmniaMessageSelectionEvent.Copy) }, enabled = state.canCopy) {
                Icon(imageVector = CompoundIcons.Copy(), contentDescription = stringResource(CommonStrings.action_copy))
            }
            IconButton(onClick = { state.eventSink(OmniaMessageSelectionEvent.Forward) }, enabled = state.canForward) {
                Icon(imageVector = CompoundIcons.Forward(), contentDescription = stringResource(CommonStrings.action_forward))
            }
            IconButton(onClick = { state.eventSink(OmniaMessageSelectionEvent.Delete) }, enabled = state.canDelete) {
                Icon(imageVector = CompoundIcons.Delete(), contentDescription = stringResource(CommonStrings.action_delete))
            }
        },
    )
}

/** Omnia: asks before removing the selected messages for everyone. */
@Composable
internal fun OmniaDeleteMessagesDialog(state: OmniaMessageSelectionState) {
    if (!state.confirmingDelete) return
    val partial = state.removableCount < state.selectedCount
    ConfirmationDialog(
        title = if (partial) {
            stringResource(OmniaR.string.omnia_select_delete_partial_title, state.removableCount, state.selectedCount)
        } else {
            pluralStringResource(OmniaR.plurals.omnia_select_delete_title, state.selectedCount, state.selectedCount)
        },
        content = stringResource(if (partial) OmniaR.string.omnia_select_delete_partial_content else OmniaR.string.omnia_select_delete_content),
        submitText = stringResource(CommonStrings.action_delete),
        destructiveSubmit = true,
        onSubmitClick = { state.eventSink(OmniaMessageSelectionEvent.ConfirmDelete) },
        onDismiss = { state.eventSink(OmniaMessageSelectionEvent.CancelDelete) },
    )
}
