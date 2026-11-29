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
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.quotapulse.app.QuotaPulseApp
import com.quotapulse.app.data.model.ProviderId
import com.quotapulse.app.data.model.ProviderQuota
import com.quotapulse.app.data.model.WindowKind
import com.quotapulse.app.data.network.AntigravityWebScraper
import com.quotapulse.app.data.parser.QuotaParsers
import com.quotapulse.app.data.storage.SecurePrefs
import com.quotapulse.app.ui.theme.CardSurface
import com.quotapulse.app.ui.theme.ClaudeColor
import com.quotapulse.app.ui.theme.CodexColor
import com.quotapulse.app.ui.theme.DarkBg
import com.quotapulse.app.ui.theme.GeminiColor
import com.quotapulse.app.ui.theme.QuotaPulseTheme
import com.quotapulse.app.ui.theme.TextMuted
import com.quotapulse.app.ui.theme.TextSecondary
import kotlin.math.roundToInt

class WebLoginActivity : ComponentActivity() {

    private var targetProvider: ProviderId = ProviderId.CODEX
    private var loadProgress by mutableIntStateOf(0)
    private var sessionDetected by mutableStateOf(false)
    private var capturedAccessToken by mutableStateOf<String?>(null)
    private var capturedAgyQuota by mutableStateOf<ProviderQuota?>(null)
    private var statusHint by mutableStateOf("로그인 후 상단의 '연동 완료'를 눌러주세요")
    private var currentUrl by mutableStateOf("")
    private var firstFrameCommitted by mutableStateOf(false)
    private var pageError by mutableStateOf<String?>(null)
    private var webViewRef: WebView? = null

    private val mainHandler = Handler(Looper.getMainLooper())
    private var agyPoller: Runnable? = null

    @OptIn(ExperimentalMaterial3Api::class)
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

        val accent = when (targetProvider) {
            ProviderId.CLAUDE -> ClaudeColor
            ProviderId.ANTIGRAVITY -> GeminiColor
            ProviderId.CODEX -> CodexColor
        }
        if (targetProvider == ProviderId.ANTIGRAVITY) {
            statusHint = if (hasGoogleCookies) {
                "Settings → Models 화면이 보이면 한도가 자동 감지됩니다"
            } else {
                "Google 로그인 후 Settings → Models 화면이 보이면 자동 감지됩니다"
            }
        }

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

                Scaffold(
                    containerColor = DarkBg,
                    topBar = {
                        Column {
                            TopAppBar(
                                colors = TopAppBarDefaults.topAppBarColors(containerColor = CardSurface),
                                navigationIcon = {
                                    IconButton(onClick = { finish() }) {
                                        Icon(
                                            Icons.AutoMirrored.Filled.ArrowBack,
                                            contentDescription = "닫기",
                                            tint = Color.White
                                        )
                                    }
                                },
                                title = {
                                    Column {
                                        Text(
                                            text = "${targetProvider.displayName} 웹 로그인",
                                            color = Color.White,
                                            fontSize = 15.sp,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = statusHint,
                                            color = if (sessionDetected) CodexColor else TextMuted,
                                            fontSize = 11.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                },
                                actions = {
                                    IconButton(
                                        onClick = {
                                            pageError = null
                                            firstFrameCommitted = false
                                            val wv = webViewRef
                                            if (wv != null) {
                                                if (wv.url.isNullOrBlank()) {
                                                    wv.loadUrl(startUrl)
                                                } else {
                                                    wv.reload()
                                                }
                                            }
                                        }
                                    ) {
                                        Icon(
                                            Icons.Default.Refresh,
                                            contentDescription = "새로고침",
                                            tint = TextSecondary
                                        )
                                    }
                                    Button(
                                        onClick = { captureAndFinish() },
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = if (sessionDetected) accent else Color(0xFF334155)
                                        ),
                                        modifier = Modifier.padding(end = 8.dp)
                                    ) {
                                        Icon(
                                            Icons.Default.Check,
                                            contentDescription = null,
                                            tint = Color.White
                                        )
                                        Spacer(Modifier.width(4.dp))
                                        Text("연동 완료", color = Color.White, fontSize = 12.sp)
                                    }
                                }
                            )
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(3.dp)
                                    .background(CardSurface)
                            ) {
                                if (loadProgress in 1..99) {
                                    LinearProgressIndicator(
                                        progress = { loadProgress / 100f },
                                        modifier = Modifier.fillMaxSize(),
                                        color = accent,
                                        trackColor = CardSurface
                                    )
                                }
                            }
                        }
                    }
                ) { padding ->
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(padding)
                    ) {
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
                                                pageError = "페이지 로드 실패 (${error?.errorCode ?: -1}): ${error?.description ?: "네트워크 오류"}"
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
                                                pageError = "HTTP $code 오류가 발생했습니다. 다시 시도하거나 Google 로그인 화면으로 이동해 주세요."
                                            }
                                        }

                                        override fun onRenderProcessGone(
                                            view: WebView?,
                                            detail: RenderProcessGoneDetail?
                                        ): Boolean {
                                            firstFrameCommitted = true
                                            pageError = "웹 뷰 렌더러가 중단되었습니다. 아래 '다시 시도'를 눌러주세요."
                                            return true
                                        }
                                    }
                                    loadUrl(startUrl)
                                }
                            }
                        )

                        if (!firstFrameCommitted && pageError == null) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(DarkBg.copy(alpha = 0.92f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(12.dp),
                                    modifier = Modifier.padding(24.dp)
                                ) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(32.dp),
                                        color = accent,
                                        strokeWidth = 3.dp
                                    )
                                    Text(
                                        text = "${targetProvider.displayName} 로그인 페이지 불러오는 중...",
                                        color = Color.White,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    if (currentUrl.isNotBlank()) {
                                        Text(
                                            text = currentUrl,
                                            color = TextMuted,
                                            fontSize = 11.sp,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                            textAlign = TextAlign.Center
                                        )
                                    }
                                }
                            }
                        }

                        pageError?.let { errText ->
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(DarkBg),
                                contentAlignment = Alignment.Center
                            ) {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(12.dp),
                                    modifier = Modifier.padding(24.dp)
                                ) {
                                    Text(
                                        text = "로그인 페이지를 표시할 수 없습니다",
                                        color = Color.White,
                                        fontSize = 16.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        text = errText,
                                        color = TextSecondary,
                                        fontSize = 12.sp,
                                        textAlign = TextAlign.Center
                                    )
                                    Button(
                                        onClick = {
                                            pageError = null
                                            firstFrameCommitted = false
                                            webViewRef?.loadUrl(startUrl)
                                        },
                                        colors = ButtonDefaults.buttonColors(containerColor = accent)
                                    ) {
                                        Text("다시 시도", color = Color(0xFF04131E), fontWeight = FontWeight.Bold)
                                    }
                                    if (targetProvider == ProviderId.ANTIGRAVITY) {
                                        OutlinedButton(
                                            onClick = {
                                                pageError = null
                                                firstFrameCommitted = false
                                                webViewRef?.loadUrl(AntigravityWebScraper.LOGIN_URL)
                                            }
                                        ) {
                                            Text("Google 로그인 페이지 열기", color = Color.White)
                                        }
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
                        wv.evaluateJavascript(AntigravityWebScraper.EXTRACT_MODELS_TEXT_JS) { raw ->
                            val text = decodeJsString(raw)
                            val parsed = QuotaParsers.parseAntigravityWebPageText(text)
                            if (parsed != null && parsed.windows.isNotEmpty()) {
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
                                val resetHint = g5w?.resetsAtEpochMs?.let {
                                    " · ↻ ${com.quotapulse.app.data.model.TimeFormatter.formatCountdown(it)}"
                                }.orEmpty()
                                statusHint = "AGY 한도 감지됨 ✓ (Gemini 5h ${g5 ?: "--"}% / 7d ${g7 ?: "--"}%$resetHint) — '연동 완료'를 누르세요"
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
                    statusHint = "ChatGPT 로그인 세션 감지됨 ✓ '연동 완료'를 누르세요"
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
                            statusHint = "ChatGPT 토큰 감지됨 ✓ '연동 완료'를 누르세요"
                        }
                    }
                }
            }
            ProviderId.CLAUDE -> {
                val cookies = cm.getCookie("https://claude.ai").orEmpty()
                if (cookies.contains("sessionKey=")) {
                    sessionDetected = true
                    statusHint = "Claude 로그인 세션 감지됨 ✓ '연동 완료'를 누르세요"
                }
            }
            ProviderId.ANTIGRAVITY -> {
                val cookies = cm.getCookie(AntigravityWebScraper.BASE_URL).orEmpty()
                if (currentUrl != null && currentUrl.contains("antigravity.google.com") &&
                    (cookies.contains("SID=") || cookies.contains("__Secure-1PSID="))
                ) {
                    if (capturedAgyQuota == null) {
                        statusHint = "로그인됨 ✓ Settings → Models 화면을 열면 한도가 자동 감지됩니다"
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

    private fun decodeJsString(raw: String?): String {
        if (raw.isNullOrBlank() || raw == "null") return ""
        val trimmed = raw.trim()
        if (trimmed.length >= 2 && trimmed.startsWith("\"") && trimmed.endsWith("\"")) {
            return trimmed.substring(1, trimmed.length - 1)
                .replace("\\n", "\n")
                .replace("\\r", "")
                .replace("\\t", "\t")
                .replace("\\\"", "\"")
                .replace("\\\\", "\\")
        }
        return trimmed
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
