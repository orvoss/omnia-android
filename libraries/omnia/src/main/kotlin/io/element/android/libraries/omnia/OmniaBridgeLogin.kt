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
import io.element.android.libraries.sessionstorage.api.SessionStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import timber.log.Timber
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** One way to log in to a network (a bridge's login flow), e.g. "phone" or "qr". */
data class OmniaLoginFlow(val id: String, val name: String, val description: String)

/** What a `user_input` field is, which decides its keyboard and whether it's masked. */
enum class OmniaLoginFieldType {
    Username,
    Password,
    PhoneNumber,
    Email,
    TwoFactorCode,
    Token,
    Url,
    Domain,
    Select,
    CaptchaCode,
    Other;

    companion object {
        fun of(type: String?): OmniaLoginFieldType = when (type) {
            "username" -> Username
            "password" -> Password
            "phone_number" -> PhoneNumber
            "email" -> Email
            "2fa_code" -> TwoFactorCode
            "token" -> Token
            "url" -> Url
            "domain" -> Domain
            "select" -> Select
            "captcha_code" -> CaptchaCode
            else -> Other
        }
    }
}

data class OmniaLoginInputField(
    val type: OmniaLoginFieldType,
    val id: String,
    val name: String,
    val description: String,
    val defaultValue: String,
    val optional: Boolean,
    val pattern: String?,
    val options: List<String>,
)

enum class OmniaDisplayKind { Qr, Emoji, Code, Nothing }

/** Where to find a cookies step's value: [type] is `cookie`, `local_storage`, `request_header`, `request_body` or `special`. */
data class OmniaCookieSource(val type: String, val name: String, val requestUrlRegex: String?, val cookieDomain: String?)

data class OmniaCookieField(val id: String, val required: Boolean, val pattern: String?, val sources: List<OmniaCookieSource>)

data class OmniaInitialCookie(
    val name: String,
    val value: String,
    val domain: String?,
    val path: String?,
    val secure: Boolean,
    val httpOnly: Boolean,
)

/** A step of a bridge login. Every step but [Unsupported] knows the login it belongs to. */
sealed interface OmniaLoginStep {
    val loginId: String?

    data class UserInput(
        override val loginId: String?,
        val stepId: String,
        val instructions: String,
        val fields: List<OmniaLoginInputField>,
    ) : OmniaLoginStep

    data class DisplayAndWait(
        override val loginId: String?,
        val stepId: String,
        val instructions: String,
        val kind: OmniaDisplayKind,
        val data: String,
        val imageUrl: String?,
        val canCancel: Boolean,
    ) : OmniaLoginStep

    data class Cookies(
        override val loginId: String?,
        val stepId: String,
        val instructions: String,
        val url: String,
        val userAgent: String?,
        val initialCookies: List<OmniaInitialCookie>,
        val fields: List<OmniaCookieField>,
        val extractJs: String?,
        val waitForUrlPattern: String?,
        val hidden: Boolean,
    ) : OmniaLoginStep

    data class Complete(override val loginId: String?, val instructions: String, val userLoginId: String?) : OmniaLoginStep

    /** A step the app can't do (`client_http`, `webauthn`, or one it doesn't know); the bot chat can. */
    data class Unsupported(override val loginId: String?, val type: String) : OmniaLoginStep
}

/** A sign-in in omnia's login browser on the server: [viewUrl] is the page that shows it (no token needed). */
data class OmniaLoginBrowserSession(val id: String, val viewUrl: String)

/** A bridge's error answer, or why it couldn't be reached. [message] is for the user. */
class OmniaBridgeException(message: String, val errcode: String? = null, val status: Int? = null, cause: Throwable? = null) : Exception(message, cause)

/**
 * A person on a network, as a bridge's `resolve_identifier`, `create_dm`, `search_users` and `contacts` answers give them
 * (every field is optional there). [dmRoomMxid] is the chat with them when it exists; [mxid] their ghost user.
 */
data class OmniaBridgeContact(
    val id: String?,
    val name: String?,
    val avatarUrl: String?,
    val identifiers: List<String>,
    val mxid: String?,
    val dmRoomMxid: String?,
) {
    /** What to give `create_dm` to message them: their first identifier (phone number, username), else their id. */
    val dmIdentifier: String? get() = identifiers.firstOrNull { it.isNotBlank() } ?: id?.takeIf { it.isNotBlank() }

    /** The name to show: the bridge's, else an identifier. */
    val displayName: String get() = name?.takeIf { it.isNotBlank() } ?: dmIdentifier.orEmpty()
}

/** One logged-in account on a bridged network, read from `v3/whoami` or Discord's `v1/ping`. */
data class OmniaBridgeAccount(
    /** Bridge login ID (passed to `v3/logout/{id}`; `"discord"` for Discord v1). */
    val id: String,
    /** Human-readable label shown to the user (name, phone number, username, or ID). */
    val name: String,
    /** Optional secondary detail (phone/username/email or login ID when different from [name]). */
    val detail: String? = null,
    /** Live connection state reported by the bridge for this login. */
    val state: OmniaLinkState = OmniaLinkState.Unknown,
    /** Bridge's status or error message for this login, if any. */
    val message: String? = null,
)

/** Logging in to the networks through omnia's server, which forwards to the bridges' provisioning API. */
interface OmniaBridgeLogins {
    /** The bridges (`OmniaNetwork.bridge`) the server has set up for app logins, or null if it doesn't answer. */
    suspend fun available(): Set<String>?

    /** Clears cached availability checks so the next call re-queries the server. */
    fun clearCache() {}

    /** Lists the individual logged-in accounts currently on [bridge] (`v3/whoami`, or `v1/ping` for Discord). */
    suspend fun accounts(bridge: String): Result<List<OmniaBridgeAccount>> =
        Result.failure(OmniaBridgeException("not available"))

    suspend fun flows(bridge: String): Result<List<OmniaLoginFlow>>
    suspend fun start(bridge: String, flowId: String): Result<OmniaLoginStep>
    suspend fun submitUserInput(bridge: String, loginId: String, stepId: String, values: Map<String, String>): Result<OmniaLoginStep>
    suspend fun submitCookies(bridge: String, loginId: String, stepId: String, values: Map<String, String>): Result<OmniaLoginStep>

    /** Waits (a long poll, up to minutes) for the user to scan or tap, then gives the next step. */
    suspend fun waitDisplay(bridge: String, loginId: String, stepId: String): Result<OmniaLoginStep>
    suspend fun cancelStep(bridge: String, loginId: String, stepId: String): Result<OmniaLoginStep>

    /** Best effort. */
    suspend fun cancelLogin(bridge: String, loginId: String): Result<Unit>

    /** Discord's older bridge: logs in with a Discord token. */
    suspend fun discordToken(token: String): Result<Unit>

    /**
     * Logs out of every account of [bridge] (the bridge's `whoami` logins, each through `v3/logout`; Discord's older
     * bridge through `v1/logout`). The bridge then stops bridging that network until the next login.
     */
    suspend fun logOut(bridge: String): Result<Unit> = Result.failure(OmniaBridgeException("not available"))

    /** Logs out of one specific account ([loginId]) on [bridge]. */
    suspend fun logOutAccount(bridge: String, loginId: String): Result<Unit> = logOut(bridge)

    /**
     * Asks [bridge] to fetch the media of [eventId], which it sent with [unresolvedMedia] (its
     * `com.beeper.unresolved_media`, see `unresolvedMediaIn`); the bridge then edits the message to carry it. Returns
     * once the edit is sent.
     */
    suspend fun resolveMedia(bridge: String, eventId: String, unresolvedMedia: String): Result<Unit> =
        Result.failure(OmniaBridgeException("not available"))

    /** Looks [identifier] (a phone number, username...) up on [bridge]'s network: who it is, and the chat with them if there is one. */
    suspend fun resolveIdentifier(bridge: String, identifier: String): Result<OmniaBridgeContact> =
        Result.failure(OmniaBridgeException("not available"))

    /** Starts (or finds) the chat with [identifier] on [bridge]'s network; [OmniaBridgeContact.dmRoomMxid] is the room to open. */
    suspend fun createDm(bridge: String, identifier: String): Result<OmniaBridgeContact> =
        Result.failure(OmniaBridgeException("not available"))

    /** Searches [bridge]'s network for people matching [query]. */
    suspend fun searchUsers(bridge: String, query: String): Result<List<OmniaBridgeContact>> =
        Result.failure(OmniaBridgeException("not available"))

    /** The contacts [bridge]'s account has on its network. */
    suspend fun contacts(bridge: String): Result<List<OmniaBridgeContact>> = Result.failure(OmniaBridgeException("not available"))

    /**
     * Whether the server runs omnia's login browser (the `login-browser` service): a browser on the server that a
     * cookies step's website is signed in on instead of a WebView on the phone, so the session the bridge gets was made
     * on the same machine, IP and user agent as the bridge (Facebook locked the account otherwise). Only true when it
     * can sign in to [bridge]'s website (an older server's can't do Discord's); a failure when the server couldn't be
     * asked, which doesn't mean it has none.
     */
    suspend fun loginBrowserAvailable(bridge: String): Result<Boolean> = Result.success(false)

    /** Opens [step]'s website in the login browser at [width] x [height] screen pixels (the view that shows it). */
    suspend fun openLoginBrowser(bridge: String, step: OmniaLoginStep.Cookies, width: Int, height: Int, density: Float): Result<OmniaLoginBrowserSession> =
        Result.failure(OmniaBridgeException("not available"))

    /** Waits (up to a minute) for the sign-in: the step's values once signed in, null while not yet. */
    suspend fun awaitLoginBrowser(sessionId: String): Result<Map<String, String>?> = Result.failure(OmniaBridgeException("not available"))

    /** Best effort. */
    suspend fun closeLoginBrowser(sessionId: String): Result<Unit> = Result.success(Unit)

    /** No app logins (tests, previews). */
    object None : OmniaBridgeLogins {
        private fun <T> unavailable() = Result.failure<T>(OmniaBridgeException("not available"))
        override suspend fun available(): Set<String>? = null
        override suspend fun flows(bridge: String) = unavailable<List<OmniaLoginFlow>>()
        override suspend fun start(bridge: String, flowId: String) = unavailable<OmniaLoginStep>()
        override suspend fun submitUserInput(bridge: String, loginId: String, stepId: String, values: Map<String, String>) =
            unavailable<OmniaLoginStep>()

        override suspend fun submitCookies(bridge: String, loginId: String, stepId: String, values: Map<String, String>) =
            unavailable<OmniaLoginStep>()

        override suspend fun waitDisplay(bridge: String, loginId: String, stepId: String) = unavailable<OmniaLoginStep>()
        override suspend fun cancelStep(bridge: String, loginId: String, stepId: String) = unavailable<OmniaLoginStep>()
        override suspend fun cancelLogin(bridge: String, loginId: String) = unavailable<Unit>()
        override suspend fun discordToken(token: String) = unavailable<Unit>()
    }
}

/**
 * The flows of [bridge], the phone's best first (see [OmniaBridgeLoginParsing.preferredFlows]): a flow listed there
 * comes before the others, in that order; the rest keep the bridge's order. [OmniaBridgeLoginParsing.hiddenFlows] are left out.
 */
fun orderedLoginFlows(bridge: String, flows: List<OmniaLoginFlow>): List<OmniaLoginFlow> {
    val preferred = OmniaBridgeLoginParsing.preferredFlows[bridge].orEmpty()
    val hidden = OmniaBridgeLoginParsing.hiddenFlows[bridge].orEmpty()
    return flows.filter { it.id !in hidden }.withIndex().sortedBy { (index, flow) ->
        val rank = preferred.indexOf(flow.id)
        if (rank >= 0) rank else preferred.size + index
    }.map { it.value }
}

/** The flow to mark "Recommended": the first of [ordered] that [bridge] has a preference for. */
fun recommendedLoginFlow(bridge: String, ordered: List<OmniaLoginFlow>): OmniaLoginFlow? {
    val preferred = OmniaBridgeLoginParsing.preferredFlows[bridge].orEmpty()
    return ordered.firstOrNull { it.id in preferred }
}

object OmniaBridgeLoginParsing {
    /** Per bridge, the login flows best for logging in on a phone, best first. */
    val preferredFlows: Map<String, List<String>> = mapOf(
        "whatsapp" to listOf("phone", "qr"),
        "signal" to listOf("qr"),
        "telegram" to listOf("phone", "qr"),
        "gmessages" to listOf("google", "qr"),
        "linkedin" to listOf("cookies", "password"),
        // Instagram's web login ("instagram-password"): the Android app's ("android") couldn't finish signing in (2026-11-06).
        "instagram" to listOf("instagram-password", "android"),
        "meta" to listOf("facebook", "messenger"),
    )

    /**
     * Per bridge, flows never offered. Messenger's password logins pose as Messenger Lite (an app Meta discontinued)
     * from the server, and Facebook locked the account after each one (2026-11-06).
     */
    val hiddenFlows: Map<String, Set<String>> = mapOf(
        "meta" to setOf("messenger-lite-android", "messenger-lite"),
    )

    /** Per bridge, the flow its Log in starts at once, without a choice, when the bridge offers it. */
    val directFlows: Map<String, String> = mapOf(
        "meta" to "facebook",
    )

    /**
     * Bridges whose cookies step signs in in omnia's login browser on the server, when it's set up, so the website sees
     * the sign-in on the IP the bridge then uses (owner, 2026-11-10: Instagram and LinkedIn too, not only Messenger).
     */
    val loginBrowserBridges: Set<String> = setOf("meta", "instagram", "linkedin")

    /**
     * Discord's website for the login browser: its older bridge has no login steps, so the server knows the page and
     * reads [DISCORD_TOKEN_FIELD] from it by itself (2026-12-31: Discord ends a login made on the phone as soon as the
     * bridge uses it).
     */
    val discordBrowserStep = OmniaLoginStep.Cookies(
        loginId = null,
        stepId = "discord",
        instructions = "",
        url = "",
        userAgent = null,
        initialCookies = emptyList(),
        fields = emptyList(),
        extractJs = null,
        waitForUrlPattern = null,
        hidden = false,
    )

    /** The login browser's value with the account's token, after [discordBrowserStep]. */
    const val DISCORD_TOKEN_FIELD = "token"

    /** The bridges the login browser signs in to, from its health check (`{"ok": true, "bridges": [...]}`). */
    fun parseLoginBrowserBridges(json: String): Set<String> =
        (Json.parseToJsonElement(json).jsonObject["bridges"] as? JsonArray).orEmpty()
            .mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
            .toSet()

    /** The body of the login browser's `open`: the step's website and what to read from it, and the view's size. */
    fun loginBrowserOpenBody(bridge: String, step: OmniaLoginStep.Cookies, width: Int, height: Int, density: Float): String = buildJsonObject {
        put("bridge", bridge)
        put("url", step.url)
        step.userAgent?.let { put("user_agent", it) }
        step.waitForUrlPattern?.let { put("wait_for_url_pattern", it) }
        put("fields", JsonArray(step.fields.map { field ->
            buildJsonObject {
                put("id", field.id)
                put("required", field.required)
                field.pattern?.let { put("pattern", it) }
                put("sources", JsonArray(field.sources.map { source ->
                    buildJsonObject {
                        put("type", source.type)
                        put("name", source.name)
                        source.cookieDomain?.let { put("cookie_domain", it) }
                        source.requestUrlRegex?.let { put("request_url_regex", it) }
                    }
                }))
            }
        }))
        put("width", width)
        put("height", height)
        put("density", density)
    }.toString()

    /** The login browser's `open` answer: its session and the view's path (relative to the service). */
    fun parseLoginBrowserSession(json: String, serviceUrl: String): OmniaLoginBrowserSession {
        val root = Json.parseToJsonElement(json).jsonObject
        val id = root.string("session") ?: error("no session")
        return OmniaLoginBrowserSession(id, serviceUrl.trimEnd('/') + "/" + (root.string("view") ?: "view/$id/"))
    }

    /** The login browser's `wait` answer: the values once signed in, null while waiting. */
    fun parseLoginBrowserValues(json: String): Map<String, String>? {
        val values = Json.parseToJsonElement(json).jsonObject["values"] as? JsonObject ?: return null
        return values.mapNotNull { (key, value) -> (value as? JsonPrimitive)?.contentOrNull?.let { key to it } }.toMap()
    }

    /** One person of a new-chat answer (`{"id", "name", "avatar_url", "identifiers", "mxid", "dm_room_mxid"}`, all optional). */
    fun parseContact(json: String): OmniaBridgeContact = contactOf(Json.parseToJsonElement(json).jsonObject)

    /** The people in the array [key] of an answer: `search_users`' `results`, `contacts`' `contacts`. */
    fun parseContacts(json: String, key: String): List<OmniaBridgeContact> =
        Json.parseToJsonElement(json).jsonObject.objects(key).map(::contactOf)

    /** The body of `search_users`. */
    fun searchBody(query: String): String = buildJsonObject { put("query", query) }.toString()

    private fun contactOf(root: JsonObject) = OmniaBridgeContact(
        id = root.string("id")?.takeIf { it.isNotEmpty() },
        name = root.string("name")?.takeIf { it.isNotEmpty() },
        avatarUrl = root.string("avatar_url")?.takeIf { it.isNotEmpty() },
        identifiers = (root["identifiers"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.takeIf { s -> s.isNotEmpty() } },
        mxid = root.string("mxid")?.takeIf { it.isNotEmpty() },
        dmRoomMxid = root.string("dm_room_mxid")?.takeIf { it.isNotEmpty() },
    )

    private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
    private fun JsonObject.bool(key: String): Boolean = (this[key] as? JsonPrimitive)?.booleanOrNull == true
    private fun JsonObject.objects(key: String): List<JsonObject> = (this[key] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()

    fun parseFlows(json: String): List<OmniaLoginFlow> {
        val root = Json.parseToJsonElement(json).jsonObject
        return root.objects("flows").mapNotNull { flow ->
            val id = flow.string("id") ?: return@mapNotNull null
            OmniaLoginFlow(id = id, name = flow.string("name") ?: id, description = flow.string("description").orEmpty())
        }
    }

    /** The bridge names from the root's `{"ok": true, "bridges": [...]}`. */
    fun parseBridges(json: String): Set<String> {
        val root = Json.parseToJsonElement(json).jsonObject
        return (root["bridges"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.toSet()
    }

    /** The ids of the logins in a bridge's `v3/whoami` answer (`{"logins": [{"id": ...}]}`). */
    fun parseLoginIds(json: String): List<String> = parseWhoamiAccounts(json).map { it.id }

    /** The individual logins in a v3 bridge's `v3/whoami` response. */
    fun parseWhoamiAccounts(json: String): List<OmniaBridgeAccount> {
        val root = Json.parseToJsonElement(json).jsonObject
        return root.objects("logins").mapNotNull { login ->
            val id = login.string("id")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val profile = (login["profile"] as? JsonObject) ?: (login["remote_profile"] as? JsonObject)
            val stateObj = login["state"] as? JsonObject
            val remoteName = login.string("name")
                ?: stateObj?.string("remote_name")
                ?: profile?.string("name")
            val phone = profile?.string("phone")?.takeIf { it.isNotBlank() }
            val username = profile?.string("username")?.takeIf { it.isNotBlank() }
            val email = profile?.string("email")?.takeIf { it.isNotBlank() }
            val displayName = remoteName?.takeIf { it.isNotBlank() } ?: username ?: phone ?: email ?: id
            val detail = listOfNotNull(phone, username, email, id)
                .firstOrNull { it.isNotBlank() && it != displayName }
            val stateEvent = stateObj?.string("state_event")
                ?: stateObj?.string("state")
                ?: login.string("state_event")
            val errorCode = stateObj?.string("error")
            val message = stateObj?.string("message")?.takeIf { it.isNotBlank() }
                ?: stateObj?.string("reason")?.takeIf { it.isNotBlank() }
                ?: login.string("state_reason")?.takeIf { it.isNotBlank() }
            OmniaBridgeAccount(
                id = id,
                name = displayName,
                detail = detail,
                state = OmniaServiceStatus.linkStateOf(stateEvent, error = errorCode),
                message = message,
            )
        }
    }

    /** The logged-in Discord account from mautrix-discord's `v1/ping` response, or empty if not logged in. */
    fun parseDiscordPingAccounts(json: String): List<OmniaBridgeAccount> {
        val root = Json.parseToJsonElement(json).jsonObject
        val discord = (root["discord"] as? JsonObject) ?: (root["Discord"] as? JsonObject) ?: return emptyList()
        val id = discord.string("id")?.takeIf { it.isNotBlank() }
        val loggedIn = (discord["logged_in"] as? JsonPrimitive)?.booleanOrNull
        val connected = (discord["connected"] as? JsonPrimitive)?.booleanOrNull == true
        if (loggedIn == false && id == null) return emptyList()
        val username = discord.string("username")?.takeIf { it.isNotBlank() }
            ?: discord.string("tag")?.takeIf { it.isNotBlank() }
            ?: discord.string("name")?.takeIf { it.isNotBlank() }
        val accountId = id ?: "discord"
        val displayName = username ?: id ?: "Discord"
        val detail = id?.takeIf { it != displayName }
        val state = when {
            connected -> OmniaLinkState.Connected
            loggedIn == true -> OmniaLinkState.Reconnecting
            loggedIn == false -> OmniaLinkState.NeedsLogin
            else -> OmniaLinkState.Unknown
        }
        return listOf(OmniaBridgeAccount(id = accountId, name = displayName, detail = detail, state = state))
    }

    /** A step object; [fallbackLoginId] is used when it carries no `login_id` (answers to later steps may not). */
    fun parseStep(json: String, fallbackLoginId: String? = null): OmniaLoginStep {
        val root = Json.parseToJsonElement(json).jsonObject
        val loginId = root.string("login_id") ?: fallbackLoginId
        val stepId = root.string("step_id").orEmpty()
        val instructions = root.string("instructions").orEmpty()
        return when (val type = root.string("type")) {
            "user_input" -> {
                val fields = (root["user_input"] as? JsonObject)?.objects("fields").orEmpty().mapNotNull { field ->
                    val id = field.string("id") ?: return@mapNotNull null
                    OmniaLoginInputField(
                        type = OmniaLoginFieldType.of(field.string("type")),
                        id = id,
                        name = field.string("name") ?: id,
                        description = field.string("description").orEmpty(),
                        defaultValue = field.string("default_value").orEmpty(),
                        optional = field.bool("optional"),
                        pattern = field.string("pattern")?.takeIf { it.isNotEmpty() },
                        options = (field["options"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull },
                    )
                }
                OmniaLoginStep.UserInput(loginId, stepId, instructions, fields)
            }
            "display_and_wait" -> {
                val display = root["display_and_wait"] as? JsonObject
                OmniaLoginStep.DisplayAndWait(
                    loginId = loginId,
                    stepId = stepId,
                    instructions = instructions,
                    kind = when (display?.string("type")) {
                        "qr" -> OmniaDisplayKind.Qr
                        "emoji" -> OmniaDisplayKind.Emoji
                        "code" -> OmniaDisplayKind.Code
                        else -> OmniaDisplayKind.Nothing
                    },
                    data = display?.string("data").orEmpty(),
                    imageUrl = display?.string("image_url")?.takeIf { it.isNotEmpty() },
                    canCancel = display?.bool("can_cancel") == true,
                )
            }
            "cookies" -> {
                val cookies = root["cookies"] as? JsonObject ?: return OmniaLoginStep.Unsupported(loginId, type)
                OmniaLoginStep.Cookies(
                    loginId = loginId,
                    stepId = stepId,
                    instructions = instructions,
                    url = cookies.string("url").orEmpty(),
                    userAgent = cookies.string("user_agent")?.takeIf { it.isNotEmpty() },
                    initialCookies = cookies.objects("initial_cookies").mapNotNull { cookie ->
                        OmniaInitialCookie(
                            name = cookie.string("name") ?: return@mapNotNull null,
                            value = cookie.string("value").orEmpty(),
                            domain = cookie.string("domain")?.takeIf { it.isNotEmpty() },
                            path = cookie.string("path")?.takeIf { it.isNotEmpty() },
                            secure = cookie.bool("secure"),
                            httpOnly = cookie.bool("http_only"),
                        )
                    },
                    fields = cookies.objects("fields").mapNotNull { field ->
                        OmniaCookieField(
                            id = field.string("id") ?: return@mapNotNull null,
                            required = field.bool("required"),
                            pattern = field.string("pattern")?.takeIf { it.isNotEmpty() },
                            sources = field.objects("sources").mapNotNull { source ->
                                OmniaCookieSource(
                                    type = source.string("type") ?: return@mapNotNull null,
                                    name = source.string("name").orEmpty(),
                                    requestUrlRegex = source.string("request_url_regex")?.takeIf { it.isNotEmpty() },
                                    cookieDomain = source.string("cookie_domain")?.takeIf { it.isNotEmpty() },
                                )
                            },
                        )
                    },
                    extractJs = cookies.string("extract_js")?.takeIf { it.isNotBlank() },
                    waitForUrlPattern = cookies.string("wait_for_url_pattern")?.takeIf { it.isNotEmpty() },
                    hidden = cookies.bool("hidden"),
                )
            }
            "complete" -> OmniaLoginStep.Complete(
                loginId = loginId,
                instructions = instructions,
                userLoginId = (root["complete"] as? JsonObject)?.string("user_login_id"),
            )
            else -> OmniaLoginStep.Unsupported(loginId, type.orEmpty())
        }
    }

    /** The user-facing message of an error body (`{"errcode", "error"}`); [status] is used when it has none. */
    fun parseError(body: String?, status: Int): OmniaBridgeException {
        val parsed = runCatching { Json.parseToJsonElement(body.orEmpty()).jsonObject }.getOrNull()
        val message = parsed?.string("error")?.takeIf { it.isNotBlank() }
        return OmniaBridgeException(message ?: "the server returned $status", parsed?.string("errcode"), status)
    }
}

@SingleIn(SessionScope::class)
@ContributesBinding(SessionScope::class)
class OmniaServerBridgeLogins(
    private val client: MatrixClient,
    private val sessionStore: SessionStore,
) : OmniaBridgeLogins {
    @Volatile
    private var availableCache: Set<String>? = null

    override suspend fun available(): Set<String>? {
        availableCache?.let { return it }
        val bridges = request("GET", "", null, readTimeoutMs = 8_000)
            .mapCatching { OmniaBridgeLoginParsing.parseBridges(it) }
            .onFailure { Timber.w(it, "Omnia's server has no app logins") }
            .getOrNull()
        // Only a positive answer is kept: the server may be unreachable now and fine later.
        if (!bridges.isNullOrEmpty()) availableCache = bridges
        return bridges
    }

    override suspend fun flows(bridge: String) =
        request("GET", "$bridge/v3/login/flows", null).mapCatching { OmniaBridgeLoginParsing.parseFlows(it) }

    override suspend fun start(bridge: String, flowId: String) =
        request("POST", "$bridge/v3/login/start/${segment(flowId)}", "{}").mapCatching { OmniaBridgeLoginParsing.parseStep(it) }

    override suspend fun submitUserInput(bridge: String, loginId: String, stepId: String, values: Map<String, String>) =
        step(bridge, loginId, stepId, "user_input", values)

    override suspend fun submitCookies(bridge: String, loginId: String, stepId: String, values: Map<String, String>) =
        step(bridge, loginId, stepId, "cookies", values)

    override suspend fun waitDisplay(bridge: String, loginId: String, stepId: String) =
        step(bridge, loginId, stepId, "display_and_wait", emptyMap(), readTimeoutMs = WAIT_TIMEOUT_MS)

    override suspend fun cancelStep(bridge: String, loginId: String, stepId: String) = step(bridge, loginId, stepId, "cancel", emptyMap())

    override suspend fun cancelLogin(bridge: String, loginId: String) =
        request("POST", "$bridge/v3/login/cancel/${segment(loginId)}", "{}", readTimeoutMs = 10_000).map { }

    override suspend fun discordToken(token: String) = request(
        "POST",
        "discord/v1/login/token",
        buildJsonObject { put("token", token) }.toString(),
        // The server watches the new login for a while before it says it worked.
        readTimeoutMs = 60_000,
    ).map { }

    override fun clearCache() {
        availableCache = null
        loginBrowserCache = null
    }

    override suspend fun accounts(bridge: String): Result<List<OmniaBridgeAccount>> = if (bridge == "discord") {
        request("GET", "discord/v1/ping", null).mapCatching { OmniaBridgeLoginParsing.parseDiscordPingAccounts(it) }
    } else {
        request("GET", "$bridge/v3/whoami", null).mapCatching { OmniaBridgeLoginParsing.parseWhoamiAccounts(it) }
    }

    override suspend fun logOut(bridge: String): Result<Unit> {
        if (bridge == "discord") return request("POST", "discord/v1/logout", "{}").map { }
        val ids = request("GET", "$bridge/v3/whoami", null).mapCatching { OmniaBridgeLoginParsing.parseLoginIds(it) }
            .getOrElse { return Result.failure(it) }
        for (id in ids) {
            request("POST", "$bridge/v3/logout/${segment(id)}", "{}").onFailure { return Result.failure(it) }
        }
        return Result.success(Unit)
    }

    override suspend fun logOutAccount(bridge: String, loginId: String): Result<Unit> = if (bridge == "discord") {
        request("POST", "discord/v1/logout", "{}").map { }
    } else {
        request("POST", "$bridge/v3/logout/${segment(loginId)}", "{}").map { }
    }

    override suspend fun resolveIdentifier(bridge: String, identifier: String) =
        request("GET", "$bridge/v3/resolve_identifier/${segment(identifier)}", null, readTimeoutMs = 45_000)
            .mapCatching { OmniaBridgeLoginParsing.parseContact(it) }

    override suspend fun createDm(bridge: String, identifier: String) =
        request("POST", "$bridge/v3/create_dm/${segment(identifier)}", "{}", readTimeoutMs = 90_000)
            .mapCatching { OmniaBridgeLoginParsing.parseContact(it) }

    override suspend fun searchUsers(bridge: String, query: String) =
        request("POST", "$bridge/v3/search_users", OmniaBridgeLoginParsing.searchBody(query), readTimeoutMs = 45_000)
            .mapCatching { OmniaBridgeLoginParsing.parseContacts(it, "results") }

    override suspend fun contacts(bridge: String) =
        request("GET", "$bridge/v3/contacts", null, readTimeoutMs = 45_000)
            .mapCatching { OmniaBridgeLoginParsing.parseContacts(it, "contacts") }

    @Volatile
    private var loginBrowserCache: Set<String>? = null

    override suspend fun loginBrowserAvailable(bridge: String): Result<Boolean> {
        loginBrowserCache?.let { if (bridge in it) return Result.success(true) }
        val bridges = request("GET", "", null, readTimeoutMs = 8_000, service = LOGIN_BROWSER)
            .mapCatching { OmniaBridgeLoginParsing.parseLoginBrowserBridges(it) }
            .getOrElse {
                // Not found: the server doesn't run it.
                if ((it as? OmniaBridgeException)?.status == 404) return Result.success(false)
                Timber.w("Could not ask for the login browser: ${it.javaClass.simpleName}")
                return Result.failure(it)
            }
        // Only a positive answer is kept, like available(): the server may be updated later.
        if (bridges.isNotEmpty()) loginBrowserCache = bridges
        return Result.success(bridge in bridges)
    }

    override suspend fun openLoginBrowser(bridge: String, step: OmniaLoginStep.Cookies, width: Int, height: Int, density: Float) = request(
        "POST",
        "open",
        OmniaBridgeLoginParsing.loginBrowserOpenBody(bridge, step, width, height, density),
        readTimeoutMs = 60_000,
        service = LOGIN_BROWSER,
    ).mapCatching { json ->
        val session = sessionStore.getSession(client.sessionId.value) ?: error("not signed in")
        OmniaBridgeLoginParsing.parseLoginBrowserSession(json, session.homeserverUrl.trimEnd('/') + LOGIN_BROWSER)
    }

    override suspend fun awaitLoginBrowser(sessionId: String) =
        request("POST", "session/${segment(sessionId)}/wait", "{}", readTimeoutMs = 90_000, service = LOGIN_BROWSER)
            .mapCatching { OmniaBridgeLoginParsing.parseLoginBrowserValues(it) }

    override suspend fun closeLoginBrowser(sessionId: String) =
        request("POST", "session/${segment(sessionId)}/close", "{}", readTimeoutMs = 10_000, service = LOGIN_BROWSER).map { }

    override suspend fun resolveMedia(bridge: String, eventId: String, unresolvedMedia: String) = request(
        "POST",
        "$bridge/v3/resolve_media/${segment(eventId)}",
        buildJsonObject { put(UNRESOLVED_MEDIA_KEY, Json.parseToJsonElement(unresolvedMedia)) }.toString(),
        readTimeoutMs = 90_000,
    ).map { }

    private suspend fun step(
        bridge: String,
        loginId: String,
        stepId: String,
        type: String,
        values: Map<String, String>,
        readTimeoutMs: Int = 60_000,
    ): Result<OmniaLoginStep> {
        val body = JsonObject(values.mapValues { JsonPrimitive(it.value) }).toString()
        return request("POST", "$bridge/v3/login/step/${segment(loginId)}/${segment(stepId)}/$type", body, readTimeoutMs)
            .mapCatching { OmniaBridgeLoginParsing.parseStep(it, fallbackLoginId = loginId) }
    }

    private fun segment(value: String) = java.net.URLEncoder.encode(value, "UTF-8").replace("+", "%20")

    /** The response body, or an [OmniaBridgeException] with the bridge's own message. Bodies are never logged. */
    private suspend fun request(
        method: String,
        path: String,
        body: String?,
        readTimeoutMs: Int = 30_000,
        service: String = PROVISION,
    ): Result<String> =
        withContext(Dispatchers.IO) {
            val session = sessionStore.getSession(client.sessionId.value) ?: return@withContext Result.failure(OmniaBridgeException("not signed in"))
            try {
                coroutineScope {
                    val url = URL(session.homeserverUrl.trimEnd('/') + service + "/" + path)
                    val connection = (url.openConnection() as HttpURLConnection).apply {
                        requestMethod = method
                        connectTimeout = 8_000
                        readTimeout = readTimeoutMs
                        setRequestProperty("Authorization", "Bearer ${session.accessToken}")
                        if (body != null) {
                            doOutput = true
                            setRequestProperty("Content-Type", "application/json")
                        }
                    }
                    // A blocking read can't be cancelled; closing the connection from here ends it.
                    val watcher = launch {
                        try {
                            awaitCancellation()
                        } finally {
                            connection.disconnect()
                        }
                    }
                    try {
                        if (body != null) connection.outputStream.use { it.write(body.toByteArray()) }
                        val code = connection.responseCode
                        if (code in 200..299) {
                            Result.success(connection.readSuccessTextCapped(OmniaReadLimits.JSON_BYTES))
                        } else {
                            val errorBody = connection.readErrorTextCapped()
                            Timber.w("Bridge login request to ${path.substringBefore('/')} failed with $code")
                            Result.failure(OmniaBridgeLoginParsing.parseError(errorBody, code))
                        }
                    } finally {
                        watcher.cancel()
                        connection.disconnect()
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                Timber.w("Bridge login request to ${path.substringBefore('/')} failed: ${e.javaClass.simpleName}")
                Result.failure(OmniaBridgeException("couldn't reach omnia's server", cause = e))
            } catch (e: Exception) {
                Timber.w("Bridge login request to ${path.substringBefore('/')} failed: ${e.javaClass.simpleName}")
                Result.failure(OmniaBridgeException("something went wrong talking to omnia's server", cause = e))
            }
        }

    private companion object {
        const val PROVISION = "/_omnia/provision"
        const val LOGIN_BROWSER = "/_omnia/login-browser"

        /** A QR or emoji step waits until it's scanned; the server gives up after 11 minutes. */
        const val WAIT_TIMEOUT_MS = 11 * 60_000 + 30_000
    }
}
