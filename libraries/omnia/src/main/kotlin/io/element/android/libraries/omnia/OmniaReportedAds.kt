/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import android.content.Context
import android.content.SharedPreferences
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.di.annotations.SessionCoroutineScope
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.timeline.item.event.MessageContent
import io.element.android.libraries.omnia.OmniaTelegramAds.texts
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import timber.log.Timber
import java.util.concurrent.atomic.AtomicBoolean

/**
 * A message the user reported as an ad. Messages like it are hidden from then on, in every chat, like
 * [OmniaTelegramAds]'s: the same text (or nearly: [OmniaAdFilter.SIMILARITY] of its words), or a link to one of [links].
 *
 * @param text the ad's words, lowercased, without punctuation ([OmniaAdFilter.words]); empty for a photo with no caption.
 * @param links what the ad linked to that the user chose to hide too: `t.me/<username>` for Telegram links and
 *   @usernames, a website's host (`example.com`), or a short link's host and path (`bit.ly/abc`).
 * @param eventId the reported message, hidden even when it has no text.
 */
data class OmniaReportedAd(
    val text: String,
    val links: List<String>,
    val eventId: String?,
    val reportedAt: Long,
)

/**
 * What the user set about ads: the ads they reported, the messages they said aren't ads, and whether posts marked as ads
 * ([OmniaTelegramAds]) are hidden.
 *
 * @param notAds event ids of messages the user said aren't ads ("Not an ad"): never hidden as ads.
 * @param hideMarked whether Telegram posts marked as ads are hidden (on unless the user turned it off).
 */
data class OmniaAdSettings(
    val reported: List<OmniaReportedAd> = emptyList(),
    val notAds: List<String> = emptyList(),
    val hideMarked: Boolean = true,
)

/**
 * The user's ad settings ([OmniaAdSettings]), in account data `app.omnia.reported_ads` (see omnia-server's
 * `docs/ACCOUNT_DATA.md`), so every omnia client hides the same ads. omnia-server's status service also turns them into
 * push rules, so hidden ads neither notify nor leave their chat unread.
 *
 * What they hide is kept in [OmniaAdFilter], a process-wide filter, as [isBridgeNoise] (which hides them) has no session.
 */
@Inject
@SingleIn(SessionScope::class)
class OmniaReportedAds(
    private val client: MatrixClient,
    @SessionCoroutineScope
    sessionCoroutineScope: CoroutineScope,
) {
    private val _settings = MutableStateFlow(OmniaAdSettings())
    val settings: StateFlow<OmniaAdSettings> = _settings

    private val mutex = Mutex()

    private var loaded = false

    @Volatile
    private var lastWriteAt = 0L

    init {
        sessionCoroutineScope.launch {
            mutex.withLock { ensureLoadedLocked() }
        }
    }

    private suspend fun ensureLoadedLocked(preferServer: Boolean = false) {
        if (preferServer) {
            client.getServerOmniaAccountData(EVENT_TYPE).onSuccess { content ->
                loaded = true
                apply(content?.let(::parse) ?: OmniaAdSettings())
                return
            }
        }
        if (loaded) return
        runCatching { client.getAccountData(EVENT_TYPE).getOrThrow() }
            .onSuccess { content ->
                loaded = true
                if (content != null) apply(parse(content))
            }
            .onFailure { Timber.w(it, "Could not load the ad settings") }
    }

    /** Reloads from account data, which another omnia client may have changed (server-first when reachable). */
    suspend fun refresh(): Unit = mutex.withLock {
        val settle = System.currentTimeMillis() - lastWriteAt < WRITE_SETTLE_MS
        client.getLatestOmniaAccountData(EVENT_TYPE, writeSettleActive = settle).onSuccess { content ->
            loaded = true
            apply(content?.let(::parse) ?: OmniaAdSettings())
        }
    }

    /** Reports a message as an ad: its text, the [links] the user picked, and [eventId] itself. */
    suspend fun report(text: String?, links: List<String>, eventId: EventId?): Result<Unit> = update { settings ->
        val ad = OmniaReportedAd(
            text = OmniaAdFilter.words(text.orEmpty()).take(OmniaAdFilter.MAX_WORDS).joinToString(" "),
            links = links.distinct(),
            eventId = eventId?.value,
            reportedAt = System.currentTimeMillis(),
        )
        settings.copy(reported = (settings.reported + ad).takeLast(MAX_ADS), notAds = settings.notAds - eventId?.value.orEmpty())
    }

    suspend fun remove(ad: OmniaReportedAd): Result<Unit> = update { it.copy(reported = it.reported - ad) }

    /** "Not an ad": shows a message hidden as an ad, and never hides it again. */
    suspend fun markNotAd(eventId: String): Result<Unit> = update { settings ->
        OmniaAdFilter.forgetHidden(eventId)
        settings.copy(notAds = (settings.notAds - eventId + eventId).takeLast(MAX_NOT_ADS))
    }

    suspend fun setHideMarked(hide: Boolean): Result<Unit> = update { it.copy(hideMarked = hide) }

    private suspend fun update(change: (OmniaAdSettings) -> OmniaAdSettings): Result<Unit> = mutex.withLock {
        ensureLoadedLocked(preferServer = true)
        val previous = _settings.value
        val previousWriteAt = lastWriteAt
        val updated = change(previous)
        lastWriteAt = System.currentTimeMillis()
        apply(updated)
        client.setOmniaAccountData(EVENT_TYPE, serialize(updated), SHAPE).onFailure {
            apply(previous)
            lastWriteAt = previousWriteAt
        }
    }

    private fun apply(settings: OmniaAdSettings) {
        _settings.value = settings
        OmniaAdFilter.set(settings)
    }

    companion object {
        val EVENT_TYPE: String get() = OmniaNamespace.type("reported_ads")

        /** What this app writes: anything else in the stored event is kept. */
        internal val SHAPE = OmniaJsonShape.Obj(
            "version",
            "ads",
            "not_ads",
            "hide_marked",
            fields = mapOf(
                "ads" to OmniaJsonShape.ListOf(OmniaJsonShape.Obj("text", "links", "event_id", "at")) { ad ->
                    runCatching { "${ad["at"]?.jsonPrimitive?.contentOrNull} ${ad["text"]?.jsonPrimitive?.contentOrNull}" }.getOrNull()
                },
            ),
        )

        // Older ones are dropped past these, so the account data and the matching stay small.
        private const val MAX_ADS = 500
        private const val MAX_NOT_ADS = 1000

        fun parse(content: String): OmniaAdSettings = runCatching {
            val root = Json.parseToJsonElement(content) as? JsonObject ?: return OmniaAdSettings()
            fun strings(element: Any?) = (element as? JsonArray).orEmpty().mapNotNull { runCatching { it.jsonPrimitive.contentOrNull }.getOrNull() }
            val reported = (root["ads"] as? JsonArray).orEmpty().mapNotNull { element ->
                val ad = element as? JsonObject ?: return@mapNotNull null
                fun string(key: String) = (ad[key] as? JsonPrimitive)?.contentOrNull
                OmniaReportedAd(
                    text = string("text").orEmpty(),
                    links = strings(ad["links"]),
                    eventId = string("event_id"),
                    reportedAt = (ad["at"] as? JsonPrimitive)?.longOrNull ?: 0L,
                )
            }
            OmniaAdSettings(
                reported = reported,
                notAds = strings(root["not_ads"]),
                hideMarked = (root["hide_marked"] as? JsonPrimitive)?.booleanOrNull ?: true,
            )
        }.getOrDefault(OmniaAdSettings())

        fun serialize(settings: OmniaAdSettings): String = buildJsonObject {
            put("version", 1)
            putJsonArray("ads") {
                settings.reported.forEach { ad ->
                    add(
                        buildJsonObject {
                            put("text", ad.text)
                            put("links", JsonArray(ad.links.map(::JsonPrimitive)))
                            ad.eventId?.let { put("event_id", it) }
                            put("at", ad.reportedAt)
                        }
                    )
                }
            }
            put("not_ads", JsonArray(settings.notAds.map(::JsonPrimitive)))
            put("hide_marked", settings.hideMarked)
        }.toString()
    }
}

/** Why a message was hidden as an ad. */
sealed interface OmniaAdReason {
    /** Marked as an ad by its channel ([OmniaTelegramAds.markerIn]): "#реклама", "erid"… */
    data class Marked(val marker: String) : OmniaAdReason

    /** The message the user reported. */
    data object Reported : OmniaAdReason

    /** Like an ad the user reported. */
    data object LikeReported : OmniaAdReason

    /** Links to [link], from an ad the user reported. */
    data class ReportedLink(val link: String) : OmniaAdReason
}

/** An ad hidden from a chat, for Settings' "Recently Hidden" (persisted locally across restarts). */
data class OmniaHiddenAd(
    val eventId: String,
    val sender: String,
    val text: String,
    val reason: OmniaAdReason,
    val hiddenAt: Long,
)

/**
 * Which messages are ads ([reasonFor]): Telegram posts marked as ads ([OmniaTelegramAds], unless turned off) and messages
 * like the ads the user reported ([OmniaReportedAd]; bridged people's, not bridge bots' nor the user's own), except
 * those the user said aren't ads.
 */
object OmniaAdFilter {
    /** The share of words two texts must have in common (of the words in either) to be the same ad. */
    const val SIMILARITY = 0.6

    /** Texts with fewer different words than this must match exactly, as a few words in common mean little. */
    const val MIN_SIMILAR_WORDS = 6

    internal const val MAX_WORDS = 300
    internal const val MAX_RECENT = 50
    private const val MAX_RECENT_TEXT = 300
    private const val RECENT_PREFERENCES = "omnia_ad_filter"
    private const val RECENT_KEY = "recently_hidden_ads"

    private val _current = MutableStateFlow(Matcher(OmniaAdSettings()))

    /** Changes when the user changes their ad settings, so what is shown can be checked again. */
    val current: StateFlow<Matcher> = _current

    private val _recentlyHidden = MutableStateFlow<List<OmniaHiddenAd>>(emptyList())

    /** The ads hidden from chats, newest first (persisted locally across restarts, capped at [MAX_RECENT]). */
    val recentlyHidden: StateFlow<List<OmniaHiddenAd>> = _recentlyHidden

    @Volatile
    private var recentPrefs: SharedPreferences? = null

    @Volatile
    private var recentLoaded = false

    /** Whether the settings have been read yet (notifications read them themselves when the app starts for a push). */
    val isLoaded: Boolean get() = loaded

    @Volatile
    private var loaded = false

    /**
     * Loads the persisted "Recently Hidden" list from SharedPreferences, once per process, on [persistDispatcher] (the
     * caller, the app's start, doesn't wait for the disk). Ads hidden before it has loaded are kept, and saved with it.
     */
    fun loadRecentlyHidden(context: Context) {
        if (recentLoaded) return
        synchronized(this) {
            if (recentLoaded) return
            recentLoaded = true
        }
        val appContext = context.applicationContext
        persistScope.launch(persistDispatcher) {
            val prefs = appContext.getSharedPreferences(RECENT_PREFERENCES, Context.MODE_PRIVATE)
            val stored = runCatching { prefs.getString(RECENT_KEY, null) }.getOrNull()?.let(::parseRecentlyHidden).orEmpty()
            var before: List<OmniaHiddenAd> = emptyList()
            _recentlyHidden.update { current ->
                before = current
                val notAds = _current.value.notAds
                (current + stored)
                    .distinctBy { it.eventId }
                    .filterNot { it.eventId in notAds }
                    .take(MAX_RECENT)
            }
            recentPrefs = prefs
            // Ads hidden while it loaded weren't saved (there was nowhere yet).
            if (before.isNotEmpty()) persistRecentlyHidden()
        }
    }

    fun set(settings: OmniaAdSettings) {
        loaded = true
        val matcher = Matcher(settings)
        _current.value = matcher
        if (matcher.notAds.isNotEmpty()) {
            var changed = false
            _recentlyHidden.update { hidden ->
                val filtered = hidden.filterNot { it.eventId in matcher.notAds }
                if (filtered.size != hidden.size) changed = true
                filtered
            }
            if (changed) persistRecentlyHidden()
        }
        OmniaNotificationRules.invalidate()
    }

    /** Why [content] (message [eventId] from [senderId]) is an ad, or null if it isn't one. */
    fun reasonFor(senderId: UserId, content: MessageContent, eventId: EventId? = null): OmniaAdReason? {
        val matcher = _current.value
        if (eventId != null && eventId.value in matcher.notAds) return null
        if (matcher.hideMarked) OmniaTelegramAds.markerIn(senderId, content)?.let { return OmniaAdReason.Marked(it) }
        if (matcher.isEmpty || !isChecked(senderId)) return null
        return matcher.reasonForEvent(eventId) ?: matcher.reasonFor(content.texts())
    }

    /** For a notification, which only has the message's [body]. */
    fun reasonForNotification(senderId: UserId, body: String?, eventId: EventId?): OmniaAdReason? {
        val matcher = _current.value
        if (eventId != null && eventId.value in matcher.notAds) return null
        if (matcher.hideMarked) OmniaTelegramAds.markerInNotification(senderId, body)?.let { return OmniaAdReason.Marked(it) }
        if (matcher.isEmpty || !isChecked(senderId)) return null
        return matcher.reasonForEvent(eventId) ?: body?.let { matcher.reasonFor(listOf(it)) }
    }

    /** Remembers that a chat hid [eventId] as an ad, for "Recently Hidden". */
    fun noteHidden(eventId: EventId?, sender: String, content: MessageContent, reason: OmniaAdReason) {
        val id = eventId?.value ?: return
        if (_recentlyHidden.value.any { it.eventId == id }) return
        val text = content.texts().firstOrNull().orEmpty().take(MAX_RECENT_TEXT)
        var added = false
        _recentlyHidden.update { hidden ->
            if (hidden.any { it.eventId == id }) {
                hidden
            } else {
                added = true
                (listOf(
                    OmniaHiddenAd(id, sender, text, reason, System.currentTimeMillis())
                ) + hidden).take(MAX_RECENT)
            }
        }
        if (added) persistRecentlyHidden()
    }

    internal fun forgetHidden(eventId: String) {
        var removed = false
        _recentlyHidden.update { hidden ->
            val filtered = hidden.filterNot { it.eventId == eventId }
            if (filtered.size != hidden.size) removed = true
            filtered
        }
        if (removed) persistRecentlyHidden()
    }

    internal fun clearRecentlyHiddenForTest() {
        _recentlyHidden.value = emptyList()
        recentPrefs = null
        recentLoaded = false
    }

    /** Where "Recently Hidden" is saved: one at a time, off the thread that hid the ad (often the main one). */
    @Volatile
    internal var persistDispatcher: CoroutineDispatcher = Dispatchers.IO.limitedParallelism(1)

    // The one scope for loading and saving, kept for the life of the process: a new scope per write is never cancelled. Work
    // is launched on [persistDispatcher] as it is when launched, so a replaced dispatcher (tests) is used by the next one.
    private val persistScope = CoroutineScope(SupervisorJob())

    private val persistQueued = AtomicBoolean(false)

    /**
     * Saves the list as it is when the save runs: changes while one is queued are taken by it, so a burst of hidden ads
     * is one write.
     */
    private fun persistRecentlyHidden() {
        val prefs = recentPrefs ?: return
        if (!persistQueued.compareAndSet(false, true)) return
        persistScope.launch(persistDispatcher) {
            persistQueued.set(false)
            runCatching { prefs.edit().putString(RECENT_KEY, serializeRecentlyHidden(_recentlyHidden.value)).commit() }
                .onFailure { Timber.w(it, "Could not save the recently hidden ads") }
        }
    }

    internal fun serializeRecentlyHidden(ads: List<OmniaHiddenAd>): String = JsonArray(
        ads.take(MAX_RECENT).map { ad ->
            buildJsonObject {
                put("event_id", ad.eventId)
                put("sender", ad.sender)
                put("text", ad.text)
                put("hidden_at", ad.hiddenAt)
                when (val reason = ad.reason) {
                    is OmniaAdReason.Marked -> {
                        put("reason_type", "marked")
                        put("reason_value", reason.marker)
                    }
                    OmniaAdReason.Reported -> put("reason_type", "reported")
                    OmniaAdReason.LikeReported -> put("reason_type", "like_reported")
                    is OmniaAdReason.ReportedLink -> {
                        put("reason_type", "reported_link")
                        put("reason_value", reason.link)
                    }
                }
            }
        }
    ).toString()

    internal fun parseRecentlyHidden(content: String): List<OmniaHiddenAd> = runCatching {
        val array = Json.parseToJsonElement(content) as? JsonArray ?: return emptyList()
        array.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            fun string(key: String) = (obj[key] as? JsonPrimitive)?.contentOrNull
            val eventId = string("event_id")?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            val reason = when (string("reason_type")) {
                "marked" -> OmniaAdReason.Marked(string("reason_value").orEmpty())
                "reported" -> OmniaAdReason.Reported
                "like_reported" -> OmniaAdReason.LikeReported
                "reported_link" -> OmniaAdReason.ReportedLink(string("reason_value").orEmpty())
                else -> return@mapNotNull null
            }
            OmniaHiddenAd(
                eventId = eventId,
                sender = string("sender").orEmpty(),
                text = string("text").orEmpty().take(MAX_RECENT_TEXT),
                reason = reason,
                hiddenAt = (obj["hidden_at"] as? JsonPrimitive)?.longOrNull ?: 0L,
            )
        }.distinctBy { it.eventId }.take(MAX_RECENT)
    }.getOrDefault(emptyList())

    // Bridge people, and the Telegram bridge bot, which posts Telegram's sponsored messages.
    private fun isChecked(senderId: UserId) = OmniaNetwork.ofUser(senderId) != null && OmniaNetwork.isReportableAdSender(senderId)

    /** [text]'s words, lowercased, in order (letters and digits; links' parts are words too). */
    fun words(text: String): List<String> = wordRegex.findAll(text.lowercase()).map { it.value }.toList()

    /**
     * What [text] links to that an ad's [OmniaReportedAd.links] can hold, in the order found: Telegram usernames
     * (`t.me/name`, `@name`), websites' hosts (not big sites like YouTube, which anyone links to) and short links.
     */
    fun linksIn(text: String): List<String> {
        val links = LinkedHashSet<String>()
        telegramLinkRegex.findAll(text).forEach { match ->
            val path = match.groupValues[1].lowercase()
            if (path !in telegramReservedPaths) links += "t.me/$path"
        }
        telegramInviteRegex.findAll(text).forEach { links += "t.me/+" + it.groupValues[1] }
        mentionRegex.findAll(text).forEach { links += "t.me/" + it.groupValues[1].lowercase() }
        urlRegex.findAll(text).forEach { match ->
            val host = match.groupValues[1].lowercase().removePrefix("www.")
            val path = match.groupValues[2].trim('/').substringBefore('/')
            when {
                host in telegramHosts -> Unit
                host in shortLinkHosts -> if (path.isNotEmpty()) links += "$host/$path"
                commonHosts.any { host == it || host.endsWith(".$it") } -> Unit
                '.' in host -> links += host
            }
        }
        return links.toList()
    }

    class Matcher(settings: OmniaAdSettings) {
        internal val notAds: Set<String> = settings.notAds.toHashSet()
        internal val hideMarked = settings.hideMarked
        private val eventIds = settings.reported.mapNotNullTo(HashSet()) { it.eventId }
        private val exactTexts = HashSet<String>()
        private val similarTexts = ArrayList<Set<String>>()
        private val links = settings.reported.flatMapTo(HashSet()) { it.links }

        // Which of similarTexts hold each word, so a message is only compared with the ads it shares words with.
        private val adsWithWord = HashMap<String, IntArray>()

        // Each of similarTexts' number of words.
        private val adSizes: IntArray

        init {
            settings.reported.forEach { ad ->
                if (ad.text.isEmpty()) return@forEach
                val words = ad.text.split(' ').toSet()
                if (words.size >= MIN_SIMILAR_WORDS) similarTexts += words else exactTexts += ad.text
            }
            val postings = HashMap<String, MutableList<Int>>()
            similarTexts.forEachIndexed { index, words -> words.forEach { postings.getOrPut(it) { ArrayList(2) } += index } }
            postings.forEach { (word, ads) -> adsWithWord[word] = ads.toIntArray() }
            adSizes = IntArray(similarTexts.size) { similarTexts[it].size }
        }

        /** Whether nothing was reported. */
        val isEmpty = eventIds.isEmpty() && exactTexts.isEmpty() && similarTexts.isEmpty() && links.isEmpty()

        internal fun reasonForEvent(eventId: EventId?): OmniaAdReason? = OmniaAdReason.Reported.takeIf { eventId != null && eventId.value in eventIds }

        internal fun reasonFor(texts: List<String>): OmniaAdReason? = texts.firstNotNullOfOrNull(::reasonFor)

        private fun reasonFor(text: String): OmniaAdReason? {
            if (text.isBlank()) return null
            if (links.isNotEmpty()) linksIn(text).firstOrNull { it in links }?.let { return OmniaAdReason.ReportedLink(it) }
            val words = words(text).take(MAX_WORDS)
            if (words.isEmpty()) return null
            if (words.joinToString(" ") in exactTexts) return OmniaAdReason.LikeReported
            val set = words.toSet()
            if (set.size < MIN_SIMILAR_WORDS) return null
            return OmniaAdReason.LikeReported.takeIf { isLikeAReportedText(set) }
        }

        /**
         * Whether [set] is [isSimilar] to one of the reported texts: the same answer as trying every one
         * ([isLikeAReportedTextByEveryAd]), with far fewer comparisons ([scan]).
         */
        internal fun isLikeAReportedText(set: Set<String>): Boolean = scan(set).similar

        /**
         * [isLikeAReportedText]'s work. Only ads sharing a word with [set] are looked at (through [adsWithWord]; with none
         * in common the share is 0), and of those only ones whose size alone doesn't rule them out (the length-ratio bound
         * `min/max >= SIMILARITY`, [isSimilar]'s own first test). Their shared words are counted one word at a time, and
         * [isSimilar]'s exact test is run on the count as it grows, so the first ad to reach it answers. It stops early
         * when no ad can reach it any more: Jaccard similarity is at most `shared / |set|`, so an ad needs at least
         * `SIMILARITY * |set|` shared words, and none can get more than its count so far plus the words left.
         */
        internal fun scan(set: Set<String>): OmniaAdScan {
            if (similarTexts.isEmpty()) return OmniaAdScan(similar = false, candidates = 0)
            val size = set.size
            // Below this no ad can be similar; a hair lower than the real bound, so rounding can't change an answer.
            val neededShared = SIMILARITY * size - 1e-9
            val common = IntArray(similarTexts.size)
            var candidates = 0
            var mostShared = 0
            var left = size
            for (word in set) {
                left--
                val ads = adsWithWord[word]
                if (ads != null) {
                    for (ad in ads) {
                        val adSize = adSizes[ad]
                        if (minOf(size, adSize) < maxOf(size, adSize) * SIMILARITY) continue
                        val shared = ++common[ad]
                        if (shared == 1) candidates++
                        if (shared > mostShared) mostShared = shared
                        if (shared.toDouble() / (size + adSize - shared) >= SIMILARITY) return OmniaAdScan(similar = true, candidates = candidates)
                    }
                }
                if (mostShared + left < neededShared) break
            }
            return OmniaAdScan(similar = false, candidates = candidates)
        }

        /** [isLikeAReportedText] by comparing [set] with every reported text: the reference it must agree with. */
        internal fun isLikeAReportedTextByEveryAd(set: Set<String>): Boolean = similarTexts.any { ad -> isSimilar(set, ad) }

        /** Jaccard similarity of [a] and [b] is at least [SIMILARITY]. */
        private fun isSimilar(a: Set<String>, b: Set<String>): Boolean {
            val (small, large) = if (a.size <= b.size) a to b else b to a
            // The share can't reach SIMILARITY when one has far more words.
            if (small.size < large.size * SIMILARITY) return false
            val common = small.count { it in large }
            return common.toDouble() / (a.size + b.size - common) >= SIMILARITY
        }
    }

    private val wordRegex = Regex("""[\p{L}\p{N}]+""")
    private val telegramLinkRegex = Regex("""(?i)(?<![\w.])(?:t\.me|telegram\.me|telegram\.dog)/(?:s/)?([a-z][a-z0-9_]{3,31})\b""")
    private val telegramInviteRegex = Regex("""(?i)(?<![\w.])(?:t\.me|telegram\.me|telegram\.dog)/(?:\+|joinchat/)([a-z0-9_-]{8,})""")
    private val mentionRegex = Regex("""(?<![\w.@/])@([A-Za-z][A-Za-z0-9_]{4,31})\b""")
    private val urlRegex = Regex("""(?i)\b(?:https?://|www\.)([a-z0-9.-]+\.[a-z]{2,})(/[^\s"'<>)]*)?""")
    private val telegramHosts = setOf("t.me", "telegram.me", "telegram.dog")
    private val telegramReservedPaths = setOf("joinchat", "addstickers", "addemoji", "share", "proxy", "socks", "iv", "c", "s", "boost")
    private val shortLinkHosts = setOf("bit.ly", "tinyurl.com", "clck.ru", "goo.gl", "t.co", "cutt.ly", "is.gd", "vk.cc", "u.to", "rb.gy")
    private val commonHosts = listOf(
        "youtube.com",
        "youtu.be",
        "google.com",
        "instagram.com",
        "facebook.com",
        "fb.com",
        "x.com",
        "twitter.com",
        "tiktok.com",
        "vk.com",
        "wikipedia.org",
        "apple.com",
        "github.com",
        "reddit.com",
        "linkedin.com",
        "whatsapp.com",
        "wa.me",
        "discord.com",
        "discord.gg",
        "spotify.com",
        "telegra.ph",
        "yandex.ru",
        "ya.ru",
        "dzen.ru",
        "rutube.ru",
        "threads.net",
        "medium.com",
        "amazon.com",
        "maps.app.goo.gl",
    )
}

/** What [OmniaAdFilter.Matcher.scan] found: whether the text is like a reported one, and how many ads it compared it with. */
internal data class OmniaAdScan(val similar: Boolean, val candidates: Int)
