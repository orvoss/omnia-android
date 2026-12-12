/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.messages.impl.omnia

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.libraries.designsystem.theme.components.DropdownMenu
import io.element.android.libraries.designsystem.theme.components.DropdownMenuItem
import io.element.android.libraries.designsystem.theme.components.HorizontalDivider
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.IconButton
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.omnia.OmniaMessageVisibility
import io.element.android.libraries.omnia.R as OmniaR

/**
 * Omnia: the chat's top-bar search button and grouped "⋮" menu (linked chat, Top messages | Translate, Send via bar,
 * Chat theme | visibility toggles for NSFW mode and deleted/hidden messages).
 */
@Composable
fun OmniaChatMenu(
    translation: OmniaTranslationState?,
    nsfwMode: Boolean,
    onToggleNsfwMode: () -> Unit,
    sendVia: OmniaSendViaState? = null,
    topMessages: OmniaTopMessagesState? = null,
    chatSearch: OmniaChatSearchState? = null,
    linkedChat: OmniaLinkedChatState? = null,
    onOpenLinkedChat: () -> Unit = {},
    onChatTheme: (() -> Unit)? = null,
) {
    var expanded by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val showDeletedAndHidden by OmniaMessageVisibility.showDeletedAndHidden.collectAsState()
    val hasExplore = linkedChat != null || topMessages != null
    val hasCustomize = translation != null || sendVia != null || onChatTheme != null
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (chatSearch != null) {
            IconButton(onClick = { chatSearch.eventSink(OmniaChatSearchEvent.Open) }) {
                Icon(imageVector = CompoundIcons.Search(), contentDescription = stringResource(OmniaR.string.omnia_chat_search))
            }
        }
        Box {
            IconButton(onClick = { expanded = true }) {
                Icon(imageVector = CompoundIcons.OverflowVertical(), contentDescription = stringResource(OmniaR.string.omnia_chat_more))
            }
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                if (linkedChat != null) {
                    DropdownMenuItem(
                        text = { Text(linkedChat.menuLabel()) },
                        leadingIcon = { Icon(imageVector = CompoundIcons.Chat(), contentDescription = null) },
                        onClick = {
                            expanded = false
                            onOpenLinkedChat()
                        },
                    )
                }
                if (topMessages != null) {
                    DropdownMenuItem(
                        text = { Text(stringResource(OmniaR.string.omnia_top_messages)) },
                        leadingIcon = { Icon(imageVector = CompoundIcons.Reaction(), contentDescription = null) },
                        onClick = {
                            expanded = false
                            topMessages.eventSink(OmniaTopMessagesEvent.Open)
                        },
                    )
                }
                if (hasExplore && hasCustomize) {
                    HorizontalDivider()
                }
                if (translation != null) {
                    DropdownMenuItem(
                        text = {
                            Text(stringResource(if (translation.isOn) OmniaR.string.omnia_translate_chat_stop else OmniaR.string.omnia_translate_chat))
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = CompoundIcons.Translate(),
                                contentDescription = null,
                                tint = if (translation.isOn) ElementTheme.colors.iconAccentPrimary else ElementTheme.colors.iconPrimary,
                            )
                        },
                        trailingIcon = if (translation.isOn) {
                            { Icon(imageVector = CompoundIcons.Check(), contentDescription = null, tint = ElementTheme.colors.iconAccentPrimary) }
                        } else {
                            null
                        },
                        onClick = {
                            expanded = false
                            translation.eventSink(OmniaTranslationEvent.Toggle)
                        },
                    )
                }
                if (sendVia != null) {
                    DropdownMenuItem(
                        text = { Text(stringResource(if (sendVia.showBar) OmniaR.string.omnia_send_via_hide else OmniaR.string.omnia_send_via_show)) },
                        leadingIcon = { Icon(imageVector = CompoundIcons.Send(), contentDescription = null) },
                        onClick = {
                            expanded = false
                            sendVia.onToggleShowBar()
                        },
                    )
                }
                if (onChatTheme != null) {
                    DropdownMenuItem(
                        text = { Text(stringResource(OmniaR.string.omnia_chat_theme)) },
                        leadingIcon = { Icon(imageVector = CompoundIcons.Theme(), contentDescription = null) },
                        onClick = {
                            expanded = false
                            onChatTheme()
                        },
                    )
                }
                if (hasExplore || hasCustomize) {
                    HorizontalDivider()
                }
                DropdownMenuItem(
                    text = { Text(stringResource(if (nsfwMode) OmniaR.string.omnia_nsfw_mode_turn_off else OmniaR.string.omnia_nsfw_mode_turn_on)) },
                    leadingIcon = {
                        Icon(
                            imageVector = if (nsfwMode) CompoundIcons.VisibilityOn() else CompoundIcons.VisibilityOff(),
                            contentDescription = null,
                            tint = if (nsfwMode) ElementTheme.colors.iconAccentPrimary else ElementTheme.colors.iconPrimary,
                        )
                    },
                    trailingIcon = if (nsfwMode) {
                        { Icon(imageVector = CompoundIcons.Check(), contentDescription = null, tint = ElementTheme.colors.iconAccentPrimary) }
                    } else {
                        null
                    },
                    onClick = {
                        expanded = false
                        onToggleNsfwMode()
                    },
                )
                DropdownMenuItem(
                    text = {
                        Text(
                            stringResource(
                                if (showDeletedAndHidden) OmniaR.string.omnia_deleted_and_hidden_messages_hide else OmniaR.string.omnia_deleted_and_hidden_messages_show
                            )
                        )
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = if (showDeletedAndHidden) CompoundIcons.VisibilityOff() else CompoundIcons.VisibilityOn(),
                            contentDescription = null,
                            tint = if (showDeletedAndHidden) ElementTheme.colors.iconAccentPrimary else ElementTheme.colors.iconPrimary,
                        )
                    },
                    trailingIcon = if (showDeletedAndHidden) {
                        { Icon(imageVector = CompoundIcons.Check(), contentDescription = null, tint = ElementTheme.colors.iconAccentPrimary) }
                    } else {
                        null
                    },
                    onClick = {
                        expanded = false
                        OmniaMessageVisibility.setShowDeletedAndHidden(context, !showDeletedAndHidden)
                    },
                )
            }
        }
    }
}
