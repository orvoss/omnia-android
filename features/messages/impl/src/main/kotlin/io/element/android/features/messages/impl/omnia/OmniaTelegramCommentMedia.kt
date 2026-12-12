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
import android.media.MediaPlayer
import android.webkit.MimeTypeMap
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.omnia.LocalOmniaPlayback
import io.element.android.libraries.omnia.OmniaTelegramComment
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import timber.log.Timber
import java.io.File
import io.element.android.libraries.omnia.R as OmniaR

// Omnia: a Telegram post comment's voice message, video and file (from omnia's server, `telegram-reactions`'
// `/comment_file`), and its reactions. A voice message plays in place; a video or file is downloaded into the cache
// folder and opened in the phone's app for it. Anything too big, or with no app for it, opens in Telegram.

/** Bigger than this, the server won't send it: Telegram opens it. */
private const val COMMENT_FILE_MAX_BYTES = 50L * 1024 * 1024

/** Where [comment]'s file goes: one per comment, kept in the cache folder (Android clears it when space is short). */
private fun commentFile(context: Context, comment: OmniaTelegramComment): File {
    val dir = File(context.cacheDir, "omnia_comment_files").apply { mkdirs() }
    val key = (comment.link ?: comment.id.toString()).hashCode().toUInt().toString(16)
    val extension = comment.mime?.let { MimeTypeMap.getSingleton().getExtensionFromMimeType(it) }
        ?: comment.fileName?.substringAfterLast('.', "")?.takeIf { it.isNotEmpty() && it.length <= 5 }
        ?: "bin"
    return File(dir, "${comment.id}-$key.$extension")
}

/** "0:42" */
private fun formatDuration(seconds: Int): String = "%d:%02d".format(seconds / 60, seconds % 60)

/** Downloads [comment]'s file once; null when it couldn't be. */
private suspend fun downloaded(
    context: Context,
    comment: OmniaTelegramComment,
    fileOf: suspend (Long, File) -> Result<String?>,
): File? {
    val file = commentFile(context, comment)
    if (file.exists() && file.length() > 0) return file
    return fileOf(comment.id, file)
        .onFailure { Timber.w(it, "Couldn't download a Telegram comment's file") }
        .getOrNull()
        .let { file.takeIf { it.exists() } }
}

/** Opens [file] in the phone's app for [mime]; false when there's none. */
private fun openFile(context: Context, file: File, mime: String?): Boolean {
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    val intent = Intent(Intent.ACTION_VIEW)
        .setDataAndType(uri, mime ?: "*/*")
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    return try {
        context.startActivity(intent)
        true
    } catch (e: ActivityNotFoundException) {
        false
    }
}

/**
 * Opens a comment's video or file: downloaded, then in the phone's app. [onBusy] shows a spinner meanwhile. Telegram
 * opens it when it's too big, the download fails or no app opens it.
 */
internal fun openCommentFile(
    context: Context,
    comment: OmniaTelegramComment,
    fileOf: suspend (Long, File) -> Result<String?>,
    scope: kotlinx.coroutines.CoroutineScope,
    onBusy: (Boolean) -> Unit,
    onOpenInTelegram: (String) -> Unit,
) {
    val tooBig = (comment.size ?: 0) > COMMENT_FILE_MAX_BYTES
    if (tooBig) {
        comment.link?.let(onOpenInTelegram)
        return
    }
    scope.launch {
        onBusy(true)
        val file = downloaded(context, comment, fileOf)
        onBusy(false)
        if (file == null || !openFile(context, file, comment.mime)) comment.link?.let(onOpenInTelegram)
    }
}

/** A comment's voice message: play/pause, how far it is and its length. */
@Composable
internal fun OmniaCommentVoice(
    comment: OmniaTelegramComment,
    fileOf: suspend (Long, File) -> Result<String?>,
    onOpenInTelegram: (String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val playback = LocalOmniaPlayback.current
    val playbackState by playback.state.collectAsState()
    val effectiveVolume = playbackState.audioVolume
    var player by remember(comment.id) { mutableStateOf<MediaPlayer?>(null) }
    var playing by remember(comment.id) { mutableStateOf(false) }
    var loading by remember(comment.id) { mutableStateOf(false) }
    var positionSeconds by remember(comment.id) { mutableIntStateOf(0) }
    LaunchedEffect(player, effectiveVolume) {
        player?.setVolume(effectiveVolume, effectiveVolume)
    }
    DisposableEffect(comment.id) {
        onDispose {
            player?.release()
            player = null
        }
    }
    LaunchedEffect(playing) {
        while (playing) {
            positionSeconds = (player?.currentPosition ?: 0) / 1000
            delay(250)
        }
    }
    fun toggle() {
        val current = player
        when {
            current != null && playing -> {
                current.pause()
                playing = false
            }
            current != null -> {
                current.start()
                playing = true
            }
            !loading -> scope.launch {
                loading = true
                val file = downloaded(context, comment, fileOf)
                val made = file?.let {
                    runCatching {
                        MediaPlayer().apply {
                            setDataSource(it.path)
                            setOnCompletionListener { done ->
                                playing = false
                                positionSeconds = 0
                                done.seekTo(0)
                            }
                            prepare()
                        }
                    }.onFailure { e -> Timber.w(e, "Couldn't play a Telegram voice comment") }.getOrNull()
                }
                loading = false
                if (made == null) {
                    comment.link?.let(onOpenInTelegram)
                } else {
                    player = made
                    made.setVolume(effectiveVolume, effectiveVolume)
                    made.start()
                    playing = true
                }
            }
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(CircleShape)
                .background(ElementTheme.colors.iconAccentPrimary)
                .clickable(onClick = ::toggle),
            contentAlignment = Alignment.Center,
        ) {
            if (loading) {
                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = ElementTheme.colors.iconOnSolidPrimary)
            } else {
                Icon(
                    imageVector = if (playing) CompoundIcons.PauseSolid() else CompoundIcons.PlaySolid(),
                    contentDescription = null,
                    tint = ElementTheme.colors.iconOnSolidPrimary,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
        val length = comment.duration
        Text(
            text = when {
                playing || positionSeconds > 0 -> formatDuration(positionSeconds) + (length?.let { " / " + formatDuration(it) } ?: "")
                length != null -> formatDuration(length)
                else -> stringResource(OmniaR.string.omnia_telegram_comment_voice_message)
            },
            style = ElementTheme.typography.fontBodyMdRegular,
            color = ElementTheme.colors.textSecondary,
        )
    }
}

/** A comment's file, or a video without a preview: an icon, its name or kind, its size; tapping opens it. */
@Composable
internal fun OmniaCommentFileRow(
    comment: OmniaTelegramComment,
    label: String,
    fileOf: suspend (Long, File) -> Result<String?>,
    onOpenInTelegram: (String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember(comment.id) { mutableStateOf(false) }
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .clickable { if (!busy) openCommentFile(context, comment, fileOf, scope, { busy = it }, onOpenInTelegram) }
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(CircleShape)
                .background(ElementTheme.colors.iconAccentPrimary),
            contentAlignment = Alignment.Center,
        ) {
            if (busy) {
                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = ElementTheme.colors.iconOnSolidPrimary)
            } else {
                Icon(
                    imageVector = if (comment.media == "video") CompoundIcons.VideoCallSolid() else CompoundIcons.Attachment(),
                    contentDescription = null,
                    tint = ElementTheme.colors.iconOnSolidPrimary,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
        androidx.compose.foundation.layout.Column(modifier = Modifier.widthIn(max = 200.dp)) {
            Text(
                text = comment.fileName?.takeIf { it.isNotBlank() } ?: label,
                style = ElementTheme.typography.fontBodyMdMedium,
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            )
            val details = listOfNotNull(
                comment.duration?.let(::formatDuration),
                comment.size?.takeIf { it > 0 }?.let { android.text.format.Formatter.formatShortFileSize(context, it) },
            )
            if (details.isNotEmpty()) {
                Text(
                    text = details.joinToString(" · "),
                    style = ElementTheme.typography.fontBodySmRegular,
                    color = ElementTheme.colors.textSecondary,
                )
            }
        }
    }
}

/** A play button over a video comment's preview, and its length. */
@Composable
internal fun OmniaCommentVideoOverlay(duration: Int?, busy: Boolean, modifier: Modifier = Modifier) {
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(CircleShape)
                .background(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.5f)),
            contentAlignment = Alignment.Center,
        ) {
            if (busy) {
                CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp, color = androidx.compose.ui.graphics.Color.White)
            } else {
                Icon(
                    imageVector = CompoundIcons.PlaySolid(),
                    contentDescription = null,
                    tint = androidx.compose.ui.graphics.Color.White,
                    modifier = Modifier.size(24.dp),
                )
            }
        }
        if (duration != null) {
            Text(
                text = formatDuration(duration),
                style = ElementTheme.typography.fontBodyXsMedium,
                color = androidx.compose.ui.graphics.Color.White,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(6.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.5f))
                    .padding(horizontal = 5.dp, vertical = 1.dp),
            )
        }
    }
}

/** A comment's reactions as Telegram counts them: small pills under its text. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun OmniaCommentReactions(
    reactions: List<Pair<String, Int>>,
    chosen: List<String> = emptyList(),
    // Tapping a reaction adds it as the user's, or takes the user's back.
    onToggle: ((String) -> Unit)? = null,
) {
    if (reactions.isEmpty()) return
    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        reactions.forEach { (emoji, count) ->
            val mine = emoji in chosen
            Text(
                text = "$emoji $count",
                style = ElementTheme.typography.fontBodySmMedium,
                color = if (mine) ElementTheme.colors.textActionAccent else ElementTheme.colors.textPrimary,
                modifier = Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .background(if (mine) ElementTheme.colors.iconAccentPrimary.copy(alpha = 0.16f) else ElementTheme.colors.bgSubtleSecondary)
                    .clickable(enabled = onToggle != null) { onToggle?.invoke(emoji) }
                    .padding(horizontal = 8.dp, vertical = 2.dp),
            )
        }
    }
}
