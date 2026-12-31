/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.sessionstorage.api.LoginType
import io.element.android.libraries.sessionstorage.api.SessionData
import io.element.android.libraries.sessionstorage.test.InMemorySessionStore
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test

class OmniaBridgeLoginTest {
    @Test
    fun `flows and the root's bridges are read`() {
        val flows = OmniaBridgeLoginParsing.parseFlows(
            """{"flows": [{"id": "qr", "name": "QR code", "description": "Scan it"}, {"id": "phone", "name": "Phone"}, {"name": "no id"}]}"""
        )
        assertThat(flows).containsExactly(OmniaLoginFlow("qr", "QR code", "Scan it"), OmniaLoginFlow("phone", "Phone", "")).inOrder()
        assertThat(OmniaBridgeLoginParsing.parseBridges("""{"ok": true, "bridges": ["whatsapp", "signal"]}""")).containsExactly("whatsapp", "signal")
    }

    @Test
    fun `a user input step is read`() {
        val step = OmniaBridgeLoginParsing.parseStep(
            """
            {"login_id": "l1", "type": "user_input", "step_id": "phone", "instructions": "Enter it",
             "user_input": {"fields": [
               {"type": "phone_number", "id": "phone", "name": "Phone", "description": "With +", "pattern": "^\\+\\d+${'$'}"},
               {"type": "select", "id": "kind", "name": "Kind", "default_value": "a", "optional": true, "options": ["a", "b"]},
               {"type": "mystery", "id": "x"}
             ]}}
            """.trimIndent()
        ) as OmniaLoginStep.UserInput
        assertThat(step.loginId).isEqualTo("l1")
        assertThat(step.stepId).isEqualTo("phone")
        assertThat(step.fields.map { it.type }).containsExactly(
            OmniaLoginFieldType.PhoneNumber,
            OmniaLoginFieldType.Select,
            OmniaLoginFieldType.Other,
        ).inOrder()
        assertThat(step.fields[0].pattern).isEqualTo("^\\+\\d+$")
        assertThat(step.fields[1].options).containsExactly("a", "b").inOrder()
        assertThat(step.fields[1].optional).isTrue()
        assertThat(step.fields[1].defaultValue).isEqualTo("a")
    }

    @Test
    fun `a display and wait step is read, and a missing login id falls back`() {
        val step = OmniaBridgeLoginParsing.parseStep(
            """{"type": "display_and_wait", "step_id": "qr", "instructions": "Scan", "display_and_wait": {"type": "qr", "data": "abc", "can_cancel": true}}""",
            fallbackLoginId = "fallback",
        ) as OmniaLoginStep.DisplayAndWait
        assertThat(step.loginId).isEqualTo("fallback")
        assertThat(step.kind).isEqualTo(OmniaDisplayKind.Qr)
        assertThat(step.data).isEqualTo("abc")
        assertThat(step.canCancel).isTrue()
        val emoji = OmniaBridgeLoginParsing.parseStep("""{"type": "display_and_wait", "display_and_wait": {"type": "emoji", "data": "🐱"}}""")
        assertThat((emoji as OmniaLoginStep.DisplayAndWait).kind).isEqualTo(OmniaDisplayKind.Emoji)
        assertThat(emoji.canCancel).isFalse()
    }

    @Test
    fun `a cookies step is read`() {
        val step = OmniaBridgeLoginParsing.parseStep(
            """
            {"login_id": "l", "type": "cookies", "step_id": "c", "cookies": {
              "url": "https://www.linkedin.com/login", "user_agent": "UA", "wait_for_url_pattern": "feed", "extract_js": "return 1",
              "initial_cookies": [{"name": "a", "value": "b", "domain": ".x.com", "secure": true, "http_only": true}],
              "fields": [{"id": "li_at", "required": true, "pattern": "^AQ", "sources": [
                 {"type": "cookie", "name": "li_at", "cookie_domain": ".linkedin.com"},
                 {"type": "request_header", "name": "Csrf-Token", "request_url_regex": "voyager"}]}]}}
            """.trimIndent()
        ) as OmniaLoginStep.Cookies
        assertThat(step.url).isEqualTo("https://www.linkedin.com/login")
        assertThat(step.userAgent).isEqualTo("UA")
        assertThat(step.waitForUrlPattern).isEqualTo("feed")
        assertThat(step.extractJs).isEqualTo("return 1")
        assertThat(step.hidden).isFalse()
        assertThat(step.initialCookies.single().httpOnly).isTrue()
        val field = step.fields.single()
        assertThat(field.required).isTrue()
        assertThat(field.sources.map { it.type }).containsExactly("cookie", "request_header").inOrder()
        assertThat(field.sources[1].requestUrlRegex).isEqualTo("voyager")
    }

    @Test
    fun `a complete step is read`() {
        val step = OmniaBridgeLoginParsing.parseStep(
            """{"login_id": "l", "type": "complete", "step_id": "done", "instructions": "Welcome", "complete": {"user_login_id": "u1"}}"""
        )
        assertThat(step).isEqualTo(OmniaLoginStep.Complete("l", "Welcome", "u1"))
    }

    @Test
    fun `steps the app can't do are unsupported`() {
        assertThat(OmniaBridgeLoginParsing.parseStep("""{"type": "client_http", "step_id": "x"}""")).isInstanceOf(OmniaLoginStep.Unsupported::class.java)
        assertThat(OmniaBridgeLoginParsing.parseStep("""{"type": "something_new"}""")).isEqualTo(OmniaLoginStep.Unsupported(null, "something_new"))
        // A cookies step without its details can't be shown either.
        assertThat(OmniaBridgeLoginParsing.parseStep("""{"type": "cookies"}""")).isInstanceOf(OmniaLoginStep.Unsupported::class.java)
    }

    @Test
    fun `an error body gives the bridge's message`() {
        val error = OmniaBridgeLoginParsing.parseError("""{"errcode": "FI.MAU.BAD", "error": "Wrong password"}""", 400)
        assertThat(error.message).isEqualTo("Wrong password")
        assertThat(error.errcode).isEqualTo("FI.MAU.BAD")
        assertThat(error.status).isEqualTo(400)
        assertThat(OmniaBridgeLoginParsing.parseError("<html>", 502).message).isEqualTo("the server returned 502")
        assertThat(OmniaBridgeLoginParsing.parseError(null, 500).message).isEqualTo("the server returned 500")
    }

    @Test
    fun `flows are ordered with the phone's best first`() {
        val flows = listOf("qr", "other", "phone").map { OmniaLoginFlow(it, it, "") }
        val ordered = orderedLoginFlows("whatsapp", flows)
        assertThat(ordered.map { it.id }).containsExactly("phone", "qr", "other").inOrder()
        assertThat(recommendedLoginFlow("whatsapp", ordered)?.id).isEqualTo("phone")
        // A bridge with no preference keeps its order and recommends nothing.
        assertThat(orderedLoginFlows("unknown", flows).map { it.id }).containsExactly("qr", "other", "phone").inOrder()
        assertThat(recommendedLoginFlow("unknown", flows)).isNull()
        // Messenger: the website logins only (its password logins got the account locked), facebook.com first.
        val meta = listOf("messenger", "facebook", "messenger-lite", "messenger-lite-android").map { OmniaLoginFlow(it, it, "") }
        assertThat(orderedLoginFlows("meta", meta).map { it.id }).containsExactly("facebook", "messenger").inOrder()
    }

    @Test
    fun `the login browser gets the cookies step and gives back its values`() {
        val step = OmniaLoginStep.Cookies(
            loginId = "l1",
            stepId = "fi.mau.meta.cookies",
            instructions = "",
            url = "https://www.facebook.com/",
            userAgent = "UA",
            initialCookies = emptyList(),
            fields = listOf(OmniaCookieField("xs", true, null, listOf(OmniaCookieSource("cookie", "xs", null, "facebook.com")))),
            extractJs = null,
            waitForUrlPattern = "^https://www\\.facebook\\.com/$",
            hidden = false,
        )
        val body = Json.parseToJsonElement(OmniaBridgeLoginParsing.loginBrowserOpenBody("meta", step, 1080, 2200, 2.625f)).jsonObject
        assertThat(body["bridge"]?.jsonPrimitive?.content).isEqualTo("meta")
        assertThat(body["user_agent"]?.jsonPrimitive?.content).isEqualTo("UA")
        assertThat(body["width"]?.jsonPrimitive?.int).isEqualTo(1080)
        val field = body["fields"]!!.jsonArray.single().jsonObject
        assertThat(field["required"]?.jsonPrimitive?.boolean).isTrue()
        assertThat(field["sources"]!!.jsonArray.single().jsonObject["cookie_domain"]?.jsonPrimitive?.content).isEqualTo("facebook.com")

        // LinkedIn's fields are request headers: the server needs the request URL regex and the field's pattern.
        val linkedIn = step.copy(
            url = "https://linkedin.com/login",
            fields = listOf(OmniaCookieField("cookie", true, "\\bJSESSIONID=", listOf(OmniaCookieSource("request_header", "Cookie", "https://www.linkedin.com", null)))),
        )
        val headerField = Json.parseToJsonElement(OmniaBridgeLoginParsing.loginBrowserOpenBody("linkedin", linkedIn, 1080, 2200, 2f))
            .jsonObject["fields"]!!.jsonArray.single().jsonObject
        assertThat(headerField["pattern"]?.jsonPrimitive?.content).isEqualTo("\\bJSESSIONID=")
        assertThat(headerField["sources"]!!.jsonArray.single().jsonObject["request_url_regex"]?.jsonPrimitive?.content).isEqualTo("https://www.linkedin.com")

        val session = OmniaBridgeLoginParsing.parseLoginBrowserSession("""{"session": "abc", "view": "view/abc/"}""", "https://h:8448/_omnia/login-browser")
        assertThat(session).isEqualTo(OmniaLoginBrowserSession("abc", "https://h:8448/_omnia/login-browser/view/abc/"))
        assertThat(OmniaBridgeLoginParsing.parseLoginBrowserBridges("""{"ok": true, "bridges": ["discord", "meta"]}""")).containsExactly("discord", "meta")
        assertThat(OmniaBridgeLoginParsing.parseLoginBrowserBridges("""{"ok": true}""")).isEmpty()
        assertThat(OmniaBridgeLoginParsing.parseLoginBrowserValues("""{"waiting": true}""")).isNull()
        assertThat(OmniaBridgeLoginParsing.parseLoginBrowserValues("""{"values": {"xs": "1", "c_user": "2"}}""")).containsExactly("xs", "1", "c_user", "2")
    }

    @Test
    fun `whoami gives the login ids and full account details`() {
        val json = """
            {
              "network": {"displayname": "WhatsApp"},
              "logins": [
                {
                  "id": "61400000000",
                  "name": "Dom",
                  "profile": {"phone": "+61 400 000 000"},
                  "state": {"state_event": "CONNECTED"}
                },
                {
                  "id": "61411111111",
                  "state": {"state_event": "CONNECTED", "error": "wa-phone-offline", "message": "Phone offline"}
                },
                {"name": "no id"}
              ]
            }
        """.trimIndent()
        assertThat(OmniaBridgeLoginParsing.parseLoginIds(json)).containsExactly("61400000000", "61411111111").inOrder()
        val accounts = OmniaBridgeLoginParsing.parseWhoamiAccounts(json)
        assertThat(accounts).containsExactly(
            OmniaBridgeAccount(
                id = "61400000000",
                name = "Dom",
                detail = "+61 400 000 000",
                state = OmniaLinkState.Connected,
                message = null,
            ),
            OmniaBridgeAccount(
                id = "61411111111",
                name = "61411111111",
                detail = null,
                state = OmniaLinkState.PhoneNeeded,
                message = "Phone offline",
            ),
        ).inOrder()
        assertThat(OmniaBridgeLoginParsing.parseLoginIds("""{"logins": null}""")).isEmpty()
        assertThat(OmniaBridgeLoginParsing.parseLoginIds("{}")).isEmpty()
    }

    @Test
    fun `discord ping parses connected, reconnecting, and logged out accounts`() {
        val connected = OmniaBridgeLoginParsing.parseDiscordPingAccounts(
            """{"Discord": {"id": "12345", "username": "dom#0", "logged_in": true, "connected": true}}"""
        )
        assertThat(connected).containsExactly(
            OmniaBridgeAccount(id = "12345", name = "dom#0", detail = "12345", state = OmniaLinkState.Connected)
        )
        val reconnecting = OmniaBridgeLoginParsing.parseDiscordPingAccounts(
            """{"discord": {"id": "12345", "logged_in": true, "connected": false}}"""
        )
        assertThat(reconnecting).containsExactly(
            OmniaBridgeAccount(id = "12345", name = "12345", detail = null, state = OmniaLinkState.Reconnecting)
        )
        val loggedOut = OmniaBridgeLoginParsing.parseDiscordPingAccounts(
            """{"Discord": {"logged_in": false, "connected": false}}"""
        )
        assertThat(loggedOut).isEmpty()
    }

    @Test
    fun `a contact is read with every field optional`() {
        val full = OmniaBridgeLoginParsing.parseContact(
            """{"id": "61400", "name": "Ann", "avatar_url": "mxc://x/y", "identifiers": ["tel:+61400", "", "ann"], "mxid": "@whatsapp_61400:s", "dm_room_mxid": "!r:s"}"""
        )
        assertThat(full).isEqualTo(
            OmniaBridgeContact("61400", "Ann", "mxc://x/y", listOf("tel:+61400", "ann"), "@whatsapp_61400:s", "!r:s")
        )
        assertThat(full.dmIdentifier).isEqualTo("tel:+61400")
        val bare = OmniaBridgeLoginParsing.parseContact("""{"id": "7"}""")
        assertThat(bare).isEqualTo(OmniaBridgeContact("7", null, null, emptyList(), null, null))
        assertThat(bare.dmIdentifier).isEqualTo("7")
        assertThat(bare.displayName).isEqualTo("7")
        assertThat(OmniaBridgeLoginParsing.parseContact("{}").dmIdentifier).isNull()
    }

    @Test
    fun `search results and contacts are read from their arrays`() {
        val json = """{"results": [{"id": "a", "name": "A"}, {"name": "B", "identifiers": ["b"]}], "contacts": [{"id": "c"}]}"""
        assertThat(OmniaBridgeLoginParsing.parseContacts(json, "results").map { it.displayName }).containsExactly("A", "B").inOrder()
        assertThat(OmniaBridgeLoginParsing.parseContacts(json, "contacts").map { it.id }).containsExactly("c")
        assertThat(OmniaBridgeLoginParsing.parseContacts("""{"results": null}""", "results")).isEmpty()
        assertThat(OmniaBridgeLoginParsing.parseContacts("{}", "results")).isEmpty()
    }

    @Test
    fun `the search body and an error answer are built and read`() {
        assertThat(Json.parseToJsonElement(OmniaBridgeLoginParsing.searchBody("+61 \"x\"")).jsonObject["query"]!!.jsonPrimitive.content)
            .isEqualTo("+61 \"x\"")
        val error = OmniaBridgeLoginParsing.parseError("""{"errcode": "M_NOT_FOUND", "error": "No such user"}""", 404)
        assertThat(error.errcode).isEqualTo("M_NOT_FOUND")
        assertThat(error.message).isEqualTo("No such user")
        assertThat(error.status).isEqualTo(404)
    }

    @Test
    fun `server bridge logins reads only its active session rather than latest session`() = runTest {
        val otherSession = SessionData(
            userId = "@other:hs",
            deviceId = "DEV_OTHER",
            accessToken = "other-token",
            refreshToken = null,
            homeserverUrl = "https://other.invalid",
            oAuthData = null,
            loginTimestamp = null,
            isTokenValid = true,
            loginType = LoginType.DIRECT,
            passphrase = null,
            sessionPath = "",
            cachePath = "",
            position = 0L,
            lastUsageIndex = 1L,
            userDisplayName = null,
            userAvatarUrl = null,
            userAvatarData = null,
        )
        val store = InMemorySessionStore(initialList = listOf(otherSession))
        val logins = OmniaServerBridgeLogins(
            client = FakeMatrixClient(sessionId = SessionId("@active:hs")),
            sessionStore = store,
        )
        val result = logins.flows("whatsapp")
        assertThat(result.isFailure).isTrue()
        assertThat(result.exceptionOrNull()?.message).isEqualTo("not signed in")
    }
}
