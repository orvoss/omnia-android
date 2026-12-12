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

/** A Gemini key test: the text it was asked for (blank: the saved key) and its answer (null while it runs). */
data class OmniaGeminiKeyTest(val typed: String, val result: OmniaGeminiKeyCheck?)

/**
 * Settings' Gemini key: paste a key and save it (empty removes the saved one), or test it first. A blank field tests
 * the saved key.
 */
@Composable
fun OmniaGeminiKeyDialog(
    hasKey: Boolean,
    test: OmniaGeminiKeyTest?,
    onTest: (String) -> Unit,
    onSave: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var field by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue("")) }
    val typed = field.text
    // A test of other text than what's in the field now isn't shown.
    val shownTest = test?.takeIf { it.typed == typed }
    ListDialog(
        title = stringResource(R.string.omnia_translate_gemini_key),
        onSubmit = { onSave(typed) },
        onDismissRequest = onDismiss,
    ) {
        item {
            TextFieldListItem(
                placeholder = stringResource(R.string.omnia_translate_gemini_key_placeholder),
                text = field,
                onTextChange = { field = it },
                supportingText = stringResource(if (hasKey) R.string.omnia_translate_gemini_key_set else R.string.omnia_translate_gemini_key_hint),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii, autoCorrectEnabled = false),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val testing = shownTest != null && shownTest.result == null
                OutlinedButton(
                    text = stringResource(R.string.omnia_translate_gemini_test),
                    size = ButtonSize.Small,
                    enabled = !testing,
                    showProgress = testing,
                    onClick = { onTest(typed) },
                )
                when (val result = shownTest?.result) {
                    null -> if (shownTest != null) {
                        Text(stringResource(R.string.omnia_translate_gemini_testing), style = ElementTheme.typography.fontBodySmRegular)
                    }
                    is OmniaGeminiKeyCheck.Works -> Text(
                        text = stringResource(R.string.omnia_translate_gemini_works, result.translation),
                        style = ElementTheme.typography.fontBodySmRegular,
                        color = ElementTheme.colors.textSuccessPrimary,
                    )
                    is OmniaGeminiKeyCheck.Failed -> {
                        Text(
                            text = stringResource(result.problem.message()),
                            style = ElementTheme.typography.fontBodySmRegular,
                            color = if (result.problem == OmniaGeminiKeyProblem.LimitReached) {
                                ElementTheme.colors.textPrimary
                            } else {
                                ElementTheme.colors.textCriticalPrimary
                            },
                        )
                        if (!result.detail.isNullOrBlank()) {
                            Text(
                                text = stringResource(R.string.omnia_translate_gemini_google_said, result.detail),
                                style = ElementTheme.typography.fontBodySmRegular,
                                color = ElementTheme.colors.textSecondary,
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun OmniaGeminiKeyProblem.message(): Int = when (this) {
    OmniaGeminiKeyProblem.NoKey -> R.string.omnia_translate_gemini_no_key
    OmniaGeminiKeyProblem.Invalid -> R.string.omnia_translate_gemini_invalid
    OmniaGeminiKeyProblem.ApiNotEnabled -> R.string.omnia_translate_gemini_api_off
    OmniaGeminiKeyProblem.NotAllowed -> R.string.omnia_translate_gemini_not_allowed
    OmniaGeminiKeyProblem.LimitReached -> R.string.omnia_translate_gemini_limit
    OmniaGeminiKeyProblem.ModelNotFound -> R.string.omnia_translate_gemini_no_model
    OmniaGeminiKeyProblem.NoConnection -> R.string.omnia_translate_gemini_offline
    OmniaGeminiKeyProblem.Other -> R.string.omnia_translate_gemini_other
}

@PreviewsDayNight
@Composable
internal fun OmniaGeminiKeyDialogPreview() = ElementPreview {
    OmniaGeminiKeyDialog(
        hasKey = true,
        test = OmniaGeminiKeyTest("", OmniaGeminiKeyCheck.Failed(OmniaGeminiKeyProblem.Invalid, "API key not valid. Please pass a valid API key.")),
        onTest = {},
        onSave = {},
        onDismiss = {},
    )
}
