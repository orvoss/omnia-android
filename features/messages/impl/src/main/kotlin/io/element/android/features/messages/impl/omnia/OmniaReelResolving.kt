/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.messages.impl.omnia

import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import io.element.android.features.messages.impl.timeline.model.TimelineItem
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemImageContent
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.omnia.OmniaBridgeLogins
import io.element.android.libraries.omnia.OmniaNetwork
import io.element.android.libraries.omnia.isInstagramReel
import io.element.android.libraries.omnia.reelUrlIn
import io.element.android.libraries.omnia.unresolvedMediaIn
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.util.Collections

// Omnia: reels in the chat play as videos, in the app's own video player. The Instagram and Messenger bridges (both
// mautrix-meta) send a reel they didn't fetch (every backfilled one) as its thumbnail captioned with its link, marked
// `com.beeper.unresolved_media`. When one is shown, or tapped after a failure, omnia asks the bridge (through omnia-server's
// `provision` service) to fetch it with its logged-in account; the bridge then edits the message into the reel's video.
// Instagram doesn't give reels to anyone not logged in, so a reel the bridge can't fetch (a bare link) isn't played.

/** The chat screen's reels being fetched. */
data class OmniaReelsState(
    /** Reels the bridge is fetching: their thumbnail shows a spinner. */
    val resolving: Set<EventId>,
    /** Reels whose fetch ended without the bridge's edit (a fetched one is a video by then, so this only matters while it's an image). */
    val failed: Set<EventId>,
    /** Called when a message is shown; asks the bridge for its reel's video, once. */
    val onShown: (TimelineItem.Event) -> Unit,
    /** Asks the bridge for [TimelineItem.Event]'s reel again; false when the bridge can't fetch it (no unresolved media). */
    val fetch: (TimelineItem.Event) -> Boolean,
) {
    fun isResolving(event: TimelineItem.Event) = event.eventId in resolving
}

val LocalOmniaReels = compositionLocalOf<OmniaReelsState?> { null }

/** Reels asked for in this run of the app (successfully or not), so they're asked once without a tap. */
private val askedReels: MutableSet<EventId> = Collections.synchronizedSet(HashSet())

/** How long a fetched reel's spinner waits for the bridge's edit to come down sync. */
private const val EDIT_WAIT_MS = 30_000L

/** The bridge that sent [event]'s reel: the sender's network, else the link's (your own messages). */
internal fun omniaReelBridgeOf(event: TimelineItem.Event, reelUrl: String): String {
    return when (OmniaNetwork.ofUser(event.senderId)) {
        OmniaNetwork.Instagram -> OmniaNetwork.Instagram.bridge
        OmniaNetwork.Meta -> OmniaNetwork.Meta.bridge
        else -> if (isInstagramReel(reelUrl)) OmniaNetwork.Instagram.bridge else OmniaNetwork.Meta.bridge
    }
}

@Composable
internal fun rememberOmniaReels(bridgeLogins: OmniaBridgeLogins): OmniaReelsState {
    val scope = rememberCoroutineScope()
    val resolving = remember { mutableStateOf(emptySet<EventId>()) }
    val failed = remember { mutableStateOf(emptySet<EventId>()) }
    return remember(bridgeLogins) {
        fun startResolve(event: TimelineItem.Event, eventId: EventId, reelUrl: String, unresolved: String) {
            if (eventId in resolving.value) return
            askedReels.add(eventId)
            resolving.value += eventId
            failed.value -= eventId
            scope.launch {
                val result = bridgeLogins.resolveMedia(omniaReelBridgeOf(event, reelUrl), eventId.value, unresolved)
                result.onFailure { Timber.w(it, "Couldn't fetch the reel of $eventId") }
                // The bridge answers once it has sent its edit; give it time to come down sync.
                if (result.isSuccess) delay(EDIT_WAIT_MS)
                resolving.value -= eventId
                failed.value += eventId
            }
        }
        fun ask(event: TimelineItem.Event): Boolean {
            val eventId = event.eventId ?: return false
            val reelUrl = reelUrlIn((event.content as? TimelineItemImageContent)?.caption) ?: return false
            // Already fetched: the bridge's edit replaced the content, so the image isn't shown any more.
            val unresolved = unresolvedMediaIn(event.debugInfo.originalJson) ?: return false
            startResolve(event, eventId, reelUrl, unresolved)
            return true
        }
        OmniaReelsState(
            resolving = emptySet(),
            failed = emptySet(),
            onShown = { event ->
                val eventId = event.eventId
                val reelUrl = reelUrlIn((event.content as? TimelineItemImageContent)?.caption)
                if (eventId != null && reelUrl != null && eventId !in askedReels && eventId !in resolving.value) {
                    // Check event debugInfo off the main thread so rendering a chat full of reels doesn't stall Compose.
                    scope.launch {
                        val unresolved = withContext(Dispatchers.Default) {
                            unresolvedMediaIn(event.debugInfo.originalJson)
                        }
                        if (unresolved != null && eventId !in askedReels) {
                            startResolve(event, eventId, reelUrl, unresolved)
                        } else {
                            askedReels.add(eventId)
                        }
                    }
                }
            },
            fetch = { event -> ask(event) },
        )
    }.copy(resolving = resolving.value, failed = failed.value)
}
