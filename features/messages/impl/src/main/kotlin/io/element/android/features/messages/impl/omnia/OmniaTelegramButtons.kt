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
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.features.messages.impl.timeline.model.TimelineItem
import io.element.android.libraries.designsystem.components.dialogs.ConfirmationDialog
import io.element.android.libraries.designsystem.components.dialogs.ErrorDialog
import io.element.android.libraries.designsystem.theme.components.CircularProgressIndicator
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.Surface
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.media.MediaSource
import io.element.android.libraries.matrix.api.room.JoinedRoom
import io.element.android.libraries.matrix.api.timeline.MatrixTimelineItem
import io.element.android.libraries.matrix.api.timeline.item.event.EventOrTransactionId
import io.element.android.libraries.matrix.api.timeline.item.event.getDisambiguatedDisplayName
import io.element.android.libraries.omnia.OmniaNetwork
import io.element.android.libraries.omnia.OmniaTelegramButton
import io.element.android.libraries.omnia.OmniaTelegramChannelPost
import io.element.android.libraries.omnia.OmniaTelegramComment
import io.element.android.libraries.omnia.OmniaTelegramExtras
import io.element.android.libraries.omnia.OmniaTelegramMessageExtras
import io.element.android.libraries.omnia.OmniaTelegramPressAnswer
import io.element.android.libraries.omnia.OmniaTranslations
import io.element.android.libraries.omnia.messageRoomId
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import timber.log.Timber
import io.element.android.libraries.omnia.R as OmniaR

// Omnia: Telegram bots' buttons (inline keyboards and reply keyboards), which the bridge drops, drawn under their
// message from omnia's server (OmniaTelegramExtras). The same look-up gives Telegram's real albums (OmniaAlbums.kt).

/**
 * Asks omnia's server about the loaded messages of this chat's Telegram rooms (in a merged chat, each message's own
 * room). A room counts as Telegram once one of its loaded messages is from a Telegram user; the server also says which
 * rooms aren't Telegram chats, so they aren't asked again.
 */
internal fun OmniaTelegramExtras.loadFor(room: JoinedRoom, items: List<MatrixTimelineItem>) {
    val byRoom = items.asSequence()
        .filterIsInstance<MatrixTimelineItem.Event>()
        .mapNotNull { item -> item.eventId?.let { id -> Triple(messageRoomId(room, EventOrTransactionId.Event(id)), id, item.event.sender) } }
        .groupBy { it.first }
    byRoom.forEach { (roomId, events) ->
        if (events.none { OmniaNetwork.ofUser(it.third) == OmniaNetwork.Telegram }) return@forEach
        // Newest first, so what's on screen when the chat opens comes back first.
        load(roomId, events.map { it.second }.reversed())
    }
}

/** The texts of the buttons under others' loaded messages, for translating a translated chat's buttons too. */
internal fun omniaButtonTexts(items: List<TimelineItem>, extras: Map<EventId, OmniaTelegramMessageExtras>): List<String> {
    if (extras.isEmpty()) return emptyList()
    return items.asSequence()
        .filterIsInstance<TimelineItem.Event>()
        .filterNot { it.isMine }
        .mapNotNull { event -> event.eventId?.let { extras[it] } }
        .flatMap { it.buttons.asSequence().flatten() }
        .map { it.text }
        .filter { it.isNotBlank() }
        .distinct()
        .toList()
}

/** The chat screen's Telegram buttons. */
data class OmniaTelegramButtonsState(
    val extras: Map<EventId, OmniaTelegramMessageExtras>,
    /** The message whose button is being pressed on Telegram. */
    val pressing: EventId?,
    /** A bot's answer to show. */
    val answer: OmniaTelegramPressAnswer?,
    /** For callback and reply keyboard buttons; the view opens links and copies itself. */
    val onPress: (TimelineItem.Event, OmniaTelegramButton) -> Unit,
    val onAnswerShown: () -> Unit,
    /** A channel post's comments being shown. */
    val comments: OmniaTelegramCommentsState? = null,
    val onOpenComments: (TimelineItem.Event) -> Unit = {},
    val onRetryComments: () -> Unit = {},
    val onCloseComments: () -> Unit = {},
    /** Turns the shown comments' translation on or off; null without a translator. */
    val onToggleCommentsTranslation: (() -> Unit)? = null,
    /** Posts the user's comment under the shown post (or answers its comment). */
    val onSendComment: (text: String, replyTo: Long?) -> Unit = { _, _ -> },
    /** Posts the user's photo, video or file (with a caption) under the shown post, or as an answer to its comment. */
    val onSendCommentFile: ((data: ByteArray, mime: String?, name: String, caption: String, replyTo: Long?) -> Unit)? = null,
    /** Sets (or with null takes back) the user's reaction to a shown comment. */
    val onReactToComment: ((commentId: Long, emoji: String?) -> Unit)? = null,
    /** A Telegram profile's picture (commenters on posts and in comments). */
    val avatarOf: suspend (String) -> ByteArray? = { null },
    /** A shown comment's photo or video preview. */
    val commentMediaOf: suspend (Long) -> ByteArray? = { null },
    /** Downloads a shown comment's voice message, video or file into a file; its type, or failure. */
    val commentFileOf: suspend (Long, java.io.File) -> Result<String?> = { _, _ -> Result.failure(UnsupportedOperationException()) },
    /** Opens the channel post a discussion group's message is a copy of (set by `MessagesView`). */
    val onOpenChannelPost: (OmniaTelegramChannelPost) -> Unit = {},
    /** Opens a link from a button or a comment like a link in the chat (t.me links in omnia when bridged); set by `MessagesView`. */
    val onOpenLink: ((String) -> Unit)? = null,
)

@Composable
internal fun rememberOmniaTelegramButtons(
    room: JoinedRoom,
    store: OmniaTelegramExtras,
    // A translated chat's post comments are translated too.
    translations: OmniaTranslations? = null,
    client: MatrixClient? = null,
    linkedChat: OmniaLinkedChatState? = null,
): OmniaTelegramButtonsState {
    val extras by store.extras.collectAsState()
    val scope = rememberCoroutineScope()
    var pressing by remember { mutableStateOf<EventId?>(null) }
    var answer by remember { mutableStateOf<OmniaTelegramPressAnswer?>(null) }
    var comments by remember { mutableStateOf<OmniaTelegramCommentsState?>(null) }
    var commentsOf by remember { mutableStateOf<TimelineItem.Event?>(null) }
    var matrixSession by remember { mutableStateOf<OmniaMatrixDiscussionSession?>(null) }

    fun closeMatrixSession() {
        matrixSession?.close()
        matrixSession = null
    }
    DisposableEffect(Unit) {
        onDispose { closeMatrixSession() }
    }

    // While the comments are shown translated, translates the post and the comments not translated yet, in batches so
    // the first ones show quickly.
    suspend fun translateComments(eventId: EventId) {
        val translator = translations ?: return
        val shown = comments?.takeIf { it.eventId == eventId && it.translated && !it.translating } ?: return
        val known = shown.translations
        val texts = (listOfNotNull(shown.post?.text) + shown.comments?.comments.orEmpty().map { it.text })
            .filter { it.isNotBlank() && it !in known }
            .distinct()
        if (texts.isEmpty()) return
        comments = comments?.takeIf { it.eventId == eventId }?.copy(translating = true)
        try {
            texts.chunked(COMMENTS_TRANSLATE_BATCH).forEach { batch ->
                val translated = batch.zip(translator.translate(batch))
                    .mapNotNull { (original, answer) -> answer?.text?.let { original to it } }
                comments = comments?.takeIf { it.eventId == eventId }?.let { it.copy(translations = it.translations + translated) }
                if (comments?.takeIf { it.eventId == eventId }?.translated != true) return
            }
        } finally {
            comments = comments?.takeIf { it.eventId == eventId }?.copy(translating = false)
        }
    }
    val loadComments: (TimelineItem.Event) -> Unit = { event ->
        event.eventId?.let { eventId ->
            val roomId = messageRoomId(room, event.eventOrTransactionId)
            val reloading = commentsOf?.eventId == eventId && comments != null
            if (!reloading) closeMatrixSession()
            commentsOf = event
            val postExtras = extras[eventId]
            comments = if (reloading) {
                comments?.copy(failed = false)
            } else {
                OmniaTelegramCommentsState(
                    eventId = eventId,
                    post = omniaTelegramPostOf(event),
                    postLink = postExtras?.link,
                    translated = translations != null && room.roomId.value in translations.translatedRooms.value,
                )
            }
            scope.launch {
                // When the discussion group is bridged in Matrix, read its timeline directly; fall back to telegram-reactions.
                val groupRoomId = postExtras?.discussionPost?.roomId ?: linkedChat?.takeIf { it.chat.isGroup }?.chat?.roomId
                val bridgedSession = if (client != null && groupRoomId != null) {
                    OmniaMatrixDiscussionSession.open(
                        client = client,
                        groupRoomId = groupRoomId,
                        channelEventId = eventId,
                        postTimestamp = event.sentTimeMillis.takeIf { it > 0L },
                        postText = event.content.omniaTranslatableText(),
                        expectedCount = postExtras?.comments,
                        extras = extras,
                        explicitEventId = postExtras?.discussionPost?.eventId,
                        postLink = postExtras?.link,
                    )
                } else {
                    null
                }
                if (bridgedSession != null) {
                    if (comments?.eventId != eventId) {
                        bridgedSession.close()
                        return@launch
                    }
                    closeMatrixSession()
                    matrixSession = bridgedSession
                    comments = comments?.copy(comments = bridgedSession.snapshot.comments)
                    translateComments(eventId)
                    return@launch
                }
                store.comments(roomId, eventId).fold(
                    onSuccess = { result ->
                        if (comments?.eventId != eventId) return@fold
                        comments = comments?.copy(comments = result)
                        translateComments(eventId)
                    },
                    onFailure = {
                        Timber.w(it, "Couldn't load a Telegram post's comments")
                        comments = comments?.takeIf { c -> c.eventId == eventId }?.copy(failed = true)
                    },
                )
            }
        }
    }
    // Live updates from the bridged discussion group's Matrix timeline when comments come from Matrix.
    val activeMatrixSession = matrixSession
    LaunchedEffect(activeMatrixSession) {
        val session = activeMatrixSession ?: return@LaunchedEffect
        val eventId = commentsOf?.eventId ?: return@LaunchedEffect
        session.groupRoom.liveTimeline.timelineItems.collect { items ->
            val updated = session.updateFromTimeline(items)
            if (comments?.eventId == eventId && updated.comments != comments?.comments) {
                comments = comments?.copy(comments = updated.comments)
                translateComments(eventId)
            }
        }
    }
    // While a post's comments are open via telegram-reactions they stay current: read again every COMMENTS_REFRESH_MS
    // (quietly: a failed refresh keeps what's shown). Skipped when backed by a live Matrix room.
    val openPost = commentsOf
    LaunchedEffect(openPost?.eventId, activeMatrixSession) {
        if (activeMatrixSession != null) return@LaunchedEffect
        val event = openPost ?: return@LaunchedEffect
        val eventId = event.eventId ?: return@LaunchedEffect
        val roomId = messageRoomId(room, event.eventOrTransactionId)
        while (true) {
            delay(COMMENTS_REFRESH_MS)
            val shown = comments?.takeIf { it.eventId == eventId } ?: break
            if (shown.comments == null || shown.sending) continue
            val result = store.comments(roomId, eventId).getOrNull() ?: continue
            if (result == shown.comments) continue
            comments = comments?.takeIf { it.eventId == eventId }?.copy(comments = result)
            translateComments(eventId)
        }
    }
    return OmniaTelegramButtonsState(
        extras = extras,
        pressing = pressing,
        answer = answer,
        onPress = { event, button ->
            val eventId = event.eventId
            val roomId = messageRoomId(room, event.eventOrTransactionId)
            when (button.type) {
                OmniaTelegramButton.Type.Callback -> {
                    val data = button.data
                    if (eventId != null && data != null && pressing == null) {
                        pressing = eventId
                        scope.launch {
                            store.press(roomId, eventId, data).fold(
                                onSuccess = { answer = it.takeIf { a -> a.message != null || a.url != null } },
                                onFailure = {
                                    Timber.w(it, "Couldn't press a Telegram button")
                                    // No message and no link: says the press didn't work.
                                    answer = OmniaTelegramPressAnswer(message = null, alert = true, url = null)
                                },
                            )
                            pressing = null
                        }
                    }
                }
                // A reply keyboard's button sends its text, as on Telegram. In a merged chat it goes the way the
                // composer's messages go (the Send via room).
                OmniaTelegramButton.Type.Text -> scope.launch {
                    room.liveTimeline.sendMessage(body = button.text, htmlBody = null, intentionalMentions = emptyList())
                }
                else -> Unit
            }
        },
        onAnswerShown = { answer = null },
        comments = comments,
        onOpenComments = loadComments,
        onRetryComments = { commentsOf?.let(loadComments) },
        onCloseComments = {
            closeMatrixSession()
            comments = null
            commentsOf = null
        },
        onToggleCommentsTranslation = translations?.let {
            {
                comments?.let { shown ->
                    comments = shown.copy(translated = !shown.translated)
                    if (!shown.translated) scope.launch { translateComments(shown.eventId) }
                }
            }
        },
        onSendComment = { text, replyTo ->
            val event = commentsOf
            val eventId = event?.eventId
            if (event != null && eventId != null && text.isNotBlank() && comments?.sending != true) {
                comments = comments?.copy(sending = true, sendFailed = false)
                scope.launch {
                    val session = matrixSession
                    val sent = if (session != null) {
                        session.sendComment(text, replyTo)
                            .onFailure { Timber.w(it, "Couldn't post a Matrix discussion comment") }
                            .isSuccess
                    } else {
                        store.sendComment(messageRoomId(room, event.eventOrTransactionId), eventId, text, replyTo)
                            .onFailure { Timber.w(it, "Couldn't post a Telegram comment") }
                            .isSuccess
                    }
                    comments = comments?.takeIf { it.eventId == eventId }?.copy(sending = false, sendFailed = !sent)
                    // Read them again when using telegram-reactions (Matrix updates live via its timeline flow).
                    if (sent && session == null && commentsOf?.eventId == eventId) loadComments(event)
                }
            }
        },
        onSendCommentFile = { data, mime, name, caption, replyTo ->
            val event = commentsOf
            val eventId = event?.eventId
            if (event != null && eventId != null && comments?.sending != true) {
                comments = comments?.copy(sending = true, sendFailed = false)
                scope.launch {
                    val session = matrixSession
                    val roomId = messageRoomId(room, event.eventOrTransactionId)
                    val sent = if (session != null) {
                        session.sendCommentFile(data, mime, name, caption, replyTo)
                            .onFailure { Timber.w(it, "Couldn't post a Matrix discussion file comment") }
                            .isSuccess
                    } else {
                        store.sendCommentFile(roomId, eventId, data, mime, name, caption, replyTo)
                            .onFailure { Timber.w(it, "Couldn't post a Telegram file comment") }
                            .isSuccess
                    }
                    comments = comments?.takeIf { it.eventId == eventId }?.copy(sending = false, sendFailed = !sent)
                    if (sent && session == null && commentsOf?.eventId == eventId) loadComments(event)
                }
            }
        },
        onReactToComment = { commentId, emoji ->
            val event = commentsOf
            val eventId = event?.eventId
            val shown = comments?.comments
            if (event != null && eventId != null && shown != null) {
                // Shown at once, like Telegram; put back by reading the comments again if Telegram refuses it.
                comments = comments?.copy(comments = shown.copy(comments = shown.comments.map { c ->
                    if (c.id == commentId) c.withOmniaReaction(emoji) else c
                }))
                scope.launch {
                    val session = matrixSession
                    val result = if (session != null) {
                        session.reactToComment(commentId, emoji)
                    } else {
                        store.reactToComment(messageRoomId(room, event.eventOrTransactionId), eventId, commentId, emoji)
                    }
                    result.onFailure {
                        Timber.w(it, "Couldn't react to a Telegram comment")
                        comments = comments?.takeIf { c -> c.eventId == eventId }?.let { c -> c.copy(reactionFailures = c.reactionFailures + 1) }
                        if (session == null && commentsOf?.eventId == eventId) loadComments(event)
                    }
                }
            }
        },
        avatarOf = { peer ->
            if (peer.startsWith(OMNIA_MATRIX_AVATAR_PREFIX) && client != null) {
                val mxc = peer.removePrefix(OMNIA_MATRIX_AVATAR_PREFIX)
                client.matrixMediaLoader.loadMediaThumbnail(MediaSource(mxc), width = 96L, height = 96L).getOrNull()
            } else {
                store.avatar(peer)
            }
        },
        commentMediaOf = { commentId ->
            val session = matrixSession
            if (session != null) {
                session.loadCommentMedia(commentId)
            } else {
                commentsOf?.let { event ->
                    event.eventId?.let { store.commentMedia(messageRoomId(room, event.eventOrTransactionId), it, commentId) }
                }
            }
        },
        commentFileOf = { commentId, into ->
            val session = matrixSession
            val event = commentsOf
            val eventId = event?.eventId
            when {
                session != null -> session.downloadCommentFile(commentId, into)
                event == null || eventId == null -> Result.failure(IllegalStateException("no post shown"))
                else -> store.commentFile(messageRoomId(room, event.eventOrTransactionId), eventId, commentId, into)
            }
        },
    )
}

/**
 * [this] comment with the user's reaction set to [emoji] (null: none), as Telegram does it: one reaction each (without
 * Premium), replacing the earlier one.
 */
internal fun OmniaTelegramComment.withOmniaReaction(emoji: String?): OmniaTelegramComment {
    val counts = reactions.toMap(LinkedHashMap())
    chosen.forEach { old -> counts[old] = (counts[old] ?: 1) - 1 }
    if (emoji != null) counts[emoji] = (counts[emoji] ?: 0) + 1
    return copy(
        reactions = counts.filterValues { it > 0 }.toList().sortedByDescending { it.second },
        chosen = listOfNotNull(emoji),
    )
}

/** The post shown at the top of its comments. */
private fun omniaTelegramPostOf(event: TimelineItem.Event) = OmniaTelegramPost(
    sender = event.senderProfile.getDisambiguatedDisplayName(event.senderId),
    avatar = event.senderAvatar,
    text = event.content.omniaTranslatableText(),
    hasMedia = event.content.isMedia,
    time = event.sentTime,
)

private const val COMMENTS_TRANSLATE_BATCH = 12
private const val COMMENTS_REFRESH_MS = 15_000L

/** Each message's Telegram buttons and what tapping one does, provided by `MessagesView`. */
val LocalOmniaTelegramButtons = compositionLocalOf<OmniaTelegramButtonsState?> { null }

/** The buttons under [event], if it has any. */
@Composable
internal fun OmniaTelegramButtonRows(event: TimelineItem.Event, modifier: Modifier = Modifier) {
    val state = LocalOmniaTelegramButtons.current ?: return
    val extras = event.eventId?.let { state.extras[it] } ?: return
    if (!extras.hasOmniaRows) return
    val context = LocalContext.current
    Column(
        modifier = modifier.width(IntrinsicSize.Max),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        extras.buttons.forEach { row ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                row.forEach { button ->
                    OmniaTelegramButtonView(
                        button = button,
                        isPressing = state.pressing == event.eventId && button.type == OmniaTelegramButton.Type.Callback,
                        onClick = {
                            when (button.type) {
                                OmniaTelegramButton.Type.Url -> button.url?.let { url ->
                                    state.onOpenLink?.invoke(url) ?: openOmniaLink(context, url)
                                }
                                OmniaTelegramButton.Type.Copy -> button.copyText?.let { copyOmniaText(context, it) }
                                OmniaTelegramButton.Type.Other -> extras.link?.let { openTelegramLink(context, it) }
                                OmniaTelegramButton.Type.Callback, OmniaTelegramButton.Type.Text -> state.onPress(event, button)
                            }
                        },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

@Composable
private fun OmniaTelegramButtonView(
    button: OmniaTelegramButton,
    isPressing: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(12.dp),
        color = ElementTheme.colors.bgSubtleSecondary,
        border = BorderStroke(0.5.dp, ElementTheme.colors.borderDisabled.copy(alpha = 0.55f)),
    ) {
        Box(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp), contentAlignment = Alignment.Center) {
            // A translated chat's buttons are translated too (a reply keyboard's button still sends its own text).
            Text(
                text = LocalOmniaTranslations.current?.translations?.get(button.text) ?: button.text,
                style = ElementTheme.typography.fontBodySmMedium,
                color = ElementTheme.colors.textPrimary,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 6.dp),
            )
            val corner = Modifier
                .align(Alignment.TopEnd)
                .size(10.dp)
            when {
                isPressing -> CircularProgressIndicator(modifier = corner, strokeWidth = 1.5.dp)
                button.type == OmniaTelegramButton.Type.Url -> Icon(
                    imageVector = CompoundIcons.PopOut(),
                    contentDescription = null,
                    tint = ElementTheme.colors.iconSecondary,
                    modifier = corner,
                )
                button.type == OmniaTelegramButton.Type.Copy -> Icon(
                    imageVector = CompoundIcons.Copy(),
                    contentDescription = null,
                    tint = ElementTheme.colors.iconSecondary,
                    modifier = corner,
                )
                else -> Unit
            }
        }
    }
}

/** A bot's answer: a dialog when the bot asks for one (or gives a link), else a toast. Also a post's comments. */
@Composable
internal fun OmniaTelegramAnswer(state: OmniaTelegramButtonsState) {
    state.comments?.let {
        OmniaTelegramCommentsDialog(
            state = it,
            avatarOf = state.avatarOf,
            mediaOf = state.commentMediaOf,
            fileOf = state.commentFileOf,
            onSend = state.onSendComment,
            onRetry = state.onRetryComments,
            onClose = state.onCloseComments,
            onToggleTranslation = state.onToggleCommentsTranslation,
            onOpenLink = state.onOpenLink,
            onReact = state.onReactToComment,
            onSendFile = state.onSendCommentFile,
        )
    }
    val answer = state.answer ?: return
    val context = LocalContext.current
    val message = answer.message
    val url = answer.url
    when {
        url != null -> ConfirmationDialog(
            content = message ?: url,
            title = stringResource(OmniaR.string.omnia_telegram_bot_link),
            submitText = stringResource(OmniaR.string.omnia_telegram_open_link),
            onSubmitClick = {
                openOmniaLink(context, url)
                state.onAnswerShown()
            },
            onDismiss = state.onAnswerShown,
        )
        message == null -> ErrorDialog(
            content = stringResource(OmniaR.string.omnia_telegram_press_failed),
            onSubmit = state.onAnswerShown,
        )
        answer.alert -> ErrorDialog(
            content = message,
            title = null,
            onSubmit = state.onAnswerShown,
        )
        else -> LaunchedEffect(answer) {
            Toast.makeText(context, message, Toast.LENGTH_LONG).show()
            state.onAnswerShown()
        }
    }
}

private fun openOmniaLink(context: Context, link: String) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (e: ActivityNotFoundException) {
        Timber.w(e, "No app opens the button's link")
    }
}

private fun copyOmniaText(context: Context, text: String) {
    val clipboard = context.getSystemService(android.content.ClipboardManager::class.java) ?: return
    clipboard.setPrimaryClip(android.content.ClipData.newPlainText(null, text))
    Toast.makeText(context, OmniaR.string.omnia_telegram_copied, Toast.LENGTH_SHORT).show()
}
