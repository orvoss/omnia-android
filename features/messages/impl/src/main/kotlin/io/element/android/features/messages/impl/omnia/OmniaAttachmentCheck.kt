/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.messages.impl.omnia

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import io.element.android.features.messages.impl.attachments.Attachment
import io.element.android.features.messages.impl.attachments.preview.isImageAttachment
import io.element.android.libraries.core.mimetype.MimeTypes
import io.element.android.libraries.core.mimetype.MimeTypes.isMimeTypeAudio
import io.element.android.libraries.core.mimetype.MimeTypes.isMimeTypeVideo
import io.element.android.libraries.designsystem.components.dialogs.ErrorDialog
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.room.JoinedRoom
import io.element.android.libraries.matrix.api.timeline.Timeline
import io.element.android.libraries.matrix.api.timeline.item.event.EventOrTransactionId
import io.element.android.libraries.omnia.OmniaChatFeaturesProvider
import io.element.android.libraries.omnia.OmniaFileProblem
import io.element.android.libraries.omnia.asMergedTimeline
import io.element.android.libraries.ui.utils.formatter.rememberFileSizeFormatter
import io.element.android.libraries.omnia.R as OmniaR

/**
 * Omnia: why the chat's network won't take one of [attachments] (from its bridge's `com.beeper.room_features`), or
 * null. In a merged chat that's the Send via room's network, or the replied message's room for a reply.
 */
internal suspend fun omniaFileProblemOf(
    attachments: List<Attachment>,
    room: JoinedRoom,
    timelineMode: Timeline.Mode,
    inReplyToEventId: EventId?,
    features: OmniaChatFeaturesProvider,
): OmniaFileProblem? {
    features.refresh()
    val chatFeatures = features.featuresOf(omniaSendRoomId(room, timelineMode, inReplyToEventId)) ?: return null
    return attachments.firstNotNullOfOrNull { attachment ->
        when (attachment) {
            is Attachment.Media -> {
                val info = attachment.localMedia.info
                val mimeType = info.mimeType
                when {
                    info.isImageAttachment() -> {
                        // An image sent as a photo is recompressed (to JPEG), so its size and original type don't count.
                        if (attachment.sendAsFile) {
                            chatFeatures.fileProblem("m.image", mimeType, info.fileSize)
                        } else {
                            chatFeatures.fileProblem("m.image", mimeType, null)
                                ?.takeIf { chatFeatures.fileProblem("m.image", MimeTypes.Jpeg, null) != null }
                        }
                    }
                    // Videos are recompressed to fit, so only their type is checked.
                    mimeType.isMimeTypeVideo() -> chatFeatures.fileProblem("m.video", mimeType, null)
                    mimeType.isMimeTypeAudio() -> chatFeatures.fileProblem("m.audio", mimeType, info.fileSize)
                    else -> chatFeatures.fileProblem("m.file", mimeType, info.fileSize)
                }
            }
        }
    }
}

private fun omniaSendRoomId(room: JoinedRoom, timelineMode: Timeline.Mode, inReplyToEventId: EventId?): RoomId {
    if (timelineMode != Timeline.Mode.Live) return room.roomId
    val merged = room.liveTimeline.asMergedTimeline() ?: return room.roomId
    return inReplyToEventId?.let { merged.roomOf(EventOrTransactionId.Event(it)) } ?: merged.sendRoomId.value
}

/** Omnia: says the network won't take the file; dismissing it closes the attachment screen. */
@Composable
internal fun OmniaFileProblemDialog(problem: OmniaFileProblem, onDismiss: () -> Unit) {
    val content = when (problem) {
        OmniaFileProblem.UnsupportedType -> stringResource(OmniaR.string.omnia_file_type_unsupported)
        is OmniaFileProblem.TooLarge -> stringResource(OmniaR.string.omnia_file_too_large, rememberFileSizeFormatter().format(problem.maxSize, true))
    }
    ErrorDialog(
        title = stringResource(OmniaR.string.omnia_file_not_sendable),
        content = content,
        onSubmit = onDismiss,
    )
}
