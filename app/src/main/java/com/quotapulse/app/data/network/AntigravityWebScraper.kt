package com.quotapulse.app.data.network

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.quotapulse.app.data.model.ProviderId
import com.quotapulse.app.data.model.ProviderQuota
import com.quotapulse.app.data.model.ProviderStatus
import com.quotapulse.app.data.parser.QuotaParsers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlin.coroutines.resume

/**
 * Fetches Antigravity (agy) quota directly on-device without a PC by loading the official
 * https://antigravity.google.com/remote Models & Usage settings page inside a WebView
 * reusing the user's logged-in CookieManager session.
 *
 * When a foreground Activity is available, attaches the WebView behind the app content so Chromium's
 * compositor, requestAnimationFrame, CSS transitions, and IntersectionObserver all run.
 * Also hooks fetch/XHR to capture quota JSON responses even if the DOM layout changes.
 */
class AntigravityWebScraper(
    private val context: Context,
    private val foregroundActivityProvider: () -> Activity? = { null }
) {

    fun hasSessionCookies(): Boolean {
        return try {
            val cookies = CookieManager.getInstance().getCookie(BASE_URL).orEmpty()
            cookies.contains("SID=") || cookies.contains("__Secure-1PSID=") || cookies.contains("SAPISID=")
        } catch (_: Exception) {
            false
        }
    }

    suspend fun fetch(): ProviderQuota {
        val result = withTimeoutOrNull(FETCH_TIMEOUT_MS) {
            scrapeOnMainThread()
        }
        return result ?: ProviderQuota(
            provider = ProviderId.ANTIGRAVITY,
            status = ProviderStatus.ERROR,
            sourceUsed = "agy-web",
            errorMessage = "TIMEOUT"
        )
    }

    @SuppressLint("SetJavaScriptEnabled", "ClickableViewAccessibility")
    private suspend fun scrapeOnMainThread(): ProviderQuota = suspendCancellableCoroutine { cont ->
        val mainHandler = Handler(Looper.getMainLooper())
        mainHandler.post {
            var finished = false
            var webView: WebView? = null
            var pollRunnable: Runnable? = null

            fun cleanupWebView() {
                val wv = webView ?: return
                webView = null
                try {
                    (wv.parent as? ViewGroup)?.removeView(wv)
                } catch (_: Exception) {
                }
                try {
                    wv.stopLoading()
                    wv.destroy()
                } catch (_: Exception) {
                }
            }

            fun finishWith(quota: ProviderQuota) {
                if (finished) return
                finished = true
                pollRunnable?.let { mainHandler.removeCallbacks(it) }
                cleanupWebView()
                if (cont.isActive) {
                    cont.resume(quota)
                }
            }

            cont.invokeOnCancellation {
                mainHandler.post {
                    pollRunnable?.let { mainHandler.removeCallbacks(it) }
                    cleanupWebView()
                }
            }

            try {
                val cm = CookieManager.getInstance()
                cm.setAcceptCookie(true)

                val hostActivity = foregroundActivityProvider()?.takeIf { !it.isFinishing && !it.isDestroyed }
                val decorView = hostActivity?.window?.decorView as? ViewGroup

                val wv = WebView(hostActivity ?: context.applicationContext).apply {
                    cm.setAcceptThirdPartyCookies(this, true)
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.databaseEnabled = true
                    settings.useWideViewPort = true
                    settings.loadWithOverviewMode = true
                    settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                    settings.userAgentString = buildChromeUserAgent(settings.userAgentString)

                    if (decorView != null) {
                        isClickable = false
                        isFocusable = false
                        isFocusableInTouchMode = false
                        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                        setOnTouchListener { _, _ -> true }
                        // Index 0 = behind the opaque app content. Moving it off-screen instead leaves an empty
                        // visible rect, and Chromium then throttles rendering so lazily mounted rows never appear.
                        decorView.addView(this, 0, FrameLayout.LayoutParams(VIEW_W, VIEW_H))
                    } else {
                        measure(
                            View.MeasureSpec.makeMeasureSpec(VIEW_W, View.MeasureSpec.EXACTLY),
                            View.MeasureSpec.makeMeasureSpec(VIEW_H, View.MeasureSpec.EXACTLY)
                        )
                        layout(0, 0, VIEW_W, VIEW_H)
                    }
                    onResume()
                    resumeTimers()
                }
                webView = wv
                installDocumentStartHook(wv)

                var modelsClicks = 0
                var settingsClicks = 0
                var lastNavClickAttempt = -10
                var attempts = 0
                var reloaded = false
                var lastPayloads = ""
                var bestParsed: ProviderQuota? = null
                var lastText = ""

                fun richnessScore(q: ProviderQuota): Int =
                    q.windows.size * 10 + q.windows.count { it.resetsAtEpochMs != null } * 20

                fun recordCandidate(candidate: ProviderQuota?) {
                    if (candidate == null || candidate.windows.isEmpty()) return
                    val prev = bestParsed
                    if (prev == null || richnessScore(candidate) >= richnessScore(prev)) {
                        bestParsed = candidate
                    }
                }

                fun handlePollFailure(currentUrl: String) {
                    val lower = lastText.lowercase()
                    val errorMsg = when {
                        lastText.isBlank() -> "PAGE EMPTY"
                        (lower.contains("settings") || lower.contains("설정")) &&
                            !lower.contains("orchestrator") &&
                            !lower.contains("your plan") &&
                            !lower.contains("내 플랜") &&
                            !lower.contains("limit remaining") &&
                            !lower.contains("한도") -> "SETTINGS NOT OPEN"
                        lower.contains("your plan") || lower.contains("내 플랜") ||
                            lower.contains("orchestrator") || lower.contains("models & usage") -> "QUOTA ROWS MISSING"
                        else -> "MODELS PAGE NOT FOUND"
                    }
                    lastDiagnostic = buildDiagnostic(errorMsg, currentUrl, lastText, lastPayloads)
                    Log.w(TAG, "AGY scrape failed: $errorMsg")
                    finishWith(
                        ProviderQuota(
                            provider = ProviderId.ANTIGRAVITY,
                            status = ProviderStatus.ERROR,
                            sourceUsed = "agy-web",
                            errorMessage = errorMsg
                        )
                    )
                }

                val poller = object : Runnable {
                    override fun run() {
                        if (finished) return
                        attempts++
                        val currentUrl = wv.url.orEmpty()
                        if (isImmediateAuthUrl(currentUrl)) {
                            finishWith(
                                ProviderQuota(
                                    provider = ProviderId.ANTIGRAVITY,
                                    status = ProviderStatus.UNAUTHENTICATED,
                                    sourceUsed = "agy-web",
                                    errorMessage = "LOGIN EXPIRED"
                                )
                            )
                            return
                        }
                        if (currentUrl.contains("accounts.google.com") && attempts >= 5) {
                            finishWith(
                                ProviderQuota(
                                    provider = ProviderId.ANTIGRAVITY,
                                    status = ProviderStatus.UNAUTHENTICATED,
                                    sourceUsed = "agy-web",
                                    errorMessage = "LOGIN EXPIRED"
                                )
                            )
                            return
                        }

                        wv.evaluateJavascript(INSTALL_NETWORK_HOOK_JS, null)
                        wv.evaluateJavascript(SCROLL_TO_BOTTOM_JS, null)

                        wv.evaluateJavascript(EXTRACT_MODELS_TEXT_JS) { rawText ->
                            if (finished) return@evaluateJavascript
                            val text = decodeJsString(rawText)
                            lastText = text
                            val domParsed = QuotaParsers.parseAntigravityWebPageText(text)
                            recordCandidate(domParsed)

                            wv.evaluateJavascript(READ_NETWORK_PAYLOADS_JS) { rawPayloads ->
                                if (finished) return@evaluateJavascript
                                val payloadsJson = decodeJsString(rawPayloads)
                                lastPayloads = payloadsJson
                                val netParsed = if (payloadsJson.isNotBlank() && payloadsJson != "[]") {
                                    QuotaParsers.parseAntigravityNetworkPayloads(payloadsJson)
                                } else {
                                    null
                                }
                                recordCandidate(netParsed)

                                val currentBest = bestParsed
                                if (currentBest != null && currentBest.windows.isNotEmpty()) {
                                    val missingResetForUsed = currentBest.windows.any {
                                        it.clampedUsedPercent > 0.0 && it.resetsAtEpochMs == null
                                    }
                                    if (!missingResetForUsed || attempts >= 6) {
                                        finishWith(currentBest)
                                        return@evaluateJavascript
                                    }
                                }

                                // Detect sign-in gate rendered inside antigravity.google.com without redirect.
                                val lowerText = text.lowercase()
                                val hasSignInGate = lowerText.contains("sign in") || lowerText.contains("로그인")
                                val hasAppKeywords = lowerText.contains("settings") ||
                                    lowerText.contains("models") ||
                                    lowerText.contains("orchestrator") ||
                                    lowerText.contains("your plan") ||
                                    lowerText.contains("설정") ||
                                    lowerText.contains("내 플랜")
                                if (currentUrl.contains("antigravity.google.com") &&
                                    attempts >= 8 &&
                                    hasSignInGate &&
                                    !hasAppKeywords
                                ) {
                                    finishWith(
                                        ProviderQuota(
                                            provider = ProviderId.ANTIGRAVITY,
                                            status = ProviderStatus.UNAUTHENTICATED,
                                            sourceUsed = "agy-web",
                                            errorMessage = "LOGIN EXPIRED"
                                        )
                                    )
                                    return@evaluateJavascript
                                }

                                // The deep link normally opens Models by itself. Clicking its tab again while the rows are
                                // still loading remounts the screen and restarts the request, so once it is open only wait,
                                // then reload the page a single time.
                                val onModelsScreen = isModelsScreenText(text)
                                if (onModelsScreen && currentBest == null && !reloaded && attempts >= RELOAD_ATTEMPT) {
                                    reloaded = true
                                    wv.loadUrl(MODELS_URL)
                                }

                                // Multi-step auto-navigation: try Models / Models & Usage tab, or open Settings first.
                                val canClickNav = !onModelsScreen && attempts >= FIRST_NAV_ATTEMPT &&
                                    (attempts - lastNavClickAttempt) >= 3 &&
                                    (modelsClicks < 3 || settingsClicks < 2)
                                if (canClickNav && currentBest == null) {
                                    wv.evaluateJavascript(NAVIGATE_TO_MODELS_JS) { rawNav ->
                                        val action = decodeJsString(rawNav)
                                        if (action == "clicked_models" && modelsClicks < 3) {
                                            modelsClicks++
                                            lastNavClickAttempt = attempts
                                        } else if (action == "clicked_settings" && settingsClicks < 2) {
                                            settingsClicks++
                                            lastNavClickAttempt = attempts
                                        }
                                    }
                                }

                                if (attempts >= MAX_ATTEMPTS) {
                                    val fallback = bestParsed
                                    if (fallback != null && fallback.windows.isNotEmpty()) {
                                        finishWith(fallback)
                                    } else {
                                        handlePollFailure(currentUrl)
                                    }
                                } else {
                                    mainHandler.postDelayed(this, POLL_INTERVAL_MS)
                                }
                            }
                        }
                    }
                }
                pollRunnable = poller

                wv.webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                        val scheme = request?.url?.scheme?.lowercase()
                        return scheme != "http" && scheme != "https"
                    }

                    override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                        super.onPageStarted(view, url, favicon)
                        view?.evaluateJavascript(INSTALL_NETWORK_HOOK_JS, null)
                    }

                    override fun onPageFinished(view: WebView?, url: String?) {
                        super.onPageFinished(view, url)
                        view?.evaluateJavascript(INSTALL_NETWORK_HOOK_JS, null)
                        if (!finished && attempts == 0) {
                            mainHandler.postDelayed(poller, 1500L)
                        }
                    }
                }

                wv.loadUrl(MODELS_URL)
                // Fallback trigger in case onPageFinished never fires on a slow SPA.
                mainHandler.postDelayed({
                    if (!finished && attempts == 0) {
                        poller.run()
                    }
                }, 5000L)
            } catch (e: Exception) {
                finishWith(
                    ProviderQuota(
                        provider = ProviderId.ANTIGRAVITY,
                        status = ProviderStatus.ERROR,
                        sourceUsed = "agy-web",
                        errorMessage = "ERROR · ${e.message}"
                    )
                )
            }
        }
    }

    private fun isImmediateAuthUrl(url: String): Boolean {
        return url.contains("accounts.google.com/v3/signin") ||
            url.contains("accounts.google.com/ServiceLogin") ||
            url.contains("accounts.google.com/InteractiveLogin") ||
            url.contains("accounts.google.com/AccountChooser") ||
            url.contains("accounts.google.com/signin")
    }

    companion object {
        private const val TAG = "AntigravityScraper"
        const val BASE_URL = "https://antigravity.google.com/remote"
        const val MODELS_URL = "https://antigravity.google.com/remote?settingsOpen=true&settingsScreen=Models"
        const val LOGIN_URL =
            "https://accounts.google.com/ServiceLogin?passive=1209600&continue=https%3A%2F%2Fantigravity.google.com%2Fremote%3FsettingsOpen%3Dtrue%26settingsScreen%3DModels&followup=https%3A%2F%2Fantigravity.google.com%2Fremote%3FsettingsOpen%3Dtrue%26settingsScreen%3DModels"

        private const val VIEW_W = 1280
        private const val VIEW_H = 4000
        private const val MAX_ATTEMPTS = 30
        private const val FIRST_NAV_ATTEMPT = 4
        private const val RELOAD_ATTEMPT = 14
        private const val FETCH_TIMEOUT_MS = 45_000L
        private const val POLL_INTERVAL_MS = 1000L

        private val jsonDecoder = Json { isLenient = true }

        /** Report of the last failed read, kept in memory only until the user copies it. */
        @Volatile
        var lastDiagnostic: String? = null
            private set

        /** Runs the hook before any page script, so the first quota response cannot be missed. */
        fun installDocumentStartHook(webView: WebView) {
            runCatching {
                if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
                    WebViewCompat.addDocumentStartJavaScript(
                        webView,
                        INSTALL_NETWORK_HOOK_JS,
                        setOf("https://antigravity.google.com")
                    )
                }
            }
        }

        private val MODELS_SCREEN_MARKERS = listOf(
            "your plan", "내 플랜", "현재 플랜", "limit remaining", "manage your model quota", "orchestrator settings"
        )

        /** True when the Models screen itself is open, not merely listed in the settings menu. */
        fun isModelsScreenText(text: String): Boolean {
            val lower = text.lowercase()
            return MODELS_SCREEN_MARKERS.any { it in lower }
        }

        /**
         * Text the user can share when reading fails. Only the part from the Models screen on is included:
         * the page behind it can list conversation titles. Emails are masked and response bodies left out.
         */
        fun buildDiagnostic(error: String, url: String, pageText: String, payloadsJson: String): String {
            val lines = pageText.lines().map { it.trim() }.filter { it.isNotEmpty() }
            val start = lines.indexOfFirst { isModelsScreenText(it) }
            val screen = if (start < 0) {
                "(models screen not found, ${lines.size} lines)"
            } else {
                lines.drop(start).joinToString("\n")
                    .replace(Regex("""[\w.+-]+@[\w-]+(?:\.[\w-]+)+"""), "<email>")
                    .take(2500)
            }
            val payloads = runCatching { jsonDecoder.decodeFromString<List<String>>(payloadsJson) }.getOrDefault(emptyList())
            val network = payloads.joinToString("\n") { body ->
                val keys = listOf("remainingFraction", "gemini-5h", "gemini-weekly", "3p-5h", "3p-weekly", "groups", "buckets")
                    .filter { it in body }
                "- ${body.length} chars: ${keys.joinToString()}"
            }.ifEmpty { "(none)" }
            return "AGY $error\nurl: ${url.substringBefore('?')}\n[network]\n$network\n[screen]\n$screen"
        }

        /**
         * Decodes a JSON-encoded string returned from WebView.evaluateJavascript,
         * properly handling all Unicode escapes (\u202F, \u00A0, \u003C, Korean text, etc.).
         */
        fun decodeJsString(raw: String?): String {
            if (raw.isNullOrBlank() || raw == "null") return ""
            val trimmed = raw.trim()
            if (trimmed.length >= 2 && trimmed.startsWith("\"") && trimmed.endsWith("\"")) {
                return try {
                    jsonDecoder.decodeFromString<String>(trimmed)
                } catch (_: Exception) {
                    trimmed.substring(1, trimmed.length - 1)
                        .replace("\\n", "\n")
                        .replace("\\r", "")
                        .replace("\\t", "\t")
                        .replace("\\\"", "\"")
                        .replace("\\\\", "\\")
                        .replace("\\u003C", "<")
                        .replace("\\u003E", ">")
                        .replace("\\u003c", "<")
                        .replace("\\u003e", ">")
                }
            }
            return trimmed
        }

        /**
         * Trusted-Types-safe fetch/XHR interceptor that captures quota-like responses into
         * window.__qpNetPayloads (up to 12 payloads, each capped at 65,536 chars).
         */
        val INSTALL_NETWORK_HOOK_JS = """
            (function() {
                try {
                    if (window.__qpNetHooked) return 'already';
                    window.__qpNetHooked = true;
                    window.__qpNetPayloads = [];
                    var MATCH = /remainingFraction|remaining_fraction|remainingPercent|remaining_percent|quotaInfo|quota_info|RetrieveUserQuotaSummary|weeklyLimit|weekly_limit|fiveHour|five_hour|resetTime|resetsAt|resets_at|(?:gemini|3p)-(?:5h|weekly)/i;
                    function save(txt) {
                        if (!txt || typeof txt !== 'string') return;
                        if (window.__qpNetPayloads.length >= 12) return;
                        if (!MATCH.test(txt)) return;
                        window.__qpNetPayloads.push(txt.length > 65536 ? txt.slice(0, 65536) : txt);
                    }
                    if (typeof window.fetch === 'function') {
                        var origFetch = window.fetch;
                        window.fetch = function() {
                            return origFetch.apply(this, arguments).then(function(resp) {
                                try {
                                    if (resp && typeof resp.clone === 'function') {
                                        resp.clone().text().then(save).catch(function() {});
                                    }
                                } catch (e) {}
                                return resp;
                            });
                        };
                    }
                    if (window.XMLHttpRequest && XMLHttpRequest.prototype) {
                        var origOpen = XMLHttpRequest.prototype.open;
                        var origSend = XMLHttpRequest.prototype.send;
                        XMLHttpRequest.prototype.open = function() {
                            return origOpen.apply(this, arguments);
                        };
                        XMLHttpRequest.prototype.send = function() {
                            try {
                                this.addEventListener('load', function() {
                                    try {
                                        if (this.responseType === '' || this.responseType === 'text') {
                                            save(this.responseText);
                                        }
                                    } catch (e) {}
                                });
                            } catch (e) {}
                            return origSend.apply(this, arguments);
                        };
                    }
                    return 'installed';
                } catch (e) {
                    return 'error';
                }
            })();
        """.trimIndent()

        val READ_NETWORK_PAYLOADS_JS = """
            (function() {
                try {
                    return JSON.stringify(window.__qpNetPayloads || []);
                } catch (e) {
                    return '[]';
                }
            })();
        """.trimIndent()

        /** Scrolls every scrollable container (including open shadow DOM roots) so lazy rows mount. */
        val SCROLL_TO_BOTTOM_JS = """
            (function() {
                try { window.scrollTo(0, document.body ? document.body.scrollHeight : 0); } catch (e) {}
                function scrollRoot(root) {
                    if (!root || !root.querySelectorAll) return;
                    var els = root.querySelectorAll('*');
                    for (var i = 0; i < els.length; i++) {
                        var el = els[i];
                        if (el.scrollHeight > el.clientHeight + 20) {
                            try { el.scrollTop = el.scrollHeight; } catch (e) {}
                        }
                        if (el.shadowRoot) {
                            scrollRoot(el.shadowRoot);
                        }
                    }
                }
                scrollRoot(document);
                return 'ok';
            })();
        """.trimIndent()

        private const val FALLBACK_MOBILE_CHROME_UA =
            "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/136.0.0.0 Mobile Safari/537.36"

        /**
         * Preserves the device's real Chromium engine version so Sec-CH-UA matches User-Agent,
         * while stripping the WebView markers ("; wv" and "Version/4.0") that cause login pages to fail.
         */
        fun buildChromeUserAgent(defaultUa: String?): String {
            if (defaultUa.isNullOrBlank()) return FALLBACK_MOBILE_CHROME_UA
            val cleaned = defaultUa
                .replace("; wv", "")
                .replace(Regex("Version/\\d+(?:\\.\\d+)*\\s*"), "")
                .replace(Regex("\\s{2,}"), " ")
                .trim()
            return if (cleaned.contains("Chrome/")) cleaned else FALLBACK_MOBILE_CHROME_UA
        }

        val EXTRACT_MODELS_TEXT_JS = """
            (function() {
                var chunks = [];
                if (document.body && document.body.innerText) {
                    chunks.push(document.body.innerText);
                }
                var seen = {};
                if (chunks.length > 0) {
                    var baseLines = chunks[0].split('\n');
                    for (var k = 0; k < baseLines.length; k++) {
                        seen[baseLines[k].trim()] = true;
                    }
                }
                function pushUnique(s) {
                    var t = (s || '').trim();
                    if (t && !seen[t]) {
                        chunks.push(t);
                        seen[t] = true;
                    }
                }
                function collect(root) {
                    if (!root || !root.querySelectorAll) return;
                    var els = root.querySelectorAll('*');
                    for (var i = 0; i < els.length; i++) {
                        var el = els[i];
                        if (el.shadowRoot) {
                            var st = (el.shadowRoot.innerText || el.shadowRoot.textContent || '').trim();
                            if (st) pushUnique(st);
                            collect(el.shadowRoot);
                        }
                        if (el.getAttribute) {
                            var label = (el.getAttribute('aria-label') || el.getAttribute('title') || el.getAttribute('aria-valuetext') || '').trim();
                            if (label && label.length >= 4 && label.length <= 220 &&
                                /(refresh|reset|초기화|리셋|새로고침|hour|min|day|시간|분|일|\d+%)/i.test(label)) {
                                pushUnique(label);
                            }
                            if (el.getAttribute('role') === 'progressbar') {
                                var vnow = (el.getAttribute('aria-valuenow') || '').trim();
                                if (/^\d+(?:\.\d+)?$/.test(vnow)) {
                                    pushUnique(vnow + '%');
                                }
                            }
                        }
                    }
                }
                collect(document);
                var joined = chunks.join('\n');
                var hasPctAndLimit = /\d+(?:\.\d+)?\s*%/.test(joined) && /(limit|quota|한도|사용량)/i.test(joined);
                if (!hasPctAndLimit && document.body) {
                    var BLOCK_TAGS = {
                        DIV:1, P:1, LI:1, UL:1, OL:1, SECTION:1, ARTICLE:1, MAIN:1, ASIDE:1,
                        HEADER:1, FOOTER:1, H1:1, H2:1, H3:1, H4:1, H5:1, H6:1,
                        TR:1, TD:1, TH:1, BR:1, BUTTON:1, A:1, LABEL:1
                    };
                    var SKIP_TAGS = { SCRIPT:1, STYLE:1, NOSCRIPT:1, SVG:1 };
                    var lines = [];
                    var cur = '';
                    function flush() {
                        var trimmed = cur.replace(/\s+/g, ' ').trim();
                        if (trimmed) lines.push(trimmed);
                        cur = '';
                    }
                    function walk(node) {
                        if (!node) return;
                        if (node.nodeType === 3) {
                            cur += (node.nodeValue || '');
                            return;
                        }
                        if (node.nodeType !== 1) return;
                        var tag = (node.nodeName || '').toUpperCase();
                        if (SKIP_TAGS[tag]) return;
                        var isBlock = !!BLOCK_TAGS[tag];
                        if (isBlock) flush();
                        if (node.shadowRoot) {
                            for (var s = 0; s < node.shadowRoot.childNodes.length; s++) {
                                walk(node.shadowRoot.childNodes[s]);
                            }
                        }
                        for (var c = 0; c < node.childNodes.length; c++) {
                            walk(node.childNodes[c]);
                        }
                        if (isBlock) flush();
                    }
                    walk(document.body);
                    flush();
                    joined = joined + '\n' + lines.join('\n');
                }
                return joined;
            })();
        """.trimIndent()

        /**
         * Shadow-DOM-aware auto-navigation to the Models & Usage settings screen.
         * Prefers interactive elements matching Models/Usage tabs; falls back to clicking Settings.
         */
        val NAVIGATE_TO_MODELS_JS = """
            (function() {
                var MODELS_RE = /^(models\s*(&|and|및)\s*usage|models|model\s*quota|usage|모델\s*및\s*사용량|모델|사용량)$/i;
                var SETTINGS_RE = /^(settings|open settings|설정|설정 열기)$/i;
                var SKIP_HEADING = { H1:1, H2:1, H3:1 };
                var SELECTOR = 'button, a, [role="tab"], [role="menuitem"], [role="button"], [role="link"], li, div, span';
                var INTERACTIVE = { BUTTON:1, A:1, LI:1 };

                function isInteractive(el) {
                    if (!el || !el.tagName) return false;
                    if (INTERACTIVE[el.tagName.toUpperCase()]) return true;
                    var role = (el.getAttribute && el.getAttribute('role') || '').toLowerCase();
                    return role === 'tab' || role === 'menuitem' || role === 'button' || role === 'link';
                }

                function findClickable(el) {
                    var cur = el;
                    var depth = 0;
                    while (cur && depth < 4) {
                        if (isInteractive(cur)) return cur;
                        cur = cur.parentElement;
                        depth++;
                    }
                    return el;
                }

                function search(root, regex) {
                    if (!root || !root.querySelectorAll) return null;
                    var nodes = root.querySelectorAll(SELECTOR);
                    var fallback = null;
                    for (var i = 0; i < nodes.length; i++) {
                        var el = nodes[i];
                        var tag = (el.tagName || '').toUpperCase();
                        if (SKIP_HEADING[tag]) continue;
                        var txt = (el.textContent || '').replace(/\s+/g, ' ').trim();
                        var aria = (el.getAttribute && (el.getAttribute('aria-label') || el.getAttribute('title')) || '').replace(/\s+/g, ' ').trim();
                        var hit = (txt && txt.length <= 32 && regex.test(txt) && el.children.length <= 2) ||
                                  (aria && aria.length <= 32 && regex.test(aria));
                        if (hit) {
                            if (isInteractive(el)) return el;
                            if (!fallback) fallback = el;
                        }
                    }
                    var all = root.querySelectorAll('*');
                    for (var j = 0; j < all.length; j++) {
                        if (all[j].shadowRoot) {
                            var inner = search(all[j].shadowRoot, regex);
                            if (inner) return inner;
                        }
                    }
                    return fallback ? findClickable(fallback) : null;
                }

                var modelTarget = search(document, MODELS_RE);
                if (modelTarget) {
                    modelTarget.click();
                    return 'clicked_models';
                }
                var settingsTarget = search(document, SETTINGS_RE);
                if (settingsTarget) {
                    settingsTarget.click();
                    return 'clicked_settings';
                }
                return 'not_found';
            })();
        """.trimIndent()
    }
}
