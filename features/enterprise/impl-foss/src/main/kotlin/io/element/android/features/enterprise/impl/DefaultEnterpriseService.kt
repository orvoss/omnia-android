/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2024, 2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.enterprise.impl

import androidx.compose.ui.graphics.Color
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import io.element.android.compound.colors.SemanticColorsLightDark
import io.element.android.features.enterprise.api.BugReportUrl
import io.element.android.features.enterprise.api.EnterpriseService
import io.element.android.libraries.androidutils.json.JsonProvider
import io.element.android.libraries.core.coroutine.CoroutineDispatchers
import io.element.android.libraries.core.extensions.mapCatchingExceptions
import io.element.android.libraries.core.uri.ensureProtocol
import io.element.android.libraries.matrix.api.ClientUrlContentFetcher
import io.element.android.libraries.matrix.api.TemporaryMatrixClientFactory
import io.element.android.libraries.matrix.api.accountprovider.AccountProvider
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.omnia.OmniaServer
import io.element.android.libraries.omnia.omniaHostOf
import io.element.android.libraries.omnia.omniaSemanticColorsFlow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import timber.log.Timber

@ContributesBinding(AppScope::class)
class DefaultEnterpriseService(
    private val temporaryMatrixClientFactory: TemporaryMatrixClientFactory,
    private val jsonProvider: JsonProvider,
    private val dispatchers: CoroutineDispatchers,
    // Omnia: runtime server config (or a local test server in the emulator test build).
    private val omniaServer: OmniaServer,
) : EnterpriseService {
    private fun currentOmniaAccountProvider(): AccountProvider.Managed? {
        val baseUrl = omniaServer.baseUrl.takeIf { it.isNotBlank() } ?: return null
        val serverName = omniaServer.serverName.ifBlank { omniaHostOf(baseUrl) }
        return AccountProvider.Managed(
            serverName = serverName,
            baseUrl = baseUrl,
            // Omnia's server name may not have .well-known, so clients use the base URL.
            canUseServerName = false,
        )
    }

    override suspend fun isEnterpriseUser(sessionId: SessionId) = false
    override suspend fun tweakMasUrl(url: String, urlContentFetcher: ClientUrlContentFetcher) = url

    // Omnia: e2e test builds stay locked to the local test server; normal builds allow entering the user's homeserver URL.
    override fun accountProviderAllowList(): List<AccountProvider> = listOfNotNull(currentOmniaAccountProvider())
    override fun canConnectToAnyAccountProvider(): Boolean = !omniaServer.isE2eTest
    override suspend fun isAllowedToConnectToAccountProvider(accountProvider: AccountProvider): Boolean {
        if (omniaServer.isE2eTest) {
            return currentOmniaAccountProvider()?.let { accountProvider.matches(it) } == true
        }
        val url = accountProvider.serverNameOrBaseUrl().ensureProtocol().trimEnd('/')
        if (url.isNotBlank()) {
            omniaServer.configureFromUrl(url)
        }
        return true
    }
    override suspend fun isElementProEnforced(serverName: String): Boolean = withContext(dispatchers.io) {
        val temporaryMatrixClient = temporaryMatrixClientFactory.create(serverName).getOrElse { return@withContext false }
        temporaryMatrixClient.use { client ->
            val baseUrl = serverName.ensureProtocol().removeSuffix("/")
            // We'll always perform a network request here since we're not interested in any cached value.
            client.getUrl("$baseUrl/.well-known/element/element.json")
                .mapCatchingExceptions { response ->
                    val remoteConfig = jsonProvider().decodeFromString<MinimalEnterpriseConfig>(String(response))
                    remoteConfig.enforceElementPro ?: false
                }
                .onFailure {
                    Timber.e(it, "Failed to fetch enterprise config for checking if Element Pro is enforced for $serverName")
                }
                .getOrElse { false }
        }
    }

    override suspend fun overrideBrandColor(sessionId: SessionId?, brandColor: String?) = Unit

    override fun brandColorsFlow(sessionId: SessionId?): Flow<Color?> {
        return flowOf(null)
    }

    override fun semanticColorsFlow(sessionId: SessionId?): Flow<SemanticColorsLightDark> {
        // Omnia: Omnia's purple accent instead of Element's green, or the colours picked in Settings.
        return omniaSemanticColorsFlow()
    }

    // Omnia: Firebase pushes go through omnia's own Sygnal (omnia-server `omnia fcm-setup`), not matrix.org's, which only
    // knows Element's Firebase project.
    override fun firebasePushGateway(): String? =
        omniaServer.baseUrl.takeIf { it.isNotBlank() }?.let { "${it.trimEnd('/')}/_matrix/push/v1/notify" }
    override fun unifiedPushDefaultPushGateway(): String? = null

    override fun bugReportUrlFlow(sessionId: SessionId?): Flow<BugReportUrl> {
        // Omnia: bug and crash reports (with logs) go to omnia's own server (omnia-server `omnia rageshake-setup`), never
        // to Element's.
        return omniaServer.configFlow.map { config ->
            val url = config.baseUrl.trimEnd('/')
            if (url.isNotBlank()) {
                BugReportUrl.Custom("$url/_omnia/rageshake/api/submit")
            } else {
                BugReportUrl.Disabled
            }
        }
    }

    override fun getNoisyNotificationChannelId(sessionId: SessionId): String? = null
}

/**
 * A minimal version of the enterprise config that only contains the fields we need to check if Element Pro is enforced.
 */
@Serializable
private data class MinimalEnterpriseConfig(
    @SerialName("enforce_element_pro") val enforceElementPro: Boolean? = null,
)
