/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2024, 2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.enterprise.impl

import app.cash.turbine.test
import com.google.common.truth.Truth.assertThat
import io.element.android.features.enterprise.api.BugReportUrl
import io.element.android.libraries.androidutils.json.JsonProvider
import io.element.android.libraries.core.uri.ensureProtocol
import io.element.android.libraries.matrix.api.accountprovider.AccountProvider
import io.element.android.libraries.matrix.test.A_HOMESERVER_URL
import io.element.android.libraries.matrix.test.A_SESSION_ID
import io.element.android.libraries.matrix.test.FakeTemporaryMatrixClient
import io.element.android.libraries.matrix.test.FakeTemporaryMatrixClientFactory
import io.element.android.libraries.matrix.test.accountprovider.anAccountProviderGeneric
import io.element.android.libraries.omnia.InMemoryOmniaServer
import io.element.android.libraries.omnia.OmniaRemoteClientConfig
import io.element.android.libraries.omnia.OmniaServer
import io.element.android.libraries.omnia.OmniaServerConfig
import io.element.android.libraries.omnia.omniaSemanticColors
import io.element.android.tests.testutils.lambda.lambdaRecorder
import io.element.android.tests.testutils.lambda.value
import io.element.android.tests.testutils.testCoroutineDispatchers
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Test

class DefaultEnterpriseServiceTest {
    private val configuredServer = OmniaServerConfig(
        baseUrl = "https://matrix.example.com:8448",
        serverName = "example.com",
    )

    @Test
    fun `accountProviderAllowList reflects configured server`() = runTest {
        val unconfigured = createDefaultEnterpriseService(omniaServer = InMemoryOmniaServer())
        assertThat(unconfigured.accountProviderAllowList()).isEmpty()

        val configured = createDefaultEnterpriseService(omniaServer = InMemoryOmniaServer(configuredServer))
        assertThat(configured.accountProviderAllowList().map { it.serverNameOrBaseUrl() })
            .containsExactly("matrix.example.com:8448")
    }

    @Test
    fun `canConnectToAnyAccountProvider is true for normal builds and false for e2e`() = runTest {
        assertThat(createDefaultEnterpriseService(omniaServer = InMemoryOmniaServer()).canConnectToAnyAccountProvider()).isTrue()
        assertThat(
            createDefaultEnterpriseService(omniaServer = InMemoryOmniaServer(configuredServer, isE2eTest = true)).canConnectToAnyAccountProvider()
        ).isFalse()
    }

    @Test
    fun `isAllowedToConnectToAccountProvider configures runtime server on normal builds`() = runTest {
        val server = InMemoryOmniaServer(
            fetcher = { _, _ -> OmniaRemoteClientConfig(serverName = "example.com", namespace = "org.example.omnia") }
        )
        val service = createDefaultEnterpriseService(omniaServer = server)
        assertThat(service.isAllowedToConnectToAccountProvider(AccountProvider.Generic("https://matrix.example.com:8448/"))).isTrue()
        assertThat(server.baseUrl).isEqualTo("https://matrix.example.com:8448")
        assertThat(server.serverName).isEqualTo("example.com")
        assertThat(server.namespace).isEqualTo("org.example.omnia")
    }

    @Test
    fun `isAllowedToConnectToAccountProvider is locked to e2e server in e2e builds`() = runTest {
        val e2eServer = InMemoryOmniaServer(configuredServer, isE2eTest = true)
        val service = createDefaultEnterpriseService(omniaServer = e2eServer)
        assertThat(service.isAllowedToConnectToAccountProvider(anAccountProviderGeneric())).isFalse()
        assertThat(
            service.isAllowedToConnectToAccountProvider(AccountProvider.Generic("https://matrix.example.com:8448/"))
        ).isTrue()
    }

    @Test
    fun `isEnterpriseUser always return false`() = runTest {
        val defaultEnterpriseService = createDefaultEnterpriseService()
        assertThat(defaultEnterpriseService.isEnterpriseUser(A_SESSION_ID)).isFalse()
    }

    @Test
    fun `semanticColorsFlow always emits the same value`() = runTest {
        val defaultEnterpriseService = createDefaultEnterpriseService()
        defaultEnterpriseService.semanticColorsFlow(null).test {
            val initialState = awaitItem()
            assertThat(initialState).isEqualTo(omniaSemanticColors)
            // Omnia: the flow follows the colours picked in Settings, so it doesn't complete.
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `brandColorsFlow always emits null`() = runTest {
        val defaultEnterpriseService = createDefaultEnterpriseService()
        defaultEnterpriseService.brandColorsFlow(null).test {
            val initialState = awaitItem()
            assertThat(initialState).isNull()
            awaitComplete()
        }
    }

    @Test
    fun `semanticColorsFlow always emits the same value for a session`() = runTest {
        val defaultEnterpriseService = createDefaultEnterpriseService()
        defaultEnterpriseService.semanticColorsFlow(A_SESSION_ID).test {
            val initialState = awaitItem()
            assertThat(initialState).isEqualTo(omniaSemanticColors)
            // Omnia: the flow follows the colours picked in Settings, so it doesn't complete.
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `overrideBrandColor has no effect`() = runTest {
        val defaultEnterpriseService = createDefaultEnterpriseService()
        defaultEnterpriseService.overrideBrandColor(A_SESSION_ID, "aColor")
    }

    @Test
    fun `firebasePushGateway returns configured server Sygnal or null when unconfigured`() = runTest {
        val unconfigured = createDefaultEnterpriseService(omniaServer = InMemoryOmniaServer())
        assertThat(unconfigured.firebasePushGateway()).isNull()

        val configured = createDefaultEnterpriseService(omniaServer = InMemoryOmniaServer(configuredServer))
        assertThat(configured.firebasePushGateway()).isEqualTo("https://matrix.example.com:8448/_matrix/push/v1/notify")
    }

    @Test
    fun `unifiedPushDefaultPushGateway returns null`() = runTest {
        val defaultEnterpriseService = createDefaultEnterpriseService()
        assertThat(defaultEnterpriseService.unifiedPushDefaultPushGateway()).isNull()
    }

    @Test
    fun `bugReportUrlFlow emits configured server rageshake URL or Disabled`() = runTest {
        val unconfigured = createDefaultEnterpriseService(omniaServer = InMemoryOmniaServer())
        unconfigured.bugReportUrlFlow(A_SESSION_ID).test {
            assertThat(awaitItem()).isEqualTo(BugReportUrl.Disabled)
            cancelAndIgnoreRemainingEvents()
        }

        val configured = createDefaultEnterpriseService(omniaServer = InMemoryOmniaServer(configuredServer))
        configured.bugReportUrlFlow(A_SESSION_ID).test {
            assertThat(awaitItem()).isEqualTo(BugReportUrl.Custom("https://matrix.example.com:8448/_omnia/rageshake/api/submit"))
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `getNoisyNotificationChannelId returns null`() = runTest {
        val defaultEnterpriseService = createDefaultEnterpriseService()
        assertThat(defaultEnterpriseService.getNoisyNotificationChannelId(A_SESSION_ID)).isNull()
    }

    @Test
    fun `isElementProEnforced checks using a temporary client`() = runTest {
        val closeLambda = lambdaRecorder<Unit> {}
        val getUrlLambda = lambdaRecorder<String, Result<ByteArray>> {
            Result.success("""{"enforce_element_pro": true}""".toByteArray())
        }
        val client = FakeTemporaryMatrixClient(
            getUrlResult = getUrlLambda,
            closeLambda = closeLambda,
        )
        val defaultEnterpriseService = createDefaultEnterpriseService(client = client)
        assertThat(defaultEnterpriseService.isElementProEnforced(A_HOMESERVER_URL)).isTrue()

        // Verify that the temporary client was used to fetch the URL and then closed
        val expectedUrl = "${A_HOMESERVER_URL.ensureProtocol()}/.well-known/element/element.json"
        getUrlLambda.assertions().isCalledOnce().with(value(expectedUrl))
        closeLambda.assertions().isCalledOnce()
    }

    private fun TestScope.createDefaultEnterpriseService(
        client: FakeTemporaryMatrixClient = FakeTemporaryMatrixClient(),
        jsonProvider: JsonProvider = { Json },
        omniaServer: OmniaServer = InMemoryOmniaServer(configuredServer),
    ) = DefaultEnterpriseService(
        temporaryMatrixClientFactory = FakeTemporaryMatrixClientFactory(createResult = { Result.success(client) }),
        jsonProvider = jsonProvider,
        dispatchers = testCoroutineDispatchers(),
        omniaServer = omniaServer,
    )
}
