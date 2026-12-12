/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.roomdetails.impl.omnia

import androidx.compose.runtime.Immutable
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.omnia.OmniaChatInfo
import io.element.android.libraries.omnia.OmniaNetwork
import io.element.android.libraries.omnia.OmniaOpenInApp
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf

/** What omnia adds to the chat info screen (the room details). */
@Immutable
data class OmniaDetailsState(
    /** The chat's networks (a merged chat has several); empty for a plain Matrix room. */
    val networks: ImmutableList<OmniaNetwork> = persistentListOf(),
    /** What identifies the person a DM is with on the network (a WhatsApp phone number), when known. */
    val identifier: String? = null,
    val openInApps: ImmutableList<OmniaOpenInApp> = persistentListOf(),
    val isHidden: Boolean = false,
    /** Whether the chat has a name of its own in omnia ([io.element.android.libraries.omnia.OmniaChatOverrides]). */
    val hasCustomName: Boolean = false,
    /** Every room of this chat (main room first), so mute/unmute/leave act on all of a merged chat. */
    val rooms: ImmutableList<RoomId> = persistentListOf(),
    /** Current display name, to pre-fill the Rename dialog. */
    val currentName: String? = null,
    val eventSink: (OmniaDetailsEvent) -> Unit = {},
) {
    val isBridged: Boolean get() = networks.isNotEmpty()

    /** The header's line under the name: the networks, then the [identifier]. */
    val subtitle: String? get() = OmniaChatInfo.subtitleOf(networks, identifier)
}

sealed interface OmniaDetailsEvent {
    data class SetHidden(val hidden: Boolean) : OmniaDetailsEvent

    /** Names the chat in omnia only; null (or blank) goes back to the real name. */
    data class Rename(val name: String?) : OmniaDetailsEvent
}
