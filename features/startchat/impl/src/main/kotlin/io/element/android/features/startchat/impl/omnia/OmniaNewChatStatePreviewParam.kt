/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.startchat.impl.omnia

import androidx.compose.ui.tooling.preview.PreviewParameterProvider
import io.element.android.libraries.omnia.OmniaBridgeContact
import io.element.android.libraries.omnia.OmniaNetwork
import io.element.android.libraries.omnia.OmniaNewChatError

open class OmniaNewChatStatePreviewParam : PreviewParameterProvider<OmniaNewChatState> {
    private val networks = listOf(OmniaNetwork.WhatsApp, OmniaNetwork.Signal, OmniaNetwork.Telegram, OmniaNetwork.GoogleMessages)
    private val people = listOf(
        OmniaBridgeContact("1", "Ann Lee", null, listOf("+61400111222"), "@whatsapp_61400111222:omnia.test", null),
        OmniaBridgeContact("2", "Bob Stone", null, listOf("+61400333444"), null, "!bob:omnia.test"),
    )

    override val values: Sequence<OmniaNewChatState>
        get() = sequenceOf(
            aState(networks = null),
            aState(networks = emptyList()),
            aState(),
            aState(network = OmniaNetwork.WhatsApp, people = people),
            aState(network = OmniaNetwork.WhatsApp, query = "+61 400", people = people.take(1), isSearching = true),
            aState(network = OmniaNetwork.Telegram, query = "@ann"),
            aState(network = OmniaNetwork.WhatsApp, query = "+61400", isStarting = true),
            aState(network = OmniaNetwork.WhatsApp, query = "+61400", error = OmniaNewChatError.NotFound),
            aState(network = OmniaNetwork.Signal, query = "+61400", error = OmniaNewChatError.BridgeDown),
        )

    private fun aState(
        networks: List<OmniaNetwork>? = this.networks,
        network: OmniaNetwork? = null,
        query: String = "",
        people: List<OmniaBridgeContact> = emptyList(),
        isSearching: Boolean = false,
        isStarting: Boolean = false,
        error: OmniaNewChatError? = null,
    ) = OmniaNewChatState(
        networks = networks,
        network = network,
        query = query,
        people = people,
        isSearching = isSearching,
        isStarting = isStarting,
        error = error,
        eventSink = {},
    )
}
