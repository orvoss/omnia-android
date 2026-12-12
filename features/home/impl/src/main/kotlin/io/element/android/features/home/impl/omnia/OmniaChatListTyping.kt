/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.home.impl.omnia

import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import io.element.android.features.home.impl.model.RoomListRoomSummary
import io.element.android.libraries.core.coroutine.CoroutineDispatchers
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.di.annotations.SessionCoroutineScope
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.omnia.OmniaDisplayNames
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.ImmutableMap
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.collections.immutable.toImmutableMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import io.element.android.libraries.omnia.R as OmniaR

/**
 * Omnia: "typing…" in the chat list, like WhatsApp and Telegram. Watches the typing notices of the rooms the list
 * subscribes to (the visible chats, merged chats' other rooms and the pinned chats), as the SDK only sends typing for
 * subscribed rooms anyway.
 */
interface OmniaChatListTyping {
    /** Who is typing in each room (display names; empty names are left out), only rooms where someone is. */
    val typing: StateFlow<ImmutableMap<RoomId, ImmutableList<String>>>

    /** Watches [roomIds] from now on, and no others. */
    fun watch(roomIds: List<RoomId>)

    object None : OmniaChatListTyping {
        override val typing: StateFlow<ImmutableMap<RoomId, ImmutableList<String>>> = MutableStateFlow(persistentMapOf())
        override fun watch(roomIds: List<RoomId>) = Unit
    }
}

@ContributesBinding(SessionScope::class)
@SingleIn(SessionScope::class)
class DefaultOmniaChatListTyping(
    private val client: MatrixClient,
    private val dispatchers: CoroutineDispatchers,
    @SessionCoroutineScope
    private val sessionCoroutineScope: CoroutineScope,
) : OmniaChatListTyping {
    private val _typing = MutableStateFlow<ImmutableMap<RoomId, ImmutableList<String>>>(persistentMapOf())
    override val typing: StateFlow<ImmutableMap<RoomId, ImmutableList<String>>> = _typing

    private val watches = HashMap<RoomId, Job>()
    private val lock = Mutex()

    override fun watch(roomIds: List<RoomId>) {
        val wanted = roomIds.take(MAX_WATCHED).toSet()
        sessionCoroutineScope.launch(dispatchers.computation) {
            lock.withLock {
                (watches.keys - wanted).forEach { roomId ->
                    watches.remove(roomId)?.cancel()
                    _typing.update { current ->
                        if (roomId in current) (current - roomId).toImmutableMap() else current
                    }
                }
                (wanted - watches.keys).forEach { roomId ->
                    val job = sessionCoroutineScope.launch(dispatchers.computation) {
                        client.observeRoomTypingMembers(roomId).distinctUntilChanged().collect { userIds ->
                            val names = userIds.map { userId ->
                                OmniaDisplayNames.clean(client.getRoomMemberDisplayName(roomId, userId).getOrNull()).orEmpty()
                            }
                            _typing.update { current ->
                                if (names.isEmpty()) {
                                    if (roomId in current) (current - roomId).toImmutableMap() else current
                                } else {
                                    (current + (roomId to names.toImmutableList())).toImmutableMap()
                                }
                            }
                        }
                    }
                    watches[roomId] = job
                }
            }
        }
    }

    private companion object {
        // The list subscribes to about 20 rooms; more than this would be a bug, not a long list.
        const val MAX_WATCHED = 60
    }
}

/** Who is typing in the list's chats, provided by `RoomListContentView`. */
val LocalOmniaChatListTyping = compositionLocalOf<ImmutableMap<RoomId, ImmutableList<String>>> { persistentMapOf() }

/** Who is typing in [chat] (any room of a merged chat). */
fun ImmutableMap<RoomId, ImmutableList<String>>.typingIn(chat: RoomListRoomSummary): List<String>? {
    if (isEmpty()) return null
    return (listOf(chat.roomId) + chat.mergedRoomIds).flatMap { get(it).orEmpty() }.takeIf { it.isNotEmpty() }
}

/** "typing…" in a DM (or a chat named after the one typing), else "Ann is typing…" or "3 people are typing…". */
@Composable
fun omniaTypingText(names: List<String>, chat: RoomListRoomSummary): String {
    val named = names.filter { it.isNotBlank() }
    return when {
        chat.isDm || named.isEmpty() || (named.size == 1 && named.first() == chat.name) -> stringResource(OmniaR.string.omnia_typing)
        named.size == 1 -> stringResource(OmniaR.string.omnia_typing_named, named.first())
        else -> pluralStringResource(OmniaR.plurals.omnia_typing_people, names.size, names.size)
    }
}
