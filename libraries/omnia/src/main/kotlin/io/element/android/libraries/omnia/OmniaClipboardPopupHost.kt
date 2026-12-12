/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import android.os.Build
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.Surface
import io.element.android.libraries.designsystem.theme.components.Text
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private const val SENT_POPUP_DURATION_MS = 2_500L
private const val AUTO_COPIED_POPUP_DURATION_MS = 3_000L
private const val RECEIVED_POPUP_DURATION_MS = 5_500L
private const val FAILED_POPUP_DURATION_MS = 4_000L

/**
 * Unintrusive floating pill at the top of the app showing clipboard sync events (ClipCascade-style):
 * confirms when copied items are synced/auto-copied and offers 1-tap Copy or Save when action is needed.
 */
@Composable
fun OmniaClipboardPopupHost(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val popup by OmniaClipboardRelay.popup.collectAsState()
    val openSettings by OmniaClipboardRelay.openSettingsRequested.collectAsState()
    var lastPopup by remember { mutableStateOf<OmniaClipboardPopup?>(null) }
    if (popup != null) {
        lastPopup = popup
    }
    if (openSettings) {
        OmniaClipboardSyncDialogHost(
            onDismiss = { OmniaClipboardRelay.consumeOpenSettingsRequest() },
        )
    }

    LaunchedEffect(popup?.id) {
        val current = popup ?: return@LaunchedEffect
        val duration = when (current.direction) {
            OmniaClipboardDirection.Sent -> SENT_POPUP_DURATION_MS
            OmniaClipboardDirection.Received -> if (current.autoCopied && current.contentType == OmniaRelay.CLIPBOARD_TYPE_TEXT) {
                AUTO_COPIED_POPUP_DURATION_MS
            } else {
                RECEIVED_POPUP_DURATION_MS
            }
            OmniaClipboardDirection.Failed -> FAILED_POPUP_DURATION_MS
        }
        delay(duration)
        OmniaClipboardRelay.dismissPopup(current.id)
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        contentAlignment = Alignment.TopCenter,
    ) {
        AnimatedVisibility(
            visible = popup != null,
            enter = slideInVertically(animationSpec = tween(220)) { -it } + fadeIn(animationSpec = tween(180)),
            exit = slideOutVertically(animationSpec = tween(180)) { -it } + fadeOut(animationSpec = tween(150)),
        ) {
            lastPopup?.let { event ->
                OmniaClipboardPopupPill(
                    popup = event,
                    onClick = {
                        when (event.direction) {
                            OmniaClipboardDirection.Sent,
                            OmniaClipboardDirection.Failed -> OmniaClipboardRelay.dismissPopup(event.id)
                            OmniaClipboardDirection.Received -> handleReceivedClick(context, scope, event)
                        }
                    },
                )
            }
        }
    }
}

private fun handleReceivedClick(context: android.content.Context, scope: CoroutineScope, event: OmniaClipboardPopup) {
    val appContext = context.applicationContext
    when (event.contentType) {
        OmniaRelay.CLIPBOARD_TYPE_FILE -> {
            val file = event.localFilePath?.let(::File)
            val name = event.fileName ?: file?.name ?: "clipboard.bin"
            val mime = event.mime ?: "application/octet-stream"
            OmniaClipboardRelay.dismissPopup(event.id)
            scope.launch {
                val saved = withContext(Dispatchers.IO) {
                    file?.let { OmniaClipboardRelay.saveToDownloads(appContext, it, name, mime) }
                }
                val message = if (saved != null) {
                    OmniaClipboardRelay.savedMessage(appContext, name)
                } else {
                    appContext.getString(R.string.omnia_clipboard_relay_save_failed)
                }
                Toast.makeText(appContext, message, Toast.LENGTH_SHORT).show()
            }
        }
        OmniaRelay.CLIPBOARD_TYPE_IMAGE -> {
            val file = event.localFilePath?.let(::File)
            val mime = event.mime ?: "image/png"
            val name = event.fileName ?: file?.name ?: "clipboard.png"
            if (event.autoCopied) {
                OmniaClipboardRelay.dismissPopup(event.id)
                scope.launch {
                    val saved = withContext(Dispatchers.IO) {
                        file?.let { OmniaClipboardRelay.saveToDownloads(appContext, it, name, mime) }
                    }
                    val message = if (saved != null) {
                        OmniaClipboardRelay.savedMessage(appContext, name)
                    } else {
                        appContext.getString(R.string.omnia_clipboard_relay_save_failed)
                    }
                    Toast.makeText(appContext, message, Toast.LENGTH_SHORT).show()
                }
            } else {
                if (file != null) {
                    OmniaClipboardRelay.copyReceivedImage(context, file, mime, event.sha256.orEmpty())
                    Toast.makeText(context, R.string.omnia_clipboard_relay_image_copied, Toast.LENGTH_SHORT).show()
                } else {
                    OmniaClipboardRelay.dismissPopup(event.id)
                }
            }
        }
        else -> {
            if (event.autoCopied) {
                OmniaClipboardRelay.dismissPopup(event.id)
            } else {
                OmniaClipboardRelay.copyReceived(context, event.text)
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                    Toast.makeText(context, R.string.omnia_clipboard_relay_copied, Toast.LENGTH_SHORT).show()
                }
            }
        }
    }
}

@Composable
internal fun OmniaClipboardPopupPill(
    popup: OmniaClipboardPopup,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isReceived = popup.direction == OmniaClipboardDirection.Received
    val isFailed = popup.direction == OmniaClipboardDirection.Failed
    val title = when (popup.direction) {
        OmniaClipboardDirection.Sent -> when (popup.contentType) {
            OmniaRelay.CLIPBOARD_TYPE_IMAGE -> stringResource(R.string.omnia_clipboard_relay_image_synced)
            OmniaRelay.CLIPBOARD_TYPE_FILE -> stringResource(R.string.omnia_clipboard_relay_file_synced)
            else -> stringResource(R.string.omnia_clipboard_relay_synced)
        }
        OmniaClipboardDirection.Received -> when (popup.contentType) {
            OmniaRelay.CLIPBOARD_TYPE_IMAGE -> if (popup.autoCopied) {
                popup.deviceName?.let { stringResource(R.string.omnia_clipboard_relay_image_copied_from_device, it) }
                    ?: stringResource(R.string.omnia_clipboard_relay_image_copied_from_other)
            } else {
                popup.deviceName?.let { stringResource(R.string.omnia_clipboard_relay_image_from_device, it) }
                    ?: stringResource(R.string.omnia_clipboard_relay_image_from_other)
            }
            OmniaRelay.CLIPBOARD_TYPE_FILE -> popup.deviceName?.let {
                stringResource(R.string.omnia_clipboard_relay_file_from_device, it)
            } ?: stringResource(R.string.omnia_clipboard_relay_file_from_other)
            else -> if (popup.autoCopied) {
                popup.deviceName?.let { stringResource(R.string.omnia_clipboard_relay_copied_from_device, it) }
                    ?: stringResource(R.string.omnia_clipboard_relay_copied_from_other)
            } else {
                popup.deviceName?.let { stringResource(R.string.omnia_clipboard_relay_from_device, it) }
                    ?: stringResource(R.string.omnia_clipboard_relay_from_other)
            }
        }
        OmniaClipboardDirection.Failed -> stringResource(R.string.omnia_clipboard_relay_failed_title)
    }
    val actionLabel = when {
        !isReceived -> null
        popup.contentType == OmniaRelay.CLIPBOARD_TYPE_FILE -> stringResource(R.string.omnia_clipboard_relay_save)
        popup.contentType == OmniaRelay.CLIPBOARD_TYPE_IMAGE -> if (popup.autoCopied) {
            stringResource(R.string.omnia_clipboard_relay_save)
        } else {
            stringResource(R.string.omnia_clipboard_relay_copy)
        }
        !popup.autoCopied -> stringResource(R.string.omnia_clipboard_relay_copy)
        else -> null
    }
    val pillShape = RoundedCornerShape(24.dp)
    Surface(
        modifier = modifier.widthIn(max = 360.dp),
        shape = pillShape,
        color = ElementTheme.colors.bgSubtleSecondary,
        shadowElevation = 6.dp,
        border = BorderStroke(
            0.5.dp,
            if (isFailed) ElementTheme.colors.borderCriticalPrimary.copy(alpha = 0.7f) else ElementTheme.colors.borderDisabled.copy(alpha = 0.7f),
        ),
    ) {
        Row(
            modifier = Modifier
                .clip(pillShape)
                .clickable(onClick = onClick)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(if (isFailed) ElementTheme.colors.bgCriticalSubtle else ElementTheme.colors.bgAccentRest.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = if (isFailed) CompoundIcons.Error() else CompoundIcons.Copy(),
                    contentDescription = null,
                    tint = if (isFailed) ElementTheme.colors.iconCriticalPrimary else ElementTheme.colors.iconAccentPrimary,
                    modifier = Modifier.size(16.dp),
                )
            }
            Spacer(modifier = Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f, fill = false)) {
                Text(
                    text = title,
                    style = ElementTheme.typography.fontBodySmMedium,
                    color = ElementTheme.colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (popup.preview.isNotEmpty()) {
                    Text(
                        text = popup.preview,
                        style = ElementTheme.typography.fontBodyXsRegular,
                        color = ElementTheme.colors.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (actionLabel != null) {
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = actionLabel,
                    style = ElementTheme.typography.fontBodyXsMedium,
                    color = ElementTheme.colors.textOnSolidPrimary,
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(ElementTheme.colors.bgAccentRest)
                        .padding(horizontal = 12.dp, vertical = 5.dp),
                )
            }
        }
    }
}

@PreviewsDayNight
@Composable
internal fun OmniaClipboardPopupSentPreview() = ElementPreview {
    OmniaClipboardPopupPill(
        popup = OmniaClipboardPopup(
            id = 1L,
            direction = OmniaClipboardDirection.Sent,
            text = "https://github.com/orvoss/omnia-android",
            preview = "https://github.com/orvoss/omnia-android",
        ),
        onClick = {},
        modifier = Modifier.padding(16.dp),
    )
}

@PreviewsDayNight
@Composable
internal fun OmniaClipboardPopupReceivedPreview() = ElementPreview {
    OmniaClipboardPopupPill(
        popup = OmniaClipboardPopup(
            id = 2L,
            direction = OmniaClipboardDirection.Received,
            text = "123456 is your login code",
            preview = "123456 is your login code",
            deviceName = "Desktop",
        ),
        onClick = {},
        modifier = Modifier.padding(16.dp),
    )
}

@PreviewsDayNight
@Composable
internal fun OmniaClipboardPopupFailedPreview() = ElementPreview {
    OmniaClipboardPopupPill(
        popup = OmniaClipboardPopup(
            id = 3L,
            direction = OmniaClipboardDirection.Failed,
            text = "",
            preview = "Couldn't reach the omnia server",
        ),
        onClick = {},
        modifier = Modifier.padding(16.dp),
    )
}
