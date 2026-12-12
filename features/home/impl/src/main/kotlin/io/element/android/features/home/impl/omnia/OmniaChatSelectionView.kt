/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2023-2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.home.impl.omnia

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.features.home.impl.R
import io.element.android.libraries.designsystem.theme.components.DropdownMenu
import io.element.android.libraries.designsystem.theme.components.DropdownMenuItem
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.IconButton
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.designsystem.theme.components.TopAppBar
import io.element.android.libraries.omnia.OmniaDateTimePickerDialog
import io.element.android.libraries.omnia.OmniaMuteDuration
import io.element.android.libraries.omnia.OmniaQuickTime
import io.element.android.libraries.ui.strings.CommonStrings
import io.element.android.libraries.omnia.R as OmniaR

/**
 * Omnia: replaces the chat list's top bar while chats are selected: X to stop, "N selected", the main actions as
 * buttons and the rest in a menu.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun OmniaChatSelectionTopBar(
    state: OmniaChatSelectionState,
    scrollBehavior: TopAppBarScrollBehavior,
    modifier: Modifier = Modifier,
) {
    val sink = state.eventSink
    TopAppBar(
        modifier = modifier,
        title = {
            Text(
                text = stringResource(OmniaR.string.omnia_select_count, state.count),
                style = ElementTheme.typography.fontHeadingMdBold,
                color = ElementTheme.colors.textPrimary,
            )
        },
        navigationIcon = {
            IconButton(onClick = { sink(OmniaChatSelectionEvent.Exit) }) {
                Icon(
                    imageVector = CompoundIcons.Close(),
                    contentDescription = stringResource(OmniaR.string.omnia_select_exit),
                    tint = ElementTheme.colors.iconPrimary,
                )
            }
        },
        actions = {
            val readLabel = stringResource(if (state.markAsRead) CommonStrings.action_mark_as_read else R.string.screen_roomlist_mark_as_unread)
            IconButton(onClick = { sink(OmniaChatSelectionEvent.ToggleRead) }) {
                Icon(
                    imageVector = if (state.markAsRead) CompoundIcons.MarkAsRead() else CompoundIcons.MarkAsUnread(),
                    contentDescription = readLabel,
                    tint = ElementTheme.colors.iconPrimary,
                )
            }
            val pinLabel = stringResource(if (state.allPinned) OmniaR.string.omnia_unpin else OmniaR.string.omnia_pin)
            IconButton(onClick = { sink(OmniaChatSelectionEvent.TogglePinned) }) {
                Icon(
                    imageVector = if (state.allPinned) CompoundIcons.PinSolid() else CompoundIcons.Pin(),
                    contentDescription = pinLabel,
                    tint = ElementTheme.colors.iconPrimary,
                )
            }
            val archiveLabel = stringResource(if (state.allArchived) OmniaR.string.omnia_action_unarchive else OmniaR.string.omnia_action_archive)
            IconButton(onClick = { sink(OmniaChatSelectionEvent.ToggleArchived) }) {
                Icon(
                    imageVector = CompoundIcons.ExportArchive(),
                    contentDescription = archiveLabel,
                    tint = ElementTheme.colors.iconPrimary,
                )
            }
            var showMenu by remember { mutableStateOf(false) }
            var menuPage by remember { mutableStateOf(SelectionMenuPage.Main) }
            var showSnoozePicker by remember { mutableStateOf(false) }
            IconButton(onClick = {
                menuPage = SelectionMenuPage.Main
                showMenu = true
            }) {
                Icon(
                    imageVector = CompoundIcons.OverflowVertical(),
                    contentDescription = stringResource(OmniaR.string.omnia_select_more),
                    tint = ElementTheme.colors.iconPrimary,
                )
            }
            DropdownMenu(
                expanded = showMenu,
                onDismissRequest = {
                    showMenu = false
                    menuPage = SelectionMenuPage.Main
                },
            ) {
                when (menuPage) {
                    SelectionMenuPage.Main -> {
                        SelectionMenuItem(
                            text = stringResource(if (state.allSelected) OmniaR.string.omnia_select_none else OmniaR.string.omnia_select_all),
                            icon = CompoundIcons.Check(),
                        ) {
                            showMenu = false
                            sink(OmniaChatSelectionEvent.SelectAll)
                        }
                        if (state.allMuted) {
                            SelectionMenuItem(
                                text = stringResource(OmniaR.string.omnia_unmute),
                                icon = CompoundIcons.Notifications(),
                            ) {
                                showMenu = false
                                sink(OmniaChatSelectionEvent.Unmute)
                            }
                        } else {
                            SelectionMenuItem(
                                text = stringResource(OmniaR.string.omnia_mute),
                                icon = CompoundIcons.NotificationsOff(),
                            ) {
                                menuPage = SelectionMenuPage.Mute
                            }
                        }
                        SelectionMenuItem(
                            text = stringResource(OmniaR.string.omnia_select_snooze),
                            icon = CompoundIcons.Time(),
                        ) {
                            menuPage = SelectionMenuPage.Snooze
                        }
                        SelectionMenuItem(
                            text = stringResource(OmniaR.string.omnia_select_move_to_folder),
                            icon = CompoundIcons.Folder(),
                        ) {
                            showMenu = false
                            sink(OmniaChatSelectionEvent.MoveToFolder)
                        }
                        SelectionMenuItem(
                            text = stringResource(if (state.allLowPriority) OmniaR.string.omnia_select_not_low_priority else OmniaR.string.omnia_low_priority),
                            icon = CompoundIcons.ArrowDown(),
                        ) {
                            showMenu = false
                            sink(OmniaChatSelectionEvent.ToggleLowPriority)
                        }
                        SelectionMenuItem(
                            text = stringResource(if (state.allHidden) OmniaR.string.omnia_action_unhide else OmniaR.string.omnia_action_hide),
                            icon = if (state.allHidden) CompoundIcons.VisibilityOn() else CompoundIcons.VisibilityOff(),
                        ) {
                            showMenu = false
                            sink(OmniaChatSelectionEvent.ToggleHidden)
                        }
                    }
                    SelectionMenuPage.Mute -> {
                        SelectionMenuItem(
                            text = stringResource(OmniaR.string.omnia_mute),
                            icon = CompoundIcons.ArrowLeft(),
                        ) {
                            menuPage = SelectionMenuPage.Main
                        }
                        OmniaMuteDuration.entries.forEach { duration ->
                            DropdownMenuItem(
                                onClick = {
                                    showMenu = false
                                    menuPage = SelectionMenuPage.Main
                                    sink(OmniaChatSelectionEvent.Mute(duration))
                                },
                                text = { Text(stringResource(duration.label)) },
                            )
                        }
                    }
                    SelectionMenuPage.Snooze -> {
                        SelectionMenuItem(
                            text = stringResource(OmniaR.string.omnia_select_snooze),
                            icon = CompoundIcons.ArrowLeft(),
                        ) {
                            menuPage = SelectionMenuPage.Main
                        }
                        OmniaQuickTime.entries.forEach { time ->
                            DropdownMenuItem(
                                onClick = {
                                    showMenu = false
                                    menuPage = SelectionMenuPage.Main
                                    sink(OmniaChatSelectionEvent.Snooze(time.at()))
                                },
                                text = { Text(stringResource(time.label)) },
                            )
                        }
                        DropdownMenuItem(
                            onClick = {
                                showMenu = false
                                menuPage = SelectionMenuPage.Main
                                showSnoozePicker = true
                            },
                            text = { Text(stringResource(OmniaR.string.omnia_picker_custom)) },
                        )
                    }
                }
            }
            if (showSnoozePicker) {
                OmniaDateTimePickerDialog(
                    onPicked = { at ->
                        showSnoozePicker = false
                        sink(OmniaChatSelectionEvent.Snooze(at))
                    },
                    onDismiss = { showSnoozePicker = false },
                )
            }
        },
        colors = TopAppBarDefaults.topAppBarColors(containerColor = ElementTheme.colors.bgCanvasDefault),
        scrollBehavior = scrollBehavior,
    )
}

private enum class SelectionMenuPage { Main, Mute, Snooze }

@Composable
private fun SelectionMenuItem(
    text: String,
    icon: ImageVector,
    onClick: () -> Unit,
) {
    DropdownMenuItem(
        onClick = onClick,
        text = { Text(text) },
        leadingIcon = { Icon(imageVector = icon, tint = ElementTheme.colors.iconSecondary, contentDescription = null) },
    )
}

/** Omnia: the checkmark drawn over a selected chat's avatar. */
@Composable
internal fun OmniaSelectedCheck(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .size(22.dp)
            .background(ElementTheme.colors.bgAccentRest, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = CompoundIcons.Check(),
            contentDescription = null,
            tint = ElementTheme.colors.iconOnSolidPrimary,
            modifier = Modifier.size(16.dp),
        )
    }
}
