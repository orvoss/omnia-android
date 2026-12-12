/*
 * Copyright (c) 2026 Element Creations Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.share.impl

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import io.element.android.features.share.api.OnSharedData
import io.element.android.features.share.api.ShareIntentData
import io.element.android.libraries.core.bool.orFalse
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.room.JoinedRoom
import io.element.android.libraries.mediaupload.api.MediaOptimizationConfigProviderFactory
import io.element.android.libraries.mediaupload.api.MediaSenderRoomFactory
import io.element.android.libraries.omnia.OmniaTranslations
import io.element.android.libraries.omnia.omniaTranslatingRoom
import io.element.android.services.appnavstate.api.ActiveRoomsHolder
import kotlin.coroutines.cancellation.CancellationException

@ContributesBinding(AppScope::class)
class DefaultShareDataSender(
    private val mediaSenderRoomFactory: MediaSenderRoomFactory,
    private val mediaOptimizationConfigProviderFactory: MediaOptimizationConfigProviderFactory,
    private val activeRoomsHolder: ActiveRoomsHolder,
    private val onSharedData: OnSharedData,
    // Omnia: apply outgoing translation and split media captions into separate messages so bridges don't drop them.
    private val omniaTranslations: OmniaTranslations = OmniaTranslations.None,
) : ShareDataSender {
    override suspend fun send(
        client: MatrixClient,
        shareIntentData: ShareIntentData,
        roomIds: List<RoomId>,
    ): Result<Unit> = runCatchingExceptions {
        val result = when (shareIntentData) {
            is ShareIntentData.PlainText -> {
                roomIds
                    .map { roomId ->
                        client.withJoinedRoom(roomId) { room ->
                            omniaTranslatingRoom(room, omniaTranslations).liveTimeline.sendMessage(
                                body = shareIntentData.content,
                                htmlBody = null,
                                intentionalMentions = emptyList(),
                            ).isSuccess
                        }.orFalse()
                    }
                    .all { it }
            }
            is ShareIntentData.Uris -> {
                val filesToShare = shareIntentData.uris
                if (filesToShare.isEmpty()) {
                    false
                } else {
                    // The media optimization config is the same for all the files and all the rooms
                    val mediaOptimizationConfig = mediaOptimizationConfigProviderFactory.create(client).get()
                    roomIds
                        .map { roomId ->
                            client.withJoinedRoom(roomId) { room ->
                                val wrappedRoom = omniaTranslatingRoom(room, omniaTranslations)
                                val mediaSender = mediaSenderRoomFactory.create(client = client, room = wrappedRoom)
                                filesToShare
                                    .mapIndexed { index, fileToShare ->
                                        // Omnia: send the caption only once (on the last file) so multi-file shares don't duplicate it.
                                        val caption = shareIntentData.text.takeIf { index == filesToShare.lastIndex }
                                        val result = mediaSender.sendMedia(
                                            caption = caption,
                                            uri = fileToShare.uri,
                                            mimeType = fileToShare.mimeType,
                                            mediaOptimizationConfig = mediaOptimizationConfig,
                                        )
                                        // If the coroutine was cancelled, rethrow so finally cleans up an owned room.
                                        val cancellationException = result.exceptionOrNull() as? CancellationException
                                        if (cancellationException != null) {
                                            throw cancellationException
                                        }
                                        result.isSuccess
                                    }
                                    .all { isSuccess -> isSuccess }
                            }.orFalse()
                        }
                        .all { it }
                }
            }
        }

        // Handle post-processing of shared data
        onSharedData(shareIntentData)

        if (!result) {
            error("Failed to handle incoming share intent")
        }
    }

    // Omnia: track ownership of non-active JoinedRoom handles so PlainText never leaks and Uris never double-destroys.
    private suspend inline fun <T> MatrixClient.withJoinedRoom(
        roomId: RoomId,
        block: (JoinedRoom) -> T,
    ): T? {
        val activeRoom = activeRoomsHolder.getActiveRoomMatching(sessionId, roomId)
            ?: activeRoomsHolder.getActiveRoom(sessionId)?.takeIf { it.roomId == roomId }
        val ownedRoom = activeRoom == null
        val room = activeRoom ?: getJoinedRoom(roomId) ?: return null
        return try {
            block(room)
        } finally {
            if (ownedRoom) room.destroy()
        }
    }
}
