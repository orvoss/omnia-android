/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.libraries.designsystem.components.dialogs.ListDialog
import io.element.android.libraries.designsystem.components.list.TextFieldListItem
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.theme.components.ButtonSize
import io.element.android.libraries.designsystem.theme.components.OutlinedButton
import io.element.android.libraries.designsystem.theme.components.Text

/** Where the GIF picker's KLIPY key comes from (Settings' KLIPY API Key). */
enum class OmniaGifKeyStatus { NotSet, Saved, BuiltIn }

/** The status a [hasBuiltIn] key and a [hasSaved] key make: the built-in one wins, as in [OmniaGifs.resolveKey]. */
fun omniaGifKeyStatus(hasBuiltIn: Boolean, hasSaved: Boolean): OmniaGifKeyStatus = when {
    hasBuiltIn -> OmniaGifKeyStatus.BuiltIn
    hasSaved -> OmniaGifKeyStatus.Saved
    else -> OmniaGifKeyStatus.NotSet
}

/** The settings row's summary for [this]. */
@Composable
fun OmniaGifKeyStatus.summary(): String = stringResource(
    when (this) {
        OmniaGifKeyStatus.NotSet -> R.string.omnia_gif_key_not_set
        OmniaGifKeyStatus.Saved -> R.string.omnia_gif_key_saved
        OmniaGifKeyStatus.BuiltIn -> R.string.omnia_gif_key_builtin
    }
)

/**
 * Settings' KLIPY API Key: paste a key and save it, or clear the saved key ([onSave] with an empty text).
 * Shows [status] under the field; a key built into the build is used before a saved one.
 */
@Composable
fun OmniaGifKeyDialog(
    status: OmniaGifKeyStatus,
    hasSavedKey: Boolean,
    onSave: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var field by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue("")) }
    ListDialog(
        title = stringResource(R.string.omnia_gif_key_title),
        // An empty field leaves the saved key alone; only Clear removes it.
        onSubmit = { if (field.text.isBlank()) onDismiss() else onSave(field.text) },
        onDismissRequest = onDismiss,
    ) {
        item {
            TextFieldListItem(
                placeholder = stringResource(R.string.omnia_gif_key_placeholder),
                text = field,
                onTextChange = { field = it },
                supportingText = stringResource(R.string.omnia_gif_key_hint),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii, autoCorrectEnabled = false),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(text = status.summary(), style = ElementTheme.typography.fontBodySmRegular, color = ElementTheme.colors.textSecondary)
                if (hasSavedKey) {
                    OutlinedButton(
                        text = stringResource(R.string.omnia_gif_key_clear),
                        size = ButtonSize.Small,
                        onClick = { onSave("") },
                    )
                }
            }
        }
    }
}

@PreviewsDayNight
@Composable
internal fun OmniaGifKeyDialogPreview() = ElementPreview {
    OmniaGifKeyDialog(
        status = OmniaGifKeyStatus.Saved,
        hasSavedKey = true,
        onSave = {},
        onDismiss = {},
    )
}
