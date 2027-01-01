/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.home.impl.omnia

import app.cash.turbine.test
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.omnia.OmniaBridgeException
import io.element.android.libraries.omnia.OmniaBridgeLogins
import io.element.android.libraries.omnia.OmniaDisplayKind
import io.element.android.libraries.omnia.OmniaLoginBrowserSession
import io.element.android.libraries.omnia.OmniaLoginFlow
import io.element.android.libraries.omnia.OmniaLoginStep
import io.element.android.libraries.omnia.OmniaNetwork
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

private class FakeLogins(
    var flows: List<OmniaLoginFlow> = emptyList(),
    var next: MutableList<Result<OmniaLoginStep>> = mutableListOf(),
    val hangWait: Boolean = false,
    val loginBrowser: Boolean = false,
    /** Why the server couldn't be asked for its login browser. */
    val loginBrowserFailure: Throwable? = null,
    /** What the login browser's waits answer, in turn: null while not signed in. */
    val browserValues: MutableList<Map<String, String>?> = mutableListOf(),
    val discordAnswer: Result<Unit> = Result.success(Unit),
) : OmniaBridgeLogins {
    val calls = mutableListOf<String>()
    private fun take(call: String): Result<OmniaLoginStep> {
        calls += call
        return next.removeFirstOrNull() ?: Result.failure(OmniaBridgeException("nothing queued"))
    }

    override suspend fun available() = setOf("whatsapp")
    override suspend fun flows(bridge: String) = Result.success(flows).also { calls += "flows" }
    override suspend fun start(bridge: String, flowId: String) = take("start $flowId")
    override suspend fun submitUserInput(bridge: String, loginId: String, stepId: String, values: Map<String, String>) =
        take("input $loginId/$stepId")

    override suspend fun submitCookies(bridge: String, loginId: String, stepId: String, values: Map<String, String>) = take("cookies")
    override suspend fun waitDisplay(bridge: String, loginId: String, stepId: String): Result<OmniaLoginStep> {
        if (hangWait) {
            calls += "wait $stepId"
            awaitCancellation()
        }
        return take("wait $stepId")
    }

    override suspend fun cancelStep(bridge: String, loginId: String, stepId: String) = take("cancelStep")
    override suspend fun cancelLogin(bridge: String, loginId: String) = Result.success(Unit).also { calls += "cancelLogin $loginId" }
    override suspend fun discordToken(token: String) = discordAnswer.also { calls += "discord $token" }
    override suspend fun loginBrowserAvailable(bridge: String) =
        loginBrowserFailure?.let { Result.failure(it) } ?: Result.success(loginBrowser)

    override suspend fun openLoginBrowser(bridge: String, step: OmniaLoginStep.Cookies, width: Int, height: Int, density: Float) =
        Result.success(OmniaLoginBrowserSession("s1", "https://h/view/s1/")).also { calls += "open $bridge ${width}x$height" }

    override suspend fun awaitLoginBrowser(sessionId: String): Result<Map<String, String>?> {
        calls += "await $sessionId"
        // Nothing queued: still waiting, like the server's long poll.
        if (browserValues.isEmpty()) awaitCancellation()
        return Result.success(browserValues.removeFirst())
    }

    override suspend fun closeLoginBrowser(sessionId: String) = Result.success(Unit).also { calls += "close $sessionId" }
}

class OmniaNetworkLoginModelTest {
    private val inputStep = OmniaLoginStep.UserInput("l1", "phone", "Enter", emptyList())
    private val qrStep = OmniaLoginStep.DisplayAndWait("l1", "qr", "Scan", OmniaDisplayKind.Qr, "data", null, canCancel = true)

    private fun TestScope.model(network: OmniaNetwork, logins: FakeLogins, onExit: () -> Unit = {}) =
        OmniaNetworkLoginModel(network, logins, CoroutineScope(UnconfinedTestDispatcher(testScheduler)), onExit)

    @Test
    fun `several flows are listed with the recommended one`() = runTest {
        val logins = FakeLogins(flows = listOf(OmniaLoginFlow("qr", "QR", ""), OmniaLoginFlow("phone", "Phone", "")))
        val model = model(OmniaNetwork.WhatsApp, logins)
        model.content.test {
            val flows = awaitItem() as OmniaLoginContent.Flows
            assertThat(flows.flows.map { it.id }).containsExactly("phone", "qr").inOrder()
            assertThat(flows.recommended).isEqualTo("phone")
        }
    }

    @Test
    fun `a single flow starts at once and a wait step polls for its answer`() = runTest {
        val logins = FakeLogins(
            flows = listOf(OmniaLoginFlow("qr", "QR", "")),
            next = mutableListOf(Result.success(qrStep), Result.success(OmniaLoginStep.Complete("l1", "Hi", null))),
        )
        val model = model(OmniaNetwork.Signal, logins)
        runCurrent()
        assertThat(model.content.value).isEqualTo(OmniaLoginContent.Complete("Hi"))
        assertThat(logins.calls).containsExactly("flows", "start qr", "wait qr").inOrder()
        // A finished login isn't cancelled when the window closes.
        model.close()
        runCurrent()
        assertThat(logins.calls.none { it.startsWith("cancelLogin") }).isTrue()
    }

    @Test
    fun `input is submitted and a refusal keeps the form with the message`() = runTest {
        val logins = FakeLogins(
            flows = listOf(OmniaLoginFlow("phone", "Phone", "")),
            next = mutableListOf(Result.success(inputStep), Result.failure(OmniaBridgeException("Wrong code")), Result.success(inputStep)),
        )
        val model = model(OmniaNetwork.WhatsApp, logins)
        runCurrent()
        assertThat(model.content.value).isEqualTo(OmniaLoginContent.Input(inputStep))
        model.onEvent(OmniaNetworkLoginEvent.SubmitInput(mapOf("a" to "b")))
        runCurrent()
        assertThat(model.content.value).isEqualTo(OmniaLoginContent.Input(inputStep, submitting = false, error = "Wrong code"))
        assertThat(logins.calls).contains("input l1/phone")
    }

    @Test
    fun `Messenger signs in on facebook com in the server's login browser`() = runTest {
        val cookiesStep = OmniaLoginStep.Cookies("l1", "cookies", "", "https://www.facebook.com/", "UA", emptyList(), emptyList(), null, null, false)
        val logins = FakeLogins(
            // Its password logins are never offered, and facebook.com starts without a choice.
            flows = listOf("messenger-lite-android", "messenger", "facebook").map { OmniaLoginFlow(it, it, "") },
            next = mutableListOf(Result.success(cookiesStep), Result.success(OmniaLoginStep.Complete("l1", "", null))),
            loginBrowser = true,
            browserValues = mutableListOf(null, mapOf("xs" to "1")),
        )
        val model = model(OmniaNetwork.Meta, logins)
        runCurrent()
        assertThat(model.content.value).isEqualTo(OmniaLoginContent.Cookies(cookiesStep, viaServer = true))
        model.onEvent(OmniaNetworkLoginEvent.OpenLoginBrowser(1080, 2000, 2.6f))
        runCurrent()
        assertThat(model.content.value).isEqualTo(OmniaLoginContent.Complete(""))
        assertThat(logins.calls).containsExactly("flows", "start facebook", "open meta 1080x2000", "await s1", "await s1", "cookies").inOrder()
    }

    @Test
    fun `closing the window closes the login browser`() = runTest {
        val cookiesStep = OmniaLoginStep.Cookies("l1", "cookies", "", "https://www.facebook.com/", null, emptyList(), emptyList(), null, null, false)
        val logins = FakeLogins(
            flows = listOf(OmniaLoginFlow("facebook", "facebook.com", "")),
            next = mutableListOf(Result.success(cookiesStep)),
            loginBrowser = true,
        )
        val model = model(OmniaNetwork.Meta, logins)
        runCurrent()
        model.onEvent(OmniaNetworkLoginEvent.OpenLoginBrowser(1080, 2000, 2.6f))
        model.close()
        runCurrent()
        assertThat(logins.calls).contains("close s1")
        assertThat(logins.calls).contains("cancelLogin l1")
    }

    @Test
    fun `closing mid-login cancels it`() = runTest {
        val logins = FakeLogins(
            flows = listOf(OmniaLoginFlow("phone", "Phone", "")),
            next = mutableListOf(Result.success(inputStep)),
        )
        val model = model(OmniaNetwork.WhatsApp, logins)
        runCurrent()
        model.close()
        runCurrent()
        assertThat(logins.calls).contains("cancelLogin l1")
    }

    @Test
    fun `a failure and an unsupported step show the error`() = runTest {
        val failing = FakeLogins(flows = listOf(OmniaLoginFlow("a", "A", "")), next = mutableListOf(Result.failure(OmniaBridgeException("Down"))))
        val model = model(OmniaNetwork.WhatsApp, failing)
        runCurrent()
        assertThat(model.content.value).isEqualTo(OmniaLoginContent.Error("Down"))
        val unsupported = FakeLogins(
            flows = listOf(OmniaLoginFlow("a", "A", "")),
            next = mutableListOf(Result.success(OmniaLoginStep.Unsupported("l1", "webauthn"))),
        )
        val other = model(OmniaNetwork.WhatsApp, unsupported)
        runCurrent()
        assertThat(other.content.value).isEqualTo(OmniaLoginContent.Error(null, unsupported = true))
    }

    @Test
    fun `going back from the only flow's wait step exits`() = runTest {
        var exited = false
        val logins = FakeLogins(
            flows = listOf(OmniaLoginFlow("qr", "QR", "")),
            next = mutableListOf(Result.success(qrStep), Result.success(OmniaLoginStep.Unsupported("l1", "cancelled"))),
            hangWait = true,
        )
        val model = model(OmniaNetwork.Signal, logins) { exited = true }
        runCurrent()
        assertThat(model.content.value).isInstanceOf(OmniaLoginContent.Display::class.java)
        model.onEvent(OmniaNetworkLoginEvent.CancelDisplay)
        runCurrent()
        assertThat(exited).isTrue()
        assertThat(logins.calls).containsExactly("flows", "start qr", "wait qr", "cancelStep").inOrder()
    }

    @Test
    fun `discord offers a web login or a pasted token`() = runTest {
        val logins = FakeLogins()
        val model = model(OmniaNetwork.Discord, logins)
        assertThat(model.content.value).isEqualTo(OmniaLoginContent.DiscordChoice)
        model.onEvent(OmniaNetworkLoginEvent.DiscordToken("  tok  "))
        runCurrent()
        assertThat(model.content.value).isEqualTo(OmniaLoginContent.Complete(""))
        assertThat(logins.calls).containsExactly("discord tok")
    }

    @Test
    fun `discord signs in in the server's login browser`() = runTest {
        val logins = FakeLogins(loginBrowser = true, browserValues = mutableListOf(null, mapOf("token" to "tok")))
        val model = model(OmniaNetwork.Discord, logins)
        model.onEvent(OmniaNetworkLoginEvent.DiscordWeb)
        runCurrent()
        assertThat((model.content.value as OmniaLoginContent.Cookies).viaServer).isTrue()
        model.onEvent(OmniaNetworkLoginEvent.OpenLoginBrowser(1080, 2000, 2.6f))
        runCurrent()
        assertThat(model.content.value).isEqualTo(OmniaLoginContent.Complete(""))
        assertThat(logins.calls).containsExactly("open discord 1080x2000", "await s1", "await s1", "discord tok").inOrder()
    }

    @Test
    fun `a discord login that Discord ends shows why, and trying again starts over`() = runTest {
        val logins = FakeLogins(
            loginBrowser = true,
            browserValues = mutableListOf(mapOf("token" to "tok")),
            discordAnswer = Result.failure(OmniaBridgeException("Discord ended it")),
        )
        val model = model(OmniaNetwork.Discord, logins)
        model.onEvent(OmniaNetworkLoginEvent.DiscordWeb)
        runCurrent()
        model.onEvent(OmniaNetworkLoginEvent.OpenLoginBrowser(1080, 2000, 2.6f))
        runCurrent()
        assertThat(model.content.value).isEqualTo(OmniaLoginContent.Error("Discord ended it"))
        model.onEvent(OmniaNetworkLoginEvent.TryAgain)
        assertThat(model.content.value).isEqualTo(OmniaLoginContent.DiscordChoice)
    }

    @Test
    fun `discord signs in on the phone when the server can't`() = runTest {
        val model = model(OmniaNetwork.Discord, FakeLogins(loginBrowser = false))
        model.onEvent(OmniaNetworkLoginEvent.DiscordWeb)
        runCurrent()
        assertThat(model.content.value).isEqualTo(OmniaLoginContent.DiscordWeb())
    }

    @Test
    fun `discord doesn't sign in on the phone when the server couldn't be asked`() = runTest {
        val model = model(OmniaNetwork.Discord, FakeLogins(loginBrowserFailure = OmniaBridgeException("unreachable")))
        model.onEvent(OmniaNetworkLoginEvent.DiscordWeb)
        runCurrent()
        assertThat(model.content.value).isEqualTo(OmniaLoginContent.Error("unreachable"))
    }
}
