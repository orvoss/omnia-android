/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.push.impl.omnia

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.test.FakeMatrixClientProvider
import io.element.android.libraries.push.api.gateway.PushGatewayFailure
import io.element.android.libraries.push.impl.troubleshoot.DiagnosticPushHandler
import io.element.android.libraries.push.test.FakePushService
import io.element.android.libraries.pushproviders.test.FakePushProvider
import io.element.android.libraries.pushstore.test.userpushstore.FakeUserPushStore
import io.element.android.libraries.pushstore.test.userpushstore.FakeUserPushStoreFactory
import io.element.android.libraries.sessionstorage.test.InMemorySessionStore
import io.element.android.libraries.sessionstorage.test.aSessionData
import io.element.android.tests.testutils.lambda.lambdaRecorder
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Test

class OmniaPushSelfTestRunnerTest {
    private data class Report(val ok: Boolean, val recovered: Boolean, val reason: String?)

    @Test
    fun `skips when notifications are disabled for device`() = runTest {
        val reports = mutableListOf<Report>()
        val userPushStore = FakeUserPushStore().apply { setNotificationEnabledForDevice(false) }
        val runner = OmniaPushSelfTestRunner(
            sessionStore = InMemorySessionStore(listOf(aSessionData())),
            pushService = FakePushService(availablePushProviders = listOf(FakePushProvider())),
            diagnosticPushHandler = DiagnosticPushHandler(),
            userPushStoreFactory = FakeUserPushStoreFactory { userPushStore },
            matrixClientProvider = FakeMatrixClientProvider(),
            reporter = { _, ok, recovered, reason ->
                reports += Report(ok, recovered, reason)
                true
            },
        )

        val outcome = runner.runOnce(timeoutMs = 50, healSettleMs = 0)
        assertThat(outcome).isEqualTo(OmniaPushSelfTestOutcome.Skipped)
        assertThat(reports).isEmpty()
    }

    @Test
    fun `reports healthy when loopback push arrives`() = runTest {
        val diagnostic = DiagnosticPushHandler()
        val reports = mutableListOf<Report>()
        val runner = OmniaPushSelfTestRunner(
            sessionStore = InMemorySessionStore(listOf(aSessionData())),
            pushService = FakePushService(
                availablePushProviders = listOf(FakePushProvider()),
                testPushBlock = {
                    launch { diagnostic.handlePush() }
                    true
                },
            ),
            diagnosticPushHandler = diagnostic,
            userPushStoreFactory = FakeUserPushStoreFactory { FakeUserPushStore() },
            matrixClientProvider = FakeMatrixClientProvider(),
            reporter = { _, ok, recovered, reason ->
                reports += Report(ok, recovered, reason)
                true
            },
        )

        val outcome = runner.runOnce(timeoutMs = 500, healSettleMs = 0)
        assertThat(outcome).isEqualTo(OmniaPushSelfTestOutcome.Healthy(recovered = false))
        assertThat(reports).containsExactly(Report(ok = true, recovered = false, reason = null))
    }

    @Test
    fun `skips without reporting on gateway rate limit`() = runTest {
        val reports = mutableListOf<Report>()
        val runner = OmniaPushSelfTestRunner(
            sessionStore = InMemorySessionStore(listOf(aSessionData())),
            pushService = FakePushService(
                availablePushProviders = listOf(FakePushProvider()),
                testPushBlock = { throw PushGatewayFailure.RateLimited() },
            ),
            diagnosticPushHandler = DiagnosticPushHandler(),
            userPushStoreFactory = FakeUserPushStoreFactory { FakeUserPushStore() },
            matrixClientProvider = FakeMatrixClientProvider(),
            reporter = { _, ok, recovered, reason ->
                reports += Report(ok, recovered, reason)
                true
            },
        )

        val outcome = runner.runOnce(timeoutMs = 50, healSettleMs = 0)
        assertThat(outcome).isEqualTo(OmniaPushSelfTestOutcome.Skipped)
        assertThat(reports).isEmpty()
    }

    @Test
    fun `rotates token and re-registers to silently self-heal when first push fails`() = runTest {
        val diagnostic = DiagnosticPushHandler()
        val reports = mutableListOf<Report>()
        val rotateToken = lambdaRecorder<Result<Unit>> { Result.success(Unit) }
        val ensureRegistered = lambdaRecorder<Result<Unit>> { Result.success(Unit) }
        var attempts = 0
        val runner = OmniaPushSelfTestRunner(
            sessionStore = InMemorySessionStore(listOf(aSessionData())),
            pushService = FakePushService(
                availablePushProviders = listOf(
                    FakePushProvider(
                        canRotateTokenResult = { true },
                        rotateTokenLambda = rotateToken,
                    )
                ),
                testPushBlock = {
                    attempts++
                    if (attempts == 1) {
                        throw PushGatewayFailure.PusherRejected()
                    }
                    launch { diagnostic.handlePush() }
                    true
                },
                ensurePusherIsRegisteredResult = ensureRegistered,
            ),
            diagnosticPushHandler = diagnostic,
            userPushStoreFactory = FakeUserPushStoreFactory { FakeUserPushStore() },
            matrixClientProvider = FakeMatrixClientProvider(),
            reporter = { _, ok, recovered, reason ->
                reports += Report(ok, recovered, reason)
                true
            },
        )

        val outcome = runner.runOnce(timeoutMs = 500, healSettleMs = 0)
        assertThat(outcome).isEqualTo(OmniaPushSelfTestOutcome.Healthy(recovered = true))
        rotateToken.assertions().isCalledOnce()
        ensureRegistered.assertions().isCalledOnce()
        assertThat(reports).containsExactly(Report(ok = true, recovered = true, reason = null))
    }

    @Test
    fun `reports failure when retry after self-heal also times out`() = runTest {
        val reports = mutableListOf<Report>()
        val rotateToken = lambdaRecorder<Result<Unit>> { Result.success(Unit) }
        val ensureRegistered = lambdaRecorder<Result<Unit>> { Result.success(Unit) }
        val runner = OmniaPushSelfTestRunner(
            sessionStore = InMemorySessionStore(listOf(aSessionData())),
            pushService = FakePushService(
                availablePushProviders = listOf(
                    FakePushProvider(
                        canRotateTokenResult = { true },
                        rotateTokenLambda = rotateToken,
                    )
                ),
                testPushBlock = { true },
                ensurePusherIsRegisteredResult = ensureRegistered,
            ),
            diagnosticPushHandler = DiagnosticPushHandler(),
            userPushStoreFactory = FakeUserPushStoreFactory { FakeUserPushStore() },
            matrixClientProvider = FakeMatrixClientProvider(),
            reporter = { _, ok, recovered, reason ->
                reports += Report(ok, recovered, reason)
                true
            },
        )

        val outcome = runner.runOnce(timeoutMs = 100, healSettleMs = 0)
        assertThat(outcome).isEqualTo(OmniaPushSelfTestOutcome.Failed("timeout"))
        rotateToken.assertions().isCalledOnce()
        ensureRegistered.assertions().isCalledOnce()
        assertThat(reports).containsExactly(Report(ok = false, recovered = false, reason = "timeout"))
    }
}
