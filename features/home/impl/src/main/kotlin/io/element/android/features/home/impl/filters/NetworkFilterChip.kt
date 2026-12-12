/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.home.impl.filters

import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.omnia.NetworkBadge
import io.element.android.libraries.omnia.OmniaFilterChip
import io.element.android.libraries.omnia.OmniaNetwork

/** Omnia: a chat list filter chip for one network, with the network's logo. */
@Composable
internal fun NetworkFilterChip(
    network: OmniaNetwork,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    OmniaFilterChip(
        label = network.displayName,
        selected = selected,
        onClick = onClick,
        modifier = modifier,
        leadingIcon = {
            NetworkBadge(network = network, size = 18.dp, outlineColor = Color.Transparent)
        },
    )
}

@PreviewsDayNight
@Composable
internal fun NetworkFilterChipPreview() = ElementPreview {
    Row {
        NetworkFilterChip(network = OmniaNetwork.WhatsApp, selected = false, onClick = {})
        NetworkFilterChip(network = OmniaNetwork.Signal, selected = true, onClick = {})
        OmniaFilterChip(label = "Archived", selected = false, onClick = {})
    }
}
