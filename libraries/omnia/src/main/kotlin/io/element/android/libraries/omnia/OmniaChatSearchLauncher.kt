/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.matrix.api.core.RoomId
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Omnia: lets a screen outside the chat screen (the chat info) ask for the search inside a chat. [request] says which
 * chat (the one the chat screen was opened with: a merged chat's main room); the chat screen of that room opens its
 * search at once if it's on screen or when it comes back, and [consume]s the request.
 */
interface OmniaChatSearchLauncher {
    val requested: StateFlow<RoomId?>
    fun request(roomId: RoomId)
    fun consume(roomId: RoomId)
}

@SingleIn(SessionScope::class)
@ContributesBinding(SessionScope::class)
@Inject
class DefaultOmniaChatSearchLauncher : OmniaChatSearchLauncher {
    private val pending = MutableStateFlow<RoomId?>(null)
    override val requested: StateFlow<RoomId?> = pending

    override fun request(roomId: RoomId) {
        pending.value = roomId
    }

    override fun consume(roomId: RoomId) {
        pending.compareAndSet(roomId, null)
    }
}
