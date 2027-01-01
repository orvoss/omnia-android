/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.home.impl.omnia

import io.element.android.libraries.omnia.OmniaBridgeLoginParsing
import io.element.android.libraries.omnia.OmniaBridgeLogins
import io.element.android.libraries.omnia.OmniaLoginFlow
import io.element.android.libraries.omnia.OmniaLoginStep
import io.element.android.libraries.omnia.OmniaNetwork
import io.element.android.libraries.omnia.orderedLoginFlows
import io.element.android.libraries.omnia.recommendedLoginFlow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import timber.log.Timber

/** What the in-app login window shows. */
sealed interface OmniaLoginContent {
    data object Loading : OmniaLoginContent

    /** [flows] best first; [recommended] is marked. */
    data class Flows(val flows: List<OmniaLoginFlow>, val recommended: String?) : OmniaLoginContent

    /** [error]: why the last submit was refused (the user can fix the fields and send again). */
    data class Input(val step: OmniaLoginStep.UserInput, val submitting: Boolean = false, val error: String? = null) : OmniaLoginContent
    data class Display(val step: OmniaLoginStep.DisplayAndWait, val cancelling: Boolean = false) : OmniaLoginContent

    /**
     * [viaServer]: the website is signed in on in omnia's login browser on the server, shown by [viewUrl] once it's
     * open, instead of a WebView on the phone.
     */
    data class Cookies(
        val step: OmniaLoginStep.Cookies,
        val submitting: Boolean = false,
        val error: String? = null,
        val viaServer: Boolean = false,
        val viewUrl: String? = null,
    ) : OmniaLoginContent
    data class Complete(val instructions: String) : OmniaLoginContent

    /** [message]: the bridge's own words, null when [unsupported] (a step the app can't do). */
    data class Error(val message: String?, val unsupported: Boolean = false) : OmniaLoginContent

    /** Discord's older bridge has no flows: log in on its website or paste a token. */
    data object DiscordChoice : OmniaLoginContent
    data class DiscordWeb(val submitting: Boolean = false) : OmniaLoginContent
    data class DiscordToken(val submitting: Boolean = false, val error: String? = null) : OmniaLoginContent
}

data class OmniaNetworkLoginState(
    val network: OmniaNetwork,
    val content: OmniaLoginContent,
    val eventSink: (OmniaNetworkLoginEvent) -> Unit,
)

sealed interface OmniaNetworkLoginEvent {
    data class SelectFlow(val flowId: String) : OmniaNetworkLoginEvent
    data class SubmitInput(val values: Map<String, String>) : OmniaNetworkLoginEvent
    data class SubmitCookies(val values: Map<String, String>) : OmniaNetworkLoginEvent

    /** The login browser's view has its size (screen pixels): open the website there. */
    data class OpenLoginBrowser(val width: Int, val height: Int, val density: Float) : OmniaNetworkLoginEvent

    /** The back button of a waiting step that can be cancelled. */
    data object CancelDisplay : OmniaNetworkLoginEvent
    data object TryAgain : OmniaNetworkLoginEvent
    data object DiscordWeb : OmniaNetworkLoginEvent
    data object DiscordPaste : OmniaNetworkLoginEvent
    data class DiscordToken(val token: String) : OmniaNetworkLoginEvent

    /** Closes the window; cancels a login that isn't done. */
    data object Close : OmniaNetworkLoginEvent

    /** The "Done" of a finished login. */
    data object Done : OmniaNetworkLoginEvent

    /** Closes the window and logs in through the bridge bot's chat instead. */
    data object UseBot : OmniaNetworkLoginEvent
}

/**
 * Omnia: the state machine of one in-app login to [network] through [logins]. Runs its work on [scope] (which must
 * outlive the window, as closing it posts the cancel).
 */
class OmniaNetworkLoginModel(
    private val network: OmniaNetwork,
    private val logins: OmniaBridgeLogins,
    private val scope: CoroutineScope,
    /** Asked to close the window, e.g. when going back from the only way to log in. */
    private val onExit: () -> Unit = {},
) {
    private val _content = MutableStateFlow<OmniaLoginContent>(OmniaLoginContent.Loading)
    val content: StateFlow<OmniaLoginContent> = _content

    private val bridge = network.bridge
    private var flows: List<OmniaLoginFlow> = emptyList()
    private var loginId: String? = null
    private var finished = false
    private var closed = false
    private var job: Job? = null

    /** The open sign-in in the server's login browser, closed with the login. */
    private var browserSession: String? = null
    private var openingBrowser = false

    init {
        restart()
    }

    fun onEvent(event: OmniaNetworkLoginEvent) {
        when (event) {
            is OmniaNetworkLoginEvent.SelectFlow -> launchFlow { logins.start(bridge, event.flowId) }
            is OmniaNetworkLoginEvent.SubmitInput -> {
                val current = _content.value as? OmniaLoginContent.Input ?: return
                if (current.submitting) return
                val step = current.step
                _content.value = current.copy(submitting = true, error = null)
                scope.launchStep(onFailure = { _content.value = current.copy(submitting = false, error = it) }) {
                    logins.submitUserInput(bridge, step.loginId ?: loginId.orEmpty(), step.stepId, event.values)
                }
            }
            is OmniaNetworkLoginEvent.SubmitCookies -> {
                val current = _content.value as? OmniaLoginContent.Cookies ?: return
                if (current.submitting) return
                if (network == OmniaNetwork.Discord) {
                    // Its older bridge has no steps to submit to: it takes the token itself.
                    val token = event.values[OmniaBridgeLoginParsing.DISCORD_TOKEN_FIELD]
                    if (token.isNullOrBlank()) _content.value = OmniaLoginContent.Error(null) else onEvent(OmniaNetworkLoginEvent.DiscordToken(token))
                    return
                }
                val step = current.step
                _content.value = current.copy(submitting = true, error = null)
                scope.launchStep(
                    onFailure = {
                        // The login browser's sign-in is over by now: starting again is the way on.
                        _content.value = if (current.viaServer) OmniaLoginContent.Error(it) else current.copy(submitting = false, error = it)
                    },
                ) {
                    logins.submitCookies(bridge, step.loginId ?: loginId.orEmpty(), step.stepId, event.values)
                }
            }
            is OmniaNetworkLoginEvent.OpenLoginBrowser -> openLoginBrowser(event)
            OmniaNetworkLoginEvent.CancelDisplay -> {
                val current = _content.value as? OmniaLoginContent.Display ?: return
                job?.cancel()
                _content.value = current.copy(cancelling = true)
                val id = current.step.loginId ?: loginId
                scope.launch {
                    if (id != null) logins.cancelStep(bridge, id, current.step.stepId)
                    // Back to the choice if there is one, else out of the window; the login is over either way.
                    loginId = null
                    if (flows.size > 1) _content.value = flowChoice() else onExit()
                }
            }
            OmniaNetworkLoginEvent.TryAgain -> {
                cancelOpenLogin()
                restart()
            }
            OmniaNetworkLoginEvent.DiscordWeb -> {
                _content.value = OmniaLoginContent.Loading
                job = scope.launch {
                    // Discord ends a login made on the phone once the bridge uses it from the server (2026-12-30), so
                    // it's made on the server; the phone's WebView is only for servers whose login browser can't.
                    // A server that couldn't be asked is an error: a login made on the phone would only be ended.
                    val viaServer = logins.loginBrowserAvailable(bridge)
                    if (closed) return@launch
                    _content.value = viaServer.fold(
                        onSuccess = { available ->
                            if (available) {
                                OmniaLoginContent.Cookies(OmniaBridgeLoginParsing.discordBrowserStep, viaServer = true)
                            } else {
                                OmniaLoginContent.DiscordWeb()
                            }
                        },
                        onFailure = { OmniaLoginContent.Error(it.message) },
                    )
                }
            }
            OmniaNetworkLoginEvent.DiscordPaste -> _content.value = OmniaLoginContent.DiscordToken()
            is OmniaNetworkLoginEvent.DiscordToken -> {
                val token = event.token.trim().removeSurrounding("\"")
                if (token.isEmpty()) return
                val before = _content.value
                _content.value = when (before) {
                    is OmniaLoginContent.DiscordWeb -> before.copy(submitting = true)
                    is OmniaLoginContent.Cookies -> before.copy(submitting = true)
                    else -> OmniaLoginContent.DiscordToken(submitting = true)
                }
                scope.launch {
                    logins.discordToken(token)
                        .onSuccess { complete(OmniaLoginContent.Complete("")) }
                        .onFailure {
                            Timber.w("Discord login was refused")
                            _content.value = if (before is OmniaLoginContent.DiscordWeb || before is OmniaLoginContent.Cookies) {
                                OmniaLoginContent.Error(it.message)
                            } else {
                                OmniaLoginContent.DiscordToken(error = it.message)
                            }
                        }
                }
            }
            OmniaNetworkLoginEvent.Close, OmniaNetworkLoginEvent.Done, OmniaNetworkLoginEvent.UseBot -> close()
        }
    }

    /** Stops the work and cancels a login that isn't finished, best effort. */
    fun close() {
        if (closed) return
        closed = true
        job?.cancel()
        cancelOpenLogin()
    }

    private fun cancelOpenLogin() {
        closeLoginBrowser()
        val id = loginId
        if (id != null && !finished) {
            scope.launch { logins.cancelLogin(bridge, id).onFailure { Timber.w("Could not cancel the login") } }
        }
        loginId = null
        job?.cancel()
    }

    private fun openLoginBrowser(event: OmniaNetworkLoginEvent.OpenLoginBrowser) {
        val current = _content.value as? OmniaLoginContent.Cookies ?: return
        if (!current.viaServer || current.viewUrl != null || openingBrowser) return
        openingBrowser = true
        job = scope.launch {
            val session = logins.openLoginBrowser(bridge, current.step, event.width, event.height, event.density)
                .getOrElse {
                    openingBrowser = false
                    if (!closed) _content.value = OmniaLoginContent.Error(it.message)
                    return@launch
                }
            openingBrowser = false
            if (closed) {
                logins.closeLoginBrowser(session.id)
                return@launch
            }
            browserSession = session.id
            _content.value = current.copy(viewUrl = session.viewUrl)
            // Long polls until the website is signed in; its values then go to the bridge like the phone's WebView's.
            while (!closed) {
                val values = logins.awaitLoginBrowser(session.id).getOrElse {
                    browserSession = null
                    if (!closed) _content.value = OmniaLoginContent.Error(it.message)
                    return@launch
                }
                if (values != null) {
                    browserSession = null
                    onEvent(OmniaNetworkLoginEvent.SubmitCookies(values))
                    return@launch
                }
            }
        }
    }

    private fun closeLoginBrowser() {
        val session = browserSession ?: return
        browserSession = null
        scope.launch { logins.closeLoginBrowser(session) }
    }

    private fun restart() {
        if (network == OmniaNetwork.Discord) {
            // Discord's older bridge has no login flows.
            _content.value = OmniaLoginContent.DiscordChoice
            return
        }
        _content.value = OmniaLoginContent.Loading
        job?.cancel()
        job = scope.launch {
            logins.flows(bridge)
                .onSuccess { received ->
                    val ordered = orderedLoginFlows(bridge, received)
                    flows = ordered
                    val direct = OmniaBridgeLoginParsing.directFlows[bridge]?.takeIf { id -> ordered.any { it.id == id } }
                    when {
                        ordered.isEmpty() -> _content.value = OmniaLoginContent.Error(null)
                        direct != null -> launchFlow { logins.start(bridge, direct) }
                        ordered.size == 1 -> launchFlow { logins.start(bridge, ordered.single().id) }
                        else -> _content.value = flowChoice()
                    }
                }
                .onFailure { _content.value = OmniaLoginContent.Error(it.message) }
        }
    }

    private fun flowChoice() = OmniaLoginContent.Flows(flows, recommendedLoginFlow(bridge, flows)?.id)

    private fun launchFlow(block: suspend () -> Result<OmniaLoginStep>) {
        _content.value = OmniaLoginContent.Loading
        job = scope.launchStep(onFailure = { _content.value = OmniaLoginContent.Error(it) }, block = block)
    }

    private fun CoroutineScope.launchStep(onFailure: (String?) -> Unit, block: suspend () -> Result<OmniaLoginStep>): Job = launch {
        block()
            .onSuccess { if (!closed) show(it) }
            .onFailure { if (!closed) onFailure(it.message) }
    }

    private fun show(step: OmniaLoginStep) {
        step.loginId?.let { loginId = it }
        when (step) {
            is OmniaLoginStep.UserInput -> _content.value = OmniaLoginContent.Input(step)
            is OmniaLoginStep.Cookies -> if (bridge in OmniaBridgeLoginParsing.loginBrowserBridges) {
                _content.value = OmniaLoginContent.Loading
                job = scope.launch {
                    val viaServer = logins.loginBrowserAvailable(bridge).getOrDefault(false)
                    if (!closed) _content.value = OmniaLoginContent.Cookies(step, viaServer = viaServer)
                }
            } else {
                _content.value = OmniaLoginContent.Cookies(step)
            }
            is OmniaLoginStep.Complete -> complete(OmniaLoginContent.Complete(step.instructions))
            is OmniaLoginStep.Unsupported -> {
                Timber.w("Unsupported login step ${step.type} on $bridge")
                _content.value = OmniaLoginContent.Error(null, unsupported = true)
            }
            is OmniaLoginStep.DisplayAndWait -> {
                _content.value = OmniaLoginContent.Display(step)
                // The long poll starts as soon as the code shows; its answer is the next step.
                val id = step.loginId ?: loginId.orEmpty()
                job = scope.launchStep(onFailure = { _content.value = OmniaLoginContent.Error(it) }) {
                    logins.waitDisplay(bridge, id, step.stepId)
                }
            }
        }
    }

    private fun complete(content: OmniaLoginContent.Complete) {
        finished = true
        _content.value = content
    }
}
