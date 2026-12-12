/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.search.MessageSearch
import io.element.android.libraries.matrix.api.search.MessageSearchPaginationState
import io.element.android.libraries.matrix.api.search.MessageSearchResult
import io.element.android.libraries.matrix.api.timeline.item.event.EmoteMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.MessageContent
import io.element.android.libraries.matrix.api.timeline.item.event.MessageType
import io.element.android.libraries.matrix.api.timeline.item.event.MessageTypeWithAttachment
import io.element.android.libraries.matrix.api.timeline.item.event.NoticeMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.ProfileDetails
import io.element.android.libraries.matrix.api.timeline.item.event.TextMessageType
import io.element.android.libraries.sessionstorage.api.SessionStore
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import timber.log.Timber
import java.net.URLEncoder

/** One page of the server's search results, and where the next one starts (null: the last page). */
data class OmniaServerSearchPage(val results: List<MessageSearchResult>, val nextBatch: String?)

/**
 * Omnia: message search on omnia's server (Synapse's `/search`). It covers every unencrypted chat's whole history,
 * including what this phone never loaded; the SDK's index on the phone covers what it has seen, encrypted chats too.
 */
interface OmniaServerSearch {
    suspend fun search(query: String, roomId: RoomId?, nextBatch: String?): OmniaServerSearchPage?

    object None : OmniaServerSearch {
        override suspend fun search(query: String, roomId: RoomId?, nextBatch: String?): OmniaServerSearchPage? = null
    }
}

@SingleIn(SessionScope::class)
@ContributesBinding(SessionScope::class)
class SynapseOmniaServerSearch(
    private val client: MatrixClient,
    private val sessionStore: SessionStore,
) : OmniaServerSearch {
    override suspend fun search(query: String, roomId: RoomId?, nextBatch: String?): OmniaServerSearchPage? = runCatching {
        val session = sessionStore.getSession(client.sessionId.value) ?: return null
        val body = buildJsonObject {
            putJsonObject("search_categories") {
                putJsonObject("room_events") {
                    put("search_term", query)
                    putJsonArray("keys") { add("content.body") }
                    put("order_by", "recent")
                    putJsonObject("filter") {
                        put("limit", PAGE_SIZE)
                        roomId?.let { putJsonArray("rooms") { add(it.value) } }
                    }
                    putJsonObject("event_context") {
                        put("before_limit", 0)
                        put("after_limit", 0)
                        put("include_profile", true)
                    }
                }
            }
        }
        val path = "/_matrix/client/v3/search" + (nextBatch?.let { "?next_batch=" + URLEncoder.encode(it, "UTF-8") } ?: "")
        val response = OmniaHomeserverApi.request(session, "POST", path, body, readTimeoutMs = 30_000)
        if (!response.isSuccess) error("the server answered ${response.code}")
        parse(response.body ?: error("no answer"))
    }
        .onFailure { Timber.w(it, "Server message search failed") }
        .getOrNull()

    companion object {
        private const val PAGE_SIZE = 20

        fun parse(answer: JsonObject): OmniaServerSearchPage {
            val roomEvents = answer["search_categories"]?.jsonObject?.get("room_events")?.jsonObject ?: return OmniaServerSearchPage(emptyList(), null)
            val results = roomEvents["results"]?.jsonArray.orEmpty().mapNotNull { element ->
                runCatching { result(element.jsonObject) }.getOrNull()
            }
            val next = roomEvents["next_batch"]?.jsonPrimitive?.contentOrNull
            return OmniaServerSearchPage(results, next)
        }

        private fun result(item: JsonObject): MessageSearchResult? {
            val event = item["result"]?.jsonObject ?: return null
            fun string(json: JsonObject?, key: String) = json?.get(key)?.jsonPrimitive?.contentOrNull
            if (string(event, "type") != "m.room.message") return null
            val content = event["content"]?.jsonObject ?: return null
            // An edit's "* new text": the message itself is found too.
            if (string(content["m.relates_to"] as? JsonObject, "rel_type") == "m.replace") return null
            val type = OmniaMatrixContent.messageType(content) ?: return null
            val sender = string(event, "sender") ?: return null
            val profile = (item["context"] as? JsonObject)?.get("profile_info")?.jsonObject?.get(sender) as? JsonObject
            return MessageSearchResult(
                roomId = RoomId(string(event, "room_id") ?: return null),
                eventId = EventId(string(event, "event_id") ?: return null),
                senderId = UserId(sender),
                senderProfile = profile?.let {
                    ProfileDetails.Ready(
                        displayName = string(it, "displayname")?.let { name -> OmniaDisplayNames.clean(name) },
                        displayNameAmbiguous = false,
                        avatarUrl = string(it, "avatar_url"),
                        displayedStatus = null,
                    )
                } ?: ProfileDetails.Unavailable,
                content = MessageContent(body = type.bodyText(), inReplyTo = null, isEdited = false, threadInfo = null, type = type),
                timestamp = event["origin_server_ts"]?.jsonPrimitive?.longOrNull ?: 0L,
            )
        }

        private fun MessageType.bodyText(): String = when (this) {
            is TextMessageType -> body
            is NoticeMessageType -> body
            is EmoteMessageType -> body
            is MessageTypeWithAttachment -> caption ?: filename
            else -> ""
        }
    }
}

/**
 * Omnia: the phone's search ([this], the SDK's index) with the server's results after it, leaving out messages both
 * found. Pages from both; the end is reached when both have no more.
 */
fun MessageSearch.withOmniaServerSearch(server: OmniaServerSearch, scope: CoroutineScope, roomId: RoomId? = null): MessageSearch =
    OmniaCombinedMessageSearch(this, server, scope, roomId)

private class OmniaCombinedMessageSearch(
    private val local: MessageSearch,
    private val server: OmniaServerSearch,
    private val scope: CoroutineScope,
    private val roomId: RoomId?,
) : MessageSearch {
    private val serverResults = MutableStateFlow<List<MessageSearchResult>>(emptyList())

    // Null next batch with serverEnd false: the first page hasn't been asked for yet.
    private var query = ""
    private var nextBatch: String? = null
    private val serverEnd = MutableStateFlow(true)
    private val serverLoading = MutableStateFlow(false)
    private var serverJob: Job? = null

    override val results: StateFlow<ImmutableList<MessageSearchResult>> = combine(local.results, serverResults) { phone, fromServer ->
        if (fromServer.isEmpty()) {
            phone
        } else {
            val seen = phone.mapTo(HashSet()) { it.eventId }
            (phone + fromServer.filter { it.eventId !in seen }).toImmutableList()
        }
    }.stateIn(scope, SharingStarted.Eagerly, persistentListOf())

    override val paginationState: StateFlow<MessageSearchPaginationState> =
        combine(local.paginationState, serverLoading, serverEnd) { phone, loading, end ->
            when {
                phone is MessageSearchPaginationState.Loading || loading -> MessageSearchPaginationState.Loading
                phone is MessageSearchPaginationState.Idle -> MessageSearchPaginationState.Idle(endReached = phone.endReached && end)
                else -> phone
            }
        }.stateIn(scope, SharingStarted.Eagerly, MessageSearchPaginationState.Idle(endReached = false))

    override suspend fun setQuery(query: String): Result<Unit> {
        serverJob?.cancel()
        this.query = query
        nextBatch = null
        serverResults.value = emptyList()
        serverLoading.value = false
        serverEnd.value = query.isBlank()
        if (query.isNotBlank()) loadServerPage()
        return local.setQuery(query)
    }

    override suspend fun paginate(): Result<Unit> {
        if (!serverEnd.value && !serverLoading.value) loadServerPage()
        val phone = local.paginationState.value
        return if (phone is MessageSearchPaginationState.Idle && !phone.endReached) local.paginate() else Result.success(Unit)
    }

    private fun loadServerPage() {
        val forQuery = query
        serverLoading.value = true
        serverJob = scope.launch {
            val page = server.search(forQuery, roomId, nextBatch)
            if (forQuery != query) return@launch
            if (page != null) {
                serverResults.value += page.results
                nextBatch = page.nextBatch
            }
            serverEnd.value = page?.nextBatch == null
            serverLoading.value = false
        }
    }
}
