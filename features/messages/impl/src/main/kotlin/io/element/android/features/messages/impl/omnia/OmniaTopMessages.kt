/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.messages.impl.omnia

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.IconButton
import io.element.android.libraries.designsystem.theme.components.Surface
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.designsystem.theme.components.TextButton
import io.element.android.libraries.designsystem.theme.components.TopAppBar
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.timeline.MatrixTimelineItem
import io.element.android.libraries.matrix.api.timeline.Timeline
import io.element.android.libraries.matrix.api.timeline.item.event.EventContent
import io.element.android.libraries.matrix.api.timeline.item.event.EventTimelineItem
import io.element.android.libraries.matrix.api.timeline.item.event.ImageMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.MessageContent
import io.element.android.libraries.matrix.api.timeline.item.event.MessageTypeWithAttachment
import io.element.android.libraries.matrix.api.timeline.item.event.PollContent
import io.element.android.libraries.matrix.api.timeline.item.event.StickerContent
import io.element.android.libraries.matrix.api.timeline.item.event.VideoMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.VoiceMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.getDisambiguatedDisplayName
import io.element.android.libraries.omnia.OmniaFilterChip
import io.element.android.libraries.omnia.OmniaTelegramReactions
import io.element.android.libraries.omnia.OmniaTelegramTop
import io.element.android.libraries.omnia.asMergedTimeline
import io.element.android.libraries.ui.strings.CommonStrings
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import timber.log.Timber
import java.text.DateFormat
import java.util.Date
import io.element.android.libraries.omnia.R as OmniaR

/** How far back Top messages looks. */
enum class OmniaTopPeriod(val days: Int?) {
    Day(1),
    Week(7),
    Month(30),
    All(null),
}

/** A message with reactions, for the Top messages list. */
data class OmniaTopMessage(
    /** Null for a Telegram message the bridge never imported: it's listed, but can't be shown in the chat. */
    val eventId: EventId?,
    val senderName: String,
    val preview: String,
    val timestamp: Long,
    /** Each reaction (emoji) and how many people sent it, most first. */
    val reactions: ImmutableList<Pair<String, Int>>,
    val total: Int,
    val key: String = eventId?.value.orEmpty(),
    /** Opens the message in Telegram's app (Telegram chats, once the server's reactions service is set up). */
    val telegramLink: String? = null,
)

/** Omnia: a chat's messages with the most reactions in a period, like Telegram's popular posts. */
data class OmniaTopMessagesState(
    val isShown: Boolean,
    val period: OmniaTopPeriod,
    val messages: ImmutableList<OmniaTopMessage>,
    /** Still loading older messages to reach the start of the period. */
    val isLoading: Boolean,
    /** The oldest message loaded so far, or null if none. */
    val loadedBackTo: Long?,
    /** The whole chat is loaded. */
    val reachedStart: Boolean,
    /** Every room of the chat is a Telegram chat ranked by Telegram's own counts, so no history is loaded. */
    val fromTelegram: Boolean = false,
    val eventSink: (OmniaTopMessagesEvent) -> Unit,
)

sealed interface OmniaTopMessagesEvent {
    data object Open : OmniaTopMessagesEvent
    data object Close : OmniaTopMessagesEvent
    data class SetPeriod(val period: OmniaTopPeriod) : OmniaTopMessagesEvent
    data object StopLoading : OmniaTopMessagesEvent
}

private const val DAY_MS = 24 * 60 * 60 * 1000L
private const val MAX_PAGES = 400
private const val MAX_SHOWN = 100

/**
 * Loads [timeline]'s history back to the start of the chosen period (it's the chat's live timeline, so in a merged chat
 * all its rooms load), then ranks the messages in it by how many reactions they have. Telegram chats are ranked by
 * Telegram's own counts from omnia's server ([telegram]), as the bridge can't bring over a channel's reactions; when every
 * room of the chat is a Telegram chat, no history is loaded.
 */
@Composable
fun presentOmniaTopMessages(timeline: Timeline, roomId: RoomId, telegram: OmniaTelegramReactions): OmniaTopMessagesState {
    var isShown by remember { mutableStateOf(false) }
    var period by remember { mutableStateOf(OmniaTopPeriod.Week) }
    var isLoading by remember { mutableStateOf(false) }
    var reachedStart by remember { mutableStateOf(false) }
    var stopped by remember { mutableStateOf(false) }
    var telegramTop by remember { mutableStateOf<OmniaTelegramTop?>(null) }
    var telegramLoading by remember { mutableStateOf(false) }
    var telegramCoversAll by remember { mutableStateOf(false) }
    // Only followed while open, so the chat screen doesn't recompose for it otherwise.
    val itemsFlow = remember(isShown) { if (isShown) timeline.timelineItems else flowOf(emptyList()) }
    val items by itemsFlow.collectAsState(emptyList())
    val events = items.filterIsInstance<MatrixTimelineItem.Event>().map { it.event }
    val since = period.days?.let { System.currentTimeMillis() - it * DAY_MS } ?: Long.MIN_VALUE

    LaunchedEffect(isShown, period) {
        if (!isShown) return@LaunchedEffect
        telegramTop = null
        telegramLoading = true
        try {
            val rooms = (timeline.asMergedTimeline()?.sendOptions?.value?.map { it.roomId }.orEmpty() + roomId).distinct()
            val top = telegram.topMessages(rooms, since.takeIf { period.days != null })
            telegramTop = top
            telegramCoversAll = top != null && top.telegramRooms.containsAll(rooms)
        } finally {
            telegramLoading = false
        }
    }

    LaunchedEffect(isShown, period, stopped, telegramCoversAll) {
        if (!isShown || stopped || telegramCoversAll) return@LaunchedEffect
        isLoading = true
        try {
            repeat(MAX_PAGES) {
                val oldest = timeline.timelineItems.first().filterIsInstance<MatrixTimelineItem.Event>().minOfOrNull { it.event.timestamp }
                if (oldest != null && oldest < since) return@LaunchedEffect
                val atStart = timeline.paginate(Timeline.PaginationDirection.BACKWARDS).getOrElse { return@LaunchedEffect }
                if (atStart) {
                    reachedStart = true
                    return@LaunchedEffect
                }
            }
        } finally {
            isLoading = false
        }
    }

    fun handle(event: OmniaTopMessagesEvent) {
        when (event) {
            OmniaTopMessagesEvent.Open -> {
                stopped = false
                isShown = true
            }
            OmniaTopMessagesEvent.Close -> isShown = false
            is OmniaTopMessagesEvent.SetPeriod -> {
                stopped = false
                period = event.period
            }
            OmniaTopMessagesEvent.StopLoading -> stopped = true
        }
    }

    return OmniaTopMessagesState(
        isShown = isShown,
        period = period,
        messages = if (isShown) withTelegramCounts(rankedByReactions(events, since), telegramTop) else emptyList<OmniaTopMessage>().toImmutableList(),
        isLoading = (isLoading && !telegramCoversAll) || telegramLoading,
        loadedBackTo = events.minOfOrNull { it.timestamp },
        reachedStart = reachedStart,
        fromTelegram = telegramCoversAll,
        eventSink = ::handle,
    )
}

/**
 * [ranked] (from the reactions loaded in the chat) with Telegram's counts added: a message Telegram counted is listed
 * with Telegram's numbers instead of the bridged reactions.
 */
internal fun withTelegramCounts(ranked: List<OmniaTopMessage>, telegram: OmniaTelegramTop?): ImmutableList<OmniaTopMessage> {
    if (telegram == null || telegram.messages.isEmpty()) return ranked.toImmutableList()
    val fromTelegram = telegram.messages.map { message ->
        OmniaTopMessage(
            eventId = message.eventId,
            senderName = message.sender,
            preview = when {
                message.hasMedia && message.text.isNotBlank() -> "📎 " + message.text
                message.hasMedia -> "📎"
                else -> message.text
            },
            timestamp = message.timestamp,
            reactions = message.reactions.toImmutableList(),
            total = message.total,
            key = "telegram:${message.roomId.value}:${message.telegramId}",
            telegramLink = message.link,
        )
    }
    val counted = fromTelegram.mapNotNullTo(mutableSetOf()) { it.eventId }
    return (fromTelegram + ranked.filter { it.eventId !in counted })
        .sortedWith(compareByDescending<OmniaTopMessage> { it.total }.thenByDescending { it.timestamp })
        .take(MAX_SHOWN)
        .toImmutableList()
}

/** The messages sent since [since] that have reactions, most reactions first (newest first on a tie). */
internal fun rankedByReactions(events: List<EventTimelineItem>, since: Long): ImmutableList<OmniaTopMessage> {
    return events
        .filter { it.timestamp >= since && it.eventId != null && it.reactions.isNotEmpty() }
        .map { event ->
            val reactions = event.reactions.map { it.key to it.senders.size }.sortedByDescending { it.second }
            OmniaTopMessage(
                eventId = event.eventId!!,
                senderName = event.senderProfile.getDisambiguatedDisplayName(event.sender),
                preview = previewOf(event.content),
                timestamp = event.timestamp,
                reactions = reactions.toImmutableList(),
                total = reactions.sumOf { it.second },
            )
        }
        .sortedWith(compareByDescending<OmniaTopMessage> { it.total }.thenByDescending { it.timestamp })
        .take(MAX_SHOWN)
        .toImmutableList()
}

internal fun previewOf(content: EventContent): String = when (content) {
    is MessageContent -> when (val type = content.type) {
        is ImageMessageType -> "📷 " + (type.caption ?: "Photo")
        is VideoMessageType -> "🎥 " + (type.caption ?: "Video")
        is VoiceMessageType -> "🎤 Voice message"
        is MessageTypeWithAttachment -> "📎 " + (type.caption ?: type.filename)
        else -> content.body
    }
    is StickerContent -> "Sticker"
    is PollContent -> "📊 " + content.question
    else -> ""
}

/** Full-screen list of Top messages; [onMessageClick] shows the message in the chat. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OmniaTopMessagesDialog(state: OmniaTopMessagesState, onMessageClick: (EventId) -> Unit) {
    if (!state.isShown) return
    val close = { state.eventSink(OmniaTopMessagesEvent.Close) }
    val dateFormat = remember { DateFormat.getDateInstance(DateFormat.MEDIUM) }
    val context = LocalContext.current
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(modifier = Modifier.fillMaxSize()) {
            Column {
                TopAppBar(
                    titleStr = stringResource(OmniaR.string.omnia_top_messages),
                    navigationIcon = {
                        IconButton(onClick = close) {
                            Icon(imageVector = CompoundIcons.Close(), contentDescription = stringResource(CommonStrings.action_close))
                        }
                    },
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OmniaTopPeriod.entries.forEach { period ->
                        OmniaFilterChip(
                            label = stringResource(period.label),
                            selected = period == state.period,
                            onClick = { state.eventSink(OmniaTopMessagesEvent.SetPeriod(period)) },
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val backTo = state.loadedBackTo?.let { dateFormat.format(Date(it)) }
                    Text(
                        text = when {
                            state.fromTelegram -> stringResource(OmniaR.string.omnia_top_from_telegram)
                            state.isLoading && backTo != null -> stringResource(OmniaR.string.omnia_top_loading, backTo)
                            state.reachedStart -> stringResource(OmniaR.string.omnia_top_checked_all)
                            backTo != null -> stringResource(OmniaR.string.omnia_top_checked, backTo)
                            else -> ""
                        },
                        style = ElementTheme.typography.fontBodySmRegular,
                        color = ElementTheme.colors.textSecondary,
                        modifier = Modifier.weight(1f),
                    )
                    if (state.isLoading && !state.fromTelegram) {
                        TextButton(
                            text = stringResource(OmniaR.string.omnia_top_stop),
                            onClick = { state.eventSink(OmniaTopMessagesEvent.StopLoading) },
                        )
                    }
                }
                if (state.messages.isEmpty() && !state.isLoading) {
                    Text(
                        text = stringResource(OmniaR.string.omnia_top_none),
                        style = ElementTheme.typography.fontBodyMdRegular,
                        color = ElementTheme.colors.textSecondary,
                        modifier = Modifier.padding(16.dp),
                    )
                }
                LazyColumn(modifier = Modifier.fillMaxSize()) {
                    items(state.messages, key = { it.key }) { message ->
                        val eventId = message.eventId
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(enabled = eventId != null) {
                                    close()
                                    eventId?.let(onMessageClick)
                                }
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = message.senderName,
                                    style = ElementTheme.typography.fontBodyMdMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                Text(
                                    text = dateFormat.format(Date(message.timestamp)),
                                    style = ElementTheme.typography.fontBodySmRegular,
                                    color = ElementTheme.colors.textSecondary,
                                )
                            }
                            Text(
                                text = message.preview,
                                style = ElementTheme.typography.fontBodyMdRegular,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = message.reactions.joinToString("   ") { (emoji, count) -> "$emoji $count" },
                                    style = ElementTheme.typography.fontBodySmRegular,
                                    color = ElementTheme.colors.textSecondary,
                                    modifier = Modifier
                                        .weight(1f)
                                        .padding(top = 4.dp),
                                )
                                message.telegramLink?.let { link ->
                                    TextButton(
                                        text = stringResource(OmniaR.string.omnia_top_open_in_telegram),
                                        onClick = { openTelegramLink(context, link) },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Opens a `tg://` link in Telegram's app; a toast-free no-op when Telegram isn't installed. */
internal fun openTelegramLink(context: Context, link: String) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (e: ActivityNotFoundException) {
        Timber.w(e, "No app opens Telegram links")
    }
}

private val OmniaTopPeriod.label: Int
    get() = when (this) {
        OmniaTopPeriod.Day -> OmniaR.string.omnia_top_day
        OmniaTopPeriod.Week -> OmniaR.string.omnia_top_week
        OmniaTopPeriod.Month -> OmniaR.string.omnia_top_month
        OmniaTopPeriod.All -> OmniaR.string.omnia_top_all
    }
