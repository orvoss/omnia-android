/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationManagerCompat
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.di.annotations.SessionCoroutineScope
import io.element.android.libraries.matrix.api.MatrixClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import timber.log.Timber

/** Which of a network's messages notify. */
enum class OmniaNotifyLevel(internal val key: String) {
    All("all"),
    MentionsOnly("mentions"),
    Off("off"),
}

/** The Android notification channel of [this] network's messages (made by push impl's NotificationChannels). */
val OmniaNetwork.notificationChannelId: String get() = "omnia_network_$bridge"

/** Android's settings for [network]'s notification channel, or the app's notification settings until it exists. */
fun Context.openOmniaNetworkChannelSettings(network: OmniaNetwork) {
    val channelExists = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
        NotificationManagerCompat.from(this).getNotificationChannelCompat(network.notificationChannelId) != null
    val intent = if (channelExists) {
        Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_CHANNEL_ID, network.notificationChannelId)
    } else {
        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
    }
    runCatching { startActivity(intent.putExtra(Settings.EXTRA_APP_PACKAGE, packageName).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        .onFailure { Timber.w(it, "Could not open notification settings") }
}

/**
 * Notifications per network: all messages, only mentions and replies, or none. Stored in account data, so every Omnia
 * client follows them, as `{"networks": {"<bridge>": "all" | "mentions" | "off"}}`; a network not listed notifies for all.
 * Applied on the phone by [OmniaNotificationRules].
 */
@Inject
@SingleIn(SessionScope::class)
class OmniaNetworkNotifications(
    private val client: MatrixClient,
    @SessionCoroutineScope
    sessionCoroutineScope: CoroutineScope,
) {
    private val _levels = MutableStateFlow<Map<OmniaNetwork, OmniaNotifyLevel>>(emptyMap())
    val levels: StateFlow<Map<OmniaNetwork, OmniaNotifyLevel>> = _levels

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
                _levels.value = content?.let(::parse).orEmpty().also { OmniaNotificationRules.invalidate() }
                return
            }
        }
        if (loaded) return
        client.getAccountData(EVENT_TYPE)
            .onSuccess { content ->
                loaded = true
                if (content != null) _levels.value = parse(content).also { OmniaNotificationRules.invalidate() }
            }
            .onFailure { Timber.w(it, "Could not load the Omnia network notification settings") }
    }

    /** Reloads from account data, which another Omnia client may have changed (server-first when reachable). */
    suspend fun refresh(): Unit = mutex.withLock {
        val settle = System.currentTimeMillis() - lastWriteAt < WRITE_SETTLE_MS
        client.getLatestOmniaAccountData(EVENT_TYPE, writeSettleActive = settle).onSuccess { content ->
            loaded = true
            _levels.value = content?.let(::parse).orEmpty().also { OmniaNotificationRules.invalidate() }
        }
    }

    suspend fun set(network: OmniaNetwork, level: OmniaNotifyLevel): Result<Unit> = mutex.withLock {
        ensureLoadedLocked(preferServer = true)
        val previous = _levels.value
        val previousWriteAt = lastWriteAt
        val updated = if (level == OmniaNotifyLevel.All) previous - network else previous + (network to level)
        lastWriteAt = System.currentTimeMillis()
        _levels.value = updated.also { OmniaNotificationRules.invalidate() }
        client.setOmniaAccountData(EVENT_TYPE, serialize(updated), SHAPE).onFailure {
            _levels.value = previous.also { OmniaNotificationRules.invalidate() }
            lastWriteAt = previousWriteAt
        }
    }

    companion object {
        val EVENT_TYPE: String get() = OmniaNamespace.type("network_notifications")

        /** What this app writes: anything else in the stored event is kept. */
        internal val SHAPE = OmniaJsonShape.Obj(
            "networks",
            // Networks this app doesn't know are kept.
            fields = mapOf("networks" to OmniaJsonShape.MapOf(keepMissing = { bridge -> OmniaNetwork.entries.none { it.bridge == bridge } })),
        )

        fun parse(content: String): Map<OmniaNetwork, OmniaNotifyLevel> {
            val networks = runCatching { Json.parseToJsonElement(content).jsonObject["networks"]?.jsonObject }.getOrNull() ?: return emptyMap()
            return networks.mapNotNull { (bridge, value) ->
                val network = OmniaNetwork.entries.firstOrNull { it.bridge == bridge }
                val key = runCatching { value.jsonPrimitive.contentOrNull }.getOrNull()
                val level = OmniaNotifyLevel.entries.firstOrNull { it.key == key }
                if (network != null && level != null) network to level else null
            }.toMap()
        }

        fun serialize(levels: Map<OmniaNetwork, OmniaNotifyLevel>): String = buildJsonObject {
            putJsonObject("networks") { levels.forEach { (network, level) -> put(network.bridge, level.key) } }
        }.toString()

        /** Whether a message on [network] stays silent: the network is off, or set to mentions and this isn't one. */
        fun silences(levels: Map<OmniaNetwork, OmniaNotifyLevel>, network: OmniaNetwork?, isMentionOrReply: Boolean): Boolean {
            return when (network?.let { levels[it] }) {
                OmniaNotifyLevel.Off -> true
                OmniaNotifyLevel.MentionsOnly -> !isMentionOrReply
                OmniaNotifyLevel.All, null -> false
            }
        }
    }
}
