/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import android.content.Context
import androidx.core.content.edit
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import io.element.android.libraries.di.annotations.ApplicationContext
import io.element.android.libraries.sessionstorage.api.SessionData
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import timber.log.Timber
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Runtime Matrix account-data / to-device event namespace for omnia (default `"app.omnia"`, overridden at runtime by
 * `/_omnia/provision/client-config`).
 */
object OmniaNamespace {
    const val DEFAULT = "app.omnia"

    private val _flow = MutableStateFlow(DEFAULT)
    val flow: StateFlow<String> = _flow.asStateFlow()

    val current: String get() = _flow.value

    /** Full Matrix event type for omnia key [suffix], e.g. `"folders"` -> `"<namespace>.folders"`. */
    fun type(suffix: String): String = "$current.$suffix"

    fun set(namespace: String?) {
        _flow.value = clean(namespace)
    }

    fun reset() {
        _flow.value = DEFAULT
    }

    fun clean(raw: String?): String =
        raw?.trim()?.trimEnd('.')?.takeIf { it.isNotEmpty() } ?: DEFAULT
}

/** Firebase project options delivered at runtime by `/_omnia/provision/client-config`. */
data class OmniaFirebaseConfig(
    val projectId: String,
    val apiKey: String,
    val senderId: String,
    val storageBucket: String = "",
    val databaseUrl: String = "",
    val releaseAppId: String = "",
    val debugAppId: String = "",
) {
    fun appId(isDebug: Boolean): String =
        if (isDebug) debugAppId.ifBlank { releaseAppId } else releaseAppId.ifBlank { debugAppId }

    fun isUsable(isDebug: Boolean): Boolean =
        projectId.isNotBlank() && apiKey.isNotBlank() && appId(isDebug).isNotBlank()
}

/** Runtime server and client configuration cached in SharedPreferences. */
data class OmniaServerConfig(
    val baseUrl: String = "",
    val serverName: String = "",
    val namespace: String = OmniaNamespace.DEFAULT,
    val klipyKey: String = "",
    val firebase: OmniaFirebaseConfig? = null,
) {
    val isConfigured: Boolean get() = baseUrl.isNotBlank()
}

/** Parsed response of `GET /_omnia/provision/client-config`. */
data class OmniaRemoteClientConfig(
    val serverName: String? = null,
    val namespace: String? = null,
    val klipyKey: String? = null,
    val firebase: OmniaFirebaseConfig? = null,
)

/** Normalises a user-entered or stored homeserver URL (adds `https://` when no scheme is given, strips trailing `/`). */
fun normalizeOmniaBaseUrl(raw: String): String {
    val trimmed = raw.trim().trimEnd('/')
    if (trimmed.isEmpty()) return ""
    val withScheme = if (trimmed.startsWith("http://", ignoreCase = true) || trimmed.startsWith("https://", ignoreCase = true)) {
        trimmed
    } else {
        "https://$trimmed"
    }
    return withScheme.trimEnd('/')
}

/** Best-effort host (or host:port) extracted from [baseUrl], for fallback display / server name. */
fun omniaHostOf(baseUrl: String): String {
    val normalized = normalizeOmniaBaseUrl(baseUrl)
    if (normalized.isEmpty()) return ""
    return runCatching {
        val uri = URI(normalized)
        val host = uri.host?.takeIf { it.isNotBlank() } ?: return@runCatching normalized.removePrefix("https://").removePrefix("http://")
        if (uri.port > 0) "$host:${uri.port}" else host
    }.getOrElse { normalized.removePrefix("https://").removePrefix("http://") }
}

/** Parses the JSON body of `GET /_omnia/provision/client-config`. */
fun parseOmniaClientConfig(body: String): OmniaRemoteClientConfig? = runCatching {
    val root = Json.parseToJsonElement(body).jsonObject
    val serverName = root["serverName"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
    val namespace = root["namespace"]?.jsonPrimitive?.contentOrNull?.trim()?.trimEnd('.')?.takeIf { it.isNotEmpty() }
    val klipyKey = root["klipyKey"]?.jsonPrimitive?.contentOrNull?.let(OmniaGifs::cleanKey)?.takeIf { it.isNotEmpty() }
    val firebaseObj = root["firebase"] as? JsonObject
    val firebase = firebaseObj?.let { fb ->
        val projectId = fb["projectId"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val apiKey = fb["apiKey"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val senderId = fb["senderId"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val storageBucket = fb["storageBucket"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val databaseUrl = fb["databaseUrl"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val appIds = fb["appIds"] as? JsonObject
        val releaseAppId = appIds?.get("release")?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val debugAppId = appIds?.get("debug")?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        if (projectId.isNotEmpty() && apiKey.isNotEmpty() && (releaseAppId.isNotEmpty() || debugAppId.isNotEmpty())) {
            OmniaFirebaseConfig(
                projectId = projectId,
                apiKey = apiKey,
                senderId = senderId,
                storageBucket = storageBucket,
                databaseUrl = databaseUrl,
                releaseAppId = releaseAppId,
                debugAppId = debugAppId,
            )
        } else {
            null
        }
    }
    OmniaRemoteClientConfig(
        serverName = serverName,
        namespace = namespace,
        klipyKey = klipyKey,
        firebase = firebase,
    )
}.getOrNull()

/**
 * Process-wide SharedPreferences cache for [OmniaServerConfig], loaded in `Application.onCreate` so every omnia
 * component (account data namespace, KLIPY key, Firebase options, push gateway) sees the runtime server config
 * immediately at startup.
 */
object OmniaServerConfigStore {
    private const val PREFERENCES = "omnia_server_config"
    private const val KEY_BASE_URL = "base_url"
    private const val KEY_SERVER_NAME = "server_name"
    private const val KEY_NAMESPACE = "namespace"
    private const val KEY_KLIPY_KEY = "klipy_key"
    private const val KEY_FB_PROJECT_ID = "firebase_project_id"
    private const val KEY_FB_API_KEY = "firebase_api_key"
    private const val KEY_FB_SENDER_ID = "firebase_sender_id"
    private const val KEY_FB_STORAGE_BUCKET = "firebase_storage_bucket"
    private const val KEY_FB_DATABASE_URL = "firebase_database_url"
    private const val KEY_FB_APP_ID_RELEASE = "firebase_app_id_release"
    private const val KEY_FB_APP_ID_DEBUG = "firebase_app_id_debug"

    @Volatile
    private var loaded = false

    private val _flow = MutableStateFlow(OmniaServerConfig())
    val flow: StateFlow<OmniaServerConfig> = _flow.asStateFlow()

    val current: OmniaServerConfig get() = _flow.value

    private val listeners = CopyOnWriteArrayList<(OmniaServerConfig) -> Unit>()

    fun addListener(listener: (OmniaServerConfig) -> Unit) {
        listeners.addIfAbsent(listener)
    }

    fun ensureLoaded(context: Context) {
        if (!loaded) load(context)
    }

    fun load(context: Context): OmniaServerConfig {
        val prefs = context.applicationContext.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
        val baseUrl = normalizeOmniaBaseUrl(prefs.getString(KEY_BASE_URL, null).orEmpty())
        val serverName = prefs.getString(KEY_SERVER_NAME, null)?.trim().orEmpty()
        val namespace = OmniaNamespace.clean(prefs.getString(KEY_NAMESPACE, null))
        val klipyKey = prefs.getString(KEY_KLIPY_KEY, null)?.let(OmniaGifs::cleanKey).orEmpty()
        val fbProjectId = prefs.getString(KEY_FB_PROJECT_ID, null)?.trim().orEmpty()
        val fbApiKey = prefs.getString(KEY_FB_API_KEY, null)?.trim().orEmpty()
        val fbSenderId = prefs.getString(KEY_FB_SENDER_ID, null)?.trim().orEmpty()
        val fbStorageBucket = prefs.getString(KEY_FB_STORAGE_BUCKET, null)?.trim().orEmpty()
        val fbDatabaseUrl = prefs.getString(KEY_FB_DATABASE_URL, null)?.trim().orEmpty()
        val fbReleaseAppId = prefs.getString(KEY_FB_APP_ID_RELEASE, null)?.trim().orEmpty()
        val fbDebugAppId = prefs.getString(KEY_FB_APP_ID_DEBUG, null)?.trim().orEmpty()
        val firebase = if (fbProjectId.isNotEmpty() && fbApiKey.isNotEmpty() && (fbReleaseAppId.isNotEmpty() || fbDebugAppId.isNotEmpty())) {
            OmniaFirebaseConfig(
                projectId = fbProjectId,
                apiKey = fbApiKey,
                senderId = fbSenderId,
                storageBucket = fbStorageBucket,
                databaseUrl = fbDatabaseUrl,
                releaseAppId = fbReleaseAppId,
                debugAppId = fbDebugAppId,
            )
        } else {
            null
        }
        val config = OmniaServerConfig(
            baseUrl = baseUrl,
            serverName = serverName,
            namespace = namespace,
            klipyKey = klipyKey,
            firebase = firebase,
        )
        loaded = true
        _flow.value = config
        OmniaNamespace.set(config.namespace)
        return config
    }

    fun save(context: Context, config: OmniaServerConfig) {
        val normalized = config.copy(
            baseUrl = normalizeOmniaBaseUrl(config.baseUrl),
            serverName = config.serverName.trim(),
            namespace = OmniaNamespace.clean(config.namespace),
            klipyKey = OmniaGifs.cleanKey(config.klipyKey),
        )
        context.applicationContext.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).edit {
            putString(KEY_BASE_URL, normalized.baseUrl)
            putString(KEY_SERVER_NAME, normalized.serverName)
            putString(KEY_NAMESPACE, normalized.namespace)
            putString(KEY_KLIPY_KEY, normalized.klipyKey)
            val fb = normalized.firebase
            if (fb != null) {
                putString(KEY_FB_PROJECT_ID, fb.projectId)
                putString(KEY_FB_API_KEY, fb.apiKey)
                putString(KEY_FB_SENDER_ID, fb.senderId)
                putString(KEY_FB_STORAGE_BUCKET, fb.storageBucket)
                putString(KEY_FB_DATABASE_URL, fb.databaseUrl)
                putString(KEY_FB_APP_ID_RELEASE, fb.releaseAppId)
                putString(KEY_FB_APP_ID_DEBUG, fb.debugAppId)
            } else {
                remove(KEY_FB_PROJECT_ID)
                remove(KEY_FB_API_KEY)
                remove(KEY_FB_SENDER_ID)
                remove(KEY_FB_STORAGE_BUCKET)
                remove(KEY_FB_DATABASE_URL)
                remove(KEY_FB_APP_ID_RELEASE)
                remove(KEY_FB_APP_ID_DEBUG)
            }
        }
        loaded = true
        _flow.value = normalized
        OmniaNamespace.set(normalized.namespace)
        listeners.forEach { listener -> runCatching { listener(normalized) } }
    }

    /** Replaces the in-memory config (for unit tests without SharedPreferences). */
    internal fun setForTest(config: OmniaServerConfig) {
        loaded = true
        _flow.value = config
        OmniaNamespace.set(config.namespace)
    }

    internal fun resetForTest() {
        loaded = false
        _flow.value = OmniaServerConfig()
        OmniaNamespace.reset()
    }
}

/**
 * The homeserver omnia connects to: configured at runtime from the user's homeserver URL and
 * `/_omnia/provision/client-config`, except in the emulator test build (`-Pomnia.e2eHomeserver`,
 * `tools/omnia/e2e`), which signs in to a throwaway local Synapse instead.
 */
interface OmniaServer {
    val serverName: String
    val baseUrl: String
    val namespace: String get() = OmniaNamespace.current
    val klipyKey: String get() = ""
    val firebase: OmniaFirebaseConfig? get() = null
    val isConfigured: Boolean get() = baseUrl.isNotBlank()
    val configFlow: StateFlow<OmniaServerConfig>

    /** True in the emulator test build only. */
    val isE2eTest: Boolean get() = false

    /**
     * Saves [homeserverUrl] and fetches unauthenticated `/_omnia/provision/client-config` for `serverName` and
     * `namespace` before sign-in.
     */
    suspend fun configureFromUrl(homeserverUrl: String): OmniaServerConfig = configFlow.value

    /**
     * Extracts `homeserverUrl` from an active [session] (preserving existing installs across upgrades) and fetches
     * authenticated `/_omnia/provision/client-config` for `serverName`, `namespace`, `klipyKey`, and `firebase`.
     */
    suspend fun syncFromSession(session: SessionData): OmniaServerConfig = configFlow.value
}

/** [OmniaServer] in memory, for unit tests. */
class InMemoryOmniaServer(
    initial: OmniaServerConfig = OmniaServerConfig(),
    override val isE2eTest: Boolean = false,
    private val fetcher: (suspend (baseUrl: String, accessToken: String?) -> OmniaRemoteClientConfig?)? = null,
) : OmniaServer {
    private val _configFlow = MutableStateFlow(initial)
    override val configFlow: StateFlow<OmniaServerConfig> = _configFlow.asStateFlow()
    override val serverName: String get() = _configFlow.value.serverName
    override val baseUrl: String get() = _configFlow.value.baseUrl
    override val namespace: String get() = _configFlow.value.namespace
    override val klipyKey: String get() = _configFlow.value.klipyKey
    override val firebase: OmniaFirebaseConfig? get() = _configFlow.value.firebase

    override suspend fun configureFromUrl(homeserverUrl: String): OmniaServerConfig {
        if (isE2eTest) return _configFlow.value
        val url = normalizeOmniaBaseUrl(homeserverUrl)
        if (url.isEmpty()) return _configFlow.value
        val remote = fetcher?.invoke(url, null)
        val merged = mergeOmniaServerConfig(_configFlow.value, url, fallbackServerName = omniaHostOf(url), remote = remote)
        _configFlow.value = merged
        return merged
    }

    override suspend fun syncFromSession(session: SessionData): OmniaServerConfig {
        if (isE2eTest) return _configFlow.value
        val url = normalizeOmniaBaseUrl(session.homeserverUrl)
        if (url.isEmpty()) return _configFlow.value
        val fallbackName = session.userId.substringAfter(':', "").ifBlank { omniaHostOf(url) }
        val remote = fetcher?.invoke(url, session.accessToken)
        val merged = mergeOmniaServerConfig(_configFlow.value, url, fallbackServerName = fallbackName, remote = remote)
        _configFlow.value = merged
        return merged
    }
}

internal fun mergeOmniaServerConfig(
    existing: OmniaServerConfig,
    normalizedUrl: String,
    fallbackServerName: String,
    remote: OmniaRemoteClientConfig?,
): OmniaServerConfig {
    val sameServer = normalizeOmniaBaseUrl(existing.baseUrl) == normalizedUrl
    val serverName = remote?.serverName
        ?: existing.serverName.takeIf { sameServer && it.isNotBlank() }
        ?: fallbackServerName
    val namespace = remote?.namespace
        ?: if (sameServer) existing.namespace else OmniaNamespace.DEFAULT
    val klipyKey = remote?.klipyKey
        ?: if (sameServer) existing.klipyKey else ""
    val firebase = remote?.firebase
        ?: if (sameServer) existing.firebase else null
    return OmniaServerConfig(
        baseUrl = normalizedUrl,
        serverName = serverName,
        namespace = OmniaNamespace.clean(namespace),
        klipyKey = OmniaGifs.cleanKey(klipyKey),
        firebase = firebase,
    )
}

@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class DefaultOmniaServer(
    @ApplicationContext private val context: Context,
) : OmniaServer {
    // "<server name> <base URL>", set by app/build.gradle.kts from -Pomnia.e2eHomeserver; empty in every shipped build.
    private val e2e = context.getString(R.string.omnia_e2e_homeserver).split(' ').takeIf { it.size == 2 }
    private val e2eConfigFlow = e2e?.let {
        MutableStateFlow(
            OmniaServerConfig(
                baseUrl = normalizeOmniaBaseUrl(it[1]),
                serverName = it[0],
                namespace = OmniaNamespace.DEFAULT,
            )
        )
    }

    init {
        if (e2e == null) {
            OmniaServerConfigStore.ensureLoaded(context)
        }
    }

    override val isE2eTest: Boolean = e2e != null

    override val configFlow: StateFlow<OmniaServerConfig>
        get() = e2eConfigFlow ?: OmniaServerConfigStore.flow

    override val serverName: String get() = configFlow.value.serverName
    override val baseUrl: String get() = configFlow.value.baseUrl
    override val namespace: String get() = configFlow.value.namespace
    override val klipyKey: String get() = configFlow.value.klipyKey
    override val firebase: OmniaFirebaseConfig? get() = configFlow.value.firebase

    override suspend fun configureFromUrl(homeserverUrl: String): OmniaServerConfig {
        if (isE2eTest) return configFlow.value
        val url = normalizeOmniaBaseUrl(homeserverUrl)
        if (url.isEmpty()) return configFlow.value
        val remote = fetchRemoteConfig(url, accessToken = null)
        val merged = mergeOmniaServerConfig(
            existing = OmniaServerConfigStore.current,
            normalizedUrl = url,
            fallbackServerName = omniaHostOf(url),
            remote = remote,
        )
        OmniaServerConfigStore.save(context, merged)
        return merged
    }

    override suspend fun syncFromSession(session: SessionData): OmniaServerConfig {
        if (isE2eTest) return configFlow.value
        val url = normalizeOmniaBaseUrl(session.homeserverUrl)
        if (url.isEmpty()) return configFlow.value
        val fallbackName = session.userId.substringAfter(':', "").ifBlank { omniaHostOf(url) }
        val current = OmniaServerConfigStore.current
        if (!current.isConfigured || normalizeOmniaBaseUrl(current.baseUrl) != url) {
            val bootstrapped = mergeOmniaServerConfig(
                existing = current,
                normalizedUrl = url,
                fallbackServerName = fallbackName,
                remote = null,
            )
            OmniaServerConfigStore.save(context, bootstrapped)
        }
        val remote = fetchRemoteConfig(url, accessToken = session.accessToken) ?: return OmniaServerConfigStore.current
        val merged = mergeOmniaServerConfig(
            existing = OmniaServerConfigStore.current,
            normalizedUrl = url,
            fallbackServerName = fallbackName,
            remote = remote,
        )
        OmniaServerConfigStore.save(context, merged)
        return merged
    }

    private suspend fun fetchRemoteConfig(baseUrl: String, accessToken: String?): OmniaRemoteClientConfig? = withContext(Dispatchers.IO) {
        runCatching {
            val connection = (URL("$baseUrl/_omnia/provision/client-config").openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 5_000
                readTimeout = 8_000
                if (!accessToken.isNullOrBlank()) {
                    setRequestProperty("Authorization", "Bearer $accessToken")
                }
            }
            try {
                val code = connection.responseCode
                if (code !in 200..299) {
                    Timber.d("Omnia client-config fetch returned HTTP %d", code)
                    return@runCatching null
                }
                val text = connection.readSuccessTextCapped(OmniaReadLimits.SMALL_JSON_BYTES)
                parseOmniaClientConfig(text)
            } finally {
                connection.disconnect()
            }
        }.onFailure {
            Timber.d(it, "Omnia client-config fetch failed")
        }.getOrNull()
    }
}
