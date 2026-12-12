/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.startchat.impl.omnia

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import io.element.android.features.startchat.impl.StartChatNavigator
import io.element.android.libraries.architecture.Presenter
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.toRoomIdOrAlias
import io.element.android.libraries.omnia.OmniaBridgeContact
import io.element.android.libraries.omnia.OmniaBridgeLogins
import io.element.android.libraries.omnia.OmniaNetwork
import io.element.android.libraries.omnia.OmniaNewChatError
import io.element.android.libraries.omnia.OmniaServiceStatus
import io.element.android.libraries.omnia.matching
import io.element.android.libraries.omnia.mergeContacts
import io.element.android.libraries.omnia.normalizeIdentifier
import io.element.android.libraries.omnia.omniaNewChatError
import io.element.android.libraries.omnia.omniaNewChatNetworks
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import timber.log.Timber

/** How long the typing has to pause before the network is searched. */
internal const val SEARCH_DEBOUNCE_MS = 350L

/** A search needs at least this many characters. */
internal const val MIN_SEARCH_LENGTH = 2

@AssistedInject
class OmniaNewChatPresenter(
    @Assisted private val navigator: StartChatNavigator,
    private val bridgeLogins: OmniaBridgeLogins,
    private val serviceStatus: OmniaServiceStatus,
) : Presenter<OmniaNewChatState> {
    @AssistedFactory
    interface Factory {
        fun create(navigator: StartChatNavigator): OmniaNewChatPresenter
    }

    @Composable
    override fun present(): OmniaNewChatState {
        val coroutineScope = rememberCoroutineScope()
        val status by serviceStatus.status.collectAsState()
        var available by remember { mutableStateOf<Set<String>?>(null) }
        var availableLoaded by remember { mutableStateOf(false) }
        var picked by remember { mutableStateOf<OmniaNetwork?>(null) }
        var query by remember { mutableStateOf("") }
        var contacts by remember { mutableStateOf<List<OmniaBridgeContact>>(emptyList()) }
        var found by remember { mutableStateOf<List<OmniaBridgeContact>>(emptyList()) }
        var isSearching by remember { mutableStateOf(false) }
        var isStarting by remember { mutableStateOf(false) }
        var error by remember { mutableStateOf<OmniaNewChatError?>(null) }

        LaunchedEffect(Unit) {
            available = bridgeLogins.available()
            availableLoaded = true
        }
        val networks = if (availableLoaded) omniaNewChatNetworks(available, status) else null
        // With one network there's nothing to choose.
        val network = picked ?: networks?.singleOrNull()

        LaunchedEffect(network) {
            contacts = emptyList()
            found = emptyList()
            if (network != null) {
                bridgeLogins.contacts(network.bridge)
                    .onSuccess { contacts = it }
                    .onFailure { Timber.w("No contacts from ${network.bridge}: ${it.message}") }
            }
        }

        LaunchedEffect(network, query) {
            val text = query.trim()
            if (network == null || text.length < MIN_SEARCH_LENGTH) {
                found = emptyList()
                isSearching = false
                return@LaunchedEffect
            }
            isSearching = true
            delay(SEARCH_DEBOUNCE_MS)
            // A network that can't search just shows the contacts and the typed row.
            found = bridgeLogins.searchUsers(network.bridge, text).getOrElse {
                Timber.w("Search on ${network.bridge} failed: ${it.message}")
                emptyList()
            }
            isSearching = false
        }

        fun open(network: OmniaNetwork, identifier: String, existingRoom: String?) {
            if (isStarting) return
            isStarting = true
            error = null
            coroutineScope.launch {
                val room = existingRoom ?: bridgeLogins.createDm(network.bridge, identifier).fold(
                    onSuccess = { it.dmRoomMxid },
                    onFailure = {
                        error = omniaNewChatError(it)
                        null
                    },
                )
                isStarting = false
                if (room != null) {
                    navigator.onRoomCreated(RoomId(room).toRoomIdOrAlias(), emptyList())
                } else if (error == null) {
                    error = OmniaNewChatError.Other(null)
                }
            }
        }

        fun handleEvent(event: OmniaNewChatEvent) {
            when (event) {
                is OmniaNewChatEvent.SelectNetwork -> {
                    picked = event.network
                    query = ""
                    error = null
                }
                is OmniaNewChatEvent.UpdateQuery -> {
                    query = event.query
                    error = null
                }
                is OmniaNewChatEvent.StartWith -> network?.let { chosen ->
                    val identifier = event.contact.dmIdentifier
                    if (event.contact.dmRoomMxid != null || identifier != null) open(chosen, identifier.orEmpty(), event.contact.dmRoomMxid)
                }
                OmniaNewChatEvent.StartWithTyped -> network?.let { chosen ->
                    val identifier = chosen.normalizeIdentifier(query)
                    if (identifier.isNotEmpty()) open(chosen, identifier, null)
                }
                OmniaNewChatEvent.DismissError -> error = null
            }
        }

        return OmniaNewChatState(
            networks = networks,
            network = network,
            query = query,
            people = mergeContacts(contacts.matching(query), found),
            isSearching = isSearching,
            isStarting = isStarting,
            error = error,
            eventSink = ::handleEvent,
        )
    }
}
