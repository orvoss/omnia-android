/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.messages.impl.omnia

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import io.element.android.libraries.omnia.OmniaChatFeatures
import io.element.android.libraries.omnia.OmniaTextingProtocol
import io.element.android.libraries.omnia.R as OmniaR

/**
 * Omnia: the composer's hint for the Send via room, like Google Messages: "RCS message" or "Text message" in a Google
 * Messages chat (from its bridge's feature set, [OmniaChatFeatures.textingProtocol]); null for Element's own hint.
 */
@Composable
internal fun omniaComposerPlaceholder(features: OmniaChatFeatures?): String? = when (features?.textingProtocol) {
    OmniaTextingProtocol.Rcs -> stringResource(OmniaR.string.omnia_composer_rcs)
    OmniaTextingProtocol.Sms -> stringResource(OmniaR.string.omnia_composer_sms)
    null -> null
}
