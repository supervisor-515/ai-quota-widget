package com.quotapulse.app.data.network

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import com.quotapulse.app.data.model.ProviderId
import com.quotapulse.app.data.model.ProviderQuota
import com.quotapulse.app.data.model.ProviderStatus
import com.quotapulse.app.data.parser.QuotaParsers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/**
 * Fetches Antigravity (agy) quota directly on-device without a PC by loading the official
 * https://antigravity.google.com/remote Models settings page inside an offscreen WebView
 * reusing the user's logged-in CookieManager session.
 */
class AntigravityWebScraper(private val context: Context) {

    fun hasSessionCookies(): Boolean {
        return try {
            val cookies = CookieManager.getInstance().getCookie(BASE_URL).orEmpty()
            cookies.contains("SID=") || cookies.contains("__Secure-1PSID=") || cookies.contains("SAPISID=")
        } catch (_: Exception) {
            false
        }
    }

    suspend fun fetch(): ProviderQuota {
        val result = withTimeoutOrNull(22_000L) {
            scrapeOnMainThread()
        }
        return result ?: ProviderQuota(
            provider = ProviderId.ANTIGRAVITY,
            status = ProviderStatus.ERROR,
            sourceUsed = "agy-web",
            errorMessage = "TIMEOUT"
        )
    }

    @SuppressLint("SetJavaScriptEnabled")
    private suspend fun scrapeOnMainThread(): ProviderQuota = suspendCancellableCoroutine { cont ->
        val mainHandler = Handler(Looper.getMainLooper())
        mainHandler.post {
            var finished = false
            var webView: WebView? = null
            var pollRunnable: Runnable? = null

            fun finishWith(quota: ProviderQuota) {
                if (finished) return
                finished = true
                pollRunnable?.let { mainHandler.removeCallbacks(it) }
                try {
                    webView?.stopLoading()
                    webView?.destroy()
                } catch (_: Exception) {
                }
                webView = null
                if (cont.isActive) {
                    cont.resume(quota)
                }
            }

            cont.invokeOnCancellation {
                mainHandler.post {
                    pollRunnable?.let { mainHandler.removeCallbacks(it) }
                    try {
                        webView?.stopLoading()
                        webView?.destroy()
                    } catch (_: Exception) {
                    }
                    webView = null
                }
            }

            try {
                val cm = CookieManager.getInstance()
                cm.setAcceptCookie(true)

                val wv = WebView(context.applicationContext).apply {
                    cm.setAcceptThirdPartyCookies(this, true)
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.databaseEnabled = true
                    settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                    settings.userAgentString = buildChromeUserAgent(settings.userAgentString)
                    // Tall virtual viewport: the quota rows now sit below the Orchestrator section.
                    measure(
                        android.view.View.MeasureSpec.makeMeasureSpec(VIEW_W, android.view.View.MeasureSpec.EXACTLY),
                        android.view.View.MeasureSpec.makeMeasureSpec(VIEW_H, android.view.View.MeasureSpec.EXACTLY)
                    )
                    layout(0, 0, VIEW_W, VIEW_H)
                }
                webView = wv

                var clickedModelsTab = false
                var attempts = 0
                var bestParsed: ProviderQuota? = null

                fun richnessScore(q: ProviderQuota): Int =
                    q.windows.size * 10 + q.windows.count { it.resetsAtEpochMs != null } * 20

                val poller = object : Runnable {
                    override fun run() {
                        if (finished) return
                        attempts++
                        val currentUrl = wv.url.orEmpty()
                        if (currentUrl.contains("accounts.google.com/v3/signin") ||
                            currentUrl.contains("accounts.google.com/ServiceLogin")
                        ) {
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

                        wv.evaluateJavascript(SCROLL_TO_BOTTOM_JS, null)
                        wv.evaluateJavascript(EXTRACT_MODELS_TEXT_JS) { raw ->
                            if (finished) return@evaluateJavascript
                            val text = decodeJsString(raw)
                            val parsed = QuotaParsers.parseAntigravityWebPageText(text)
                            if (parsed != null && parsed.windows.isNotEmpty()) {
                                val prev = bestParsed
                                if (prev == null || richnessScore(parsed) >= richnessScore(prev)) {
                                    bestParsed = parsed
                                }
                                val missingResetForUsed = parsed.windows.any {
                                    it.clampedUsedPercent > 0.0 && it.resetsAtEpochMs == null
                                }
                                if (!missingResetForUsed || attempts >= 4) {
                                    finishWith(bestParsed ?: parsed)
                                    return@evaluateJavascript
                                }
                            }

                            // If page opened on General settings, try clicking the "Models" menu item automatically
                            if (!clickedModelsTab && text.contains("Models", ignoreCase = true)) {
                                clickedModelsTab = true
                                wv.evaluateJavascript(CLICK_MODELS_JS, null)
                            }

                            if (attempts >= 16) {
                                val fallback = bestParsed
                                if (fallback != null) {
                                    finishWith(fallback)
                                } else {
                                    finishWith(
                                        ProviderQuota(
                                            provider = ProviderId.ANTIGRAVITY,
                                            status = ProviderStatus.ERROR,
                                            sourceUsed = "agy-web",
                                            errorMessage = "MODELS PAGE NOT FOUND"
                                        )
                                    )
                                }
                            } else {
                                mainHandler.postDelayed(this, 1200L)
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

                    override fun onPageFinished(view: WebView?, url: String?) {
                        super.onPageFinished(view, url)
                        if (!finished && attempts == 0) {
                            mainHandler.postDelayed(poller, 1500L)
                        }
                    }
                }

                wv.loadUrl(MODELS_URL)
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

    private fun decodeJsString(raw: String?): String {
        if (raw.isNullOrBlank() || raw == "null") return ""
        val trimmed = raw.trim()
        if (trimmed.length >= 2 && trimmed.startsWith("\"") && trimmed.endsWith("\"")) {
            val inner = trimmed.substring(1, trimmed.length - 1)
            return inner
                .replace("\\n", "\n")
                .replace("\\r", "")
                .replace("\\t", "\t")
                .replace("\\\"", "\"")
                .replace("\\\\", "\\")
                .replace("\\u003C", "<")
                .replace("\\u003E", ">")
        }
        return trimmed
    }

    companion object {
        const val BASE_URL = "https://antigravity.google.com/remote"
        const val MODELS_URL = "https://antigravity.google.com/remote?settingsOpen=true&settingsScreen=Models"
        const val LOGIN_URL =
            "https://accounts.google.com/ServiceLogin?passive=1209600&continue=https%3A%2F%2Fantigravity.google.com%2Fremote%3FsettingsOpen%3Dtrue%26settingsScreen%3DModels&followup=https%3A%2F%2Fantigravity.google.com%2Fremote%3FsettingsOpen%3Dtrue%26settingsScreen%3DModels"

        private const val VIEW_W = 1080
        private const val VIEW_H = 6000

        /** Scrolls every scrollable container (settings sheet included) so lazily rendered rows mount. */
        val SCROLL_TO_BOTTOM_JS = """
            (function() {
                try { window.scrollTo(0, document.body ? document.body.scrollHeight : 0); } catch (e) {}
                var els = document.querySelectorAll('*');
                for (var i = 0; i < els.length; i++) {
                    var el = els[i];
                    if (el.scrollHeight > el.clientHeight + 20) {
                        try { el.scrollTop = el.scrollHeight; } catch (e) {}
                    }
                }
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
                function collect(root) {
                    if (!root || !root.querySelectorAll) return;
                    var els = root.querySelectorAll('*');
                    for (var i = 0; i < els.length; i++) {
                        var el = els[i];
                        if (el.shadowRoot) {
                            var st = (el.shadowRoot.innerText || el.shadowRoot.textContent || '').trim();
                            if (st && !seen[st]) {
                                chunks.push(st);
                                seen[st] = true;
                            }
                            collect(el.shadowRoot);
                        }
                        if (el.getAttribute) {
                            var label = (el.getAttribute('aria-label') || el.getAttribute('title') || '').trim();
                            if (label && label.length >= 4 && label.length <= 220 && !seen[label] &&
                                /(refresh|reset|초기화|리셋|새로고침|hour|min|day|시간|분|일|\d+%)/i.test(label)) {
                                chunks.push(label);
                                seen[label] = true;
                            }
                        }
                    }
                }
                collect(document);
                var joined = chunks.join('\n');
                // Offscreen WebViews may never finish the sheet's open animation, leaving the quota
                // rows out of innerText. Fall back to raw DOM text nodes (one per line).
                if (!/limit remaining|한도/i.test(joined) && document.body) {
                    var lines = [];
                    var walker = document.createTreeWalker(document.body, NodeFilter.SHOW_TEXT, null);
                    var n;
                    while ((n = walker.nextNode())) {
                        var p = n.parentNode;
                        var tag = p && p.nodeName ? p.nodeName.toUpperCase() : '';
                        if (tag === 'SCRIPT' || tag === 'STYLE' || tag === 'NOSCRIPT') continue;
                        var t = (n.nodeValue || '').replace(/\s+/g, ' ').trim();
                        if (t) lines.push(t);
                    }
                    joined = joined + '\n' + lines.join('\n');
                }
                return joined;
            })();
        """.trimIndent()

        private val CLICK_MODELS_JS = """
            (function() {
                var nodes = document.querySelectorAll('button, a, [role="tab"], [role="menuitem"], div, span');
                for (var i = 0; i < nodes.length; i++) {
                    var el = nodes[i];
                    var txt = (el.textContent || '').trim();
                    if (txt === 'Models' && el.children.length <= 2) {
                        el.click();
                        return 'clicked';
                    }
                }
                return 'not_found';
            })();
        """.trimIndent()
    }
}
