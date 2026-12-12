/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.home.impl.omnia

import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.omnia.OmniaNetwork
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Omnia: the chat list filters that the Rust SDK's room list can't apply (it doesn't know about bridges or
 * Omnia's archive): by network, and archived chats. The room list data source reports which networks have
 * chats and applies the selection; the filter chips show and change it.
 */
@Inject
@SingleIn(SessionScope::class)
class OmniaRoomListFilter {
    private val _available = MutableStateFlow<ImmutableList<OmniaNetwork>>(persistentListOf())

    /** The networks that have at least one chat, in [OmniaNetwork] order. */
    val available: StateFlow<ImmutableList<OmniaNetwork>> = _available

    private val _selected = MutableStateFlow<OmniaNetwork?>(null)
    val selected: StateFlow<OmniaNetwork?> = _selected

    private val _view = MutableStateFlow(OmniaView.Inbox)

    /** Which list is shown: the inbox, the archive, the hidden chats, the reminders... (the bottom bar's buttons). */
    val view: StateFlow<OmniaView> = _view

    /** Shows [view], closing any folder. */
    fun showView(view: OmniaView) {
        _view.value = view
        _openFolder.value = null
    }

    private val _openFolder = MutableStateFlow<String?>(null)

    /** The folder whose chats are shown, if one is open. */
    val openFolder: StateFlow<String?> = _openFolder

    fun openFolder(folderId: String?) {
        _openFolder.value = folderId
    }

    private val _expandedFolders = MutableStateFlow<Set<String>>(emptySet())

    /** Folders currently expanded in place on the chat list. */
    val expandedFolders: StateFlow<Set<String>> = _expandedFolders

    fun toggleFolderExpanded(folderId: String) {
        val current = _expandedFolders.value
        _expandedFolders.value = if (folderId in current) current - folderId else current + folderId
    }

    fun setFolderExpanded(folderId: String, expanded: Boolean) {
        val current = _expandedFolders.value
        _expandedFolders.value = if (expanded) current + folderId else current - folderId
    }

    fun updateAvailable(networks: Collection<OmniaNetwork>) {
        val present = networks.toSet()
        _available.value = OmniaNetwork.entries.filter { it in present }.toImmutableList()
    }

    fun toggle(network: OmniaNetwork) {
        _selected.value = if (_selected.value == network) null else network
    }

    fun toggleArchivedOnly() {
        _view.value = if (_view.value == OmniaView.Archive) OmniaView.Inbox else OmniaView.Archive
    }

    fun clear() {
        _selected.value = null
        _view.value = OmniaView.Inbox
    }
}

/** Omnia: the chat lists, like Beeper's: shown from the bottom bar (the user picks which) and the Spaces sheet. */
enum class OmniaView {
    Inbox,
    Archive,
    Reminders,

    /** Chats with messages waiting to be sent later, soonest first. */
    SendLater,

    /** Invites. */
    Requests,
    LowPriority,
    Hidden,

    /** Chats whose latest message is a verification code, kept out of the inbox. */
    Codes,

    /** One entry per person, their one-to-one chats on every network together. */
    People,
}
