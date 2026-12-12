/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.res.stringResource
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.IconButton
import io.element.android.libraries.matrix.api.media.MediaPreviewService
import io.element.android.libraries.matrix.api.media.MediaPreviewValue
import io.element.android.libraries.matrix.api.media.getMediaPreviewValue

/**
 * Omnia: NSFW mode hides image, video and sticker thumbnails everywhere (blurred; tap one to show it), including your
 * own. It is Element's "Show media in timeline: Off" setting (Settings → Moderation and safety), so it syncs to the
 * account's other devices; turning it off sets "Always".
 */
@Composable
fun MediaPreviewService.omniaNsfwMode(): Boolean =
    mediaPreviewConfigFlow.collectAsState().value.mediaPreviewValue == MediaPreviewValue.Off

suspend fun MediaPreviewService.toggleOmniaNsfwMode(): Result<Unit> = setMediaPreviewValue(
    if (getMediaPreviewValue() == MediaPreviewValue.Off) MediaPreviewValue.On else MediaPreviewValue.Off
)

/** The NSFW mode button: a crossed-out eye while thumbnails are hidden. */
@Composable
fun OmniaNsfwButton(isOn: Boolean, onClick: () -> Unit) {
    IconButton(onClick = onClick) {
        Icon(
            imageVector = if (isOn) CompoundIcons.VisibilityOff() else CompoundIcons.VisibilityOn(),
            contentDescription = stringResource(if (isOn) R.string.omnia_nsfw_mode_turn_off else R.string.omnia_nsfw_mode_turn_on),
        )
    }
}
