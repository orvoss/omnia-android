/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.libraries.designsystem.components.dialogs.ListDialog
import io.element.android.libraries.designsystem.components.list.ListItemContent
import io.element.android.libraries.designsystem.components.list.SwitchListItem
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.theme.components.ButtonSize
import io.element.android.libraries.designsystem.theme.components.ListItem
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.designsystem.theme.components.TextButton

/**
 * Settings' "Ad blocking": whether posts marked as ads are hidden, the ads hidden lately (to say one isn't an ad), and
 * the ads the user reported (newest first; removing one shows messages like it again).
 */
@Composable
fun OmniaAdBlockingDialog(
    settings: OmniaAdSettings,
    recentlyHidden: List<OmniaHiddenAd>,
    onSetHideMarked: (Boolean) -> Unit,
    onNotAnAd: (OmniaHiddenAd) -> Unit,
    onRemoveReported: (OmniaReportedAd) -> Unit,
    onDismiss: () -> Unit,
) {
    ListDialog(
        title = stringResource(R.string.omnia_ad_blocking_title),
        submitText = stringResource(R.string.omnia_reported_ads_done),
        onSubmit = onDismiss,
        onDismissRequest = onDismiss,
        verticalArrangement = Arrangement.spacedBy(0.dp),
    ) {
        item {
            SwitchListItem(
                headline = stringResource(R.string.omnia_ad_blocking_marked),
                supportingText = stringResource(R.string.omnia_ad_blocking_marked_hint),
                value = settings.hideMarked,
                onChange = onSetHideMarked,
            )
        }
        header(R.string.omnia_ad_blocking_recent)
        if (recentlyHidden.isEmpty()) {
            note(R.string.omnia_ad_blocking_recent_empty)
        }
        recentlyHidden.forEach { ad ->
            item(key = "hidden:${ad.eventId}") {
                AdRow(
                    text = ad.text.ifEmpty { stringResource(R.string.omnia_reported_ads_no_text) },
                    detail = "${ad.sender} · ${reasonText(ad.reason)}",
                    action = stringResource(R.string.omnia_ad_blocking_not_an_ad),
                    onAction = { onNotAnAd(ad) },
                )
            }
        }
        header(R.string.omnia_reported_ads_title)
        if (settings.reported.isEmpty()) {
            note(R.string.omnia_reported_ads_empty)
        }
        settings.reported.reversed().forEach { ad ->
            item(key = "reported:${ad.reportedAt}:${ad.eventId}") {
                AdRow(
                    text = ad.text.ifEmpty { stringResource(R.string.omnia_reported_ads_no_text) },
                    detail = ad.links.takeIf { it.isNotEmpty() }?.let { stringResource(R.string.omnia_reported_ads_links, it.joinToString(", ")) },
                    action = stringResource(R.string.omnia_reported_ads_remove),
                    onAction = { onRemoveReported(ad) },
                )
            }
        }
    }
}

private fun LazyListScope.header(text: Int) = item {
    Text(
        text = stringResource(text),
        style = ElementTheme.typography.fontBodyMdMedium,
        color = ElementTheme.colors.textPrimary,
        modifier = Modifier.padding(top = 16.dp, bottom = 4.dp),
    )
}

private fun LazyListScope.note(text: Int) = item {
    Text(
        text = stringResource(text),
        style = ElementTheme.typography.fontBodySmRegular,
        color = ElementTheme.colors.textSecondary,
    )
}

@Composable
private fun AdRow(text: String, detail: String?, action: String, onAction: () -> Unit) {
    ListItem(
        content = { Text(text = text, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        supportingContent = detail?.let {
            @Composable {
                Text(text = it, style = ElementTheme.typography.fontBodySmRegular, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        },
        trailingContent = ListItemContent.Custom {
            TextButton(text = action, size = ButtonSize.Small, onClick = onAction)
        },
    )
}

@Composable
private fun reasonText(reason: OmniaAdReason): String = when (reason) {
    is OmniaAdReason.Marked -> stringResource(R.string.omnia_ad_reason_marked, reason.marker)
    OmniaAdReason.Reported -> stringResource(R.string.omnia_ad_reason_reported)
    OmniaAdReason.LikeReported -> stringResource(R.string.omnia_ad_reason_like_reported)
    is OmniaAdReason.ReportedLink -> stringResource(R.string.omnia_ad_reason_link, reason.link)
}

@PreviewsDayNight
@Composable
internal fun OmniaAdBlockingDialogPreview() = ElementPreview {
    OmniaAdBlockingDialog(
        settings = OmniaAdSettings(
            reported = listOf(
                OmniaReportedAd("best vpn 50 off today only t me coolvpnbot", listOf("t.me/coolvpnbot"), "\$a", 1L),
                OmniaReportedAd("", emptyList(), "\$b", 2L),
            ),
        ),
        recentlyHidden = listOf(
            OmniaHiddenAd(
                "\$c",
                "Tech News",
                "Курс по нейросетям со скидкой 50%. Реклама. ООО «Ромашка», ИНН 7700000000",
                OmniaAdReason.Marked("реклама + инн"),
                3L
            ),
        ),
        onSetHideMarked = {},
        onNotAnAd = {},
        onRemoveReported = {},
        onDismiss = {},
    )
}
