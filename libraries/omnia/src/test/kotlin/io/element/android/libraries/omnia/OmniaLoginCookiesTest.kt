/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class OmniaLoginCookiesTest {
    private val stepUrl = "https://www.example.com/login"

    private fun cookie(name: String, domain: String? = null) = OmniaCookieSource("cookie", name, null, domain)

    @Test
    fun `a cookie header is parsed`() {
        assertThat(OmniaLoginCookies.parseCookieHeader("a=1; b=x=y;  c=; ;d")).containsExactly("a", "1", "b", "x=y", "c", "")
        assertThat(OmniaLoginCookies.parseCookieHeader(null)).isEmpty()
    }

    @Test
    fun `cookies are read from their domain`() {
        val fields = listOf(
            OmniaCookieField("sid", true, null, listOf(cookie("SID", ".google.com"))),
            OmniaCookieField("local", true, null, listOf(cookie("L"))),
        )
        val asked = mutableListOf<String>()
        val values = OmniaLoginCookies.collect(
            fields,
            stepUrl,
            OmniaLoginCookies.Seen(cookieHeader = {
                asked += it
                if (it == "https://google.com") "SID=abc; X=1" else "L=lll"
            }),
        )
        assertThat(values).containsExactly("sid", "abc", "local", "lll")
        assertThat(asked).containsExactly("https://google.com", stepUrl)
    }

    @Test
    fun `a value that doesn't fit the pattern or is empty doesn't count`() {
        val fields = listOf(
            OmniaCookieField("a", true, "^AQ", listOf(cookie("a"))),
            OmniaCookieField("b", false, null, listOf(cookie("b"))),
        )
        val values = OmniaLoginCookies.collect(fields, stepUrl, OmniaLoginCookies.Seen(cookieHeader = { "a=zzz; b=" }))
        assertThat(values).isEmpty()
        assertThat(OmniaLoginCookies.missing(fields, values)).containsExactly("a")
    }

    @Test
    fun `the first source with a value wins, and extracted values beat them`() {
        val fields = listOf(
            OmniaCookieField(
                "token",
                true,
                null,
                listOf(
                    OmniaCookieSource("local_storage", "tok", null, null),
                    cookie("tok"),
                ),
            ),
            OmniaCookieField("csrf", true, null, listOf(OmniaCookieSource("request_header", "X-Csrf", "api", null))),
            OmniaCookieField("js", true, null, listOf(cookie("js"))),
            OmniaCookieField("body", true, null, listOf(OmniaCookieSource("request_body", "x", null, null))),
        )
        val seen = OmniaLoginCookies.Seen(
            cookieHeader = { "tok=fromcookie; js=fromcookie" },
            localStorage = mapOf("tok" to "fromstorage"),
            headers = mapOf("csrf" to "h"),
            extracted = mapOf("js" to "fromjs"),
        )
        val values = OmniaLoginCookies.collect(fields, stepUrl, seen)
        assertThat(values).containsExactly("token", "fromstorage", "csrf", "h", "js", "fromjs")
        // Request bodies can't be read in a WebView.
        assertThat(OmniaLoginCookies.missing(fields, values)).containsExactly("body")
    }

    @Test
    fun `request headers are matched by name and url`() {
        val source = OmniaCookieSource("request_header", "authorization", "discord\\.com/api", null)
        val headers = mapOf("Authorization" to "tok", "Accept" to "*/*")
        assertThat(OmniaLoginCookies.headerValue(source, "https://discord.com/api/v9/users/@me", headers)).isEqualTo("tok")
        assertThat(OmniaLoginCookies.headerValue(source, "https://example.com/", headers)).isNull()
        assertThat(OmniaLoginCookies.headerValue(source.copy(name = "Missing"), "https://discord.com/api/", headers)).isNull()
    }

    @Test
    fun `local storage results are decoded`() {
        // evaluateJavascript gives the script's string as a JSON string literal.
        assertThat(OmniaLoginCookies.parseLocalStorage("\"{\\\"a\\\":\\\"1\\\",\\\"b\\\":\\\"x y\\\"}\"")).containsExactly("a", "1", "b", "x y")
        assertThat(OmniaLoginCookies.parseLocalStorage("null")).isEmpty()
        assertThat(OmniaLoginCookies.parseLocalStorage(null)).isEmpty()
        assertThat(OmniaLoginCookies.stringValues("""{"a": "x", "b": null, "c": 3, "d": {"e": 1}}""")).containsExactly("a", "x", "c", "3")
        assertThat(OmniaLoginCookies.stringValues("not json")).isEmpty()
        assertThat(OmniaLoginCookies.localStorageScript(listOf("a", "b\"c"))).contains("[\"a\",\"b\\\"c\"]")
    }

    @Test
    fun `the extract script wraps the snippet as a string`() {
        val script = OmniaLoginCookies.extractScript("return {a: \"1\"}")
        assertThat(script).startsWith("Promise.resolve(eval(\"return {a: \\\"1\\\"}\"))")
        assertThat(script).contains("omniaLogin.extracted(JSON.stringify(r))")
    }

    @Test
    fun `cookie urls, initial cookies and the user agent`() {
        assertThat(OmniaLoginCookies.cookieUrl(cookie("a", ".example.org"), stepUrl)).isEqualTo("https://example.org")
        assertThat(OmniaLoginCookies.cookieUrl(cookie("a"), stepUrl)).isEqualTo(stepUrl)
        val initial = OmniaInitialCookie("n", "v", ".x.com", null, secure = true, httpOnly = true)
        assertThat(OmniaLoginCookies.initialCookieLine(initial)).isEqualTo("n=v; Domain=.x.com; Path=/; Secure; HttpOnly")
        assertThat(OmniaLoginCookies.initialCookieUrl(initial, stepUrl)).isEqualTo("https://x.com")
        val webView = "Mozilla/5.0 (Linux; Android 14; Pixel; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/130.0 Mobile Safari/537.36"
        assertThat(OmniaLoginCookies.userAgent(webView, null)).isEqualTo(
            "Mozilla/5.0 (Linux; Android 14; Pixel) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0 Mobile Safari/537.36"
        )
        assertThat(OmniaLoginCookies.userAgent(webView, "Custom")).isEqualTo("Custom")
    }

    @Test
    fun `patterns are unanchored and bad ones are ignored`() {
        assertThat(OmniaLoginCookies.matches("feed", "https://x.com/feed/")).isTrue()
        assertThat(OmniaLoginCookies.matches("^feed", "https://x.com/feed/")).isFalse()
        assertThat(OmniaLoginCookies.matches("(", "anything")).isTrue()
        assertThat(OmniaLoginCookies.matches(null, "")).isTrue()
    }
}
