/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.home.impl.omnia

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.IconButton
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.designsystem.theme.components.TextButton
import io.element.android.libraries.omnia.NetworkBadge
import io.element.android.libraries.omnia.OmniaLinkState
import io.element.android.libraries.omnia.OmniaNetwork
import io.element.android.libraries.omnia.OmniaNetworkHealth
import io.element.android.libraries.omnia.OmniaServerStatus
import io.element.android.libraries.ui.strings.CommonStrings
import io.element.android.libraries.omnia.R as OmniaR

/** Omnia: a network that needs the user, shown as a banner above the chat list, like Beeper's "Instagram Disconnected". */
data class OmniaStatusAlert(val network: OmniaNetwork, val health: OmniaNetworkHealth) {
    /** Dismissing hides it until the network's state changes again (a quiet network: until a message comes in). */
    val key get() = "${network.bridge}:${health.state}:${if (health.state == OmniaLinkState.Quiet) health.lastMessageAt else health.since}"

    companion object {
        /** The first network that needs attention and hasn't been dismissed. */
        fun from(status: OmniaServerStatus?, dismissed: Set<String>): OmniaStatusAlert? = status?.networks
            ?.map { (network, health) -> OmniaStatusAlert(network, health) }
            ?.firstOrNull { it.health.state.needsAttention && it.key !in dismissed }
    }
}

@Composable
fun OmniaStatusBanner(alert: OmniaStatusAlert, onClick: () -> Unit, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp)
            .background(ElementTheme.colors.bgSubtleSecondary, RoundedCornerShape(24.dp))
            .padding(start = 16.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        NetworkBadge(network = alert.network, size = 22.dp, outlineColor = ElementTheme.colors.bgSubtleSecondary)
        Text(
            text = stringResource(
                when (alert.health.state) {
                    OmniaLinkState.BridgeDown -> OmniaR.string.omnia_status_alert_bridge_down
                    OmniaLinkState.Error -> OmniaR.string.omnia_status_alert_error
                    OmniaLinkState.Quiet -> OmniaR.string.omnia_status_alert_quiet
                    OmniaLinkState.PhoneNeeded -> OmniaR.string.omnia_status_alert_phone_needed
                    else -> OmniaR.string.omnia_status_alert_logged_out
                },
                alert.network.displayName,
            ),
            style = ElementTheme.typography.fontBodyMdMedium,
            modifier = Modifier
                .weight(1f)
                .padding(start = 10.dp),
        )
        TextButton(
            text = stringResource(
                if (alert.health.state == OmniaLinkState.NeedsLogin) OmniaR.string.omnia_accounts_log_in else OmniaR.string.omnia_status_alert_details
            ),
            onClick = onClick,
        )
        IconButton(onClick = onDismiss) {
            Icon(imageVector = CompoundIcons.Close(), contentDescription = stringResource(CommonStrings.action_close))
        }
    }
}

@PreviewsDayNight
@Composable
internal fun OmniaStatusBannerPreview() = ElementPreview {
    OmniaStatusBanner(
        alert = OmniaStatusAlert(OmniaNetwork.Instagram, OmniaNetworkHealth(OmniaLinkState.NeedsLogin)),
        onClick = {},
        onDismiss = {},
    )
}
