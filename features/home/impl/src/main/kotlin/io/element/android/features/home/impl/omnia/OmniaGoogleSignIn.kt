/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.home.impl.omnia

import android.annotation.SuppressLint
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.IconButton
import io.element.android.libraries.designsystem.theme.components.Surface
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.designsystem.theme.components.TopAppBar
import io.element.android.libraries.ui.strings.CommonStrings
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import io.element.android.libraries.omnia.R as OmniaR

/**
 * Omnia: Google Messages' "Google account" login from the phone. The bridge (mautrix-gmessages) wants the Google
 * account's cookies, which normally means copying a cURL from a computer's browser. Instead the app signs in to Google
 * in a WebView, reads the cookies once it reaches Messages for web, and sends them to the bridge bot; the user then
 * taps the matching emoji in the Messages app.
 */
internal const val GOOGLE_MESSAGES_SIGN_IN_URL = "https://accounts.google.com/AccountChooser?continue=https://messages.google.com/web/config"
private const val GOOGLE_MESSAGES_URL = "https://messages.google.com/"

/** The cookies the bridge reads (its `cookieFields`); OSID is set on messages.google.com, the rest on .google.com. */
private val GOOGLE_MESSAGES_REQUIRED_COOKIES = listOf("SID", "HSID", "OSID", "SSID", "APISID", "SAPISID")
private val GOOGLE_MESSAGES_OPTIONAL_COOKIES = listOf("__Secure-1PSIDTS")

/** The bridge's cookies from a `Cookie` header for messages.google.com, or null while any it needs is missing. */
internal fun googleMessagesCookies(cookieHeader: String?): Map<String, String>? {
    val all = cookieHeader.orEmpty().split(';').mapNotNull { part ->
        val name = part.substringBefore('=', "").trim()
        name.takeIf { it.isNotEmpty() }?.let { it to part.substringAfter('=').trim() }
    }.toMap()
    if (GOOGLE_MESSAGES_REQUIRED_COOKIES.any { all[it].isNullOrEmpty() }) return null
    return (GOOGLE_MESSAGES_REQUIRED_COOKIES + GOOGLE_MESSAGES_OPTIONAL_COOKIES).mapNotNull { name -> all[name]?.let { name to it } }.toMap()
}

/** The bridge bot's answer to `login google`: a JSON object of the cookies. */
internal fun googleMessagesLoginReply(cookies: Map<String, String>): String =
    JsonObject(cookies.mapValues { JsonPrimitive(it.value) }).toString()

/**
 * A full-screen Google sign-in. Calls [onCookies] once signed in, with the cookies for the bridge. Google's cookies are
 * cleared before and after, so the app doesn't keep a Google session.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun OmniaGoogleSignInDialog(onCookies: (Map<String, String>) -> Unit, onDismiss: () -> Unit) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(modifier = Modifier.fillMaxSize()) {
            Column {
                TopAppBar(
                    titleStr = stringResource(OmniaR.string.omnia_google_sign_in_title),
                    navigationIcon = {
                        IconButton(onClick = onDismiss) {
                            Icon(imageVector = CompoundIcons.Close(), contentDescription = stringResource(CommonStrings.action_close))
                        }
                    },
                )
                Text(
                    text = stringResource(OmniaR.string.omnia_google_sign_in_hint),
                    style = ElementTheme.typography.fontBodySmRegular,
                    color = ElementTheme.colors.textSecondary,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
                AndroidView(
                    factory = { context -> googleSignInWebView(context, onCookies) },
                    onRelease = { webView ->
                        webView.destroy()
                        CookieManager.getInstance().removeAllCookies(null)
                    },
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
private fun googleSignInWebView(context: android.content.Context, onCookies: (Map<String, String>) -> Unit): WebView {
    val cookieManager = CookieManager.getInstance()
    cookieManager.removeAllCookies(null)
    cookieManager.setAcceptCookie(true)
    return WebView(context).apply {
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        // Google refuses sign-ins from embedded WebViews it recognises ("; wv"), so look like the phone's Chrome.
        settings.userAgentString = settings.userAgentString.replace("; wv", "").replace(Regex("Version/\\S+ "), "")
        var done = false
        webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView, url: String?) {
                if (done || url?.startsWith(GOOGLE_MESSAGES_URL) != true) return
                googleMessagesCookies(cookieManager.getCookie(GOOGLE_MESSAGES_URL))?.let {
                    done = true
                    onCookies(it)
                }
            }
        }
        loadUrl(GOOGLE_MESSAGES_SIGN_IN_URL)
    }
}
