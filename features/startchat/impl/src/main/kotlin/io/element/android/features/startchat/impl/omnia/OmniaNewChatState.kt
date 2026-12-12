/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.startchat.impl.omnia

import io.element.android.libraries.omnia.OmniaBridgeContact
import io.element.android.libraries.omnia.OmniaNetwork
import io.element.android.libraries.omnia.OmniaNewChatError

// Omnia: start a chat with someone new on a bridged network (WhatsApp number, Telegram username...).
data class OmniaNewChatState(
    /** The networks a chat can be started on; null while they're being looked up. */
    val networks: List<OmniaNetwork>?,
    /** The chosen network; null shows the list of [networks]. */
    val network: OmniaNetwork?,
    /** What the user has typed. */
    val query: String,
    /** The network's contacts and the search's results that match [query]. */
    val people: List<OmniaBridgeContact>,
    val isSearching: Boolean,
    /** A chat is being started. */
    val isStarting: Boolean,
    val error: OmniaNewChatError?,
    val eventSink: (OmniaNewChatEvent) -> Unit,
) {
    /** Back goes to the list of networks, unless there was only one to choose. */
    val backGoesToNetworks: Boolean get() = network != null && (networks?.size ?: 0) > 1
}

sealed interface OmniaNewChatEvent {
    /** Picks a network, or null goes back to the list. */
    data class SelectNetwork(val network: OmniaNetwork?) : OmniaNewChatEvent
    data class UpdateQuery(val query: String) : OmniaNewChatEvent

    /** Opens the chat with [contact], starting it first when it doesn't exist. */
    data class StartWith(val contact: OmniaBridgeContact) : OmniaNewChatEvent

    /** Starts a chat with whatever was typed. */
    data object StartWithTyped : OmniaNewChatEvent
    data object DismissError : OmniaNewChatEvent
}
