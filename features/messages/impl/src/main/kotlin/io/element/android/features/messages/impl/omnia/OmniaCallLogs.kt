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
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.tooling.preview.PreviewParameterProvider
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.features.messages.impl.timeline.model.TimelineItem
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemNoticeContent
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.omnia.OmniaCallLog
import io.element.android.libraries.omnia.OmniaMetaChats
import io.element.android.libraries.omnia.OmniaNetwork
import io.element.android.libraries.omnia.R
import timber.log.Timber

/** The Messenger or Instagram call in [event], or null. */
fun omniaCallLogOf(event: TimelineItem.Event): OmniaCallLog? = (event.content as? TimelineItemNoticeContent)?.omniaCall

/**
 * The call card button's label: "Call again" on a call the user made themselves ([isMine]), "Call back" on one they received
 * (answered or [missed]).
 */
@StringRes
fun omniaCallActionLabelRes(isMine: Boolean, missed: Boolean): Int = when {
    isMine -> R.string.omnia_call_again
    else -> R.string.omnia_call_back
}

/**
 * A Messenger or Instagram call, drawn like Messenger's card: the call's icon, its title ("Missed audio call") and
 * subtitle ("46 secs"), and a Call back button ("Call again" on the user's own calls, [isMine]). Tapping the message
 * (`MessagesView`) opens the chat in Meta's app, where the call can be made: omnia can't place Meta's calls.
 */
@Composable
fun OmniaCallLogView(call: OmniaCallLog, modifier: Modifier = Modifier, isMine: Boolean = false) {
    val icon = when {
        call.video && call.missed -> CompoundIcons.VideoCallMissedSolid()
        call.video -> CompoundIcons.VideoCallSolid()
        call.missed -> CompoundIcons.VoiceCallMissedSolid()
        else -> CompoundIcons.VoiceCallSolid()
    }
    val shade = ElementTheme.colors.textPrimary.copy(alpha = 0.12f)
    Column(
        modifier = modifier
            .widthIn(min = 220.dp)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier.size(40.dp).clip(CircleShape).background(shade),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = if (call.missed) ElementTheme.colors.iconCriticalPrimary else ElementTheme.colors.iconPrimary,
                    modifier = Modifier.size(22.dp),
                )
            }
            Column(modifier = Modifier.padding(start = 12.dp)) {
                Text(
                    text = call.title,
                    style = ElementTheme.typography.fontBodyLgMedium,
                    color = ElementTheme.colors.textPrimary,
                )
                if (call.subtitle.isNotBlank()) {
                    Text(
                        text = call.subtitle,
                        style = ElementTheme.typography.fontBodySmRegular,
                        color = ElementTheme.colors.textSecondary,
                    )
                }
            }
        }
        if (!call.ongoing) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(shade)
                    .padding(vertical = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(omniaCallActionLabelRes(isMine = isMine, missed = call.missed)),
                    style = ElementTheme.typography.fontBodyMdMedium,
                    color = ElementTheme.colors.textPrimary,
                )
            }
        }
    }
}

/**
 * Opens a Messenger or Instagram chat in Meta's app to call from there: [messengerLink] (a DM's `m.me` link,
 * [OmniaMetaChats.messengerLinkOf]) when there is one, else the [network]'s app.
 */
internal fun openMetaChat(context: Context, network: OmniaNetwork?, messengerLink: String?) {
    val intent = if (messengerLink != null) {
        Intent(Intent.ACTION_VIEW, messengerLink.toUri())
    } else {
        val packageName = if (network == OmniaNetwork.Instagram) OmniaMetaChats.INSTAGRAM_PACKAGE else OmniaMetaChats.MESSENGER_PACKAGE
        context.packageManager.getLaunchIntentForPackage(packageName)
    }
    if (intent == null) {
        Timber.w("Meta's app isn't installed")
        return
    }
    try {
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (e: ActivityNotFoundException) {
        Timber.w(e, "No app opens Messenger links")
    }
}

internal class OmniaCallLogProvider : PreviewParameterProvider<OmniaCallLog> {
    override val values = sequenceOf(
        OmniaCallLog(video = false, missed = false, group = false, ongoing = false, title = "Audio call", subtitle = "46 secs"),
        OmniaCallLog(video = false, missed = true, group = false, ongoing = false, title = "Missed audio call", subtitle = "17:11"),
        OmniaCallLog(video = true, missed = false, group = true, ongoing = true, title = "Ongoing group video call", subtitle = ""),
    )
}

@PreviewsDayNight
@Composable
internal fun OmniaCallLogViewPreview(@PreviewParameter(OmniaCallLogProvider::class) call: OmniaCallLog) = ElementPreview {
    OmniaCallLogView(call)
}
