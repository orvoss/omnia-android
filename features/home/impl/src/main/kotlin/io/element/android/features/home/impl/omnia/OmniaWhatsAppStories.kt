/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.home.impl.omnia

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.element.android.features.home.impl.datasource.RoomListDataSource
import io.element.android.features.home.impl.model.RoomListRoomSummary
import io.element.android.libraries.core.coroutine.CoroutineDispatchers
import io.element.android.libraries.di.annotations.ApplicationContext
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.media.MediaFile
import io.element.android.libraries.matrix.api.media.MediaSource
import io.element.android.libraries.matrix.api.timeline.item.event.EventTimelineItem
import io.element.android.libraries.matrix.api.timeline.item.event.ImageMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.MessageContent
import io.element.android.libraries.matrix.api.timeline.item.event.ProfileDetails
import io.element.android.libraries.matrix.api.timeline.item.event.TextMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.VideoMessageType
import io.element.android.libraries.omnia.OmniaNetwork
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import timber.log.Timber

/**
 * Omnia: WhatsApp statuses as Stories, like WhatsApp's own: circles above the chat list (only in the WhatsApp space,
 * `OmniaRoomListFilter.selected == WhatsApp`) and a full-screen viewer ([OmniaStoryViewer]). The bridge puts every
 * status into one room, "WhatsApp Status Broadcast" ([isOmniaWhatsAppStatusRoom]), which the chat list then leaves out.
 * A status is that room's message from its poster in the last 24 hours. Which ones were seen is kept on this phone.
 */
sealed interface OmniaStoryContent {
    data class Image(val source: MediaSource, val mimeType: String?, val filename: String) : OmniaStoryContent
    data class Video(val source: MediaSource, val mimeType: String?, val filename: String, val thumbnail: MediaSource?, val durationMs: Long?) :
        OmniaStoryContent

    data class Text(val text: String) : OmniaStoryContent
}

data class OmniaStory(
    val eventId: EventId,
    val timestamp: Long,
    val content: OmniaStoryContent,
    val caption: String?,
    val seen: Boolean,
)

/** One person's statuses, oldest first. [isOwn]: the user's own ("My status"). */
data class OmniaStoryPerson(
    val userId: UserId,
    val name: String,
    val avatarUrl: String?,
    val isOwn: Boolean,
    val stories: ImmutableList<OmniaStory>,
) {
    val allSeen get() = stories.all { it.seen }
    val latest get() = stories.maxOf { it.timestamp }

    /** Where the viewer starts: the first one not seen, else the first. */
    val firstUnseen get() = stories.indexOfFirst { !it.seen }.takeIf { it >= 0 } ?: 0
}

data class OmniaStoriesState(
    val people: ImmutableList<OmniaStoryPerson>,
    /** The person whose statuses the viewer shows, by index in [people]. */
    val viewing: Int?,
    /** The status chat, opened from the viewer's menu. */
    val statusRoom: RoomListRoomSummary?,
    /** Downloads a video status to play; the caller closes the file. */
    val downloadVideo: suspend (OmniaStoryContent.Video) -> MediaFile?,
    val eventSink: (OmniaStoriesEvent) -> Unit,
) {
    companion object {
        val None = OmniaStoriesState(persistentListOf(), null, null, { null }, {})
    }
}

sealed interface OmniaStoriesEvent {
    data class Open(val personIndex: Int) : OmniaStoriesEvent
    data object Close : OmniaStoriesEvent
    data class Seen(val eventId: EventId) : OmniaStoriesEvent
}

/** The name the WhatsApp bridge gives its status room (mautrix-whatsapp's `StatusBroadcastName`). */
const val OMNIA_WHATSAPP_STATUS_ROOM_NAME = "WhatsApp Status Broadcast"

/** Whether this chat is the WhatsApp bridge's status room, which omnia shows as Stories instead. */
fun RoomListRoomSummary.isOmniaWhatsAppStatusRoom(): Boolean =
    network == OmniaNetwork.WhatsApp && omniaFolder == null && mergedRoomIds.isEmpty() && name == OMNIA_WHATSAPP_STATUS_ROOM_NAME

@Inject
class OmniaStoriesPresenter(
    private val client: MatrixClient,
    private val roomListDataSource: RoomListDataSource,
    private val omniaFilter: OmniaRoomListFilter,
    private val seenStore: OmniaSeenStories,
    private val dispatchers: CoroutineDispatchers,
) {
    @Composable
    fun present(): OmniaStoriesState {
        val network by omniaFilter.selected.collectAsState()
        val view by omniaFilter.view.collectAsState()
        val openFolder by omniaFilter.openFolder.collectAsState()
        val active = network == OmniaNetwork.WhatsApp && view == OmniaView.Inbox && openFolder == null
        val summaries by roomListDataSource.omnia.allRoomSummaries.collectAsState()
        val statusRoom = remember(summaries) { summaries.firstOrNull { it.isOmniaWhatsAppStatusRoom() } }
        var loaded by remember { mutableStateOf<List<OmniaStoryPerson>>(emptyList()) }
        var seen by remember { mutableStateOf(seenStore.read()) }
        var viewing by remember { mutableStateOf<Int?>(null) }
        // Snapshot the people's order while the viewer is open so marking a person's last unseen status as seen
        // doesn't re-sort them to the end mid-viewing and jump to a different contact.
        var viewingOrder by remember { mutableStateOf<List<UserId>?>(null) }
        // Read again when a new status comes in (the room's latest message changes).
        LaunchedEffect(active, statusRoom?.roomId, statusRoom?.latestEventTimestamp) {
            if (!active) {
                viewing = null
                viewingOrder = null
                return@LaunchedEffect
            }
            val roomId = statusRoom?.roomId ?: return@LaunchedEffect
            loaded = withContext(dispatchers.computation) { load(roomId) } ?: loaded
        }
        if (!active) return OmniaStoriesState.None
        // Seen ones go to the end (WhatsApp's "Viewed updates"), the newest first within each part; the user's own first.
        val people = remember(loaded, seen, viewingOrder) {
            val withSeen = loaded.map { person ->
                person.copy(stories = person.stories.map { it.copy(seen = it.eventId.value in seen) }.toImmutableList())
            }
            val order = viewingOrder
            if (order != null) {
                val rank = order.withIndex().associate { (i, id) -> id to i }
                withSeen.sortedWith(compareBy<OmniaStoryPerson> { rank[it.userId] ?: Int.MAX_VALUE }.thenByDescending { it.latest })
            } else {
                withSeen.sortedWith(compareBy<OmniaStoryPerson>({ !it.isOwn }, { it.allSeen }).thenByDescending { it.latest })
            }.toImmutableList()
        }
        val downloadVideo = remember<suspend (OmniaStoryContent.Video) -> MediaFile?> {
            { video ->
                client.matrixMediaLoader.downloadMediaFile(video.source, video.mimeType, video.filename)
                    .onFailure { Timber.w(it, "Could not download a WhatsApp status video") }
                    .getOrNull()
            }
        }
        return OmniaStoriesState(
            people = people,
            viewing = viewing?.takeIf { it in people.indices },
            statusRoom = statusRoom,
            downloadVideo = downloadVideo,
        ) { event ->
            when (event) {
                is OmniaStoriesEvent.Open -> {
                    viewingOrder = people.map { it.userId }
                    viewing = event.personIndex
                }
                OmniaStoriesEvent.Close -> {
                    viewing = null
                    viewingOrder = null
                }
                is OmniaStoriesEvent.Seen -> if (event.eventId.value !in seen) {
                    seen = seenStore.add(event.eventId.value)
                }
            }
        }
    }

    /** The last 24 hours' statuses in [roomId], by person; null if the room can't be read. */
    private suspend fun load(roomId: RoomId): List<OmniaStoryPerson>? {
        val room = client.getJoinedRoom(roomId) ?: return null
        return try {
            room.use {
                val timeline = room.liveTimeline
                val since = System.currentTimeMillis() - STORY_LIFETIME_MS
                val paged = timeline.omniaPageBack(MAX_PAGES) { events ->
                    events.minOfOrNull { it.timestamp }.let { oldest -> oldest == null || oldest >= since }
                } ?: return@use null
                storiesFrom(paged.events, since, client.sessionId)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Timber.w(e, "Could not read the WhatsApp statuses")
            null
        }
    }

    companion object {
        const val STORY_LIFETIME_MS = 24 * 60 * 60 * 1000L
        private const val MAX_PAGES = 20

        /** The statuses among [events] since [since], grouped by poster (bridge bots' notices left out). */
        internal fun storiesFrom(events: List<EventTimelineItem>, since: Long, ownUserId: UserId): List<OmniaStoryPerson> {
            return events
                .filter { it.timestamp >= since && it.eventId != null && !OmniaNetwork.isBridgeBot(it.sender) }
                .mapNotNull { event -> storyOf(event)?.let { event to it } }
                .groupBy { (event, _) -> event.sender }
                .map { (sender, list) ->
                    val latest = list.maxBy { it.first.timestamp }.first
                    val profile = latest.senderProfile as? ProfileDetails.Ready
                    OmniaStoryPerson(
                        userId = sender,
                        name = profile?.displayName ?: sender.value.removePrefix("@").substringBefore(':'),
                        avatarUrl = profile?.avatarUrl,
                        isOwn = sender == ownUserId || latest.isOwn,
                        stories = list.map { it.second }.sortedBy { it.timestamp }.toImmutableList(),
                    )
                }
        }

        private fun storyOf(event: EventTimelineItem): OmniaStory? {
            val message = event.content as? MessageContent ?: return null
            val content = when (val type = message.type) {
                is ImageMessageType -> OmniaStoryContent.Image(type.source, type.info?.mimetype, type.filename)
                is VideoMessageType -> OmniaStoryContent.Video(
                    source = type.source,
                    mimeType = type.info?.mimetype,
                    filename = type.filename,
                    thumbnail = type.info?.thumbnailSource,
                    durationMs = type.info?.duration?.inWholeMilliseconds,
                )
                is TextMessageType -> OmniaStoryContent.Text(type.body).takeIf { type.body.isNotBlank() } ?: return null
                else -> return null
            }
            val caption = when (val type = message.type) {
                is ImageMessageType -> type.caption
                is VideoMessageType -> type.caption
                else -> null
            }?.takeIf { it.isNotBlank() }
            return OmniaStory(event.eventId ?: return null, event.timestamp, content, caption, seen = false)
        }
    }
}

/** The statuses seen on this phone (event ids). */
interface OmniaSeenStories {
    fun read(): Set<String>

    /** Marks [eventId] seen; gives every one seen now. */
    fun add(eventId: String): Set<String>

    /** In memory (tests, previews). */
    class InMemory : OmniaSeenStories {
        private val seen = mutableSetOf<String>()
        override fun read(): Set<String> = seen.toSet()
        override fun add(eventId: String): Set<String> = seen.apply { add(eventId) }.toSet()
    }
}

/** Kept in SharedPreferences `omnia_stories`, each for two days (a status lasts one). */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class SharedPrefsOmniaSeenStories(
    @ApplicationContext private val context: Context,
) : OmniaSeenStories {
    private val prefs by lazy { context.getSharedPreferences("omnia_stories", Context.MODE_PRIVATE) }

    override fun read(): Set<String> = entries().keys

    override fun add(eventId: String): Set<String> {
        val now = System.currentTimeMillis()
        val kept = entries().filterValues { now - it < KEEP_MS } + (eventId to now)
        prefs.edit().putStringSet(KEY, kept.map { (id, at) -> "$at|$id" }.toSet()).apply()
        return kept.keys
    }

    private fun entries(): Map<String, Long> = prefs.getStringSet(KEY, emptySet()).orEmpty().mapNotNull { entry ->
        val at = entry.substringBefore('|').toLongOrNull() ?: return@mapNotNull null
        entry.substringAfter('|') to at
    }.toMap()

    private companion object {
        const val KEY = "seen"
        const val KEEP_MS = 2 * 24 * 60 * 60 * 1000L
    }
}
