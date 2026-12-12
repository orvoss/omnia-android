/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.messages.impl.omnia

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.textcomposer.model.TextEditorState
import io.element.android.libraries.omnia.R as OmniaR

/** Omnia: the composer's text length, as the network counts it (roughly: characters of the plain or Markdown text). */
internal fun TextEditorState.omniaTextLength(): Int = when (this) {
    is TextEditorState.Markdown -> state.text.value().length
    is TextEditorState.Rich -> richTextEditorState.messageMarkdown.length
}

/** Omnia: the composer's text, as Markdown. */
internal fun TextEditorState.omniaComposerText(): String = when (this) {
    is TextEditorState.Markdown -> state.text.value().toString()
    is TextEditorState.Rich -> richTextEditorState.messageMarkdown
}

/** Omnia: a warning above the composer once the message is longer than the chat's network takes. */
@Composable
internal fun OmniaTextLengthWarning(textEditorState: TextEditorState, maxTextLength: Int?) {
    if (maxTextLength == null) return
    val length = textEditorState.omniaTextLength()
    if (length <= maxTextLength) return
    Text(
        text = stringResource(OmniaR.string.omnia_text_too_long, length, maxTextLength),
        style = ElementTheme.typography.fontBodySmMedium,
        color = ElementTheme.colors.textCriticalPrimary,
        modifier = Modifier
            .fillMaxWidth()
            .background(ElementTheme.colors.bgSubtleSecondary)
            .padding(horizontal = 16.dp, vertical = 6.dp),
    )
}
