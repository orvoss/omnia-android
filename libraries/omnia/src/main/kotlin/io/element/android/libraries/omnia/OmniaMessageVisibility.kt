/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Whether chats show the messages omnia normally doesn't, one toggle in the chat's ⋮ menu, kept on this phone
 * (SharedPreferences `omnia`), for every chat. When [showDeletedAndHidden] is on:
 *
 * - others' deleted messages are shown from their kept copy (`OmniaKeptMessages`, or the server's). Off, they show as
 *   Element's "Message removed".
 * - what [isBridgeNoise] leaves out of chats (bridge housekeeping like joins and connection notices, and ads) is shown
 *   too. Chat previews, search and notifications still leave it out.
 */
object OmniaMessageVisibility {
    private const val PREFERENCES = "omnia"
    private const val KEY = "show_deleted_and_hidden_messages"

    private val _showDeletedAndHidden = MutableStateFlow(false)
    val showDeletedAndHidden: StateFlow<Boolean> = _showDeletedAndHidden.asStateFlow()

    @Volatile private var loaded = false

    /** Reads the saved choice, once per process. */
    fun load(context: Context) {
        if (loaded) return
        synchronized(this) {
            if (loaded) return
            _showDeletedAndHidden.value = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).getBoolean(KEY, false)
            loaded = true
        }
    }

    fun setShowDeletedAndHidden(context: Context, show: Boolean) {
        load(context)
        _showDeletedAndHidden.value = show
        context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).edit().putBoolean(KEY, show).apply()
    }
}
