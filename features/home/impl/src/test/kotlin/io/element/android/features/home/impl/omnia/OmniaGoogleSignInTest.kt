/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.home.impl.omnia

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class OmniaGoogleSignInTest {
    private val signedIn = "NID=1; SID=s=1; HSID=h; OSID=o; SSID=ss; APISID=a; SAPISID=sa/b; __Secure-1PSIDTS=t; OTHER=x"

    @Test
    fun `the bridge's cookies are picked out of the header`() {
        assertThat(googleMessagesCookies(signedIn)).isEqualTo(
            mapOf("SID" to "s=1", "HSID" to "h", "OSID" to "o", "SSID" to "ss", "APISID" to "a", "SAPISID" to "sa/b", "__Secure-1PSIDTS" to "t")
        )
    }

    @Test
    fun `nothing until every required cookie is there`() {
        assertThat(googleMessagesCookies(null)).isNull()
        assertThat(googleMessagesCookies("SID=s; HSID=h; SSID=ss; APISID=a; SAPISID=sa")).isNull()
        assertThat(googleMessagesCookies(signedIn.replace("__Secure-1PSIDTS=t; ", ""))).doesNotContainKey("__Secure-1PSIDTS")
    }

    @Test
    fun `the reply to the bot is a JSON object`() {
        assertThat(googleMessagesLoginReply(mapOf("SID" to "a\"b", "OSID" to "o"))).isEqualTo("""{"SID":"a\"b","OSID":"o"}""")
    }
}
