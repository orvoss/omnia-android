/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.messages.impl.omnia

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.features.messages.impl.timeline.components.LocalOmniaBubbleContentColor
import io.element.android.features.messages.impl.timeline.model.TimelineItem
import io.element.android.libraries.designsystem.colors.AvatarColorsProvider
import io.element.android.libraries.designsystem.components.avatar.Avatar
import io.element.android.libraries.designsystem.components.avatar.AvatarData
import io.element.android.libraries.designsystem.components.avatar.AvatarSize
import io.element.android.libraries.designsystem.components.avatar.AvatarType
import io.element.android.libraries.designsystem.theme.components.CircularProgressIndicator
import io.element.android.libraries.designsystem.theme.components.DropdownMenu
import io.element.android.libraries.designsystem.theme.components.DropdownMenuItem
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.IconButton
import io.element.android.libraries.designsystem.theme.components.Surface
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.designsystem.theme.components.TextButton
import io.element.android.libraries.designsystem.theme.components.TopAppBar
import io.element.android.libraries.designsystem.theme.messageFromMeBackground
import io.element.android.libraries.designsystem.theme.messageFromOtherBackground
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.omnia.OmniaTelegramComment
import io.element.android.libraries.omnia.OmniaTelegramComments
import io.element.android.libraries.omnia.OmniaTelegramExtras
import io.element.android.libraries.omnia.OmniaTelegramMessageExtras
import io.element.android.libraries.omnia.OmniaTelegramPeer
import io.element.android.libraries.ui.strings.CommonStrings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.text.DateFormat
import java.util.Date
import io.element.android.libraries.omnia.R as OmniaR

// Omnia: a Telegram channel post's comments (its discussion group's replies), which the bridge doesn't bring over.
// Channels often put a post's link there ("link in the comments"). Read and written through omnia's server
// (OmniaTelegramExtras). Drawn like Telegram's (as kept by Nagram XF): a footer joined to the bottom of the post's
// bubble with the latest commenters' pictures, "12 comments", an unread dot and an arrow, opening the comments as a chat
// under the post.

/** The post the comments are under, as shown at the top of its comments. */
data class OmniaTelegramPost(
    val sender: String,
    val avatar: AvatarData,
    val text: String?,
    val hasMedia: Boolean,
    val time: String,
)

/** The comments being shown, of the post [eventId]. */
data class OmniaTelegramCommentsState(
    val eventId: EventId,
    val post: OmniaTelegramPost? = null,
    /** Null while loading or when loading failed. */
    val comments: OmniaTelegramComments? = null,
    val failed: Boolean = false,
    /** Opens the post in Telegram, when the comments can't be read. */
    val postLink: String? = null,
    /** Comments (and the post) translated so far: original to translation. */
    val translations: Map<String, String> = emptyMap(),
    /** Whether the comments are shown translated: on in a translated chat, and from the top bar's button. */
    val translated: Boolean = false,
    /** Comments still being translated. */
    val translating: Boolean = false,
    /** The user's comment is being posted. */
    val sending: Boolean = false,
    val sendFailed: Boolean = false,
    /** Goes up each time a reaction couldn't be set, so the view says so once. */
    val reactionFailures: Int = 0,
)

/** Telegram's default quick reactions, offered in a comment's menu. */
private val OMNIA_COMMENT_QUICK_REACTIONS = listOf("👍", "❤️", "🔥", "🥰", "👏", "😁", "😢")

/** Whether [OmniaTelegramButtonRows] draws anything under the message (comments are drawn in the bubble). */
internal val OmniaTelegramMessageExtras.hasOmniaRows: Boolean
    get() = buttons.isNotEmpty()

/** Whether [OmniaWithCommentsFooter] draws a Telegram footer section inside the bottom of the bubble. */
internal val OmniaTelegramMessageExtras.hasOmniaBubbleFooter: Boolean
    get() = comments != null || channelPost?.let { it.eventId != null || it.link != null } == true

/**
 * The bubble's [content] with Telegram's comments footer under it, when [event] is a channel post with comments on, or a
 * "View in channel" footer when it's a discussion group's copy of a channel post.
 */
@Composable
internal fun OmniaWithCommentsFooter(event: TimelineItem.Event, onLongClick: () -> Unit, content: @Composable () -> Unit) {
    val state = LocalOmniaTelegramButtons.current
    val extras = event.eventId?.let { state?.extras?.get(it) }
    val count = extras?.comments
    Layout(
        contents = listOf(
            // Omnia: a link's preview card under the text.
            { OmniaWithLinkPreview(event, onLongClick, content) },
            {
                val channelPost = extras?.channelPost
                if (state != null && extras != null && count != null) {
                    OmniaTelegramCommentsFooter(
                        count = count,
                        commenters = extras.commenters,
                        unread = extras.commentsUnread,
                        isMine = event.isMine,
                        avatarOf = state.avatarOf,
                        onClick = { state.onOpenComments(event) },
                    )
                } else if (state != null && channelPost != null && (channelPost.eventId != null || channelPost.link != null)) {
                    OmniaChannelPostFooter(isMine = event.isMine, onClick = { state.onOpenChannelPost(channelPost) })
                }
            },
        ),
    ) { (contentMeasurables, footerMeasurables), constraints ->
        val placeables = contentMeasurables.map { it.measure(constraints) }
        val contentWidth = placeables.maxOfOrNull { it.width } ?: 0
        val contentHeight = placeables.sumOf { it.height }
        val footer = footerMeasurables.firstOrNull()
        // Like Telegram, the bubble widens to fit the footer; the footer then spans the bubble.
        val width = maxOf(contentWidth, footer?.maxIntrinsicWidth(Constraints.Infinity)?.coerceAtMost(constraints.maxWidth) ?: 0)
            .coerceIn(constraints.minWidth, constraints.maxWidth)
        val footerPlaceable = footer?.measure(Constraints.fixedWidth(width))
        layout(width, contentHeight + (footerPlaceable?.height ?: 0)) {
            var y = 0
            placeables.forEach {
                it.place(0, y)
                y += it.height
            }
            footerPlaceable?.place(0, y)
        }
    }
}

/** Shared bubble footer layout for Telegram's comments footer and "View in channel" link. */
@Composable
private fun OmniaBubbleFooterContainer(
    isMine: Boolean,
    onClick: () -> Unit,
    content: @Composable (accent: Color) -> Unit,
) {
    val bubbleContent = LocalOmniaBubbleContentColor.current
    val accent = if (isMine && bubbleContent != null) bubbleContent.content else ElementTheme.colors.textActionAccent
    val dividerColor = if (isMine && bubbleContent != null) bubbleContent.content.copy(alpha = 0.22f) else ElementTheme.colors.separatorPrimary
    Column(modifier = Modifier.clickable(onClick = onClick)) {
        Box(
            modifier = Modifier
                .padding(horizontal = 12.dp)
                .fillMaxWidth()
                .height(1.dp)
                .background(dividerColor),
        )
        Row(
            modifier = Modifier
                .heightIn(min = 40.dp)
                .padding(start = 12.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            content(accent)
            Spacer(modifier = Modifier.weight(1f).widthIn(min = 12.dp))
            Icon(imageVector = CompoundIcons.ChevronRight(), contentDescription = null, tint = accent, modifier = Modifier.size(20.dp))
        }
    }
}

/** At the bottom of a discussion group's copy of a channel post: a line, then "View in channel" and ›. */
@Composable
private fun OmniaChannelPostFooter(isMine: Boolean, onClick: () -> Unit) {
    OmniaBubbleFooterContainer(isMine = isMine, onClick = onClick) { accent ->
        Icon(imageVector = CompoundIcons.Forward(), contentDescription = null, tint = accent, modifier = Modifier.size(20.dp))
        Spacer(modifier = Modifier.width(10.dp))
        Text(
            text = stringResource(OmniaR.string.omnia_telegram_view_in_channel),
            style = ElementTheme.typography.fontBodyMdMedium,
            color = accent,
            maxLines = 1,
        )
    }
}

/** Telegram's comments button at the bottom of a post: a line, then pictures, "12 comments", an unread dot and ›. */
@Composable
private fun OmniaTelegramCommentsFooter(
    count: Int,
    commenters: List<OmniaTelegramPeer>,
    unread: Boolean,
    isMine: Boolean,
    avatarOf: suspend (String) -> ByteArray?,
    onClick: () -> Unit,
) {
    val ringColor = if (isMine) ElementTheme.colors.messageFromMeBackground else ElementTheme.colors.messageFromOtherBackground
    OmniaBubbleFooterContainer(isMine = isMine, onClick = onClick) { accent ->
        val shown = commenters.take(3).takeIf { count > 0 }.orEmpty()
        if (shown.isEmpty()) {
            Icon(imageVector = CompoundIcons.Chat(), contentDescription = null, tint = accent, modifier = Modifier.size(22.dp))
        } else {
            // Overlapping, each ringed in the bubble's colour, the newest on top (as Telegram draws them).
            Box(modifier = Modifier.width(24.dp + 17.dp * (shown.size - 1))) {
                shown.forEachIndexed { index, peer ->
                    OmniaTelegramAvatar(
                        peer = peer.id,
                        name = peer.name,
                        size = 24.dp,
                        avatarOf = avatarOf,
                        modifier = Modifier
                            .offset(x = 17.dp * index)
                            .border(1.dp, ringColor, CircleShape),
                    )
                }
            }
        }
        Spacer(modifier = Modifier.width(10.dp))
        Text(
            text = if (count == 0) {
                stringResource(OmniaR.string.omnia_telegram_leave_comment)
            } else {
                pluralStringResource(OmniaR.plurals.omnia_telegram_comments, count, count)
            },
            style = ElementTheme.typography.fontBodyMdMedium,
            color = accent,
            maxLines = 1,
        )
        if (unread) {
            Box(
                modifier = Modifier
                    .padding(start = 8.dp)
                    .size(5.dp)
                    .background(accent, CircleShape),
            )
        }
    }
}

/** A Telegram profile's picture from omnia's server; its initial until (or unless) it loads. */
@Composable
private fun OmniaTelegramAvatar(
    peer: String?,
    name: String,
    size: Dp,
    avatarOf: suspend (String) -> ByteArray?,
    modifier: Modifier = Modifier,
) {
    val picture by produceState<ImageBitmap?>(null, peer) {
        value = peer?.let { avatarOf(it) }?.let { decodeOmniaPicture(it) }
    }
    Box(modifier = modifier.size(size).clip(CircleShape)) {
        val shown = picture
        if (shown != null) {
            Image(bitmap = shown, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        } else {
            Avatar(
                avatarData = AvatarData(id = peer ?: name, name = name.ifBlank { null }, size = AvatarSize.TimelineSender),
                avatarType = AvatarType.User,
                forcedAvatarSize = size,
            )
        }
    }
}

private suspend fun decodeOmniaPicture(bytes: ByteArray): ImageBitmap? = withContext(Dispatchers.Default) {
    runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap() }.getOrNull()
}

/**
 * The comments, full screen like Telegram's comments chat: the post at the top, "Discussion started", the comments as
 * bubbles (pictures, names in their colour, answers quoting the comment they answer, photos), and a field to comment.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun OmniaTelegramCommentsDialog(
    state: OmniaTelegramCommentsState,
    avatarOf: suspend (String) -> ByteArray?,
    mediaOf: suspend (Long) -> ByteArray?,
    fileOf: suspend (Long, java.io.File) -> Result<String?>,
    onSend: (text: String, replyTo: Long?) -> Unit,
    onRetry: () -> Unit,
    onClose: () -> Unit,
    onToggleTranslation: (() -> Unit)? = null,
    onOpenLink: ((String) -> Unit)? = null,
    // Sets (or with null takes back) the user's reaction to a comment.
    onReact: ((commentId: Long, emoji: String?) -> Unit)? = null,
    // Posts a photo, video or file with the draft as its caption.
    onSendFile: ((data: ByteArray, mime: String?, name: String, caption: String, replyTo: Long?) -> Unit)? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val translations = if (state.translated) state.translations else emptyMap()
    val timeFormat = remember { DateFormat.getTimeInstance(DateFormat.SHORT) }
    val dateFormat = remember { DateFormat.getDateInstance(DateFormat.MEDIUM) }
    val comments = state.comments
    val telegramLink = comments?.link ?: state.postLink
    var replyTo by remember(state.eventId) { mutableStateOf<OmniaTelegramComment?>(null) }
    var draft by remember(state.eventId) { mutableStateOf("") }
    val listState = rememberLazyListState()
    // New comments (the user's own, or others' arriving while it's open) are shown when the list was at its end, so
    // reading further up isn't interrupted.
    val shownCount = comments?.comments?.size ?: 0
    var previousCount by remember(state.eventId) { mutableStateOf(0) }
    LaunchedEffect(shownCount) {
        val total = listState.layoutInfo.totalItemsCount
        val lastSeen = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
        val wasAtEnd = previousCount == 0 || lastSeen >= total - 1 - (shownCount - previousCount) - 1
        if (shownCount > 0 && total > 0 && draft.isEmpty() && wasAtEnd) listState.animateScrollToItem(total - 1)
        previousCount = shownCount
    }
    LaunchedEffect(state.reactionFailures) {
        if (state.reactionFailures > 0) Toast.makeText(context, OmniaR.string.omnia_telegram_comment_react_failed, Toast.LENGTH_LONG).show()
    }
    val pickFile = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        val send = onSendFile ?: return@rememberLauncherForActivityResult
        uri ?: return@rememberLauncherForActivityResult
        val caption = draft.trim()
        if (caption.length > OmniaTelegramExtras.COMMENT_CAPTION_MAX) {
            Toast.makeText(context, OmniaR.string.omnia_telegram_comment_caption_too_long, Toast.LENGTH_LONG).show()
            return@rememberLauncherForActivityResult
        }
        val answering = replyTo?.id
        scope.launch {
            val file = readOmniaPickedFile(context, uri)
            if (file == null) {
                Toast.makeText(context, OmniaR.string.omnia_telegram_comment_file_too_large, Toast.LENGTH_LONG).show()
                return@launch
            }
            send(file.data, file.mime, file.name, caption, answering)
            draft = ""
            replyTo = null
        }
    }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Surface(modifier = Modifier.fillMaxSize(), color = ElementTheme.colors.bgCanvasDefault) {
            Column(modifier = Modifier.navigationBarsPadding().imePadding()) {
                TopAppBar(
                    titleStr = comments?.takeIf { it.total > 0 }?.let { pluralStringResource(OmniaR.plurals.omnia_telegram_comments, it.total, it.total) }
                        ?: stringResource(OmniaR.string.omnia_telegram_comments_title),
                    navigationIcon = {
                        IconButton(onClick = onClose) {
                            Icon(imageVector = CompoundIcons.ArrowLeft(), contentDescription = stringResource(CommonStrings.action_back))
                        }
                    },
                    actions = {
                        // Translate the comments, like a chat's "Translate chat".
                        if (onToggleTranslation != null) {
                            IconButton(onClick = onToggleTranslation) {
                                if (state.translating) {
                                    CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                                } else {
                                    Icon(
                                        imageVector = CompoundIcons.Translate(),
                                        contentDescription = stringResource(
                                            if (state.translated) OmniaR.string.omnia_translate_show_original else OmniaR.string.omnia_translate_message
                                        ),
                                        tint = if (state.translated) ElementTheme.colors.iconAccentPrimary else ElementTheme.colors.iconPrimary,
                                    )
                                }
                            }
                        }
                        if (telegramLink != null) {
                            IconButton(onClick = { openTelegramLink(context, telegramLink) }) {
                                Icon(imageVector = CompoundIcons.PopOut(), contentDescription = stringResource(OmniaR.string.omnia_top_open_in_telegram))
                            }
                        }
                    },
                )
                LazyColumn(
                    state = listState,
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    state.post?.let { post -> item(key = "post") { OmniaCommentsPost(post, post.text?.let(translations::get)) } }
                    item(key = "started") {
                        OmniaCommentsNotice(
                            text = when {
                                state.failed -> stringResource(OmniaR.string.omnia_telegram_comments_failed)
                                comments == null -> null
                                comments.comments.isEmpty() -> stringResource(OmniaR.string.omnia_telegram_comments_none)
                                else -> stringResource(OmniaR.string.omnia_telegram_discussion_started)
                            },
                            loading = comments == null && !state.failed,
                            onRetry = onRetry.takeIf { state.failed },
                        )
                    }
                    val list = comments?.comments.orEmpty()
                    val byId = list.associateBy { it.id }
                    items(list.size, key = { list[it].id }) { index ->
                        val comment = list[index]
                        val previous = list.getOrNull(index - 1)
                        val day = dateFormat.format(Date(comment.timestamp))
                        if (previous == null || dateFormat.format(Date(previous.timestamp)) != day) OmniaCommentsNotice(text = day)
                        // Consecutive comments by one person share a picture and a name, like a chat.
                        val next = list.getOrNull(index + 1)
                        OmniaCommentBubble(
                            comment = comment,
                            answered = comment.replyTo?.let(byId::get),
                            translation = translations[comment.text],
                            time = timeFormat.format(Date(comment.timestamp)),
                            showName = previous?.senderPeer != comment.senderPeer || previous?.sender != comment.sender,
                            showAvatar = next?.senderPeer != comment.senderPeer || next?.sender != comment.sender,
                            avatarOf = avatarOf,
                            mediaOf = mediaOf,
                            fileOf = fileOf,
                            onReply = { replyTo = comment },
                            onReact = onReact?.let { react -> { emoji -> react(comment.id, emoji) } },
                            onOpenLink = { url -> onOpenLink?.invoke(url) ?: openTelegramLink(context, url) },
                        )
                    }
                }
                if (comments != null && !state.failed) {
                    OmniaCommentComposer(
                        draft = draft,
                        onDraftChange = { draft = it },
                        replyTo = replyTo,
                        onCancelReply = { replyTo = null },
                        sending = state.sending,
                        sendFailed = state.sendFailed,
                        onAttach = onSendFile?.let { { pickFile.launch("*/*") } },
                        onSend = {
                            onSend(draft.trim(), replyTo?.id)
                            draft = ""
                            replyTo = null
                        },
                    )
                }
            }
        }
    }
}

/** The post at the top of its comments, as a channel post bubble. */
@Composable
private fun OmniaCommentsPost(post: OmniaTelegramPost, translation: String?) {
    Row(modifier = Modifier.padding(start = 12.dp, end = 48.dp, top = 12.dp, bottom = 4.dp), verticalAlignment = Alignment.Bottom) {
        Avatar(avatarData = post.avatar, avatarType = AvatarType.Room(), forcedAvatarSize = 32.dp)
        Spacer(modifier = Modifier.width(8.dp))
        Column(
            modifier = Modifier
                .clip(RoundedCornerShape(18.dp))
                .background(ElementTheme.colors.messageFromOtherBackground)
                .padding(horizontal = 12.dp, vertical = 8.dp),
        ) {
            Text(text = post.sender, style = ElementTheme.typography.fontBodySmMedium, color = ElementTheme.colors.textActionAccent, maxLines = 1)
            if (post.hasMedia) {
                Text(
                    text = stringResource(OmniaR.string.omnia_telegram_post_media),
                    style = ElementTheme.typography.fontBodyMdRegular,
                    color = ElementTheme.colors.textSecondary,
                )
            }
            post.text?.takeIf { it.isNotBlank() }?.let {
                Text(text = translation ?: it, style = ElementTheme.typography.fontBodyMdRegular, maxLines = 12, overflow = TextOverflow.Ellipsis)
                if (translation != null) {
                    Text(
                        text = "✨ " + stringResource(OmniaR.string.omnia_translate_translated),
                        style = ElementTheme.typography.fontBodyXsRegular,
                        color = ElementTheme.colors.textSecondary,
                    )
                }
            }
            Text(
                text = post.time,
                style = ElementTheme.typography.fontBodyXsRegular,
                color = ElementTheme.colors.textSecondary,
                modifier = Modifier.align(Alignment.End),
            )
        }
    }
}

/** A centred pill, like Telegram's "Discussion started" and its day dividers. */
@Composable
private fun OmniaCommentsNotice(text: String?, loading: Boolean = false, onRetry: (() -> Unit)? = null) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (loading) CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
        text?.let {
            Text(
                text = it,
                style = ElementTheme.typography.fontBodySmMedium,
                color = ElementTheme.colors.textSecondary,
                modifier = Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .background(ElementTheme.colors.bgSubtleSecondary)
                    .padding(horizontal = 10.dp, vertical = 4.dp),
            )
        }
        onRetry?.let { TextButton(text = stringResource(CommonStrings.action_retry), onClick = it) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun OmniaCommentBubble(
    comment: OmniaTelegramComment,
    answered: OmniaTelegramComment?,
    translation: String?,
    time: String,
    showName: Boolean,
    showAvatar: Boolean,
    avatarOf: suspend (String) -> ByteArray?,
    mediaOf: suspend (Long) -> ByteArray?,
    fileOf: suspend (Long, java.io.File) -> Result<String?>,
    onReply: () -> Unit,
    onOpenLink: (String) -> Unit,
    // The user's reaction: an emoji, or null to take it back.
    onReact: ((String?) -> Unit)? = null,
) {
    var menuOpen by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var opening by remember(comment.id) { mutableStateOf(false) }
    val nameColor = AvatarColorsProvider.provide(comment.senderPeer ?: comment.sender).foreground
    Row(modifier = Modifier.padding(start = 12.dp, end = 48.dp), verticalAlignment = Alignment.Bottom) {
        if (showAvatar) {
            OmniaTelegramAvatar(peer = comment.senderPeer, name = comment.sender, size = 32.dp, avatarOf = avatarOf)
        } else {
            Spacer(modifier = Modifier.width(32.dp))
        }
        Spacer(modifier = Modifier.width(8.dp))
        Box {
            Column(
                modifier = Modifier
                    .clip(RoundedCornerShape(18.dp))
                    .background(ElementTheme.colors.messageFromOtherBackground)
                    .combinedClickable(onClick = { menuOpen = true }, onLongClick = { menuOpen = true })
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (showName) {
                    Text(
                        text = comment.sender,
                        style = ElementTheme.typography.fontBodySmMedium,
                        color = nameColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                answered?.let { OmniaCommentQuote(it) }
                val media = comment.media
                when {
                    media == "voice" -> OmniaCommentVoice(comment = comment, fileOf = fileOf, onOpenInTelegram = onOpenLink)
                    // A video's preview with a play button: downloaded, then played in the phone's video app.
                    comment.hasThumb && media == "video" -> Box {
                        OmniaCommentPicture(
                            commentId = comment.id,
                            mediaOf = mediaOf,
                            onClick = { if (!opening) openCommentFile(context, comment, fileOf, scope, { opening = it }, onOpenLink) },
                        )
                        OmniaCommentVideoOverlay(duration = comment.duration, busy = opening, modifier = Modifier.matchParentSize())
                    }
                    comment.hasThumb -> OmniaCommentPicture(commentId = comment.id, mediaOf = mediaOf, onClick = { comment.link?.let(onOpenLink) })
                    media == "video" || media == "file" -> OmniaCommentFileRow(
                        comment = comment,
                        label = stringResource(media.label),
                        fileOf = fileOf,
                        onOpenInTelegram = onOpenLink,
                    )
                    media != null -> Text(
                        text = stringResource(media.label),
                        style = ElementTheme.typography.fontBodyMdRegular,
                        color = ElementTheme.colors.textActionAccent,
                        modifier = Modifier.clickable(enabled = comment.link != null) { comment.link?.let(onOpenLink) },
                    )
                }
                if (comment.text.isNotBlank()) {
                    Text(text = translation ?: comment.text, style = ElementTheme.typography.fontBodyMdRegular)
                    if (translation != null) {
                        Text(
                            text = "✨ " + stringResource(OmniaR.string.omnia_translate_translated),
                            style = ElementTheme.typography.fontBodyXsRegular,
                            color = ElementTheme.colors.textSecondary,
                        )
                    }
                }
                if (comment.links.isNotEmpty()) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        comment.links.forEach { (text, url) -> OmniaCommentLink(text = text, url = url, onClick = { onOpenLink(url) }) }
                    }
                }
                OmniaCommentReactions(
                    reactions = comment.reactions,
                    chosen = comment.chosen,
                    onToggle = onReact?.let { react -> { emoji -> react(emoji.takeUnless { it in comment.chosen }) } },
                )
                Text(
                    text = time,
                    style = ElementTheme.typography.fontBodyXsRegular,
                    color = ElementTheme.colors.textSecondary,
                    modifier = Modifier.align(Alignment.End),
                )
            }
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                if (onReact != null) {
                    Row(modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)) {
                        OMNIA_COMMENT_QUICK_REACTIONS.forEach { emoji ->
                            val mine = emoji in comment.chosen
                            Text(
                                text = emoji,
                                style = ElementTheme.typography.fontHeadingSmRegular,
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(if (mine) ElementTheme.colors.iconAccentPrimary.copy(alpha = 0.16f) else Color.Transparent)
                                    .clickable {
                                        menuOpen = false
                                        onReact(emoji.takeUnless { mine })
                                    }
                                    .padding(6.dp),
                            )
                        }
                    }
                }
                DropdownMenuItem(
                    text = { Text(stringResource(CommonStrings.action_reply)) },
                    leadingIcon = { Icon(imageVector = CompoundIcons.Reply(), contentDescription = null) },
                    onClick = {
                        menuOpen = false
                        onReply()
                    },
                )
                if (comment.text.isNotBlank()) {
                    DropdownMenuItem(
                        text = { Text(stringResource(CommonStrings.action_copy)) },
                        leadingIcon = { Icon(imageVector = CompoundIcons.Copy(), contentDescription = null) },
                        onClick = {
                            menuOpen = false
                            context.getSystemService(android.content.ClipboardManager::class.java)
                                ?.setPrimaryClip(android.content.ClipData.newPlainText(null, comment.text))
                        },
                    )
                }
                comment.link?.let { link ->
                    DropdownMenuItem(
                        text = { Text(stringResource(OmniaR.string.omnia_top_open_in_telegram)) },
                        leadingIcon = { Icon(imageVector = CompoundIcons.PopOut(), contentDescription = null) },
                        onClick = {
                            menuOpen = false
                            onOpenLink(link)
                        },
                    )
                }
            }
        }
    }
}

/** The comment an answer quotes: a line in the sender's colour, their name and the start of their comment. */
@Composable
private fun OmniaCommentQuote(answered: OmniaTelegramComment) {
    val color = AvatarColorsProvider.provide(answered.senderPeer ?: answered.sender).foreground
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(color.copy(alpha = 0.12f)),
    ) {
        Box(modifier = Modifier.width(3.dp).heightIn(min = 36.dp).background(color))
        Column(modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)) {
            Text(text = answered.sender, style = ElementTheme.typography.fontBodySmMedium, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                text = answered.text.ifBlank { answered.media?.let { stringResource(it.label) }.orEmpty() },
                style = ElementTheme.typography.fontBodySmRegular,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** A comment's photo (or its video's preview), loaded from omnia's server; tapping opens it in Telegram. */
@Composable
private fun OmniaCommentPicture(commentId: Long, mediaOf: suspend (Long) -> ByteArray?, onClick: () -> Unit) {
    var failed by remember(commentId) { mutableStateOf(false) }
    val picture by produceState<ImageBitmap?>(null, commentId) {
        value = mediaOf(commentId)?.let { decodeOmniaPicture(it) }
        failed = value == null
    }
    val shape = RoundedCornerShape(12.dp)
    val shown = picture
    when {
        shown != null -> Image(
            bitmap = shown,
            contentDescription = null,
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .widthIn(max = 260.dp)
                .heightIn(max = 320.dp)
                .clip(shape)
                .clickable(onClick = onClick),
        )
        failed -> Text(
            text = stringResource(OmniaR.string.omnia_telegram_comment_photo),
            style = ElementTheme.typography.fontBodyMdRegular,
            color = ElementTheme.colors.textActionAccent,
            modifier = Modifier.clickable(onClick = onClick),
        )
        else -> Box(
            modifier = Modifier
                .size(width = 200.dp, height = 140.dp)
                .clip(shape)
                .background(ElementTheme.colors.bgSubtleSecondary),
            contentAlignment = Alignment.Center,
        ) {
            CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
        }
    }
}

/** The field at the bottom of the comments, with the comment being answered above it. */
@Composable
private fun OmniaCommentComposer(
    draft: String,
    onDraftChange: (String) -> Unit,
    replyTo: OmniaTelegramComment?,
    onCancelReply: () -> Unit,
    sending: Boolean,
    sendFailed: Boolean,
    onSend: () -> Unit,
    onAttach: (() -> Unit)? = null,
) {
    Column(modifier = Modifier.background(ElementTheme.colors.bgCanvasDefault)) {
        Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(ElementTheme.colors.separatorPrimary))
        if (sendFailed) {
            Text(
                text = stringResource(OmniaR.string.omnia_telegram_comment_failed),
                style = ElementTheme.typography.fontBodySmRegular,
                color = ElementTheme.colors.textCriticalPrimary,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
            )
        }
        replyTo?.let { answered ->
            Row(modifier = Modifier.padding(start = 16.dp, end = 4.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = CompoundIcons.Reply(),
                    contentDescription = null,
                    tint = ElementTheme.colors.iconAccentPrimary,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Box(modifier = Modifier.weight(1f)) { OmniaCommentQuote(answered) }
                IconButton(onClick = onCancelReply) {
                    Icon(imageVector = CompoundIcons.Close(), contentDescription = stringResource(CommonStrings.action_cancel))
                }
            }
        }
        Row(
            modifier = Modifier.padding(start = if (onAttach != null) 4.dp else 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (onAttach != null) {
                IconButton(onClick = onAttach, enabled = !sending) {
                    Icon(
                        imageVector = CompoundIcons.Attachment(),
                        contentDescription = stringResource(OmniaR.string.omnia_telegram_comment_attach),
                        tint = ElementTheme.colors.iconSecondary,
                    )
                }
            }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(20.dp))
                    .background(ElementTheme.colors.bgSubtleSecondary)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
            ) {
                if (draft.isEmpty()) {
                    Text(
                        text = stringResource(OmniaR.string.omnia_telegram_comment_hint),
                        style = ElementTheme.typography.fontBodyLgRegular,
                        color = ElementTheme.colors.textSecondary,
                    )
                }
                BasicTextField(
                    value = draft,
                    onValueChange = onDraftChange,
                    textStyle = ElementTheme.typography.fontBodyLgRegular.copy(color = ElementTheme.colors.textPrimary),
                    cursorBrush = SolidColor(ElementTheme.colors.iconAccentPrimary),
                    maxLines = 6,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            if (sending) {
                Box(modifier = Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
                }
            } else {
                IconButton(onClick = onSend, enabled = draft.isNotBlank()) {
                    Icon(
                        imageVector = CompoundIcons.SendSolid(),
                        contentDescription = stringResource(CommonStrings.action_send),
                        tint = if (draft.isNotBlank()) ElementTheme.colors.iconAccentPrimary else ElementTheme.colors.iconDisabled,
                    )
                }
            }
        }
    }
}

/** One of a comment's links: its text (a hidden link's URL shows under it). */
@Composable
private fun OmniaCommentLink(text: String, url: String, onClick: () -> Unit) {
    Surface(
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(12.dp),
        color = ElementTheme.colors.bgCanvasDefault,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(imageVector = CompoundIcons.Link(), contentDescription = null, tint = ElementTheme.colors.iconSecondary, modifier = Modifier.size(16.dp))
            Column {
                Text(
                    text = text,
                    style = ElementTheme.typography.fontBodySmMedium,
                    color = ElementTheme.colors.textActionAccent,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (text != url) {
                    Text(
                        text = url,
                        style = ElementTheme.typography.fontBodyXsRegular,
                        color = ElementTheme.colors.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

private val String.label: Int
    get() = when (this) {
        "photo" -> OmniaR.string.omnia_telegram_comment_photo
        "video" -> OmniaR.string.omnia_telegram_comment_video
        "sticker" -> OmniaR.string.omnia_telegram_comment_sticker
        "voice" -> OmniaR.string.omnia_telegram_comment_voice
        else -> OmniaR.string.omnia_telegram_comment_file
    }

/** A file picked to post as a comment. */
private class OmniaPickedFile(val data: ByteArray, val mime: String?, val name: String)

/** Reads a picked file, or null when it's larger than the server takes. */
private suspend fun readOmniaPickedFile(context: Context, uri: Uri): OmniaPickedFile? = withContext(Dispatchers.IO) {
    val resolver = context.contentResolver
    var name = "file"
    var size = -1L
    runCatching {
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                cursor.getString(0)?.takeIf { it.isNotBlank() }?.let { name = it }
                if (!cursor.isNull(1)) size = cursor.getLong(1)
            }
        }
    }
    if (size > OmniaTelegramExtras.COMMENT_UPLOAD_MAX) return@withContext null
    val data = runCatching {
        resolver.openInputStream(uri)?.use { input ->
            // Read at most one byte past the limit, so a file whose size wasn't known can't fill the memory.
            val bytes = input.readNBytesCompat(OmniaTelegramExtras.COMMENT_UPLOAD_MAX.toInt() + 1)
            bytes.takeIf { it.size <= OmniaTelegramExtras.COMMENT_UPLOAD_MAX }
        }
    }.onFailure { Timber.w(it, "Couldn't read the picked file") }.getOrNull() ?: return@withContext null
    OmniaPickedFile(data = data, mime = resolver.getType(uri), name = name)
}

private fun java.io.InputStream.readNBytesCompat(limit: Int): ByteArray {
    val out = java.io.ByteArrayOutputStream()
    val buffer = ByteArray(64 * 1024)
    while (out.size() < limit) {
        val read = read(buffer, 0, minOf(buffer.size, limit - out.size()))
        if (read < 0) break
        out.write(buffer, 0, read)
    }
    return out.toByteArray()
}
