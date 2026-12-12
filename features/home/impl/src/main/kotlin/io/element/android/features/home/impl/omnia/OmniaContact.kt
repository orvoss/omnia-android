/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.home.impl.omnia

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import dev.zacsweers.metro.Inject
import io.element.android.features.home.impl.model.RoomListRoomSummary
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.omnia.OmniaContacts
import io.element.android.libraries.omnia.OmniaMergedChats
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.launch
import timber.log.Timber

/**
 * Omnia: a person's contact card, opened from the People list: their name, number and chats on every network, with
 * Rename, Merge, "Add a chat" and "Not this person" (which correct the People list's guesses, synced by [OmniaContacts]).
 */
@Immutable
data class OmniaContactState(
    /** The person's People entry while the card is open. */
    val person: RoomListRoomSummary?,
    /** Whether the card shows the picker of other people to add. */
    val isAdding: Boolean,
    /** For the picker: everyone else in the People list. */
    val others: ImmutableList<RoomListRoomSummary>,
    val eventSink: (OmniaContactEvent) -> Unit,
) {
    companion object {
        val Closed = OmniaContactState(person = null, isAdding = false, others = persistentListOf(), eventSink = {})
    }
}

sealed interface OmniaContactEvent {
    /** Opens the card of the People entry whose chats include [roomId]. */
    data class Open(val roomId: RoomId) : OmniaContactEvent
    data object Close : OmniaContactEvent

    /** A blank name goes back to the newest chat's. */
    data class Rename(val name: String?) : OmniaContactEvent

    /** The chat [roomId] (one of the card's) is someone else. */
    data class NotThisPerson(val roomId: RoomId) : OmniaContactEvent
    data class SetAdding(val adding: Boolean) : OmniaContactEvent

    /** Adds the person whose People entry is [roomId] to this one. */
    data class Add(val roomId: RoomId) : OmniaContactEvent

    /** Merges the person's chats into one chat. */
    data object Merge : OmniaContactEvent
}

@Inject
class OmniaContactPresenter(
    private val contacts: OmniaContacts,
    private val mergedChats: OmniaMergedChats,
) {
    /** [people] is the People list as shown (empty in other lists, which closes the card). */
    @Composable
    fun present(people: List<RoomListRoomSummary>): OmniaContactState {
        val coroutineScope = rememberCoroutineScope()
        // A room of the person, which follows them through renames, additions and merges.
        var anchor by remember { mutableStateOf<RoomId?>(null) }
        var isAdding by remember { mutableStateOf(false) }
        val person = anchor?.let { room -> people.firstOrNull { entry -> entry.omniaPerson?.roomIds?.contains(room) == true } }

        fun handle(event: OmniaContactEvent) {
            when (event) {
                is OmniaContactEvent.Open -> {
                    anchor = event.roomId
                    isAdding = false
                }
                OmniaContactEvent.Close -> {
                    anchor = null
                    isAdding = false
                }
                is OmniaContactEvent.SetAdding -> isAdding = event.adding
                is OmniaContactEvent.Rename -> {
                    val roomIds = person?.omniaPerson?.roomIds ?: return
                    coroutineScope.launch { contacts.setName(roomIds, event.name).onFailure { Timber.e(it, "Could not rename the contact") } }
                }
                is OmniaContactEvent.NotThisPerson -> {
                    val chats = person?.omniaPerson?.chats ?: return
                    val chat = chats.firstOrNull { it.roomId == event.roomId } ?: return
                    val rest = chats - chat
                    if (rest.isEmpty()) return
                    if (anchor in chat.roomIds) anchor = rest.first().roomId
                    coroutineScope.launch {
                        contacts.separate(chat.roomIds, rest.flatMap { it.roomIds }).onFailure { Timber.e(it, "Could not separate the chat") }
                    }
                }
                is OmniaContactEvent.Add -> {
                    val roomIds = person?.omniaPerson?.roomIds ?: return
                    val other = people.firstOrNull { it.roomId == event.roomId }?.omniaPerson?.roomIds ?: return
                    isAdding = false
                    coroutineScope.launch { contacts.link(roomIds, other).onFailure { Timber.e(it, "Could not add the chat to the contact") } }
                }
                OmniaContactEvent.Merge -> {
                    val chats = person?.omniaPerson?.chats?.takeIf { it.size >= 2 } ?: return
                    coroutineScope.launch {
                        // Keep them together as the contact too, in case the merge is undone later.
                        contacts.link(chats.first().roomIds, chats.drop(1).flatMap { it.roomIds })
                        mergedChats.mergeAll(chats.map { it.roomId }).onFailure { Timber.e(it, "Could not merge the person's chats") }
                    }
                }
            }
        }

        return OmniaContactState(
            person = person,
            isAdding = isAdding && person != null,
            others = if (isAdding && person != null) people.filter { it.roomId != person.roomId }.toImmutableList() else persistentListOf(),
            eventSink = ::handle,
        )
    }
}
