/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2024, 2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.home.impl.filters

import io.element.android.features.home.impl.filters.selection.FilterSelectionState
import io.element.android.libraries.omnia.OmniaNetwork
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList

data class RoomListFiltersState(
    val filterSelectionStates: ImmutableList<FilterSelectionState>,
    val eventSink: (RoomListFiltersEvent) -> Unit,
    // Omnia: networks that have chats, the one the list is filtered to, and whether it shows archived chats.
    val networks: ImmutableList<OmniaNetwork> = persistentListOf(),
    val selectedNetwork: OmniaNetwork? = null,
    val showArchived: Boolean = false,
) {
    val hasAnyFilterSelected = filterSelectionStates.any { it.isSelected } || selectedNetwork != null || showArchived

    fun selectedFilters(): ImmutableList<RoomListFilter> {
        return filterSelectionStates
            .filter { it.isSelected }
            .map { it.filter }
            .toImmutableList()
    }
}
