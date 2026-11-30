package com.quotapulse.app.ui

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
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
import kotlin.math.roundToInt

class WebLoginActivity : ComponentActivity() {

    private var targetProvider: ProviderId = ProviderId.CODEX
    private var loadProgress by mutableIntStateOf(0)
    private var sessionDetected by mutableStateOf(false)
    private var capturedAccessToken by mutableStateOf<String?>(null)
    private var capturedAgyQuota by mutableStateOf<ProviderQuota?>(null)
    private var statusHint by mutableStateOf("로그인 후 상단의 '연동 완료'를 눌러주세요")
    private var webViewRef: WebView? = null

    private val mainHandler = Handler(Looper.getMainLooper())
    private var agyPoller: Runnable? = null

    @OptIn(ExperimentalMaterial3Api::class)
    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )

        val providerName = intent.getStringExtra(EXTRA_PROVIDER)
        targetProvider = ProviderId.entries.firstOrNull { it.name == providerName } ?: ProviderId.CODEX

        val startUrl = when (targetProvider) {
            ProviderId.CODEX -> "https://chatgpt.com/auth/login"
            ProviderId.CLAUDE -> "https://claude.ai/settings/usage"
            ProviderId.ANTIGRAVITY -> AntigravityWebScraper.MODELS_URL
        }
        val accent = when (targetProvider) {
            ProviderId.CLAUDE -> ClaudeColor
            ProviderId.ANTIGRAVITY -> GeminiColor
            ProviderId.CODEX -> CodexColor
        }
        if (targetProvider == ProviderId.ANTIGRAVITY) {
            statusHint = "Google 로그인 후 Settings → Models 화면이 보이면 자동 감지됩니다"
        }

        setContent {
            QuotaPulseTheme {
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
                                            fontSize = 16.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                        Text(
                                            text = statusHint,
                                            color = if (sessionDetected) CodexColor else TextMuted,
                                            fontSize = 11.sp
                                        )
                                    }
                                },
                                actions = {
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
                            if (loadProgress in 1..99) {
                                LinearProgressIndicator(
                                    progress = { loadProgress / 100f },
                                    modifier = Modifier.fillMaxWidth(),
                                    color = accent
                                )
                            }
                        }
                    }
                ) { padding ->
                    AndroidView(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(padding),
                        factory = { ctx ->
                            CookieManager.getInstance().setAcceptCookie(true)
                            WebView(ctx).apply {
                                webViewRef = this
                                CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                                isFocusable = true
                                isFocusableInTouchMode = true

                                settings.javaScriptEnabled = true
                                settings.domStorageEnabled = true
                                settings.javaScriptCanOpenWindowsAutomatically = true
                                settings.setSupportMultipleWindows(true)
                                settings.loadWithOverviewMode = true
                                settings.useWideViewPort = true
                                // Remove "; wv" token so Google/OpenAI/Claude login pages work cleanly
                                settings.userAgentString = MOBILE_CHROME_UA

                                webChromeClient = object : WebChromeClient() {
                                    override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                        loadProgress = newProgress
                                    }

                                    override fun onCreateWindow(
                                        view: WebView?,
                                        isDialog: Boolean,
                                        isUserGesture: Boolean,
                                        resultMsg: Message?
                                    ): Boolean {
                                        val mainWebView = view ?: return false
                                        val tempWebView = WebView(ctx).apply {
                                            webViewClient = object : WebViewClient() {
                                                override fun shouldOverrideUrlLoading(
                                                    v: WebView?,
                                                    request: WebResourceRequest?
                                                ): Boolean {
                                                    val targetUrl = request?.url?.toString()
                                                    if (!targetUrl.isNullOrBlank()) {
                                                        mainWebView.loadUrl(targetUrl)
                                                    }
                                                    v?.destroy()
                                                    return true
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
                                        val scheme = request?.url?.scheme?.lowercase()
                                        return scheme != "http" && scheme != "https"
                                    }

                                    override fun onPageFinished(view: WebView?, url: String?) {
                                        super.onPageFinished(view, url)
                                        checkSession(view, url)
                                    }
                                }
                                loadUrl(startUrl)
                            }
                        }
                    )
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
        super.onDestroy()
    }

    private fun startAgyDomPolling() {
        val runnable = object : Runnable {
            override fun run() {
                val wv = webViewRef
                if (wv != null && !isFinishing) {
                    val url = wv.url.orEmpty()
                    if (url.contains("antigravity.google.com")) {
                        wv.evaluateJavascript(
                            "(function(){ return (document.body && document.body.innerText) ? document.body.innerText : ''; })();"
                        ) { raw ->
                            val text = decodeJsString(raw)
                            val parsed = QuotaParsers.parseAntigravityWebPageText(text)
                            if (parsed != null && parsed.windows.isNotEmpty()) {
                                capturedAgyQuota = parsed
                                sessionDetected = true
                                val g5 = parsed.windowFor(WindowKind.FIVE_HOUR, "Gemini")?.remainingPercent?.roundToInt()
                                val g7 = parsed.windowFor(WindowKind.WEEKLY, "Gemini")?.remainingPercent?.roundToInt()
                                statusHint = "AGY 한도 감지됨 ✓ (Gemini 5h ${g5 ?: "--"}% / 7d ${g7 ?: "--"}%) — '연동 완료'를 누르세요"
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
        private const val MOBILE_CHROME_UA =
            "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

        fun createIntent(context: Context, provider: ProviderId): Intent =
            Intent(context, WebLoginActivity::class.java).apply {
                putExtra(EXTRA_PROVIDER, provider.name)
            }
    }
}
