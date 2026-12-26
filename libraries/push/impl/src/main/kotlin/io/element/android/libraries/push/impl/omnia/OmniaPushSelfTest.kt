/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.push.impl.omnia

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.binding
import io.element.android.libraries.di.annotations.ApplicationContext
import io.element.android.libraries.matrix.api.MatrixClientProvider
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.omnia.OmniaHomeserverApi
import io.element.android.libraries.push.api.PushService
import io.element.android.libraries.push.api.gateway.PushGatewayFailure
import io.element.android.libraries.push.impl.troubleshoot.DiagnosticPushHandler
import io.element.android.libraries.pushstore.api.UserPushStoreFactory
import io.element.android.libraries.sessionstorage.api.SessionData
import io.element.android.libraries.sessionstorage.api.SessionStore
import io.element.android.libraries.workmanager.api.di.MetroWorkerFactory
import io.element.android.libraries.workmanager.api.di.WorkerKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import timber.log.Timber
import java.util.concurrent.TimeUnit

/**
 * Omnia: silent end-to-end push self-test (Sygnal -> Google FCM -> [DiagnosticPushHandler]).
 *
 * Runs periodically in the background while the phone has internet access, producing zero visible notifications.
 * If the diagnostic loopback fails, it silently rotates the push token, re-registers the pusher, and retries once.
 * Only when the retry also fails does it report the failure to the server (`POST /_omnia/provision/push-health`),
 * which alerts the user via ntfy (independent of FCM) after two consecutive failures.
 */
sealed interface OmniaPushSelfTestOutcome {
    data object Skipped : OmniaPushSelfTestOutcome
    data class Healthy(val recovered: Boolean) : OmniaPushSelfTestOutcome
    data class Failed(val reason: String) : OmniaPushSelfTestOutcome
}

fun interface OmniaPushHealthReporter {
    suspend fun report(session: SessionData, ok: Boolean, recovered: Boolean, reason: String?): Boolean
}

@Inject
@ContributesBinding(AppScope::class)
class DefaultOmniaPushHealthReporter : OmniaPushHealthReporter {
    override suspend fun report(session: SessionData, ok: Boolean, recovered: Boolean, reason: String?): Boolean {
        val response = runCatching {
            OmniaHomeserverApi.request(
                session = session,
                method = "POST",
                path = "/_omnia/provision/push-health",
                body = buildJsonObject {
                    put("ok", ok)
                    if (recovered) put("recovered", true)
                    if (!reason.isNullOrBlank()) put("reason", reason)
                },
            )
        }.getOrElse {
            Timber.w(it, "Omnia push self-test: couldn't report health to the server")
            return false
        }
        Timber.d("Omnia push self-test: server answered ${response.code} ${response.body?.get("result")}")
        return response.isSuccess
    }
}

@Inject
class OmniaPushSelfTestRunner(
    private val sessionStore: SessionStore,
    private val pushService: PushService,
    private val diagnosticPushHandler: DiagnosticPushHandler,
    private val userPushStoreFactory: UserPushStoreFactory,
    private val matrixClientProvider: MatrixClientProvider,
    private val reporter: OmniaPushHealthReporter,
) {
    private sealed interface ProbeResult {
        data object Success : ProbeResult
        data object RateLimited : ProbeResult
        data class Failed(val reason: String) : ProbeResult
    }

    suspend fun runOnce(
        timeoutMs: Long = LOOPBACK_TIMEOUT_MS,
        healSettleMs: Long = HEAL_SETTLE_MS,
    ): OmniaPushSelfTestOutcome {
        val session = sessionStore.getLatestSession() ?: return OmniaPushSelfTestOutcome.Skipped
        val sessionId = SessionId(session.userId)
        val enabled = runCatching {
            userPushStoreFactory.getOrCreate(sessionId).getNotificationEnabledForDevice().first()
        }.getOrDefault(false)
        if (!enabled) return OmniaPushSelfTestOutcome.Skipped
        val provider = pushService.getCurrentPushProvider(sessionId) ?: return OmniaPushSelfTestOutcome.Skipped

        when (val first = probe(sessionId, timeoutMs)) {
            ProbeResult.Success -> {
                reporter.report(session, ok = true, recovered = false, reason = null)
                return OmniaPushSelfTestOutcome.Healthy(recovered = false)
            }
            ProbeResult.RateLimited -> return OmniaPushSelfTestOutcome.Skipped
            is ProbeResult.Failed -> {
                Timber.w("Omnia push self-test failed (${first.reason}); attempting silent recovery")
            }
        }

        // Silent self-heal: rotate the push token if supported and re-register the pusher, then probe again.
        if (provider.canRotateToken()) {
            runCatching { provider.rotateToken() }
                .onFailure { Timber.w(it, "Omnia push self-test: token rotation failed") }
        }
        runCatching {
            matrixClientProvider.getOrRestore(sessionId).getOrNull()?.let { client ->
                pushService.ensurePusherIsRegistered(client)
            }
        }.onFailure { Timber.w(it, "Omnia push self-test: pusher re-registration failed") }

        if (healSettleMs > 0) delay(healSettleMs)

        return when (val retry = probe(sessionId, timeoutMs)) {
            ProbeResult.Success -> {
                Timber.i("Omnia push self-test: silently recovered push notifications")
                reporter.report(session, ok = true, recovered = true, reason = null)
                OmniaPushSelfTestOutcome.Healthy(recovered = true)
            }
            ProbeResult.RateLimited -> OmniaPushSelfTestOutcome.Skipped
            is ProbeResult.Failed -> {
                Timber.w("Omnia push self-test still failing after recovery (${retry.reason})")
                reporter.report(session, ok = false, recovered = false, reason = retry.reason)
                OmniaPushSelfTestOutcome.Failed(retry.reason)
            }
        }
    }

    private suspend fun probe(sessionId: SessionId, timeoutMs: Long): ProbeResult = coroutineScope {
        val received = CompletableDeferred<Unit>()
        // UNDISPATCHED guarantees the collector is subscribed before testPush triggers the gateway.
        val listener = launch(start = CoroutineStart.UNDISPATCHED) {
            diagnosticPushHandler.state.first()
            received.complete(Unit)
        }
        try {
            val sent = try {
                pushService.testPush(sessionId)
            } catch (_: PushGatewayFailure.RateLimited) {
                return@coroutineScope ProbeResult.RateLimited
            } catch (_: PushGatewayFailure.PusherRejected) {
                return@coroutineScope ProbeResult.Failed("pusher_rejected")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.w(e, "Omnia push self-test: push gateway request failed")
                return@coroutineScope ProbeResult.Failed("gateway_error")
            }
            if (!sent) return@coroutineScope ProbeResult.Failed("no_push_config")
            val arrived = withTimeoutOrNull(timeoutMs) { received.await() } != null
            if (arrived) ProbeResult.Success else ProbeResult.Failed("timeout")
        } finally {
            listener.cancel()
        }
    }

    companion object {
        const val LOOPBACK_TIMEOUT_MS = 20_000L
        const val HEAL_SETTLE_MS = 2_000L
    }
}

@AssistedInject
class OmniaPushSelfTestWorker(
    @Assisted params: WorkerParameters,
    @ApplicationContext context: Context,
    private val runner: OmniaPushSelfTestRunner,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        runCatching { runner.runOnce() }
            .onFailure { Timber.w(it, "Omnia push self-test worker failed unexpectedly") }
        return Result.success()
    }

    @ContributesIntoMap(AppScope::class, binding = binding<MetroWorkerFactory.WorkerInstanceFactory<*>>())
    @WorkerKey(OmniaPushSelfTestWorker::class)
    @AssistedFactory
    interface Factory : MetroWorkerFactory.WorkerInstanceFactory<OmniaPushSelfTestWorker>

    companion object {
        private const val WORK_NAME = "omnia_push_self_test"
        private const val INTERVAL_HOURS = 6L

        fun schedule(context: Context) {
            runCatching {
                val request = PeriodicWorkRequestBuilder<OmniaPushSelfTestWorker>(INTERVAL_HOURS, TimeUnit.HOURS)
                    .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                    .build()
                WorkManager.getInstance(context)
                    .enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, request)
            }.onFailure { Timber.w(it, "Could not schedule Omnia push self-test") }
        }
    }
}
