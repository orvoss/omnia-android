/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.di.annotations.SessionCoroutineScope
import io.element.android.libraries.matrix.api.MatrixClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

/** How a network's connection is doing, as its bridge last reported. */
enum class OmniaLinkState {
    Connected,

    /** Reconnecting by itself (a short drop). */
    Reconnecting,

    /** Logged out, or its login stopped working: the user has to log in again. */
    NeedsLogin,
    Error,

    /** No account logged in on this network. */
    NotLoggedIn,

    /** The bridge on the server isn't answering. */
    BridgeDown,

    /** Connected, but no message has come in for much longer than usual: the network may have stopped delivering. */
    Quiet,

    /**
     * Still working, but the phone it runs through needs the user soon, or it stops: WhatsApp's phone not seen for 12
     * days (WhatsApp unlinks it after 14), Google Messages' phone not answering, or not the default SMS app.
     */
    PhoneNeeded,
    Unknown;

    val needsAttention get() = this == NeedsLogin || this == Error || this == BridgeDown || this == Quiet || this == PhoneNeeded
}

/** How omnia is doing overall, for the dot in the chat list's top bar. */
enum class OmniaHealth {
    /** Every logged-in network is connected and the server is reporting. */
    Good,

    /** Something is reconnecting or has gone quiet: probably fine, worth a look if it lasts. */
    Warning,

    /** A network needs the user, a bridge is down, or the server (or the way to it) isn't answering. */
    Problem,

    /** No status yet. */
    Unknown,
}

data class OmniaNetworkHealth(
    val state: OmniaLinkState,
    /** The bridge's explanation, e.g. "Session expired". */
    val message: String? = null,
    /** The account on the network, e.g. a phone number or username. */
    val account: String? = null,
    /** When it got into this state (ms). */
    val since: Long? = null,
    /** When a message from someone on this network last reached the server (ms). */
    val lastMessageAt: Long? = null,
    /** [OmniaLinkState.Quiet]: how often messages usually come in (ms). */
    val usualGapMs: Long? = null,
)

data class OmniaServerStatus(
    val networks: Map<OmniaNetwork, OmniaNetworkHealth>,
    /** When the server's status service last wrote it (ms); it rewrites at least every 10 minutes. */
    val checkedAt: Long?,
) {
    /** The status service hasn't reported for a while: it, Synapse or the server may be down. */
    fun isStale(now: Long = System.currentTimeMillis()) = checkedAt == null || now - checkedAt > STALE_MS

    /** When it will count as stale (ms). */
    val staleAt get() = checkedAt?.plus(STALE_MS)

    /** The worst of the networks someone is logged in to, and the server's own state. */
    fun overall(now: Long = System.currentTimeMillis()): OmniaHealth {
        val states = networks.values.map { it.state }
        return when {
            isStale(now) || states.any { it == OmniaLinkState.NeedsLogin || it == OmniaLinkState.Error || it == OmniaLinkState.BridgeDown } ->
                OmniaHealth.Problem
            states.any { it == OmniaLinkState.Reconnecting || it == OmniaLinkState.Quiet || it == OmniaLinkState.PhoneNeeded } -> OmniaHealth.Warning
            else -> OmniaHealth.Good
        }
    }

    companion object {
        private const val STALE_MS = 25 * 60 * 1000L
    }
}

/**
 * Omnia: the status of each network, written by the server's status service (omnia-server `scripts/omnia-status.py`)
 * to account data `app.omnia.status`:
 * `{"networks": {"<bridge>": {"state": "CONNECTED" | ..., "error", "message", "account", "since", "last_message", "quiet_since",
 * "usual_gap"}}, "bridges": {"<bridge>": {"up": bool}}, "checked": <ms>}`. `quiet_since` is set while a connected network
 * has had no incoming message for much longer than its `usual_gap` (all in ms). Null until it has been read, or if the server doesn't run the service.
 */
@Inject
@SingleIn(SessionScope::class)
class OmniaServiceStatus(
    private val client: MatrixClient,
    @SessionCoroutineScope
    sessionCoroutineScope: CoroutineScope,
) {
    private val _status = MutableStateFlow<OmniaServerStatus?>(null)
    val status: StateFlow<OmniaServerStatus?> = _status

    init {
        sessionCoroutineScope.launch { refresh() }
    }

    /** Reloads it; the server rewrites it whenever something changes (server-first when reachable). */
    suspend fun refresh() {
        client.getLatestOmniaAccountData(EVENT_TYPE, writeSettleActive = false).onSuccess { content -> if (content != null) _status.value = parse(content) }
    }

    companion object {
        val EVENT_TYPE: String get() = OmniaNamespace.type("status")

        /**
         * The bridges' error codes (the state's `error`) for a phone that needs the user before the login stops working
         * (mautrix-whatsapp's and mautrix-gmessages' `BridgeStateErrorCode`s). They come with a connected or
         * reconnecting state, which would otherwise look fine.
         */
        val PHONE_NEEDED_ERRORS = setOf("wa-phone-offline", "gm-phone-not-responding", "gm-not-default-sms-app")

        /** Maps a bridge's state string (and optional error code / quiet marker / bridge health) to [OmniaLinkState]. */
        fun linkStateOf(
            state: String?,
            error: String? = null,
            quietSince: Long? = null,
            bridgeUp: Boolean? = null,
        ): OmniaLinkState = when {
            bridgeUp == false -> OmniaLinkState.BridgeDown
            state in setOf("CONNECTED", "TRANSIENT_DISCONNECT", "CONNECTING", "BACKFILLING") &&
                error in PHONE_NEEDED_ERRORS -> OmniaLinkState.PhoneNeeded
            state == "CONNECTED" && quietSince != null -> OmniaLinkState.Quiet
            else -> when (state) {
                "CONNECTED", "BACKFILLING" -> OmniaLinkState.Connected
                "TRANSIENT_DISCONNECT", "CONNECTING", "STARTING" -> OmniaLinkState.Reconnecting
                "BAD_CREDENTIALS", "LOGGED_OUT" -> OmniaLinkState.NeedsLogin
                "UNKNOWN_ERROR" -> OmniaLinkState.Error
                "NO_LOGIN", "UNCONFIGURED", "RUNNING_UNCONFIGURED" -> OmniaLinkState.NotLoggedIn
                else -> OmniaLinkState.Unknown
            }
        }

        fun parse(content: String): OmniaServerStatus? {
            val json = runCatching { Json.parseToJsonElement(content).jsonObject }.getOrNull() ?: return null
            fun JsonObject.string(key: String) = runCatching { get(key)?.jsonPrimitive?.contentOrNull }.getOrNull()
            fun JsonObject.long(key: String) = runCatching { get(key)?.jsonPrimitive?.longOrNull }.getOrNull()
            val networks = runCatching { json["networks"]?.jsonObject }.getOrNull()
            val bridges = runCatching { json["bridges"]?.jsonObject }.getOrNull()
            val health = OmniaNetwork.entries.mapNotNull { network ->
                val entry = runCatching { networks?.get(network.bridge)?.jsonObject }.getOrNull()
                val bridgeUp = runCatching { bridges?.get(network.bridge)?.jsonObject?.get("up")?.jsonPrimitive?.booleanOrNull }.getOrNull()
                if (entry == null && bridgeUp == null) return@mapNotNull null
                val state = linkStateOf(
                    state = entry?.string("state"),
                    error = entry?.string("error"),
                    quietSince = entry?.long("quiet_since"),
                    bridgeUp = bridgeUp,
                )
                network to OmniaNetworkHealth(
                    state = state,
                    message = entry?.string("message"),
                    account = entry?.string("account"),
                    since = if (state == OmniaLinkState.Quiet) entry?.long("quiet_since") else entry?.long("since"),
                    lastMessageAt = entry?.long("last_message"),
                    usualGapMs = entry?.long("usual_gap"),
                )
            }.toMap()
            return OmniaServerStatus(health, json.long("checked"))
        }
    }
}
