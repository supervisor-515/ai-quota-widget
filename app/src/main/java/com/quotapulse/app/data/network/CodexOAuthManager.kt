package com.quotapulse.app.data.network

import android.net.Uri
import android.util.Base64
import com.quotapulse.app.data.storage.SecurePrefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStreamReader
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.SocketTimeoutException
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.TimeUnit

data class OAuthFlowSession(
    val authorizeUrl: String,
    val codeVerifier: String,
    val state: String
)

data class OAuthExchangeResult(
    val success: Boolean,
    val message: String
)

data class OAuthCallbackCapture(
    val code: String? = null,
    val state: String? = null,
    val error: String? = null,
    val cancelled: Boolean = false
)

/**
 * Implements OpenAI Codex CLI's official OAuth 2.0 + PKCE loopback flow
 * using the device's system browser (Chrome), so Google/Apple/Passkey sign-in works reliably.
 *
 * Key Android 15/16 reliability design:
 * - Captures the OAuth authorization code on 127.0.0.1:1455 (ignoring browser preconnects / favicon)
 *   and immediately hands off to QuotaPulse via deep link (`quotapulse://oauth/codex`) so the
 *   outbound HTTPS token exchange always runs while the app is in the foreground (avoiding Android
 *   background network freeze / socket restrictions).
 * - Persists the pending PKCE verifier/state in SecurePrefs so login still completes even if the
 *   OS kills the app process during a slow 2FA/Passkey browser flow.
 */
class CodexOAuthManager(
    private val secure: SecurePrefs?
) {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    @Volatile
    private var activeServer: ServerSocket? = null

    fun createSession(): OAuthFlowSession {
        val random = SecureRandom()
        val verifierBytes = ByteArray(48).also { random.nextBytes(it) }
        val stateBytes = ByteArray(24).also { random.nextBytes(it) }

        val verifier = base64Url(verifierBytes)
        val state = base64Url(stateBytes)
        val challenge = base64Url(
            MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII))
        )

        val uri = Uri.parse(AUTHORIZE_URL).buildUpon()
            .appendQueryParameter("response_type", "code")
            .appendQueryParameter("client_id", CLIENT_ID)
            .appendQueryParameter("redirect_uri", REDIRECT_URI)
            .appendQueryParameter("scope", SCOPE)
            .appendQueryParameter("code_challenge", challenge)
            .appendQueryParameter("code_challenge_method", "S256")
            .appendQueryParameter("state", state)
            .appendQueryParameter("id_token_add_organizations", "true")
            .appendQueryParameter("codex_cli_simplified_flow", "true")
            .appendQueryParameter("originator", ORIGINATOR)
            .build()

        secure?.putSecret(SecurePrefs.KEY_CODEX_PKCE_VERIFIER, verifier)
        secure?.putSecret(SecurePrefs.KEY_CODEX_PKCE_STATE, state)

        return OAuthFlowSession(
            authorizeUrl = uri.toString(),
            codeVerifier = verifier,
            state = state
        )
    }

    fun loadPersistedSession(): OAuthFlowSession? {
        val verifier = secure?.getSecret(SecurePrefs.KEY_CODEX_PKCE_VERIFIER).orEmpty()
        val state = secure?.getSecret(SecurePrefs.KEY_CODEX_PKCE_STATE).orEmpty()
        if (verifier.isBlank() || state.isBlank()) return null
        return OAuthFlowSession(authorizeUrl = "", codeVerifier = verifier, state = state)
    }

    fun clearPersistedSession() {
        secure?.putSecret(SecurePrefs.KEY_CODEX_PKCE_VERIFIER, null)
        secure?.putSecret(SecurePrefs.KEY_CODEX_PKCE_STATE, null)
    }

    fun cancelServer() {
        try {
            activeServer?.close()
        } catch (_: Exception) {
        } finally {
            activeServer = null
        }
    }

    /**
     * Listens on 127.0.0.1:[port] for the OAuth redirect callback and captures `(code, state)`
     * without making outbound network requests while the app is backgrounded.
     *
     * Responds to the browser with an auto-redirect deep link (`quotapulse://oauth/codex?...`)
     * so QuotaPulse returns to the foreground before calling `exchangeCodeForTokens`.
     */
    suspend fun awaitCallbackCode(
        session: OAuthFlowSession,
        timeoutMs: Int = 180_000,
        port: Int = CALLBACK_PORT
    ): OAuthCallbackCapture = withContext(Dispatchers.IO) {
        cancelServer()
        var server: ServerSocket? = null
        val deadlineMs = System.currentTimeMillis() + timeoutMs.toLong()
        try {
            // Create unbound socket so reuseAddress takes effect before bind()
            server = ServerSocket().apply {
                reuseAddress = true
                bind(InetSocketAddress("127.0.0.1", port), 5)
            }
            activeServer = server

            while (true) {
                val remainingMs = (deadlineMs - System.currentTimeMillis()).toInt()
                if (remainingMs <= 0) {
                    return@withContext OAuthCallbackCapture(
                        error = "LOGIN TIMEOUT ●"
                    )
                }
                server.soTimeout = remainingMs

                val socket = server.accept()
                val capture: OAuthCallbackCapture? = socket.use { clientSock ->
                    clientSock.soTimeout = 5000
                    val reader = BufferedReader(InputStreamReader(clientSock.getInputStream()))
                    val requestLine = try {
                        reader.readLine().orEmpty()
                    } catch (_: Exception) {
                        ""
                    }
                    // Ignore speculative browser TCP preconnects that close without sending HTTP
                    if (requestLine.isBlank()) return@use null

                    // Drain remaining request headers quickly
                    while (true) {
                        val line = try {
                            reader.readLine()
                        } catch (_: Exception) {
                            null
                        } ?: break
                        if (line.isBlank()) break
                    }

                    val target = requestLine.split(" ").getOrNull(1).orEmpty()
                    val pathOnly = target.substringBefore("?")
                    if (pathOnly != CALLBACK_PATH && pathOnly != "/callback") {
                        writeHttpResponse(clientSock, "404 Not Found", "text/plain; charset=utf-8", "Not Found")
                        return@use null
                    }

                    val query = target.substringAfter("?", "")
                    val params = parseQueryParams(query)
                    val error = params["error"]
                    val code = params["code"]
                    val returnedState = params["state"]

                    when {
                        !error.isNullOrBlank() -> {
                            val html = buildResultHtml(false, "LOGIN ERROR · $error", null)
                            writeHttpResponse(clientSock, "200 OK", "text/html; charset=utf-8", html)
                            OAuthCallbackCapture(error = "LOGIN ERROR · $error")
                        }
                        code.isNullOrBlank() -> {
                            val html = buildResultHtml(false, "NO AUTH CODE", null)
                            writeHttpResponse(clientSock, "200 OK", "text/html; charset=utf-8", html)
                            OAuthCallbackCapture(error = "NO AUTH CODE ●")
                        }
                        returnedState != session.state -> {
                            val html = buildResultHtml(false, "STATE MISMATCH", null)
                            writeHttpResponse(clientSock, "200 OK", "text/html; charset=utf-8", html)
                            OAuthCallbackCapture(error = "STATE MISMATCH ●")
                        }
                        else -> {
                            val deepLink = buildDeepLinkUrl(code, returnedState)
                            val html = buildResultHtml(
                                success = true,
                                message = "GPT 연결됨 → QUOTAPULSE",
                                redirectUrl = deepLink
                            )
                            writeHttpResponse(clientSock, "200 OK", "text/html; charset=utf-8", html)
                            OAuthCallbackCapture(code = code, state = returnedState)
                        }
                    }
                }
                if (capture != null) {
                    return@withContext capture
                }
            }
            @Suppress("UNREACHABLE_CODE")
            OAuthCallbackCapture(error = "LOGIN TIMEOUT ●")
        } catch (_: SocketTimeoutException) {
            OAuthCallbackCapture(error = "LOGIN TIMEOUT ●")
        } catch (e: Exception) {
            if (activeServer == null) {
                OAuthCallbackCapture(cancelled = true, error = "LOGIN CANCELLED")
            } else {
                OAuthCallbackCapture(error = "CALLBACK ERROR · ${e.message}")
            }
        } finally {
            try {
                server?.close()
            } catch (_: Exception) {
            }
            if (activeServer === server) {
                activeServer = null
            }
        }
    }

    /**
     * Parses a callback URL (either `http://localhost:1455/auth/callback?...` or `quotapulse://oauth/codex?...`)
     * and exchanges its authorization code for tokens.
     */
    suspend fun completeFromRedirectUrl(
        rawUrl: String,
        session: OAuthFlowSession
    ): OAuthExchangeResult {
        val trimmed = rawUrl.trim()
        val query = trimmed.substringAfter("?", "")
        val params = parseQueryParams(query)
        val error = params["error"]
        if (!error.isNullOrBlank()) {
            return OAuthExchangeResult(false, "LOGIN ERROR · $error")
        }
        val code = params["code"]
            ?: return OAuthExchangeResult(false, "NO AUTH CODE ●")
        val returnedState = params["state"]
        if (!returnedState.isNullOrBlank() && returnedState != session.state) {
            return OAuthExchangeResult(false, "STATE MISMATCH ●")
        }
        return exchangeCodeForTokens(code, session.codeVerifier)
    }

    /**
     * Exchanges the one-time OAuth authorization code for OpenAI access & refresh tokens.
     * Should be called when QuotaPulse is in the foreground to avoid Android 15/16 background network restrictions.
     * Retries once after a brief delay on transient IOException (e.g. network unfreezing right after app resume).
     */
    suspend fun exchangeCodeForTokens(code: String, codeVerifier: String): OAuthExchangeResult =
        withContext(Dispatchers.IO) {
            val form = FormBody.Builder()
                .add("grant_type", "authorization_code")
                .add("client_id", CLIENT_ID)
                .add("code", code)
                .add("redirect_uri", REDIRECT_URI)
                .add("code_verifier", codeVerifier)
                .build()
            val req = Request.Builder()
                .url(TOKEN_URL)
                .header("Accept", "application/json")
                .header("User-Agent", OAUTH_USER_AGENT)
                .post(form)
                .build()

            var lastIoError: IOException? = null
            for (attempt in 0..1) {
                try {
                    httpClient.newCall(req).execute().use { res ->
                        val body = res.body?.string().orEmpty()
                        if (!res.isSuccessful) {
                            val cfMitigated = res.header("cf-mitigated")
                            return@withContext OAuthExchangeResult(
                                false,
                                describeTokenHttpError(res.code, body, cfMitigated)
                            )
                        }
                        val obj = json.parseToJsonElement(body).jsonObject
                        val accessToken = obj["access_token"]?.jsonPrimitive?.contentOrNull
                        val refreshToken = obj["refresh_token"]?.jsonPrimitive?.contentOrNull
                        val idToken = obj["id_token"]?.jsonPrimitive?.contentOrNull

                        if (accessToken.isNullOrBlank()) {
                            return@withContext OAuthExchangeResult(false, "NO ACCESS TOKEN ●")
                        }
                        secure?.putSecret(SecurePrefs.KEY_CODEX_ACCESS_TOKEN, accessToken)
                        if (!refreshToken.isNullOrBlank()) {
                            secure?.putSecret(SecurePrefs.KEY_CODEX_REFRESH_TOKEN, refreshToken)
                        }
                        val accountId = extractAccountIdFromJwt(idToken)
                            ?: extractAccountIdFromJwt(accessToken)
                        accountId?.let { accId ->
                            secure?.putSecret(SecurePrefs.KEY_CODEX_ACCOUNT_ID, accId)
                        }
                        clearPersistedSession()
                        return@withContext OAuthExchangeResult(true, "GPT 연결됨")
                    }
                } catch (e: IOException) {
                    lastIoError = e
                    if (attempt == 0) {
                        // Brief wait in case Android 15/16 is still unfreezing network access after resume
                        delay(600L)
                    }
                } catch (e: Exception) {
                    return@withContext OAuthExchangeResult(false, "TOKEN ERROR · ${e.message}")
                }
            }
            OAuthExchangeResult(
                false,
                "TOKEN NETWORK ERROR · ${lastIoError?.message ?: "OFFLINE"}"
            )
        }

    fun extractAccountIdFromJwt(jwt: String?): String? {
        if (jwt.isNullOrBlank()) return null
        val parts = jwt.split(".")
        if (parts.size < 2) return null
        return try {
            val payloadBytes = Base64.decode(parts[1], Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
            val obj = json.parseToJsonElement(String(payloadBytes, Charsets.UTF_8)).jsonObject
            val authClaim = obj["https://api.openai.com/auth"] as? JsonObject
            authClaim?.get("chatgpt_account_id")?.jsonPrimitive?.contentOrNull
        } catch (_: Exception) {
            null
        }
    }

    private fun writeHttpResponse(
        socket: java.net.Socket,
        status: String,
        contentType: String,
        body: String
    ) {
        val bodyBytes = body.toByteArray(Charsets.UTF_8)
        val header = buildString {
            append("HTTP/1.1 $status\r\n")
            append("Content-Type: $contentType\r\n")
            append("Content-Length: ${bodyBytes.size}\r\n")
            append("Cache-Control: no-store\r\n")
            append("Connection: close\r\n\r\n")
        }
        socket.getOutputStream().apply {
            write(header.toByteArray(Charsets.US_ASCII))
            write(bodyBytes)
            flush()
        }
    }

    private fun base64Url(bytes: ByteArray): String =
        Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)

    private fun buildDeepLinkUrl(code: String, state: String): String {
        val encCode = URLEncoder.encode(code, "UTF-8")
        val encState = URLEncoder.encode(state, "UTF-8")
        return "$DEEP_LINK_BASE?code=$encCode&state=$encState"
    }

    private fun buildResultHtml(success: Boolean, message: String, redirectUrl: String?): String {
        val mark = if (success) "●" else "● FAIL"
        val markColor = if (success) "#F2F2F2" else "#FF3B42"
        val metaRedirect = if (redirectUrl != null) {
            """<meta http-equiv="refresh" content="0;url=$redirectUrl" />"""
        } else {
            ""
        }
        val scriptRedirect = if (redirectUrl != null) {
            """<script>window.location.replace("$redirectUrl");</script>"""
        } else {
            ""
        }
        val actionButton = if (redirectUrl != null) {
            """<a class="btn" href="$redirectUrl">QUOTAPULSE →</a>"""
        } else {
            ""
        }
        return """
            <!doctype html>
            <html lang="ko">
            <head>
              <meta charset="utf-8" />
              <meta name="viewport" content="width=device-width,initial-scale=1" />
              $metaRedirect
              <title>QuotaPulse</title>
              <style>
                body{margin:0;background:#000;color:#F2F2F2;font-family:ui-monospace,Menlo,monospace;display:flex;align-items:center;justify-content:center;min-height:100vh;padding:24px;box-sizing:border-box;letter-spacing:1px}
                .box{max-width:360px;width:100%}
                .h{font-weight:bold;font-size:12px;letter-spacing:2px;margin:0 0 28px}
                .mark{color:$markColor;font-size:13px;font-weight:bold;margin:0 0 10px}
                p{margin:0;color:#9A9A9A;font-size:12px;line-height:1.6}
                .btn{display:block;margin-top:28px;padding:14px 0;border-radius:999px;background:#EDEDED;color:#111;text-align:center;text-decoration:none;font-weight:bold;font-size:12px}
              </style>
            </head>
            <body>
              <div class="box">
                <div class="h">QUOTAPULSE</div>
                <div class="mark">$mark</div>
                <p>$message</p>
                $actionButton
              </div>
              $scriptRedirect
            </body>
            </html>
        """.trimIndent()
    }

    companion object {
        private const val CLIENT_ID = "app_EMoamEEZ73f0CkXaXp7hrann"
        private const val AUTHORIZE_URL = "https://auth.openai.com/oauth/authorize"
        private const val TOKEN_URL = "https://auth.openai.com/oauth/token"
        private const val ORIGINATOR = "codex_cli_rs"
        private const val OAUTH_USER_AGENT = "codex_cli_rs/0.1.0"
        const val CALLBACK_PORT = 1455
        const val CALLBACK_PATH = "/auth/callback"
        private const val REDIRECT_URI = "http://localhost:$CALLBACK_PORT$CALLBACK_PATH"
        private const val SCOPE = "openid profile email offline_access"
        const val DEEP_LINK_SCHEME = "quotapulse"
        const val DEEP_LINK_HOST = "oauth"
        const val DEEP_LINK_BASE = "$DEEP_LINK_SCHEME://$DEEP_LINK_HOST/codex"

        private val lenientJson = Json { ignoreUnknownKeys = true; isLenient = true }

        fun parseQueryParams(query: String): Map<String, String> {
            if (query.isBlank()) return emptyMap()
            val out = LinkedHashMap<String, String>()
            for (pair in query.split("&")) {
                if (pair.isBlank()) continue
                val eq = pair.indexOf('=')
                val rawKey = if (eq >= 0) pair.substring(0, eq) else pair
                val rawVal = if (eq >= 0) pair.substring(eq + 1) else ""
                val key = try {
                    URLDecoder.decode(rawKey, "UTF-8")
                } catch (_: Exception) {
                    rawKey
                }
                val value = try {
                    URLDecoder.decode(rawVal, "UTF-8")
                } catch (_: Exception) {
                    rawVal
                }
                out[key] = value
            }
            return out
        }

        fun describeTokenHttpError(code: Int, body: String, cfMitigated: String? = null): String {
            val lower = body.lowercase()
            val isCloudflare = !cfMitigated.isNullOrBlank() ||
                lower.contains("just a moment") ||
                lower.contains("cf-browser-verification") ||
                lower.contains("cloudflare")
            if (isCloudflare) {
                return "TOKEN BLOCKED · HTTP $code · Cloudflare → WEB LOGIN"
            }

            val parsedDetail = try {
                val obj = lenientJson.parseToJsonElement(body).jsonObject
                val errObj = obj["error"]
                when {
                    errObj is JsonObject -> {
                        errObj["message"]?.jsonPrimitive?.contentOrNull
                            ?: errObj["code"]?.jsonPrimitive?.contentOrNull
                    }
                    else -> {
                        val desc = obj["error_description"]?.jsonPrimitive?.contentOrNull
                        val err = obj["error"]?.jsonPrimitive?.contentOrNull
                        desc?.takeIf { it.isNotBlank() } ?: err
                    }
                }
            } catch (_: Exception) {
                null
            }?.trim()?.take(80)

            return if (!parsedDetail.isNullOrBlank()) {
                "TOKEN FAIL · HTTP $code · $parsedDetail"
            } else {
                "TOKEN FAIL · HTTP $code"
            }
        }
    }
}
