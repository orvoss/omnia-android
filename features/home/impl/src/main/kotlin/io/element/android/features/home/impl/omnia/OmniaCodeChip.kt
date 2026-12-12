/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.home.impl.omnia

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.omnia.OmniaVerificationCodes
import io.element.android.libraries.omnia.R as OmniaR

/** Omnia: a chat row's verification code (its latest message's) as a pill; tapping it copies the code. */
@Composable
internal fun OmniaCodeChip(code: String, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val label = stringResource(OmniaR.string.omnia_copy_code_named, code)
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .background(ElementTheme.colors.bgActionPrimaryRest)
            .clickable(onClickLabel = label, role = Role.Button) { OmniaVerificationCodes.copy(context, code) }
            .padding(horizontal = 10.dp, vertical = 5.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = code,
            style = ElementTheme.typography.fontBodyMdMedium.copy(fontFamily = FontFamily.Monospace),
            color = ElementTheme.colors.textOnSolidPrimary,
        )
        Icon(
            imageVector = CompoundIcons.Copy(),
            contentDescription = label,
            tint = ElementTheme.colors.iconOnSolidPrimary,
            modifier = Modifier.size(16.dp),
        )
    }
}

@PreviewsDayNight
@Composable
internal fun OmniaCodeChipPreview() = ElementPreview {
    OmniaCodeChip(code = "482913")
}
