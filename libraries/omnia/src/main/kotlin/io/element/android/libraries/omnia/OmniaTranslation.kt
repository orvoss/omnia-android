/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import android.content.Context
import android.util.LruCache
import com.google.android.gms.tasks.Task
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.languageid.LanguageIdentification
import com.google.mlkit.nl.languageid.LanguageIdentifier
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import io.element.android.libraries.di.annotations.ApplicationContext
import io.element.android.libraries.sessionstorage.api.SessionStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import timber.log.Timber
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** A message's translation, and the language it was translated from. */
data class OmniaTranslated(val text: String, val sourceLanguage: String?, val engine: OmniaTranslationEngine? = null)

/** Which engine translated the last batch, to show in the chat's translate bar. */
enum class OmniaTranslationEngine { Telegram, Gemini, OnPhone }

/** What the phone's translator is doing, when it isn't simply working: shown in the chat's translate bar. */
sealed interface OmniaTranslationStatus {
    /** Downloading the on-phone model for [language] (a two-letter code). */
    data class Downloading(val language: String) : OmniaTranslationStatus
    data class Failed(val reason: String) : OmniaTranslationStatus
}

/** What Google said when a Gemini key was tried ([OmniaTranslations.checkGeminiKey]). */
sealed interface OmniaGeminiKeyCheck {
    /** The key works: [translation] is its answer to a test message. */
    data class Works(val translation: String) : OmniaGeminiKeyCheck

    /** It didn't: [detail] is Google's own message, when it gave one. */
    data class Failed(val problem: OmniaGeminiKeyProblem, val detail: String?) : OmniaGeminiKeyCheck
}

enum class OmniaGeminiKeyProblem { NoKey, Invalid, ApiNotEnabled, NotAllowed, LimitReached, ModelNotFound, NoConnection, Other }

/** What a Gemini error answer ([code] and its JSON [body]) means, and Google's message. */
fun geminiKeyProblem(code: Int, body: String?): OmniaGeminiKeyCheck.Failed {
    val error = runCatching { Json.parseToJsonElement(body.orEmpty()).jsonObject["error"]?.jsonObject }.getOrNull()
    val message = error?.get("message")?.jsonPrimitive?.contentOrNull
    val reasons = (error?.get("details") as? JsonArray).orEmpty().mapNotNull {
        runCatching { it.jsonObject["reason"]?.jsonPrimitive?.contentOrNull }.getOrNull()
    }
    val problem = when {
        "API_KEY_INVALID" in reasons || "API_KEY_EXPIRED" in reasons -> OmniaGeminiKeyProblem.Invalid
        "SERVICE_DISABLED" in reasons -> OmniaGeminiKeyProblem.ApiNotEnabled
        code == 429 -> OmniaGeminiKeyProblem.LimitReached
        code == 404 -> OmniaGeminiKeyProblem.ModelNotFound
        code == 403 -> OmniaGeminiKeyProblem.NotAllowed
        code == 400 && message?.contains("API key", ignoreCase = true) == true -> OmniaGeminiKeyProblem.Invalid
        else -> OmniaGeminiKeyProblem.Other
    }
    return OmniaGeminiKeyCheck.Failed(problem, message ?: "HTTP $code")
}

/** A pasted key without what pasting can add: spaces, line breaks, quotes. */
fun cleanGeminiKey(key: String): String = key.filterNot { it.isWhitespace() }.trim('"', '\'', '`')

/** Translation of chats; see [OmniaTranslator]. */
interface OmniaTranslations {
    /** The rooms whose messages are shown translated. */
    val translatedRooms: StateFlow<Set<String>>
    val lastEngine: StateFlow<OmniaTranslationEngine?>
    val status: StateFlow<OmniaTranslationStatus?> get() = MutableStateFlow<OmniaTranslationStatus?>(null)

    /** A Google AI Studio key for Gemini's free tier (no card needed), or null. */
    var geminiKey: String?

    /** Tries [key] (or the saved key when it's blank) with one short translation. */
    suspend fun checkGeminiKey(key: String): OmniaGeminiKeyCheck = OmniaGeminiKeyCheck.Failed(OmniaGeminiKeyProblem.Other, null)
    val targetLanguage: String
    fun setRoomTranslated(roomId: String, translated: Boolean)
    suspend fun detectLanguage(texts: List<String>): String?

    /** Translates [texts] into [target] (by default the reader's language); null where there's nothing to show. */
    suspend fun translate(texts: List<String>, target: String = targetLanguage): List<OmniaTranslated?>

    /** A translation into the reader's language that's already been made, without waiting. */
    fun cachedTranslation(text: String): String?

    /** The language this phone's messages to [roomId] are translated into before sending, if any. */
    fun outgoingLanguage(roomId: String): String?
    fun setOutgoingLanguage(roomId: String, language: String?)

    /** Texts shown translated one message at a time (a message's "Translate"), until the app closes. */
    val translatedMessages: StateFlow<Set<String>> get() = MutableStateFlow(emptySet())
    fun setMessageTranslated(text: String, translated: Boolean) = Unit

    /** Whether a message's menu offers "Translate" (not for stand-ins in tests). */
    val offersMessageTranslation: Boolean get() = false

    /** Whether the "Translate to …" offer of a chat in another language was closed (it isn't offered again). */
    fun isOfferDismissed(roomId: String): Boolean = false
    fun dismissOffer(roomId: String) = Unit

    object None : OmniaTranslations {
        override val translatedRooms: StateFlow<Set<String>> = MutableStateFlow(emptySet())
        override val lastEngine: StateFlow<OmniaTranslationEngine?> = MutableStateFlow(null)
        override var geminiKey: String? = null
        override val targetLanguage: String = "en"
        override fun setRoomTranslated(roomId: String, translated: Boolean) = Unit
        override suspend fun detectLanguage(texts: List<String>): String? = null
        override suspend fun translate(texts: List<String>, target: String): List<OmniaTranslated?> = texts.map { null }
        override fun cachedTranslation(text: String): String? = null
        override fun outgoingLanguage(roomId: String): String? = null
        override fun setOutgoingLanguage(roomId: String, language: String?) = Unit
    }
}

/**
 * Translation like Telegram's: whole chats at a time, into the phone's language (or a chosen one).
 *
 * Uses Telegram's free translation first (through omnia's server, which only passes the texts on); then Gemini when a
 * Google AI Studio key is set (the free tier: it stops at its limits rather than charging, and needs no card), and
 * Google ML Kit on the phone otherwise, or while Gemini's limits are reached. Messages already in the target language
 * aren't sent anywhere. Translations are cached in memory and on the phone
 * ([OmniaTranslationDiskCache]), so they last between launches. Settings (key, language,
 * which chats translate) are kept on this phone.
 */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class OmniaTranslator(
    @ApplicationContext private val context: Context,
    private val sessionStore: SessionStore,
) : OmniaTranslations {
    private val preferences = context.getSharedPreferences("omnia_translation", Context.MODE_PRIVATE)
    private val cache = LruCache<String, OmniaTranslated>(4000)
    private val diskCache = OmniaTranslationDiskCache(File(context.noBackupFilesDir, "omnia_translations.jsonl")).also { it.preload() }

    /**
     * From memory, or else from the phone's saved translations (then kept in memory). Never reads the disk: until the
     * saved ones have loaded (in the background, from start) only memory answers; [translateCached] waits for them.
     */
    private fun cached(key: String): OmniaTranslated? = cache.get(key) ?: diskCache.getIfLoaded(key)?.also { cache.put(key, it) }

    private val _translatedRooms = MutableStateFlow(preferences.getStringSet(ROOMS_KEY, emptySet()).orEmpty().toSet())

    override val translatedRooms: StateFlow<Set<String>> = _translatedRooms

    private val _lastEngine = MutableStateFlow<OmniaTranslationEngine?>(null)
    override val lastEngine: StateFlow<OmniaTranslationEngine?> = _lastEngine

    private val _status = MutableStateFlow<OmniaTranslationStatus?>(null)
    override val status: StateFlow<OmniaTranslationStatus?> = _status

    // Kept open for the app's life: closing a translator can stop its model's download half way.
    private val phoneTranslators = mutableMapOf<Pair<String, String>, Translator>()
    private val modelDownloads = mutableMapOf<Pair<String, String>, Task<Void>>()

    // Until when Telegram (it asked to wait, or the server couldn't be reached) and Gemini (its free limits) aren't asked.
    @Volatile private var telegramPausedUntil = 0L
    @Volatile private var geminiPausedUntil = 0L

    // Encrypted with an Android Keystore key; a plaintext key saved by an older version is moved over when first read.
    private val geminiKeyStore = OmniaSecretPreference(
        prefs = preferences.asOmniaStringPrefs(),
        encryptedKey = GEMINI_KEY_ENCRYPTED,
        legacyKey = GEMINI_KEY,
        cipher = OmniaAesGcmSecretCipher { omniaKeystoreAesKey(GEMINI_KEY_ALIAS) },
    )

    override var geminiKey: String?
        get() = geminiKeyStore.get()?.takeIf { it.isNotBlank() }
        set(value) {
            geminiKeyStore.set(value?.let(::cleanGeminiKey)?.ifEmpty { null })
            geminiPausedUntil = 0L
        }

    /** The language to translate into: a two-letter code, by default the phone's. */
    override val targetLanguage: String
        get() = preferences.getString(TARGET_KEY, null) ?: Locale.getDefault().language

    override fun setRoomTranslated(roomId: String, translated: Boolean) {
        val rooms = if (translated) _translatedRooms.value + roomId else _translatedRooms.value - roomId
        _translatedRooms.value = rooms
        preferences.edit().putStringSet(ROOMS_KEY, rooms).apply()
    }

    /** The language most of [texts] are in, or null if it can't tell. Never throws: a translation problem must not crash the chat. */
    override suspend fun detectLanguage(texts: List<String>): String? = withContext(Dispatchers.Default) {
        val identifier = runCatching { LanguageIdentification.getClient() }
            .onFailure { Timber.e(it, "On-phone language detection isn't available") }
            .getOrNull() ?: return@withContext null
        try {
            texts.filter { it.length >= MIN_DETECT_LENGTH }
                .mapNotNull { text -> identifier.identifyOrNull(text) }
                .groupingBy { it }
                .eachCount()
                .maxByOrNull { it.value }
                ?.key
                // Short messages often can't be told apart one by one; together they usually can.
                ?: identifier.identifyOrNull(texts.joinToString("\n"))
        } finally {
            identifier.close()
        }
    }

    /** Translates [texts] into [targetLanguage]; a text that can't be translated (or needn't be) gives null. */
    override suspend fun translate(texts: List<String>, target: String): List<OmniaTranslated?> = try {
        translateCached(texts, target)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        // Never throws: a translation problem must not crash the chat.
        Timber.e(e, "Translation failed")
        _status.value = OmniaTranslationStatus.Failed(e.describe())
        texts.map { null }
    }

    override fun cachedTranslation(text: String): String? {
        return cached(cacheKey(text, targetLanguage))?.takeIf { it.isUseful(text, targetLanguage) }?.text
    }

    override fun outgoingLanguage(roomId: String): String? = preferences.getString(OUTGOING_KEY_PREFIX + roomId, null)

    private val _translatedMessages = MutableStateFlow<Set<String>>(emptySet())
    override val translatedMessages: StateFlow<Set<String>> = _translatedMessages

    override fun setMessageTranslated(text: String, translated: Boolean) {
        _translatedMessages.value = if (translated) _translatedMessages.value + text else _translatedMessages.value - text
    }

    override val offersMessageTranslation: Boolean = true

    override fun isOfferDismissed(roomId: String): Boolean = roomId in preferences.getStringSet(OFFER_DISMISSED_KEY, emptySet()).orEmpty()

    override fun dismissOffer(roomId: String) {
        val rooms = preferences.getStringSet(OFFER_DISMISSED_KEY, emptySet()).orEmpty() + roomId
        preferences.edit().putStringSet(OFFER_DISMISSED_KEY, rooms).apply()
    }

    override fun setOutgoingLanguage(roomId: String, language: String?) {
        preferences.edit().apply {
            if (language == null) remove(OUTGOING_KEY_PREFIX + roomId) else putString(OUTGOING_KEY_PREFIX + roomId, language)
        }.apply()
    }

    private suspend fun translateCached(texts: List<String>, target: String): List<OmniaTranslated?> {
        // Off the caller's thread: so nothing saved is translated again just because the file hadn't loaded yet.
        diskCache.awaitLoaded()
        val results = arrayOfNulls<OmniaTranslated>(texts.size)
        val missing = texts.indices.filter { index ->
            val cached = cached(cacheKey(texts[index], target))
            results[index] = cached?.takeIf { it.isUseful(texts[index], target) }
            cached == null
        }
        if (missing.isEmpty()) return results.toList()
        val toTranslate = missing.map { texts[it] }
        // Finished and cached even if the chat screen stops waiting: an answer can take a while, and throwing it away
        // meant asking again (and never showing it) every time new messages loaded.
        withContext(NonCancellable) {
            val translated = omniaTranslateBatch(
                texts = toTranslate,
                target = target,
                identify = ::identifyEach,
                // Telegram first, then Gemini, then the phone: each gets what the ones before didn't translate.
                engines = listOf(
                    { left, leftSources -> translateWithTelegram(left, leftSources, target) },
                    { left, leftSources -> translateWithGemini(left, leftSources, target) },
                    // The languages were identified once for the batch: the phone reuses them.
                    { left, leftSources -> translateOnPhone(left, leftSources, target) },
                ),
            )
            missing.forEachIndexed { i, index ->
                val result = translated[i] ?: return@forEachIndexed
                // Cached even when it's already in the target language, so it isn't sent again.
                cache.put(cacheKey(texts[index], target), result)
                diskCache.put(cacheKey(texts[index], target), result)
                results[index] = result.takeIf { it.isUseful(texts[index], target) }
            }
        }
        return results.toList()
    }

    // A translation worth showing: not of a text already in the target language.
    private fun OmniaTranslated.isUseful(original: String, target: String) =
        !sourceLanguage.equals(target, ignoreCase = true) && text != original

    private fun cacheKey(text: String, target: String) = "$target\u0000$text"

    /** Each text's language, by ML Kit on the phone (null where it can't tell). */
    private suspend fun identifyEach(texts: List<String>): List<String?> = withContext(Dispatchers.Default) {
        runCatching {
            val identifier = LanguageIdentification.getClient()
            try {
                texts.map { identifier.identifyOrNull(it) }
            } finally {
                identifier.close()
            }
        }.getOrElse { texts.map { null } }
    }

    /**
     * Telegram's free per-message translation, through omnia's server (`$homeserver/_omnia/telegram-reactions/translate`,
     * omnia-server's `telegram-reactions` service, signed in with this session's access token), or null to use Gemini or
     * the phone instead. While Telegram asks to wait (or the service isn't set up or reachable), it isn't asked.
     */
    private suspend fun translateWithTelegram(texts: List<String>, sources: List<String?>, target: String): List<OmniaTranslated?>? =
        withContext(Dispatchers.IO) {
            if (System.currentTimeMillis() < telegramPausedUntil) return@withContext null
            val session = sessionStore.getLatestSession() ?: return@withContext null
            // A null answer (Telegram gave no translation for that message) isn't a failure: the caller translates
            // those messages elsewhere, and Telegram is still asked for the next ones. A failed batch stops the rest,
            // but the batches before it keep their translations.
            val outcome = translateTelegramBatches(
                texts = texts,
                sources = sources,
                batchSize = TELEGRAM_BATCH,
                defaultPauseMs = TELEGRAM_RETRY_MS,
            ) { batchTexts ->
                val body = buildJsonObject {
                    putJsonArray("texts") { batchTexts.forEach { add(it) } }
                    put("target", target)
                }.toString()
                val url = URL(session.homeserverUrl.trimEnd('/') + "/_omnia/telegram-reactions/translate")
                val connection = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    doOutput = true
                    connectTimeout = 5_000
                    readTimeout = 60_000
                    setRequestProperty("Authorization", "Bearer ${session.accessToken}")
                    setRequestProperty("Content-Type", "application/json")
                }
                try {
                    connection.outputStream.use { it.write(body.toByteArray()) }
                    when (val code = connection.responseCode) {
                        200 -> TelegramBatchAnswer.Translations(
                            parseTelegramTranslations(connection.readSuccessTextCapped(OmniaReadLimits.JSON_BYTES)),
                        )
                        TOO_MANY_REQUESTS -> {
                            val retryAfter = runCatching {
                                Json.parseToJsonElement(connection.readErrorTextCapped().orEmpty())
                                    .jsonObject["retry_after"]?.jsonPrimitive?.contentOrNull?.toLong()
                            }.getOrNull() ?: (TELEGRAM_RETRY_MS / 1000)
                            TelegramBatchAnswer.Wait(retryAfter * 1000)
                        }
                        else -> error("the server returned $code")
                    }
                } finally {
                    connection.disconnect()
                }
            }
            val failure = outcome.failure
            if (failure != null) {
                val pause = outcome.pauseMs ?: TELEGRAM_RETRY_MS
                Timber.w(failure, "Telegram translation failed; translating elsewhere for ${pause / 1000}s")
                telegramPausedUntil = System.currentTimeMillis() + pause
            }
            if (failure == null || outcome.completedBatches > 0) _lastEngine.value = OmniaTranslationEngine.Telegram
            if (failure == null) _status.value = null
            // Nothing came back before the failure: the others translate everything. Otherwise what did come back is kept.
            if (failure != null && outcome.completedBatches == 0) null else outcome.results
        }

    /**
     * Gemini (Google AI Studio's free tier, with the key set in the chat's translate bar), or null to use the phone
     * instead: no key, an error, or Google's free limits reached (it then isn't asked for a while).
     */
    private suspend fun translateWithGemini(texts: List<String>, sources: List<String?>, target: String): List<OmniaTranslated?>? =
        withContext(Dispatchers.IO) {
            val key = geminiKey ?: return@withContext null
            if (System.currentTimeMillis() < geminiPausedUntil) return@withContext null
            val language = Locale.forLanguageTag(target).getDisplayLanguage(Locale.ENGLISH).ifBlank { target }
            runCatching {
                texts.indices.chunked(GEMINI_BATCH).flatMap { batch ->
                    val body = buildJsonObject {
                        putJsonObject("systemInstruction") {
                            putJsonArray("parts") {
                                addJsonObject {
                                    put(
                                        "text",
                                        "You translate chat messages into $language ($target). You get a JSON array of messages and answer " +
                                            "with a JSON array of their translations: the same length, in the same order. Translate slang and " +
                                            "abbreviations naturally; keep emoji, links, @mentions, names and line breaks. A message already in " +
                                            "$language is returned unchanged.",
                                    )
                                }
                            }
                        }
                        putJsonArray("contents") {
                            addJsonObject {
                                put("role", "user")
                                putJsonArray("parts") {
                                    addJsonObject { put("text", JsonArray(batch.map { JsonPrimitive(texts[it]) }).toString()) }
                                }
                            }
                        }
                        putJsonObject("generationConfig") {
                            put("responseMimeType", "application/json")
                            putJsonObject("responseSchema") {
                                put("type", "ARRAY")
                                putJsonObject("items") { put("type", "STRING") }
                            }
                        }
                        // Chats aren't filtered: a blocked answer would leave messages untranslated.
                        putJsonArray("safetySettings") {
                            listOf("HARASSMENT", "HATE_SPEECH", "SEXUALLY_EXPLICIT", "DANGEROUS_CONTENT").forEach { category ->
                                addJsonObject {
                                    put("category", "HARM_CATEGORY_$category")
                                    put("threshold", "BLOCK_NONE")
                                }
                            }
                        }
                    }.toString()
                    val url = URL("https://generativelanguage.googleapis.com/v1beta/models/$GEMINI_MODEL:generateContent")
                    val connection = (url.openConnection() as HttpURLConnection).apply {
                        requestMethod = "POST"
                        doOutput = true
                        connectTimeout = 10_000
                        readTimeout = 60_000
                        setRequestProperty("x-goog-api-key", key)
                        setRequestProperty("Content-Type", "application/json")
                    }
                    try {
                        connection.outputStream.use { it.write(body.toByteArray()) }
                        when (val code = connection.responseCode) {
                            200 -> parseGemini(connection.readSuccessTextCapped(OmniaReadLimits.JSON_BYTES), batch.map { sources[it] })
                                // An answer of the wrong length can't be matched to the messages: the phone translates them.
                                .takeIf { it.size == batch.size } ?: batch.map { null }
                            TOO_MANY_REQUESTS -> {
                                Timber.i("Gemini's free limit is reached for now; translating on the phone")
                                geminiPausedUntil = System.currentTimeMillis() + GEMINI_LIMIT_PAUSE_MS
                                error("Gemini's free limit reached")
                            }
                            else -> error("Gemini returned $code")
                        }
                    } finally {
                        connection.disconnect()
                    }
                }
            }
                .onSuccess {
                    _lastEngine.value = OmniaTranslationEngine.Gemini
                    _status.value = null
                }
                .onFailure {
                    if (it is CancellationException) throw it
                    Timber.w(it, "Gemini translation failed")
                    geminiPausedUntil = maxOf(geminiPausedUntil, System.currentTimeMillis() + GEMINI_RETRY_MS)
                }
                .getOrNull()
        }

    override suspend fun checkGeminiKey(key: String): OmniaGeminiKeyCheck = withContext(Dispatchers.IO) {
        val tried = cleanGeminiKey(key).ifEmpty { geminiKey } ?: return@withContext OmniaGeminiKeyCheck.Failed(OmniaGeminiKeyProblem.NoKey, null)
        val body = buildJsonObject {
            putJsonArray("contents") {
                addJsonObject {
                    put("role", "user")
                    putJsonArray("parts") {
                        addJsonObject { put("text", "Translate into English, answering with the translation only: Bonjour, comment ça va ?") }
                    }
                }
            }
        }.toString()
        val connection = (URL(
            "https://generativelanguage.googleapis.com/v1beta/models/$GEMINI_MODEL:generateContent"
        ).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 10_000
            readTimeout = 30_000
            setRequestProperty("x-goog-api-key", tried)
            setRequestProperty("Content-Type", "application/json")
        }
        try {
            connection.outputStream.use { it.write(body.toByteArray()) }
            val code = connection.responseCode
            if (code == 200) {
                val answer = Json.parseToJsonElement(connection.readSuccessTextCapped(OmniaReadLimits.JSON_BYTES)).jsonObject["candidates"]
                    ?.jsonArray?.firstOrNull()?.jsonObject?.get("content")?.jsonObject?.get("parts")?.jsonArray
                    ?.joinToString("") { it.jsonObject["text"]?.jsonPrimitive?.contentOrNull.orEmpty() }?.trim()
                if (tried == geminiKey) geminiPausedUntil = 0L
                OmniaGeminiKeyCheck.Works(answer.orEmpty())
            } else {
                geminiKeyProblem(code, connection.readErrorTextCapped())
                    .also { Timber.w("Gemini key test failed: $code ${it.problem}") }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: java.io.IOException) {
            OmniaGeminiKeyCheck.Failed(OmniaGeminiKeyProblem.NoConnection, e.describe())
        } catch (e: Exception) {
            OmniaGeminiKeyCheck.Failed(OmniaGeminiKeyProblem.Other, e.describe())
        } finally {
            connection.disconnect()
        }
    }

    private fun parseGemini(json: String, sources: List<String?>): List<OmniaTranslated?> {
        val text = Json.parseToJsonElement(json).jsonObject["candidates"]?.jsonArray?.firstOrNull()?.jsonObject
            ?.get("content")?.jsonObject?.get("parts")?.jsonArray
            ?.joinToString("") { it.jsonObject["text"]?.jsonPrimitive?.contentOrNull.orEmpty() }
            ?.takeIf { it.isNotBlank() } ?: return emptyList()
        val translations = runCatching { Json.parseToJsonElement(text).jsonArray }.getOrNull() ?: return emptyList()
        return translations.mapIndexed { i, element ->
            (element as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
                ?.let { OmniaTranslated(it, sources.getOrNull(i), OmniaTranslationEngine.Gemini) }
        }
    }

    /**
     * Google ML Kit, on the phone: translates each text with the model of its language, [langs] as found by [identifyEach]
     * for the batch (not identified again here).
     */
    private suspend fun translateOnPhone(texts: List<String>, langs: List<String?>, target: String): List<OmniaTranslated?> = withContext(Dispatchers.Default) {
        val targetLanguage = TranslateLanguage.fromLanguageTag(target) ?: run {
            _status.value = OmniaTranslationStatus.Failed("the phone can't translate into \"$target\"")
            return@withContext texts.map { null }
        }
        val sources = omniaPhoneSources(langs)
        val results = arrayOfNulls<OmniaTranslated>(texts.size)
        var problem: OmniaTranslationStatus? = null
        texts.indices.groupBy { sources[it] }.forEach { (source, indices) ->
            val sourceLanguage = source?.let { TranslateLanguage.fromLanguageTag(it) } ?: return@forEach
            if (sourceLanguage == targetLanguage) return@forEach
            val translator = phoneTranslator(sourceLanguage, targetLanguage)
            try {
                val download = modelDownload(sourceLanguage, targetLanguage, translator)
                if (!download.isComplete) _status.value = OmniaTranslationStatus.Downloading(source)
                download.await()
                indices.forEach { index ->
                    runCatching { translator.translate(texts[index]).await() }
                        .onSuccess { results[index] = OmniaTranslated(it, source, OmniaTranslationEngine.OnPhone) }
                        .onFailure {
                            Timber.w(it, "On-phone translation failed")
                            problem = OmniaTranslationStatus.Failed(it.describe())
                        }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.w(e, "Could not get the $source to $target translation model")
                problem = OmniaTranslationStatus.Failed("couldn't download the ${languageName(source)} model: ${e.describe()}")
            }
        }
        _lastEngine.value = OmniaTranslationEngine.OnPhone
        _status.value = problem
        results.toList()
    }

    private fun phoneTranslator(source: String, target: String): Translator = synchronized(phoneTranslators) {
        phoneTranslators.getOrPut(source to target) {
            Translation.getClient(TranslatorOptions.Builder().setSourceLanguage(source).setTargetLanguage(target).build())
        }
    }

    // One download per language pair, shared by every chat and kept going when the chat that asked for it closes.
    private fun modelDownload(source: String, target: String, translator: Translator): Task<Void> = synchronized(modelDownloads) {
        modelDownloads[source to target]?.takeUnless { it.isComplete && !it.isSuccessful }
            ?: translator.downloadModelIfNeeded(DownloadConditions.Builder().build()).also { modelDownloads[source to target] = it }
    }

    private companion object {
        const val ROOMS_KEY = "rooms"
        const val OUTGOING_KEY_PREFIX = "outgoing_"
        /** Where older versions kept the key in plaintext (only read, to move it over). */
        const val GEMINI_KEY = "gemini_key"
        const val GEMINI_KEY_ENCRYPTED = "gemini_key_encrypted"
        const val GEMINI_KEY_ALIAS = "omnia_translation_gemini_key_v1"
        const val TARGET_KEY = "target"
        const val OFFER_DISMISSED_KEY = "offer_dismissed"

        // Google AI Studio's free tier; the newest stable Flash-Lite as of 2026-10.
        const val GEMINI_MODEL = "gemini-3.5-flash-lite"
        const val GEMINI_BATCH = 25
        const val GEMINI_RETRY_MS = 60 * 1000L
        const val GEMINI_LIMIT_PAUSE_MS = 5 * 60 * 1000L
        const val TELEGRAM_BATCH = 20
        const val TELEGRAM_RETRY_MS = 10 * 60 * 1000L
        const val TOO_MANY_REQUESTS = 429
        const val MIN_DETECT_LENGTH = 8
    }
}

/**
 * One batch through [engines] in order (each gets the texts the ones before didn't translate, with their languages):
 * the languages are identified once, by [identify], and passed on, so no engine identifies them again. A text already
 * in [target] is kept as it is and sent nowhere.
 */
internal suspend fun omniaTranslateBatch(
    texts: List<String>,
    target: String,
    identify: suspend (List<String>) -> List<String?>,
    engines: List<suspend (List<String>, List<String?>) -> List<OmniaTranslated?>?>,
): Array<OmniaTranslated?> {
    val sources = identify(texts)
    val translated = Array(texts.size) { index ->
        OmniaTranslated(texts[index], sources.getOrNull(index)).takeIf { sources.getOrNull(index).equals(target, ignoreCase = true) }
    }
    for (engine in engines) {
        val left = texts.indices.filter { translated[it] == null }
        if (left.isEmpty()) break
        val answer = engine(left.map { texts[it] }, left.map { sources.getOrNull(it) }) ?: continue
        left.forEachIndexed { i, index -> translated[index] = answer.getOrNull(i) }
    }
    return translated
}

/** What one batch sent to Telegram's translation came back as. */
internal sealed interface TelegramBatchAnswer {
    /** The batch's translations, in order; null (or missing, if the answer is short) where there's none. */
    class Translations(val translations: List<String?>) : TelegramBatchAnswer

    /** Telegram asked to wait [retryAfterMs] before the next request. */
    class Wait(val retryAfterMs: Long) : TelegramBatchAnswer
}

/**
 * What [translateTelegramBatches] got: [results] (null where Telegram gave none, or wasn't asked after a failure),
 * how many batches were [completedBatches], and when it stopped early, its [failure] and the [pauseMs] Telegram asked
 * for (null: none asked).
 */
internal class TelegramBatchesOutcome(
    val results: List<OmniaTranslated?>,
    val completedBatches: Int,
    val failure: Throwable?,
    val pauseMs: Long?,
)

/** A `translate` answer's translations: null where there's none; fails when the answer has no `translations` array. */
internal fun parseTelegramTranslations(json: String): List<String?> {
    val translations = Json.parseToJsonElement(json).jsonObject["translations"] as? JsonArray
        ?: error("the server's answer had no translations")
    return translations.map { (it as? JsonPrimitive)?.contentOrNull }
}

/**
 * Sends [texts] to Telegram through [post], [batchSize] at a time. The first batch that is told to wait or fails
 * stops the rest, but the translations of the batches before it are kept in the outcome (the caller translates
 * what's left elsewhere). An answer shorter than its batch leaves the missing ones null.
 */
internal suspend fun translateTelegramBatches(
    texts: List<String>,
    sources: List<String?>,
    batchSize: Int,
    defaultPauseMs: Long,
    post: suspend (List<String>) -> TelegramBatchAnswer,
): TelegramBatchesOutcome {
    val results = arrayOfNulls<OmniaTranslated>(texts.size)
    var completed = 0
    for (batch in texts.indices.chunked(batchSize.coerceAtLeast(1))) {
        val answer = try {
            post(batch.map { texts[it] })
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return TelegramBatchesOutcome(results.toList(), completed, failure = e, pauseMs = defaultPauseMs)
        }
        when (answer) {
            is TelegramBatchAnswer.Wait -> return TelegramBatchesOutcome(
                results = results.toList(),
                completedBatches = completed,
                failure = IllegalStateException("Telegram asked to wait"),
                pauseMs = answer.retryAfterMs,
            )
            is TelegramBatchAnswer.Translations -> {
                batch.forEachIndexed { i, index ->
                    val text = answer.translations.getOrNull(i) ?: return@forEachIndexed
                    results[index] = OmniaTranslated(text, sources.getOrNull(index), OmniaTranslationEngine.Telegram)
                }
                completed++
            }
        }
    }
    return TelegramBatchesOutcome(results.toList(), completed, failure = null, pauseMs = null)
}

/** Each text's language for the phone's translator: one too short to tell is taken to be in the one most others are in. */
internal fun omniaPhoneSources(detected: List<String?>): List<String?> {
    val usual = detected.filterNotNull().groupingBy { it }.eachCount().maxByOrNull { it.value }?.key
    return detected.map { it ?: usual }
}

private suspend fun LanguageIdentifier.identifyOrNull(text: String): String? =
    runCatching { identifyLanguage(text).await() }.getOrNull()?.takeIf { it != "und" }

private fun Throwable.describe(): String = message?.takeIf { it.isNotBlank() } ?: javaClass.simpleName

private fun languageName(code: String): String = Locale.forLanguageTag(code).getDisplayLanguage(Locale.getDefault()).ifBlank { code }

private suspend fun <T> Task<T>.await(): T = suspendCancellableCoroutine { continuation ->
    addOnSuccessListener { continuation.resume(it) }
    addOnFailureListener { continuation.resumeWithException(it) }
    addOnCanceledListener { continuation.cancel() }
}
