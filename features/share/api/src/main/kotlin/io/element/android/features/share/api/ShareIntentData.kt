/*
 * Copyright (c) 2026 Element Creations Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.share.api

import android.net.Uri
import android.os.Parcelable
import io.element.android.libraries.matrix.api.core.MatrixPatterns
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import kotlinx.parcelize.Parcelize

/**
 * Share intent data, mapped from the original [android.content.Intent].
 */
sealed interface ShareIntentData : Parcelable {
    // Omnia: Direct Share conversation shortcut ID ("$sessionId-$roomId"), if the user picked one in Android's share sheet.
    val shortcutId: String?

    /**
     * A list of [Uri]s to share and their mime types, with an optional [text] to be used as caption.
     */
    @Parcelize
    data class Uris(
        val text: String?,
        val uris: List<UriToShare>,
        override val shortcutId: String? = null,
    ) : ShareIntentData

    /**
     * A plain text to share.
     */
    @Parcelize
    data class PlainText(
        val content: String,
        override val shortcutId: String? = null,
    ) : ShareIntentData

    /** Omnia: parses a Direct Share shortcut ID ("$sessionId-$roomId") into its session and room, if valid. */
    fun parseDirectShareTarget(): Pair<SessionId, RoomId>? {
        val raw = shortcutId ?: return null
        val split = raw.indexOf("-!")
        if (split <= 0) return null
        val session = raw.substring(0, split)
        val room = raw.substring(split + 1)
        if (!MatrixPatterns.isUserId(session) || !MatrixPatterns.isRoomId(room)) return null
        return SessionId(session) to RoomId(room)
    }
}

/**
 * A [Uri] coming from an external share intent, with its associated [mimeType].
 */
@Parcelize
data class UriToShare(
    val uri: Uri,
    val mimeType: String,
) : Parcelable
