/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.messages.impl.omnia

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.IconButton
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.designsystem.theme.components.TextButton
import io.element.android.libraries.designsystem.theme.components.TextField
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.room.JoinedRoom
import io.element.android.libraries.matrix.api.timeline.item.event.EventOrTransactionId
import io.element.android.libraries.omnia.OmniaDateTimePickerDialog
import io.element.android.libraries.omnia.OmniaFilterChip
import io.element.android.libraries.omnia.OmniaMessageScheduler
import io.element.android.libraries.omnia.OmniaQuickTime
import io.element.android.libraries.omnia.OmniaScheduledMessage
import io.element.android.libraries.omnia.asMergedTimeline
import io.element.android.libraries.omnia.formatOmniaTime
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import io.element.android.libraries.omnia.R as OmniaR

/** Omnia: messages scheduled to send later in this chat, and how to schedule or cancel one. */
data class OmniaSendLaterState(
    val scheduled: ImmutableList<OmniaScheduledMessage>,
    val schedule: (body: String, at: Long, replyTo: EventId?) -> Unit,
    val cancel: (id: String) -> Unit,
)

/** Send later for [room]; in a merged chat, messages go to the Send via room. */
@Composable
fun presentOmniaSendLater(scheduler: OmniaMessageScheduler, room: JoinedRoom): OmniaSendLaterState {
    val all by scheduler.scheduled.collectAsState()
    // Messages scheduled on another device, or sent or cancelled there, show when the chat opens.
    LaunchedEffect(room.sessionId) { scheduler.refresh(room.sessionId) }
    val merged = room.liveTimeline.asMergedTimeline()
    val roomIds = (merged?.sendOptions?.collectAsState()?.value?.map { it.roomId }.orEmpty() + room.roomId).toSet()
    return OmniaSendLaterState(
        scheduled = all.filter { it.sessionId == room.sessionId.value && RoomId(it.roomId) in roomIds }.toImmutableList(),
        schedule = { body, at, replyTo ->
            // Replies in a merged chat must go to the replied-to message's own room, not a different Send-via network.
            val targetRoom = replyTo?.let { merged?.roomOf(EventOrTransactionId.Event(it)) } ?: merged?.sendRoomId?.value ?: room.roomId
            scheduler.schedule(room.sessionId, targetRoom, body, at, replyTo)
        },
        cancel = scheduler::cancel,
    )
}

/** The chat's scheduled messages, above the composer, each with a button to cancel it. */
@Composable
fun OmniaScheduledMessagesBar(state: OmniaSendLaterState, modifier: Modifier = Modifier) {
    if (state.scheduled.isEmpty()) return
    Column(modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
        state.scheduled.forEach { message ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = CompoundIcons.Time(),
                    contentDescription = null,
                    tint = ElementTheme.colors.iconSecondary,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = stringResource(OmniaR.string.omnia_scheduled_message, formatOmniaTime(message.at), message.body),
                    style = ElementTheme.typography.fontBodySmRegular,
                    color = ElementTheme.colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 8.dp),
                )
                IconButton(onClick = { state.cancel(message.id) }) {
                    Icon(
                        imageVector = CompoundIcons.Close(),
                        contentDescription = stringResource(OmniaR.string.omnia_scheduled_message_cancel),
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
    }
}

/** Asks for the message and when to send it. */
@Composable
fun OmniaSendLaterDialog(
    onSchedule: (body: String, at: Long) -> Unit,
    onDismiss: () -> Unit,
    // What's in the composer, to start from.
    initialBody: String = "",
    // Set when the composer is replying: the scheduled message is a reply too.
    replyingTo: String? = null,
) {
    var body by remember { mutableStateOf(initialBody) }
    var time by remember { mutableStateOf<OmniaQuickTime?>(OmniaQuickTime.InOneHour) }
    // A time picked with the date and time picker, used instead of a quick time.
    var customAt by remember { mutableStateOf<Long?>(null) }
    var showPicker by remember { mutableStateOf(false) }
    if (showPicker) {
        OmniaDateTimePickerDialog(
            onPicked = {
                customAt = it
                time = null
                showPicker = false
            },
            onDismiss = { showPicker = false },
        )
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(OmniaR.string.omnia_send_later)) },
        text = {
            Column {
                replyingTo?.let {
                    Text(
                        text = stringResource(OmniaR.string.omnia_send_later_reply, it),
                        style = ElementTheme.typography.fontBodySmRegular,
                        color = ElementTheme.colors.textSecondary,
                        maxLines = 2,
                        modifier = Modifier.padding(bottom = 8.dp),
                    )
                }
                TextField(
                    value = body,
                    onValueChange = { body = it },
                    placeholder = stringResource(OmniaR.string.omnia_send_later_message),
                    modifier = Modifier.fillMaxWidth(),
                )
                OmniaQuickTime.entries.forEach { option ->
                    OmniaFilterChip(
                        label = stringResource(option.label),
                        selected = option == time,
                        onClick = {
                            time = option
                            customAt = null
                        },
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
                OmniaFilterChip(
                    label = customAt?.let { formatOmniaTime(it) } ?: stringResource(OmniaR.string.omnia_picker_custom),
                    selected = customAt != null,
                    onClick = { showPicker = true },
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        },
        confirmButton = {
            TextButton(
                text = stringResource(OmniaR.string.omnia_send_later_schedule),
                enabled = body.isNotBlank(),
                onClick = { onSchedule(body.trim(), customAt ?: (time ?: OmniaQuickTime.InOneHour).at()) },
            )
        },
        dismissButton = {
            TextButton(text = stringResource(android.R.string.cancel), onClick = onDismiss)
        },
    )
}

@PreviewsDayNight
@Composable
internal fun OmniaScheduledMessagesBarPreview() = ElementPreview {
    OmniaScheduledMessagesBar(
        state = OmniaSendLaterState(
            scheduled = persistentListOf(OmniaScheduledMessage("1", "@a:b", "!a:b", "Happy birthday!", 0)),
            schedule = { _, _, _ -> },
            cancel = {},
        ),
    )
}
