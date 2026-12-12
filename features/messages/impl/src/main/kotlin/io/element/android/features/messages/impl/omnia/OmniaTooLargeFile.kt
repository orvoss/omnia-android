/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.messages.impl.omnia

import io.element.android.features.messages.impl.timeline.model.TimelineItem
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemNoticeContent
import io.element.android.libraries.omnia.OmniaNetwork

/**
 * The Telegram bridge's notices left where a file it couldn't bring over was: "Too large file <name> (<size> MiB)" (bigger
 * than the server allowed then), "Failed to transfer media. Check Telegram app." and "Unsupported media message. Check
 * Telegram app.". The bridge doesn't fetch old messages again, so tapping the notice opens the message in Telegram's app
 * instead (its link from omnia's server, [io.element.android.libraries.omnia.OmniaTelegramReactions.linkFor]).
 */
fun isOmniaTooLargeFileNotice(event: TimelineItem.Event): Boolean {
    val content = event.content as? TimelineItemNoticeContent ?: return false
    val body = content.body
    return (body.startsWith("Too large file ") || body.endsWith("Check Telegram app.")) &&
        OmniaNetwork.ofUser(event.senderId) == OmniaNetwork.Telegram
}
