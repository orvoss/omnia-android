/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.home.impl.omnia

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.FrameLayout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import io.element.android.libraries.omnia.OmniaLoginCookies
import io.element.android.libraries.omnia.OmniaLoginStep
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Omnia: the WebViews of in-app logins. Like [OmniaGoogleSignInDialog], they clear the cookie jar before and after, so
 * the app never keeps a session of the network, and look like Chrome (some sites refuse embedded WebViews).
 */
private const val CHECK_INTERVAL_MS = 2_000L
private const val DISCORD_LOGIN_URL = "https://discord.com/login"
private const val DISCORD_API_URL = "https://discord.com/api/"
private const val DESKTOP_CHROME_USER_AGENT =
    "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Safari/537.36"

private fun releaseLoginWebView(webView: WebView) {
    (webView.tag as? CookieLoginController)?.stop()
    webView.removeJavascriptInterface("omniaLogin")
    webView.destroy()
    CookieManager.getInstance().removeAllCookies(null)
}

/**
 * Shows [step]'s page and collects its fields as the user signs in. [onCollected] gets all the values once every
 * required field has one (null while some are missing), which is when "Done" can be offered; [onSubmit] is called once,
 * automatically, when that holds and the page's URL matches the step's `wait_for_url_pattern`.
 */
@Composable
internal fun OmniaCookiesWebView(
    step: OmniaLoginStep.Cookies,
    onCollected: (Map<String, String>?) -> Unit,
    onSubmit: (Map<String, String>) -> Unit,
    modifier: Modifier = Modifier,
) {
    val currentOnCollected by rememberUpdatedState(onCollected)
    val currentOnSubmit by rememberUpdatedState(onSubmit)
    AndroidView(
        factory = { context -> cookiesWebView(context, step, { currentOnCollected(it) }, { currentOnSubmit(it) }) },
        onRelease = ::releaseLoginWebView,
        modifier = modifier.fillMaxSize(),
    )
}

@SuppressLint("SetJavaScriptEnabled", "JavascriptInterface")
private fun cookiesWebView(
    context: Context,
    step: OmniaLoginStep.Cookies,
    onCollected: (Map<String, String>?) -> Unit,
    onSubmit: (Map<String, String>) -> Unit,
): WebView {
    val cookieManager = CookieManager.getInstance()
    cookieManager.setAcceptCookie(true)
    return WebView(context).apply {
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.userAgentString = OmniaLoginCookies.userAgent(settings.userAgentString, step.userAgent)
        cookieManager.setAcceptThirdPartyCookies(this, true)
        val controller = CookieLoginController(this, step, onCollected, onSubmit)
        tag = controller
        // Only this WebView gets the interface, for `extract_js` to report back through.
        addJavascriptInterface(controller.javascriptInterface, "omniaLogin")
        webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView, url: String?) = controller.onPageChanged()
            override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) = controller.onPageChanged()

            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                controller.sawRequest(request.url.toString(), request.requestHeaders.orEmpty())
                return null
            }
        }
        cookieManager.removeAllCookies {
            step.initialCookies.forEach { cookie ->
                cookieManager.setCookie(OmniaLoginCookies.initialCookieUrl(cookie, step.url), OmniaLoginCookies.initialCookieLine(cookie))
            }
            loadUrl(step.url)
            controller.start()
        }
    }
}

/**
 * Finds a cookies step's fields in a [WebView]. Everything but [sawRequest] and the JavaScript interface runs on the
 * main thread; those two run on WebView's own threads and hand over through [handler].
 */
private class CookieLoginController(
    private val webView: WebView,
    private val step: OmniaLoginStep.Cookies,
    private val onCollected: (Map<String, String>?) -> Unit,
    private val onSubmit: (Map<String, String>) -> Unit,
) {
    private val handler = Handler(Looper.getMainLooper())
    private val headers = ConcurrentHashMap<String, String>()
    private var localStorage: Map<String, String> = emptyMap()
    private var extracted: Map<String, String> = emptyMap()
    private var extracting = false
    private var submitted = false
    private var stopped = false

    private val ticker = object : Runnable {
        override fun run() {
            if (stopped) return
            startExtracting()
            check()
            handler.postDelayed(this, CHECK_INTERVAL_MS)
        }
    }

    /** `omniaLogin` in the page; its callbacks come on a background thread. */
    val javascriptInterface = object {
        @JavascriptInterface
        fun extracted(json: String?) {
            handler.post {
                extracting = false
                if (stopped || json == null) return@post
                extracted = OmniaLoginCookies.stringValues(json)
                check()
            }
        }
    }

    fun start() {
        handler.postDelayed(ticker, CHECK_INTERVAL_MS)
    }

    fun stop() {
        stopped = true
        handler.removeCallbacksAndMessages(null)
    }

    /** A page finished or the URL changed (also for single page apps): look again. */
    fun onPageChanged() {
        extracting = false
        startExtracting()
        check()
    }

    /** Called on a background thread for each request the page makes. */
    fun sawRequest(url: String, requestHeaders: Map<String, String>) {
        for (field in step.fields) {
            for (source in field.sources) {
                if (source.type != "request_header") continue
                OmniaLoginCookies.headerValue(source, url, requestHeaders)
                    ?.takeIf { OmniaLoginCookies.matches(field.pattern, it) }
                    ?.let { headers[field.id] = it }
            }
        }
    }

    private fun startExtracting() {
        val js = step.extractJs ?: return
        if (stopped || extracting || extracted.isNotEmpty()) return
        extracting = true
        webView.evaluateJavascript(OmniaLoginCookies.extractScript(js), null)
    }

    private fun check() {
        if (stopped || submitted) return
        val names = OmniaLoginCookies.localStorageNames(step.fields)
        if (names.isEmpty()) {
            evaluate()
        } else {
            webView.evaluateJavascript(OmniaLoginCookies.localStorageScript(names)) {
                localStorage = OmniaLoginCookies.parseLocalStorage(it)
                evaluate()
            }
        }
    }

    private fun evaluate() {
        if (stopped || submitted) return
        val seen = OmniaLoginCookies.Seen(
            cookieHeader = { CookieManager.getInstance().getCookie(it) },
            localStorage = localStorage,
            headers = headers.toMap(),
            extracted = extracted,
        )
        val values = OmniaLoginCookies.collect(step.fields, step.url, seen)
        val ready = OmniaLoginCookies.missing(step.fields, values).isEmpty()
        onCollected(values.takeIf { ready })
        val pattern = step.waitForUrlPattern
        if (ready && (pattern == null || OmniaLoginCookies.matches(pattern, webView.url.orEmpty()))) {
            submitted = true
            onSubmit(values)
        }
    }
}

/**
 * Omnia's login browser on the server, shown by its own page at [viewUrl]: the remote screen fills the view. While a text
 * field there has focus (the page says so through `omniaBrowser`), an invisible native field takes the phone's keyboard,
 * so it comes up like for any field of the app and password managers can fill it; what's typed goes to the page's
 * `omniaSend`, which types it on the server. Nothing is kept on the phone.
 */
@SuppressLint("SetJavaScriptEnabled", "JavascriptInterface")
@Composable
internal fun OmniaLoginBrowserView(viewUrl: String, modifier: Modifier = Modifier) {
    AndroidView(
        factory = { context ->
            val webView = WebView(context).apply {
                settings.javaScriptEnabled = true
                setBackgroundColor(Color.TRANSPARENT)
                isVerticalScrollBarEnabled = false
                isHorizontalScrollBarEnabled = false
                overScrollMode = View.OVER_SCROLL_NEVER
                // Taps go to the page, but the keyboard stays with the native field.
                isFocusable = false
                isFocusableInTouchMode = false
                webViewClient = WebViewClient()
            }
            val field = LoginBrowserField(context, webView)
            webView.addJavascriptInterface(field.javascriptInterface, "omniaBrowser")
            webView.loadUrl(viewUrl)
            FrameLayout(context).apply {
                addView(webView, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
                // On screen (password managers skip views that aren't), 1 px, behind nothing the user sees.
                addView(field, FrameLayout.LayoutParams(1, 1, Gravity.BOTTOM or Gravity.START))
                tag = webView
            }
        },
        onRelease = { layout ->
            val webView = layout.tag as WebView
            webView.removeJavascriptInterface("omniaBrowser")
            webView.destroy()
        },
        modifier = modifier.fillMaxSize(),
    )
}

/**
 * The login browser's keyboard field. Its text starts as a few spaces (so Backspace always changes something); each
 * change is sent as how many characters to delete and what to type, and it's reset when nothing is being composed.
 */
@SuppressLint("ViewConstructor")
private class LoginBrowserField(context: Context, private val webView: WebView) : EditText(context) {
    private val handler = Handler(Looper.getMainLooper())
    private var last = SENTINEL
    private var resetting = false

    init {
        alpha = 0f
        background = null
        isCursorVisible = false
        setTextColor(Color.TRANSPARENT)
        setPadding(0, 0, 0, 0)
        imeOptions = EditorInfo.IME_ACTION_GO or EditorInfo.IME_FLAG_NO_EXTRACT_UI
        setText(SENTINEL)
        addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable) {
                if (resetting) return
                val now = s.toString()
                val same = last.commonPrefixWith(now).length
                val back = last.length - same
                val typed = now.substring(same)
                last = now
                if (back > 0 || typed.isNotEmpty()) send(back, typed, "")
                val composing = BaseInputConnection.getComposingSpanStart(s) != -1
                if (!composing && (now.length < 4 || now.length > 64)) reset()
            }
        })
        setOnEditorActionListener { _, _, _ ->
            send(0, "", "Enter")
            true
        }
    }

    /** `omniaBrowser` in the page; its calls come on a background thread. */
    val javascriptInterface = object {
        @JavascriptInterface
        fun keyboard(show: Boolean, kind: String?) {
            handler.post { if (show) show(kind.orEmpty()) else hide() }
        }

        @JavascriptInterface
        fun keyboard(show: Boolean) = keyboard(show, "")
    }

    private fun show(kind: String) {
        val inputMethods = context.getSystemService(InputMethodManager::class.java) ?: return
        inputType = when (kind) {
            "password" -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            "email" -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
            "tel" -> InputType.TYPE_CLASS_PHONE
            "number" -> InputType.TYPE_CLASS_NUMBER
            else -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        }
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            setAutofillHints(if (kind == "password") View.AUTOFILL_HINT_PASSWORD else View.AUTOFILL_HINT_USERNAME)
        }
        reset()
        requestFocus()
        inputMethods.restartInput(this)
        inputMethods.showSoftInput(this, 0)
    }

    private fun hide() {
        val inputMethods = context.getSystemService(InputMethodManager::class.java) ?: return
        inputMethods.hideSoftInputFromWindow(windowToken, 0)
        clearFocus()
    }

    private fun reset() {
        resetting = true
        setText(SENTINEL)
        setSelection(SENTINEL.length)
        last = SENTINEL
        resetting = false
    }

    private fun send(back: Int, text: String, key: String) {
        webView.evaluateJavascript("window.omniaSend && window.omniaSend($back, ${JSONObject.quote(text)}, ${JSONObject.quote(key)})", null)
    }

    private companion object {
        const val SENTINEL = "        "
    }
}

/** Discord's login page; [onToken] gets the account token once, from the `Authorization` header Discord's own requests carry. */
@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun OmniaDiscordWebView(onToken: (String) -> Unit, modifier: Modifier = Modifier) {
    val currentOnToken by rememberUpdatedState(onToken)
    AndroidView(
        factory = { context ->
            val cookieManager = CookieManager.getInstance()
            cookieManager.setAcceptCookie(true)
            val handler = Handler(Looper.getMainLooper())
            val found = AtomicBoolean(false)
            WebView(context).apply {
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.userAgentString = DESKTOP_CHROME_USER_AGENT
                cookieManager.setAcceptThirdPartyCookies(this, true)
                webViewClient = object : WebViewClient() {
                    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                        if (request.url.toString().startsWith(DISCORD_API_URL)) {
                            val token = request.requestHeaders.orEmpty().entries
                                .firstOrNull { it.key.equals("Authorization", ignoreCase = true) }?.value
                            // A user token is the bare string; bots' and OAuth ones have a scheme before it.
                            if (!token.isNullOrBlank() && ' ' !in token && found.compareAndSet(false, true)) {
                                handler.post { currentOnToken(token) }
                            }
                        }
                        return null
                    }
                }
                cookieManager.removeAllCookies { loadUrl(DISCORD_LOGIN_URL) }
            }
        },
        onRelease = ::releaseLoginWebView,
        modifier = modifier.fillMaxSize(),
    )
}
