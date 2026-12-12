/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.messages.impl.omnia

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.features.messages.impl.timeline.model.TimelineItem
import io.element.android.libraries.designsystem.components.dialogs.ListDialog
import io.element.android.libraries.designsystem.components.list.CheckboxListItem
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.omnia.OmniaAdFilter
import io.element.android.libraries.omnia.OmniaNetwork
import io.element.android.libraries.omnia.R as OmniaR

/** Whether "Report as ad" is offered for [item]: someone else's message from another network (not a bridge bot's). */
internal fun omniaCanReportAd(item: TimelineItem.Event): Boolean =
    !item.isMine && item.eventId != null && !item.omniaDeleted &&
        OmniaNetwork.ofUser(item.senderId) != null && OmniaNetwork.isReportableAdSender(item.senderId)

/** The text "Report as ad" remembers of [event]: its text or caption. */
internal fun omniaAdTextOf(event: TimelineItem.Event): String? = event.content.omniaTranslatableText()

/**
 * Confirms reporting [event] as an ad, offering to hide messages with the same links too (all ticked: an ad's text
 * changes, its link rarely does; a channel's link to itself can be unticked).
 */
@Composable
internal fun OmniaReportAdDialog(
    event: TimelineItem.Event,
    onReport: (links: List<String>) -> Unit,
    onDismiss: () -> Unit,
) {
    val links = remember(event.eventId) { omniaAdTextOf(event)?.let(OmniaAdFilter::linksIn).orEmpty().take(MAX_LINKS) }
    OmniaReportAdDialogContent(links = links, onReport = onReport, onDismiss = onDismiss)
}

@Composable
private fun OmniaReportAdDialogContent(
    links: List<String>,
    onReport: (links: List<String>) -> Unit,
    onDismiss: () -> Unit,
) {
    val chosen = remember(links) { mutableStateListOf(*links.toTypedArray()) }
    ListDialog(
        title = stringResource(OmniaR.string.omnia_report_ad_title),
        subtitle = stringResource(OmniaR.string.omnia_report_ad_text),
        submitText = stringResource(OmniaR.string.omnia_report_ad_hide),
        onSubmit = { onReport(links.filter { it in chosen }) },
        onDismissRequest = onDismiss,
        verticalArrangement = Arrangement.spacedBy(0.dp),
    ) {
        if (links.isNotEmpty()) {
            item {
                Text(
                    text = stringResource(OmniaR.string.omnia_report_ad_links),
                    style = ElementTheme.typography.fontBodyMdMedium,
                    color = ElementTheme.colors.textPrimary,
                    modifier = Modifier.padding(vertical = 8.dp),
                )
            }
            links.forEach { link ->
                item(key = link) {
                    CheckboxListItem(
                        headline = link,
                        checked = link in chosen,
                        onChange = { checked -> if (checked) chosen.add(link) else chosen.remove(link) },
                        compactLayout = true,
                    )
                }
            }
        }
    }
}

private const val MAX_LINKS = 5

@PreviewsDayNight
@Composable
internal fun OmniaReportAdDialogPreview() = ElementPreview {
    OmniaReportAdDialogContent(links = listOf("t.me/coolvpnbot", "coolvpn.example"), onReport = {}, onDismiss = {})
}
