package com.quotapulse.app.ui

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.quotapulse.app.QuotaPulseApp
import com.quotapulse.app.R
import com.quotapulse.app.data.model.ProviderId
import com.quotapulse.app.data.model.ProviderQuota
import com.quotapulse.app.data.model.WindowKind
import com.quotapulse.app.data.network.AntigravityWebScraper
import com.quotapulse.app.data.parser.QuotaParsers
import com.quotapulse.app.data.storage.SecurePrefs
import com.quotapulse.app.ui.components.DotBar
import com.quotapulse.app.ui.components.Mono
import com.quotapulse.app.ui.components.PillButton
import com.quotapulse.app.ui.components.RefreshGlyph
import com.quotapulse.app.ui.theme.Alert
import com.quotapulse.app.ui.theme.Fg
import com.quotapulse.app.ui.theme.FgMuted
import com.quotapulse.app.ui.theme.Ink
import com.quotapulse.app.ui.theme.QuotaPulseTheme
import kotlin.math.roundToInt

class WebLoginActivity : ComponentActivity() {

    private var targetProvider: ProviderId = ProviderId.CODEX
    private var loadProgress by mutableIntStateOf(0)
    private var sessionDetected by mutableStateOf(false)
    private var capturedAccessToken by mutableStateOf<String?>(null)
    private var capturedAgyQuota by mutableStateOf<ProviderQuota?>(null)
    private var statusHint by mutableStateOf("")
    private var currentUrl by mutableStateOf("")
    private var firstFrameCommitted by mutableStateOf(false)
    private var pageError by mutableStateOf<String?>(null)
    private var webViewRef: WebView? = null

    private val mainHandler = Handler(Looper.getMainLooper())
    private var agyPoller: Runnable? = null

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val providerName = intent.getStringExtra(EXTRA_PROVIDER)
        targetProvider = ProviderId.entries.firstOrNull { it.name == providerName } ?: ProviderId.CODEX

        val hasGoogleCookies = if (targetProvider == ProviderId.ANTIGRAVITY) {
            val c = runCatching {
                CookieManager.getInstance().getCookie(AntigravityWebScraper.BASE_URL).orEmpty()
            }.getOrDefault("")
            c.contains("SID=") || c.contains("__Secure-1PSID=") || c.contains("SAPISID=")
        } else {
            false
        }

        val startUrl = when (targetProvider) {
            ProviderId.CODEX -> "https://chatgpt.com/auth/login"
            ProviderId.CLAUDE -> "https://claude.ai/settings/usage"
            ProviderId.ANTIGRAVITY -> if (hasGoogleCookies) {
                AntigravityWebScraper.MODELS_URL
            } else {
                AntigravityWebScraper.LOGIN_URL
            }
        }
        currentUrl = startUrl

        statusHint = getString(
            when {
                targetProvider != ProviderId.ANTIGRAVITY -> R.string.web_login_hint
                hasGoogleCookies -> R.string.web_login_hint_agy
                else -> R.string.web_login_hint_agy_google
            }
        )

        setContent {
            QuotaPulseTheme {
                BackHandler {
                    val wv = webViewRef
                    if (wv != null && wv.canGoBack()) {
                        wv.goBack()
                    } else {
                        finish()
                    }
                }

                Column(modifier = Modifier.fillMaxSize().background(Ink).systemBarsPadding()) {
                    // Header: ← GPT LOGIN ·········· ↻  DONE
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(start = 4.dp, end = 12.dp, top = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(onClick = { finish() }) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = getString(R.string.standby_menu_close), tint = Fg)
                        }
                        Mono(
                            text = getString(R.string.web_login_header, serviceLabel(targetProvider)),
                            bold = true,
                            spacing = 2.sp,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(onClick = { reloadPage(startUrl) }) {
                            RefreshGlyph(spinning = loadProgress in 1..99, tint = FgMuted, contentDescription = getString(R.string.home_refresh_a11y))
                        }
                        PillButton(
                            text = getString(R.string.web_login_done),
                            onClick = { captureAndFinish() },
                            primary = sessionDetected,
                            height = 36.dp
                        )
                    }
                    Mono(
                        text = statusHint,
                        color = if (sessionDetected) Fg else FgMuted,
                        bold = sessionDetected,
                        size = 10.sp,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp)
                    )
                    // Load progress as a dot row, like every bar in the app.
                    Box(modifier = Modifier.fillMaxWidth().height(10.dp).padding(horizontal = 20.dp)) {
                        if (loadProgress in 1..99) {
                            DotBar(progress = loadProgress / 100f, pitch = 6.dp)
                        }
                    }
                    Spacer(Modifier.height(6.dp))

                    Box(modifier = Modifier.fillMaxSize()) {
                        AndroidView(
                            modifier = Modifier.fillMaxSize(),
                            factory = { ctx ->
                                CookieManager.getInstance().setAcceptCookie(true)
                                WebView(ctx).apply {
                                    // Explicit MATCH_PARENT prevents Compose AndroidView from measuring WebView as 0px on 100%-height SPAs
                                    layoutParams = ViewGroup.LayoutParams(
                                        ViewGroup.LayoutParams.MATCH_PARENT,
                                        ViewGroup.LayoutParams.MATCH_PARENT
                                    )
                                    webViewRef = this
                                    CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                                    setBackgroundColor(android.graphics.Color.WHITE)
                                    isFocusable = true
                                    isFocusableInTouchMode = true

                                    settings.javaScriptEnabled = true
                                    settings.domStorageEnabled = true
                                    settings.databaseEnabled = true
                                    settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                                    settings.javaScriptCanOpenWindowsAutomatically = true
                                    settings.setSupportMultipleWindows(true)
                                    settings.loadWithOverviewMode = true
                                    settings.useWideViewPort = true
                                    settings.builtInZoomControls = true
                                    settings.displayZoomControls = false
                                    // Preserve real Chromium version while stripping "; wv" / "Version/4.0"
                                    settings.userAgentString =
                                        AntigravityWebScraper.buildChromeUserAgent(settings.userAgentString)

                                    webChromeClient = object : WebChromeClient() {
                                        override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                            loadProgress = newProgress
                                            if (newProgress >= 80) {
                                                firstFrameCommitted = true
                                            }
                                        }

                                        override fun onCreateWindow(
                                            view: WebView?,
                                            isDialog: Boolean,
                                            isUserGesture: Boolean,
                                            resultMsg: Message?
                                        ): Boolean {
                                            val mainWebView = view ?: return false
                                            var redirected = false
                                            val tempWebView = WebView(ctx).apply {
                                                settings.javaScriptEnabled = true
                                                webViewClient = object : WebViewClient() {
                                                    private fun routePopup(v: WebView?, targetUrl: String?) {
                                                        if (!redirected && !targetUrl.isNullOrBlank() &&
                                                            (targetUrl.startsWith("http://") || targetUrl.startsWith("https://"))
                                                        ) {
                                                            redirected = true
                                                            mainWebView.loadUrl(targetUrl)
                                                            v?.stopLoading()
                                                            v?.destroy()
                                                        }
                                                    }

                                                    override fun shouldOverrideUrlLoading(
                                                        v: WebView?,
                                                        request: WebResourceRequest?
                                                    ): Boolean {
                                                        routePopup(v, request?.url?.toString())
                                                        return true
                                                    }

                                                    override fun onPageStarted(
                                                        v: WebView?,
                                                        url: String?,
                                                        favicon: Bitmap?
                                                    ) {
                                                        routePopup(v, url)
                                                    }
                                                }
                                            }
                                            val transport = resultMsg?.obj as? WebView.WebViewTransport
                                            transport?.webView = tempWebView
                                            resultMsg?.sendToTarget()
                                            return true
                                        }
                                    }

                                    webViewClient = object : WebViewClient() {
                                        override fun shouldOverrideUrlLoading(
                                            view: WebView?,
                                            request: WebResourceRequest?
                                        ): Boolean {
                                            if (request?.isForMainFrame != true) return false
                                            val scheme = request.url?.scheme?.lowercase()
                                            return scheme !in setOf("http", "https", "about", "data", "blob")
                                        }

                                        override fun onPageStarted(
                                            view: WebView?,
                                            url: String?,
                                            favicon: Bitmap?
                                        ) {
                                            super.onPageStarted(view, url, favicon)
                                            if (!url.isNullOrBlank()) {
                                                currentUrl = url
                                            }
                                            pageError = null
                                            if (targetProvider == ProviderId.ANTIGRAVITY) {
                                                view?.evaluateJavascript(AntigravityWebScraper.INSTALL_NETWORK_HOOK_JS, null)
                                            }
                                        }

                                        override fun onPageCommitVisible(view: WebView?, url: String?) {
                                            super.onPageCommitVisible(view, url)
                                            firstFrameCommitted = true
                                        }

                                        override fun onPageFinished(view: WebView?, url: String?) {
                                            super.onPageFinished(view, url)
                                            firstFrameCommitted = true
                                            if (!url.isNullOrBlank()) {
                                                currentUrl = url
                                            }
                                            if (targetProvider == ProviderId.ANTIGRAVITY) {
                                                view?.evaluateJavascript(AntigravityWebScraper.INSTALL_NETWORK_HOOK_JS, null)
                                            }
                                            checkSession(view, url)
                                        }

                                        override fun onReceivedError(
                                            view: WebView?,
                                            request: WebResourceRequest?,
                                            error: WebResourceError?
                                        ) {
                                            super.onReceivedError(view, request, error)
                                            if (request?.isForMainFrame == true) {
                                                firstFrameCommitted = true
                                                pageError = "ERR ${error?.errorCode ?: -1} · ${error?.description ?: "OFFLINE"}"
                                            }
                                        }

                                        override fun onReceivedHttpError(
                                            view: WebView?,
                                            request: WebResourceRequest?,
                                            errorResponse: WebResourceResponse?
                                        ) {
                                            super.onReceivedHttpError(view, request, errorResponse)
                                            val code = errorResponse?.statusCode ?: 0
                                            if (request?.isForMainFrame == true && code >= 400) {
                                                firstFrameCommitted = true
                                                pageError = "HTTP $code"
                                            }
                                        }

                                        override fun onRenderProcessGone(
                                            view: WebView?,
                                            detail: RenderProcessGoneDetail?
                                        ): Boolean {
                                            firstFrameCommitted = true
                                            pageError = "WEBVIEW CRASHED"
                                            return true
                                        }
                                    }
                                    if (targetProvider == ProviderId.ANTIGRAVITY) {
                                        AntigravityWebScraper.installDocumentStartHook(this)
                                    }
                                    loadUrl(startUrl)
                                }
                            }
                        )


                        if (!firstFrameCommitted && pageError == null) {
                            Box(
                                modifier = Modifier.fillMaxSize().background(Ink),
                                contentAlignment = Alignment.CenterStart
                            ) {
                                Column(
                                    verticalArrangement = Arrangement.spacedBy(12.dp),
                                    modifier = Modifier.padding(horizontal = 28.dp)
                                ) {
                                    Mono(getString(R.string.web_login_loading), bold = true, size = 12.sp)
                                    DotBar(progress = loadProgress / 100f, pitch = 7.dp)
                                    if (currentUrl.isNotBlank()) {
                                        Mono(currentUrl, color = FgMuted, size = 10.sp, spacing = 0.sp)
                                    }
                                }
                            }
                        }

                        pageError?.let { errText ->
                            Box(
                                modifier = Modifier.fillMaxSize().background(Ink),
                                contentAlignment = Alignment.CenterStart
                            ) {
                                Column(
                                    verticalArrangement = Arrangement.spacedBy(12.dp),
                                    modifier = Modifier.padding(horizontal = 28.dp)
                                ) {
                                    Mono(getString(R.string.web_login_failed), bold = true, color = Alert, size = 13.sp)
                                    Mono(errText, color = FgMuted, size = 11.sp, spacing = 0.sp)
                                    Spacer(Modifier.height(8.dp))
                                    PillButton(
                                        text = getString(R.string.web_login_retry),
                                        onClick = { reloadPage(startUrl, forceStart = true) },
                                        modifier = Modifier.fillMaxWidth(),
                                        height = 44.dp
                                    )
                                    if (targetProvider == ProviderId.ANTIGRAVITY) {
                                        PillButton(
                                            text = getString(R.string.web_login_google),
                                            onClick = { reloadPage(AntigravityWebScraper.LOGIN_URL, forceStart = true) },
                                            modifier = Modifier.fillMaxWidth(),
                                            primary = false,
                                            height = 44.dp
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        if (targetProvider == ProviderId.ANTIGRAVITY) {
            startAgyDomPolling()
        }
    }

    override fun onDestroy() {
        agyPoller?.let { mainHandler.removeCallbacks(it) }
        agyPoller = null
        webViewRef?.let { wv ->
            runCatching {
                wv.stopLoading()
                wv.destroy()
            }
        }
        webViewRef = null
        super.onDestroy()
    }

    private fun startAgyDomPolling() {
        val runnable = object : Runnable {
            override fun run() {
                val wv = webViewRef
                if (wv != null && !isFinishing) {
                    val url = wv.url.orEmpty()
                    if (url.contains("antigravity.google.com")) {
                        fun applyCandidate(parsed: ProviderQuota?) {
                            if (parsed == null || parsed.windows.isEmpty()) return
                            val prev = capturedAgyQuota
                            val prevScore = prev?.let { it.windows.size * 10 + it.windows.count { w -> w.resetsAtEpochMs != null } * 20 } ?: -1
                            val nextScore = parsed.windows.size * 10 + parsed.windows.count { w -> w.resetsAtEpochMs != null } * 20
                            if (nextScore >= prevScore) {
                                capturedAgyQuota = parsed
                            }
                            sessionDetected = true
                            val best = capturedAgyQuota ?: parsed
                            val g5w = best.windowFor(WindowKind.FIVE_HOUR, "Gemini")
                            val g7w = best.windowFor(WindowKind.WEEKLY, "Gemini")
                            val g5 = g5w?.remainingPercent?.roundToInt()
                            val g7 = g7w?.remainingPercent?.roundToInt()
                            val reset = g5w?.let { com.quotapulse.app.data.model.TimeFormatter.formatWindowReset(it) }.orEmpty()
                            statusHint = getString(R.string.web_login_detected_agy, g5?.toString() ?: "--", g7?.toString() ?: "--", reset).trim()
                        }

                        wv.evaluateJavascript(AntigravityWebScraper.EXTRACT_MODELS_TEXT_JS) { raw ->
                            val text = AntigravityWebScraper.decodeJsString(raw)
                            applyCandidate(QuotaParsers.parseAntigravityWebPageText(text))
                        }
                        wv.evaluateJavascript(AntigravityWebScraper.READ_NETWORK_PAYLOADS_JS) { rawPayloads ->
                            val payloadsJson = AntigravityWebScraper.decodeJsString(rawPayloads)
                            if (payloadsJson.isNotBlank() && payloadsJson != "[]") {
                                applyCandidate(QuotaParsers.parseAntigravityNetworkPayloads(payloadsJson))
                            }
                        }
                    }
                    mainHandler.postDelayed(this, 1500L)
                }
            }
        }
        agyPoller = runnable
        mainHandler.postDelayed(runnable, 2000L)
    }

    private fun checkSession(view: WebView?, currentUrl: String?) {
        val cm = CookieManager.getInstance()
        when (targetProvider) {
            ProviderId.CODEX -> {
                val cookies = cm.getCookie("https://chatgpt.com").orEmpty()
                if (cookies.contains("next-auth.session-token")) {
                    sessionDetected = true
                    statusHint = getString(R.string.web_login_detected)
                }
                if (currentUrl != null && currentUrl.startsWith("https://chatgpt.com") && capturedAccessToken == null) {
                    view?.evaluateJavascript(
                        """
                        (function() {
                            fetch('/api/auth/session', { credentials: 'include' })
                              .then(function(r){ return r.json(); })
                              .then(function(d){
                                  if (d && d.accessToken) { window.__qp_token = d.accessToken; }
                              }).catch(function(){});
                            return window.__qp_token || '';
                        })();
                        """.trimIndent()
                    ) { raw ->
                        val cleaned = raw?.trim('"').orEmpty()
                        if (cleaned.length > 20 && cleaned != "null") {
                            capturedAccessToken = cleaned
                            sessionDetected = true
                            statusHint = getString(R.string.web_login_detected)
                        }
                    }
                }
            }
            ProviderId.CLAUDE -> {
                val cookies = cm.getCookie("https://claude.ai").orEmpty()
                if (cookies.contains("sessionKey=")) {
                    sessionDetected = true
                    statusHint = getString(R.string.web_login_detected)
                }
            }
            ProviderId.ANTIGRAVITY -> {
                val cookies = cm.getCookie(AntigravityWebScraper.BASE_URL).orEmpty()
                if (currentUrl != null && currentUrl.contains("antigravity.google.com") &&
                    (cookies.contains("SID=") || cookies.contains("__Secure-1PSID="))
                ) {
                    if (capturedAgyQuota == null) {
                        statusHint = getString(R.string.web_login_hint_agy_signed_in)
                    }
                }
            }
        }
    }

    private fun captureAndFinish() {
        val cm = CookieManager.getInstance()
        cm.flush()
        val app = application as QuotaPulseApp

        when (targetProvider) {
            ProviderId.CODEX -> {
                val cookies = cm.getCookie("https://chatgpt.com").orEmpty()
                if (cookies.isNotBlank()) {
                    app.store.secure.putSecret(SecurePrefs.KEY_CODEX_COOKIE, cookies)
                }
                val token = capturedAccessToken
                if (!token.isNullOrBlank()) {
                    app.store.secure.putSecret(SecurePrefs.KEY_CODEX_ACCESS_TOKEN, token)
                    setResult(RESULT_OK)
                    finish()
                    return
                }
                val wv = webViewRef
                if (wv != null) {
                    wv.evaluateJavascript("(function(){ return window.__qp_token || ''; })();") { raw ->
                        val cleaned = raw?.trim('"').orEmpty()
                        if (cleaned.length > 20 && cleaned != "null") {
                            app.store.secure.putSecret(SecurePrefs.KEY_CODEX_ACCESS_TOKEN, cleaned)
                        }
                        if (cookies.isNotBlank() || cleaned.length > 20) {
                            setResult(RESULT_OK)
                        }
                        finish()
                    }
                    return
                }
                if (cookies.isNotBlank()) setResult(RESULT_OK)
            }
            ProviderId.CLAUDE -> {
                val cookies = cm.getCookie("https://claude.ai").orEmpty()
                if (cookies.isNotBlank()) {
                    app.store.secure.putSecret(SecurePrefs.KEY_CLAUDE_COOKIE, cookies)
                    extractCookieValue(cookies, "sessionKey")?.let { sk ->
                        app.store.secure.putSecret(SecurePrefs.KEY_CLAUDE_SESSION_KEY, sk)
                    }
                    setResult(RESULT_OK)
                }
            }
            ProviderId.ANTIGRAVITY -> {
                app.store.secure.putSecret(SecurePrefs.KEY_AGY_WEB_CONNECTED, "true")
                capturedAgyQuota?.let { quota ->
                    app.repository.saveManualAntigravityQuota(quota)
                }
                setResult(RESULT_OK)
            }
        }
        finish()
    }

    private fun reloadPage(url: String, forceStart: Boolean = false) {
        pageError = null
        firstFrameCommitted = false
        val wv = webViewRef ?: return
        if (forceStart || wv.url.isNullOrBlank()) wv.loadUrl(url) else wv.reload()
    }

    private fun serviceLabel(provider: ProviderId): String = when (provider) {
        ProviderId.CODEX -> "GPT"
        ProviderId.CLAUDE -> "CLAUDE"
        ProviderId.ANTIGRAVITY -> "AGY"
    }

    private fun extractCookieValue(cookieHeader: String, name: String): String? {
        return cookieHeader.split(";")
            .map { it.trim() }
            .firstOrNull { it.startsWith("$name=") }
            ?.substringAfter("$name=")
            ?.trim()
    }

    companion object {
        private const val EXTRA_PROVIDER = "extra_provider"

        fun createIntent(context: Context, provider: ProviderId): Intent =
            Intent(context, WebLoginActivity::class.java).apply {
                putExtra(EXTRA_PROVIDER, provider.name)
            }
    }
}
