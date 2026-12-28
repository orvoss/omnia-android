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
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.libraries.designsystem.components.list.ListItemContent
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.IconSource
import io.element.android.libraries.designsystem.theme.components.ListItem
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.omnia.OmniaDateTimePickerDialog
import io.element.android.libraries.omnia.OmniaQuickTime
import io.element.android.libraries.omnia.formatOmniaTime
import io.element.android.libraries.omnia.R as OmniaR

// Parts of the chat list's long-press menu (RoomListContextMenu).

/** The menu's most used actions side by side at its top, like the message menu's. */
@Composable
internal fun OmniaMenuTiles(modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        content = content,
    )
}

/** One of [OmniaMenuTiles]; [isOn] fills it (a pinned or muted chat). */
@Composable
internal fun RowScope.OmniaMenuTile(icon: ImageVector, label: String, onClick: () -> Unit, isOn: Boolean = false, description: String = label) {
    val color = if (isOn) ElementTheme.colors.iconAccentPrimary else ElementTheme.colors.iconPrimary
    Column(
        modifier = Modifier
            .weight(1f)
            .clip(RoundedCornerShape(16.dp))
            .background(if (isOn) ElementTheme.colors.bgAccentRest.copy(alpha = 0.16f) else ElementTheme.colors.bgSubtleSecondary)
            .clickable(role = Role.Button, onClick = onClick)
            .clearAndSetSemantics {
                contentDescription = description
                selected = isOn
                role = Role.Button
                onClick {
                    onClick()
                    true
                }
            }
            .padding(horizontal = 4.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(imageVector = icon, contentDescription = null, tint = color, modifier = Modifier.size(22.dp))
        Text(
            text = label,
            style = ElementTheme.typography.fontBodySmMedium,
            color = ElementTheme.colors.textPrimary,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * "Remind me": the times to come back to a chat, and whether it's hidden until then (a snooze: back at the top, unread).
 * A chat has one or the other, so [isSnoozed] says which one [reminderAt] is.
 */
@Composable
internal fun OmniaRemindMe(
    reminderAt: Long?,
    isSnoozed: Boolean,
    onReminderChange: (at: Long?) -> Unit,
    onSnoozeChange: (at: Long?) -> Unit,
) {
    var isOpen by remember { mutableStateOf(false) }
    var hideUntilThen by remember { mutableStateOf(isSnoozed) }
    var showPicker by remember { mutableStateOf(false) }
    val onPicked = { at: Long -> if (hideUntilThen) onSnoozeChange(at) else onReminderChange(at) }
    if (showPicker) {
        OmniaDateTimePickerDialog(
            onPicked = { at ->
                showPicker = false
                onPicked(at)
            },
            onDismiss = { showPicker = false },
        )
    }
    ListItem(
        content = {
            Text(
                text = when {
                    reminderAt == null -> stringResource(OmniaR.string.omnia_remind_me)
                    isSnoozed -> stringResource(OmniaR.string.omnia_snoozed_until, formatOmniaTime(reminderAt))
                    else -> stringResource(OmniaR.string.omnia_reminder_set, formatOmniaTime(reminderAt))
                },
                style = MaterialTheme.typography.bodyLarge,
            )
        },
        leadingContent = ListItemContent.Icon(iconSource = IconSource.Vector(CompoundIcons.Time())),
        trailingContent = omniaMenuChevron(isOpen),
        onClick = { isOpen = !isOpen },
    )
    if (!isOpen) return
    val indent = Modifier.padding(start = 40.dp)
    ListItem(
        content = { Text(text = stringResource(OmniaR.string.omnia_hide_until_then), style = MaterialTheme.typography.bodyLarge) },
        supportingContent = { Text(stringResource(OmniaR.string.omnia_hide_until_then_hint)) },
        trailingContent = ListItemContent.Switch(checked = hideUntilThen),
        modifier = indent,
        onClick = { hideUntilThen = !hideUntilThen },
    )
    OmniaQuickTime.entries.forEach { time ->
        ListItem(
            content = { Text(text = stringResource(time.label), style = MaterialTheme.typography.bodyLarge) },
            modifier = indent,
            onClick = { onPicked(time.at()) },
        )
    }
    ListItem(
        content = { Text(text = stringResource(OmniaR.string.omnia_picker_custom), style = MaterialTheme.typography.bodyLarge) },
        modifier = indent,
        onClick = { showPicker = true },
    )
    if (reminderAt != null) {
        ListItem(
            content = {
                Text(
                    text = stringResource(if (isSnoozed) OmniaR.string.omnia_unsnooze else OmniaR.string.omnia_reminder_clear),
                    style = MaterialTheme.typography.bodyLarge,
                )
            },
            modifier = indent,
            onClick = { if (isSnoozed) onSnoozeChange(null) else onReminderChange(null) },
        )
    }
}

/** The arrow at the end of a menu row that opens more rows under it. */
@Composable
internal fun omniaMenuChevron(isOpen: Boolean): ListItemContent =
    ListItemContent.Icon(IconSource.Vector(if (isOpen) CompoundIcons.ChevronUp() else CompoundIcons.ChevronDown()))
