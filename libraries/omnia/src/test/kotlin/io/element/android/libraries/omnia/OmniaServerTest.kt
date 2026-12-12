/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.sessionstorage.api.LoginType
import io.element.android.libraries.sessionstorage.api.SessionData
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Test

class OmniaServerTest {
    @After
    fun tearDown() {
        OmniaServerConfigStore.resetForTest()
    }

    @Test
    fun `namespace defaults to app omnia and builds event types dynamically`() {
        OmniaNamespace.reset()
        assertThat(OmniaNamespace.current).isEqualTo("app.omnia")
        assertThat(OmniaNamespace.type("folders")).isEqualTo("app.omnia.folders")

        OmniaNamespace.set("org.example.omnia.")
        assertThat(OmniaNamespace.current).isEqualTo("org.example.omnia")
        assertThat(OmniaNamespace.type("folders")).isEqualTo("org.example.omnia.folders")

        OmniaNamespace.set("  ")
        assertThat(OmniaNamespace.current).isEqualTo("app.omnia")
    }

    @Test
    fun `parseOmniaClientConfig reads unauthenticated and authenticated responses`() {
        val unauth = parseOmniaClientConfig("""{"serverName": "example.com", "namespace": "org.example.omnia"}""")
        assertThat(unauth).isEqualTo(
            OmniaRemoteClientConfig(
                serverName = "example.com",
                namespace = "org.example.omnia",
                klipyKey = null,
                firebase = null,
            )
        )

        val auth = parseOmniaClientConfig(
            """
            {
              "serverName": "example.com",
              "namespace": "org.example.omnia",
              "klipyKey": "test-klipy-key",
              "firebase": {
                "projectId": "demo-project",
                "apiKey": "demo-api-key",
                "senderId": "1234567890",
                "storageBucket": "demo.firebasestorage.app",
                "databaseUrl": "https://demo.firebaseio.com",
                "appIds": {
                  "release": "1:123:android:release",
                  "debug": "1:123:android:debug"
                }
              }
            }
            """.trimIndent()
        )
        assertThat(auth?.klipyKey).isEqualTo("test-klipy-key")
        assertThat(auth?.firebase?.projectId).isEqualTo("demo-project")
        assertThat(auth?.firebase?.appId(isDebug = false)).isEqualTo("1:123:android:release")
        assertThat(auth?.firebase?.appId(isDebug = true)).isEqualTo("1:123:android:debug")
        assertThat(auth?.firebase?.isUsable(isDebug = true)).isTrue()
    }

    @Test
    fun `normalizeOmniaBaseUrl adds https scheme and trims slash`() {
        assertThat(normalizeOmniaBaseUrl("matrix.example.com:8448/")).isEqualTo("https://matrix.example.com:8448")
        assertThat(normalizeOmniaBaseUrl("http://10.0.2.2:18008/")).isEqualTo("http://10.0.2.2:18008")
        assertThat(normalizeOmniaBaseUrl("   ")).isEmpty()
        assertThat(omniaHostOf("https://matrix.example.com:8448")).isEqualTo("matrix.example.com:8448")
    }

    @Test
    fun `syncFromSession populates config on seamless upgrade and preserves across server switches`() = runTest {
        val server = InMemoryOmniaServer(
            fetcher = { _, token ->
                if (token != null) {
                    OmniaRemoteClientConfig(
                        serverName = "example.com",
                        namespace = "org.example.omnia",
                        klipyKey = "runtime-klipy",
                        firebase = OmniaFirebaseConfig(
                            projectId = "demo",
                            apiKey = "key",
                            senderId = "123",
                            releaseAppId = "1:123:android:rel",
                            debugAppId = "1:123:android:dbg",
                        ),
                    )
                } else {
                    OmniaRemoteClientConfig(serverName = "other.example", namespace = "org.other.omnia")
                }
            }
        )
        val session = SessionData(
            userId = "@alice:example.com",
            deviceId = "DEV1",
            accessToken = "tok_123",
            refreshToken = null,
            homeserverUrl = "https://matrix.example.com:8448",
            oAuthData = null,
            loginTimestamp = null,
            isTokenValid = true,
            loginType = LoginType.DIRECT,
            passphrase = null,
            sessionPath = "",
            cachePath = "",
            position = 0L,
            lastUsageIndex = 0L,
            userDisplayName = null,
            userAvatarUrl = null,
            userAvatarData = null,
        )
        val synced = server.syncFromSession(session)
        assertThat(synced.baseUrl).isEqualTo("https://matrix.example.com:8448")
        assertThat(synced.serverName).isEqualTo("example.com")
        assertThat(synced.namespace).isEqualTo("org.example.omnia")
        assertThat(synced.klipyKey).isEqualTo("runtime-klipy")
        assertThat(synced.firebase?.projectId).isEqualTo("demo")

        // Switching to a different server clears the previous server's klipyKey and firebase config.
        val switched = server.configureFromUrl("https://other.example")
        assertThat(switched.baseUrl).isEqualTo("https://other.example")
        assertThat(switched.serverName).isEqualTo("other.example")
        assertThat(switched.namespace).isEqualTo("org.other.omnia")
        assertThat(switched.klipyKey).isEmpty()
        assertThat(switched.firebase).isNull()
    }
}
