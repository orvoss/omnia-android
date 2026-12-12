/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * The pure parts of a `cookies` login step: where the values are looked for in the sign-in WebView and how they're
 * picked. The WebView itself (`features/home/impl`) feeds these what it saw.
 */
object OmniaLoginCookies {
    /** The name to value pairs of a `Cookie` header (`a=b; c=d`). */
    fun parseCookieHeader(header: String?): Map<String, String> =
        header.orEmpty().split(';').mapNotNull { part ->
            val name = part.substringBefore('=', "").trim()
            name.takeIf { it.isNotEmpty() }?.let { it to part.substringAfter('=').trim() }
        }.toMap()

    /** The URL to ask the cookie manager for a source's cookies: its `cookie_domain` (without a leading dot), else the step's URL. */
    fun cookieUrl(source: OmniaCookieSource, stepUrl: String): String =
        source.cookieDomain?.trimStart('.')?.takeIf { it.isNotEmpty() }?.let { "https://$it" } ?: stepUrl

    /** A `Set-Cookie` style value for the cookie manager, and the URL to set it on. */
    fun initialCookieLine(cookie: OmniaInitialCookie): String = buildString {
        append(cookie.name).append('=').append(cookie.value)
        cookie.domain?.let { append("; Domain=").append(it) }
        append("; Path=").append(cookie.path ?: "/")
        if (cookie.secure) append("; Secure")
        if (cookie.httpOnly) append("; HttpOnly")
    }

    fun initialCookieUrl(cookie: OmniaInitialCookie, stepUrl: String): String =
        cookie.domain?.trimStart('.')?.takeIf { it.isNotEmpty() }?.let { "https://$it" } ?: stepUrl

    /** The embedded WebView's user agent made to look like Chrome (Google refuses "; wv" and "Version/x "), unless the step sets one. */
    fun userAgent(default: String, stepUserAgent: String?): String =
        stepUserAgent ?: default.replace("; wv", "").replace(Regex("Version/\\S+ "), "")

    /** Whether [value] fits [pattern] (a bridge's regex, unanchored like Go's); a pattern Java can't read is taken as fitting. */
    fun matches(pattern: String?, value: String): Boolean {
        if (pattern.isNullOrEmpty()) return true
        return runCatching { Regex(pattern).containsMatchIn(value) }.getOrDefault(true)
    }

    /** JavaScript that gives the local storage items [names] as a JSON object string. */
    fun localStorageScript(names: Collection<String>): String {
        val list = names.joinToString(",") { JsonPrimitive(it).toString() }
        return "(function(){var r={};[$list].forEach(function(n){try{var v=window.localStorage.getItem(n);if(v!==null){r[n]=v}}catch(e){}});" +
            "return JSON.stringify(r)})()"
    }

    /** The map from `evaluateJavascript`'s result for [localStorageScript]: a JSON string literal holding a JSON object. */
    fun parseLocalStorage(jsResult: String?): Map<String, String> = runCatching {
        val inner = (Json.parseToJsonElement(jsResult ?: return emptyMap()) as? JsonPrimitive)?.contentOrNull ?: return emptyMap()
        stringValues(inner)
    }.getOrDefault(emptyMap())

    /** The string values of a JSON object ([JsonNull]s and nested values left out; numbers and booleans as text). */
    fun stringValues(json: String): Map<String, String> = runCatching {
        (Json.parseToJsonElement(json) as? JsonObject).orEmpty().mapNotNull { (key, value) ->
            (value as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull?.let { key to it }
        }.toMap()
    }.getOrDefault(emptyMap())

    /** [extractJs] wrapped to hand its (promised) result to `omniaLogin.extracted` as a JSON string. */
    fun extractScript(extractJs: String): String =
        "Promise.resolve(eval(${JsonPrimitive(extractJs)})).then(function(r){omniaLogin.extracted(JSON.stringify(r))}).catch(function(e){})"

    /** The value of [headerName] (any case) in [requestHeaders] if [url] matches the source's `request_url_regex`. */
    fun headerValue(source: OmniaCookieSource, url: String, requestHeaders: Map<String, String>): String? {
        source.requestUrlRegex?.let { regex ->
            if (!runCatching { Regex(regex).containsMatchIn(url) }.getOrDefault(false)) return null
        }
        return requestHeaders.entries.firstOrNull { it.key.equals(source.name, ignoreCase = true) }?.value?.takeIf { it.isNotEmpty() }
    }

    /**
     * What was seen in the WebView.
     * [cookieHeader]: the cookie manager's `Cookie` header for a URL. [localStorage]: the local storage items found.
     * [headers]: per field ID, the request header value seen. [extracted]: per field ID, what `extract_js` gave (wins over the rest).
     */
    class Seen(
        val cookieHeader: (url: String) -> String?,
        val localStorage: Map<String, String> = emptyMap(),
        val headers: Map<String, String> = emptyMap(),
        val extracted: Map<String, String> = emptyMap(),
    )

    /** The value found for each field of [fields] (only those with a value fitting their pattern). */
    fun collect(fields: List<OmniaCookieField>, stepUrl: String, seen: Seen): Map<String, String> {
        val cookieCache = HashMap<String, Map<String, String>>()
        return buildMap {
            for (field in fields) {
                val value = seen.extracted[field.id]?.takeIf { it.isNotEmpty() && matches(field.pattern, it) }
                    ?: field.sources.firstNotNullOfOrNull { source ->
                        when (source.type) {
                            "cookie" -> cookieCache.getOrPut(cookieUrl(source, stepUrl)) {
                                parseCookieHeader(seen.cookieHeader(cookieUrl(source, stepUrl)))
                            }[source.name]
                            "local_storage" -> seen.localStorage[source.name]
                            "request_header" -> seen.headers[field.id]
                            else -> null
                        }?.takeIf { it.isNotEmpty() && matches(field.pattern, it) }
                    }
                if (value != null) put(field.id, value)
            }
        }
    }

    /** The IDs of required fields in [fields] with no value in [values]. */
    fun missing(fields: List<OmniaCookieField>, values: Map<String, String>): List<String> =
        fields.filter { it.required && values[it.id].isNullOrEmpty() }.map { it.id }

    /** The local storage names and request-header sources [fields] need looked at. */
    fun localStorageNames(fields: List<OmniaCookieField>): List<String> =
        fields.flatMap { it.sources }.filter { it.type == "local_storage" }.map { it.name }.distinct()
}
