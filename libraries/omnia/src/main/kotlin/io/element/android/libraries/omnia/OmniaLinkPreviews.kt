/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import android.content.Context
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import io.element.android.libraries.core.coroutine.CoroutineDispatchers
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.di.annotations.ApplicationContext
import io.element.android.libraries.di.annotations.SessionCoroutineScope
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.media.MediaSource
import io.element.android.libraries.sessionstorage.api.SessionStore
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import timber.log.Timber
import java.net.URI
import java.net.URLEncoder

/**
 * Omnia: a link's preview card in a chat bubble (image, title, description, site). The mautrix bridges send previews with a
 * message as `com.beeper.linkpreviews`; without that key the homeserver is asked (`preview_url`, if its URL previews are on).
 */
data class OmniaLinkPreview(
    /** The link the preview is of (the message's). */
    val url: String,
    val title: String?,
    val description: String?,
    /** `og:site_name`, else the link's domain is shown. */
    val siteName: String?,
    /** The image's `mxc://` URI. */
    val imageUrl: String?,
    val imageWidth: Int?,
    val imageHeight: Int?,
    /** An encrypted image's EncryptedFile JSON (`beeper:image:encryption`), for [MediaSource.json]. */
    val imageEncryptionJson: String?,
) {
    /** The image as a media source for the app's media loading, or null without an image. */
    val imageSource: MediaSource?
        get() = imageUrl?.let { MediaSource(url = it, json = imageEncryptionJson) }

    /** A wide image goes on top of the card, a small or square one at its side. */
    val hasWideImage: Boolean
        get() {
            val width = imageWidth ?: return false
            val height = imageHeight ?: return false
            return imageUrl != null && height > 0 && width >= WIDE_IMAGE_MIN_WIDTH && width.toFloat() / height >= WIDE_IMAGE_MIN_ASPECT
        }

    /** The domain shown under the title: the site's name, else the link's host without "www.". */
    val displaySite: String
        get() = siteName?.takeIf { it.isNotBlank() } ?: hostOf(url).orEmpty()

    companion object {
        const val WIDE_IMAGE_MIN_WIDTH = 300
        const val WIDE_IMAGE_MIN_ASPECT = 1.5f
    }
}

private const val BEEPER_PREVIEWS_KEY = "com.beeper.linkpreviews"

/**
 * The previews of an event's JSON ([eventJson], as the SDK gives it): null when the event has no `com.beeper.linkpreviews`
 * (ask the server), an empty list when the sender chose no preview (show none), else the bridge's previews that have a
 * title or description.
 */
fun linkPreviewsIn(eventJson: String?): List<OmniaLinkPreview>? {
    if (eventJson.isNullOrEmpty() || !eventJson.contains(BEEPER_PREVIEWS_KEY)) return null
    return runCatching {
        val content = Json.parseToJsonElement(eventJson).jsonObject["content"] as? JsonObject ?: return null
        val array = content[BEEPER_PREVIEWS_KEY] as? JsonArray ?: return null
        array.mapNotNull { (it as? JsonObject)?.let(::beeperPreview) }
    }.getOrNull()
}

private fun beeperPreview(preview: JsonObject): OmniaLinkPreview? {
    val matched = preview.string("matched_url")
    val url = matched ?: preview.string("og:url") ?: return null
    if (isPermalink(url)) return null
    val encryption = preview["beeper:image:encryption"] as? JsonObject
    return previewOf(
        url = url,
        title = preview.string("og:title"),
        description = preview.string("og:description"),
        siteName = preview.string("og:site_name"),
        image = preview.string("og:image") ?: encryption?.string("url"),
        width = preview.int("og:image:width"),
        height = preview.int("og:image:height"),
        encryption = encryption?.toString(),
    )
}

/** The preview a homeserver's `preview_url` answered ([body]) for [url], or null if it has nothing to show. */
fun serverLinkPreviewOf(url: String, body: JsonObject): OmniaLinkPreview? = previewOf(
    url = url,
    title = body.string("og:title"),
    description = body.string("og:description"),
    siteName = body.string("og:site_name"),
    image = body.string("og:image"),
    width = body.int("og:image:width"),
    height = body.int("og:image:height"),
    encryption = null,
)

private fun previewOf(
    url: String,
    title: String?,
    description: String?,
    siteName: String?,
    image: String?,
    width: Int?,
    height: Int?,
    encryption: String?,
): OmniaLinkPreview? {
    if (title == null && description == null) return null
    val mxc = image?.takeIf { it.startsWith("mxc://") }
    return OmniaLinkPreview(
        url = url,
        title = title,
        description = description,
        siteName = siteName,
        imageUrl = mxc,
        imageWidth = width.takeIf { mxc != null },
        imageHeight = height.takeIf { mxc != null },
        imageEncryptionJson = encryption.takeIf { mxc != null },
    )
}

private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }

private fun JsonObject.int(key: String): Int? = (this[key] as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull()?.toInt()?.takeIf { it > 0 }

private val LINK_REGEX = Regex("""https?://[^\s<>"]+""", RegexOption.IGNORE_CASE)

/**
 * The link of [text] to preview: its first http(s) link, or null when there is none, when that is a matrix.to permalink, or
 * when the message is a reel (shown as a video).
 */
fun previewUrlIn(text: String?): String? {
    if (text.isNullOrEmpty() || reelUrlIn(text) != null) return null
    val url = LINK_REGEX.find(text)?.value?.trimEnd('.', ',', ';', '!', '?', ':', ')', ']', '\'') ?: return null
    return url.takeUnless { isPermalink(it) || hostOf(it) == null }
}

/** Whether [url] is a matrix.to permalink or a `matrix:` URI: opened in omnia, not previewed. */
fun isPermalink(url: String): Boolean = url.startsWith("matrix:", ignoreCase = true) || hostOf(url) == "matrix.to"

/** The host of an http(s) [url], lower case without "www.", or null. */
fun hostOf(url: String): String? = runCatching { URI(url).host }.getOrNull()?.lowercase()?.removePrefix("www.")?.takeIf { it.isNotEmpty() }

/** Omnia: whether link preview cards are shown in chats (Settings' Link Previews). On unless turned off; kept on this phone. */
interface OmniaLinkPreviewsPrefs {
    val enabled: StateFlow<Boolean>

    fun setEnabled(enabled: Boolean)
}

/** [OmniaLinkPreviewsPrefs] in memory, for tests and previews. */
class InMemoryOmniaLinkPreviewsPrefs(initial: Boolean = true) : OmniaLinkPreviewsPrefs {
    private val state = MutableStateFlow(initial)
    override val enabled: StateFlow<Boolean> = state

    override fun setEnabled(enabled: Boolean) {
        state.value = enabled
    }
}

@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class DefaultOmniaLinkPreviewsPrefs(
    @ApplicationContext private val context: Context,
) : OmniaLinkPreviewsPrefs {
    private val prefs by lazy { context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE) }
    private val state by lazy { MutableStateFlow(prefs.getBoolean(KEY_ENABLED, true)) }

    override val enabled: StateFlow<Boolean> get() = state

    override fun setEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_ENABLED, enabled).apply()
        state.value = enabled
    }

    private companion object {
        const val PREFERENCES = "omnia"
        const val KEY_ENABLED = "link_previews_enabled"
    }
}

/**
 * A thread-safe least-recently-used cache holding at most [capacity] entries: reading or writing a key makes it the
 * newest, and adding past the capacity drops the oldest.
 */
class OmniaLruCache<K : Any, V : Any>(capacity: Int) {
    private val capacity = capacity.coerceAtLeast(1)
    private val map = object : LinkedHashMap<K, V>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, V>?): Boolean = size > this@OmniaLruCache.capacity
    }

    @Synchronized
    fun get(key: K): V? = map[key]

    @Synchronized
    fun put(key: K, value: V) {
        map[key] = value
    }

    @Synchronized
    fun remove(key: K): V? = map.remove(key)

    /** Replaces the value of [key] with what [update] makes of the current one (null when none), atomically. */
    @Synchronized
    fun compute(key: K, update: (V?) -> V): V {
        val value = update(map[key])
        map[key] = value
        return value
    }

    @get:Synchronized
    val size: Int get() = map.size

    /** The keys, oldest first. */
    @Synchronized
    fun keys(): List<K> = map.keys.toList()
}

/**
 * Asks [fetch] for a link's preview, with a bounded cache ([capacity] links, the least recently used dropped), at most
 * [MAX_PARALLEL] asks at once, and failures asked again only after a while. While [enabled] is false nothing is asked
 * and nothing is answered.
 */
class OmniaLinkPreviewLoader(
    private val enabled: () -> Boolean,
    private val scope: CoroutineScope,
    private val dispatcher: CoroutineDispatcher,
    capacity: Int = CACHE_CAPACITY,
    private val now: () -> Long = { System.currentTimeMillis() },
    private val fetch: suspend (String) -> OmniaLinkPreview?,
) {
    private class Entry(val at: Long, val result: Deferred<OmniaLinkPreview?>)

    private val cache = OmniaLruCache<String, Entry>(capacity)
    private val limit = Semaphore(MAX_PARALLEL)

    /** The preview of [url], or null (none, a failure not yet asked again, or previews turned off). */
    suspend fun load(url: String): OmniaLinkPreview? {
        if (!enabled()) return null
        val time = now()
        val entry = cache.compute(url) { old ->
            // Failures (including the server having no previews) are asked again only after a while.
            if (old != null && old.isKept(time)) old else Entry(time, scope.async(dispatcher) { limit.withPermit { fetch(url) } })
        }
        return entry.result.await()
    }

    /** The links in the cache, least recently used first. */
    fun cachedUrls(): List<String> = cache.keys()

    private fun Entry.isKept(time: Long): Boolean {
        if (!result.isCompleted) return true
        val value = runCatching { result.getCompleted() }.getOrNull()
        return value != null || time - at < FAILURE_RETRY_MS
    }

    companion object {
        const val CACHE_CAPACITY = 300
        const val FAILURE_RETRY_MS = 10 * 60 * 1000L
        const val MAX_PARALLEL = 3
    }
}

private val ALWAYS_ON: StateFlow<Boolean> = MutableStateFlow(true)

/** Omnia: previews asked of the homeserver, cached for the session. */
interface OmniaLinkPreviews {
    /** Whether link previews are on (Settings' Link Previews); when off, no card is shown and nothing is asked. */
    val enabled: StateFlow<Boolean> get() = ALWAYS_ON

    /** The preview of [url] from the homeserver, or null (none, its URL previews are off, or link previews are off). Cached, failures for a while. */
    suspend fun load(url: String): OmniaLinkPreview?

    object None : OmniaLinkPreviews {
        override suspend fun load(url: String): OmniaLinkPreview? = null
    }
}

@SingleIn(SessionScope::class)
@ContributesBinding(SessionScope::class)
class DefaultOmniaLinkPreviews(
    private val client: MatrixClient,
    private val sessionStore: SessionStore,
    private val prefs: OmniaLinkPreviewsPrefs,
    @SessionCoroutineScope
    private val sessionCoroutineScope: CoroutineScope,
    private val coroutineDispatchers: CoroutineDispatchers,
) : OmniaLinkPreviews {
    override val enabled: StateFlow<Boolean> get() = prefs.enabled

    private val loader = OmniaLinkPreviewLoader(
        enabled = { prefs.enabled.value },
        scope = sessionCoroutineScope,
        dispatcher = coroutineDispatchers.io,
        fetch = { url -> fetchFromServer(url) },
    )

    override suspend fun load(url: String): OmniaLinkPreview? = loader.load(url)

    private suspend fun fetchFromServer(url: String): OmniaLinkPreview? {
        val session = sessionStore.getSession(client.sessionId.value) ?: return null
        val path = "/_matrix/client/v1/media/preview_url?url=" + URLEncoder.encode(url, "UTF-8")
        val response = runCatching { OmniaHomeserverApi.request(session, "GET", path, readTimeoutMs = 20_000) }
            .onFailure { Timber.d(it, "Link preview request failed") }
            .getOrNull() ?: return null
        // 404 (M_UNRECOGNIZED) and 403: the server has URL previews off, or doesn't allow this link.
        if (!response.isSuccess) {
            Timber.d("No link preview from the server (HTTP %d)", response.code)
            return null
        }
        return response.body?.let { serverLinkPreviewOf(url, it) }
    }
}
