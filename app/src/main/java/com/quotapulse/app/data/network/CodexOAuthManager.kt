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
                        error = "로그인 대기 시간이 초과되었습니다. 다시 시도해 주세요."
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
                            val html = buildResultHtml(false, "로그인이 취소되었거나 오류가 발생했습니다 ($error).", null)
                            writeHttpResponse(clientSock, "200 OK", "text/html; charset=utf-8", html)
                            OAuthCallbackCapture(error = "OpenAI 로그인 오류: $error")
                        }
                        code.isNullOrBlank() -> {
                            val html = buildResultHtml(false, "인증 코드가 전달되지 않았습니다.", null)
                            writeHttpResponse(clientSock, "200 OK", "text/html; charset=utf-8", html)
                            OAuthCallbackCapture(error = "인증 코드가 없습니다")
                        }
                        returnedState != session.state -> {
                            val html = buildResultHtml(false, "보안 상태(state) 검증에 실패했습니다.", null)
                            writeHttpResponse(clientSock, "200 OK", "text/html; charset=utf-8", html)
                            OAuthCallbackCapture(error = "OAuth state 불일치")
                        }
                        else -> {
                            val deepLink = buildDeepLinkUrl(code, returnedState)
                            val html = buildResultHtml(
                                success = true,
                                message = "인증이 완료되었습니다. QuotaPulse 앱으로 이동해 토큰을 저장합니다.",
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
            OAuthCallbackCapture(error = "로그인 대기 시간이 초과되었습니다")
        } catch (_: SocketTimeoutException) {
            OAuthCallbackCapture(error = "로그인 대기 시간이 초과되었습니다. 다시 시도해 주세요.")
        } catch (e: Exception) {
            if (activeServer == null) {
                OAuthCallbackCapture(cancelled = true, error = "로그인이 취소되었습니다")
            } else {
                OAuthCallbackCapture(error = "로컬 콜백 오류: ${e.message}")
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
            return OAuthExchangeResult(false, "OpenAI 로그인 오류: $error")
        }
        val code = params["code"]
            ?: return OAuthExchangeResult(false, "콜백 URL에서 code 파라미터를 찾을 수 없습니다")
        val returnedState = params["state"]
        if (!returnedState.isNullOrBlank() && returnedState != session.state) {
            return OAuthExchangeResult(false, "OAuth 보안 상태(state)가 일치하지 않습니다. 다시 로그인해 주세요.")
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
                            return@withContext OAuthExchangeResult(false, "응답에 access_token이 없습니다")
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
                        return@withContext OAuthExchangeResult(true, "Codex OAuth 로그인이 완료되었습니다!")
                    }
                } catch (e: IOException) {
                    lastIoError = e
                    if (attempt == 0) {
                        // Brief wait in case Android 15/16 is still unfreezing network access after resume
                        delay(600L)
                    }
                } catch (e: Exception) {
                    return@withContext OAuthExchangeResult(false, "토큰 교환 오류: ${e.message}")
                }
            }
            OAuthExchangeResult(
                false,
                "토큰 교환 네트워크 오류: ${lastIoError?.message ?: "연결 실패"}"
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
        val color = if (success) "#10B981" else "#EF4444"
        val icon = if (success) "✓" else "!"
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
            """<a class="btn" href="$redirectUrl">QuotaPulse로 돌아가기</a>"""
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
                body{margin:0;background:#0B0F17;color:#F8FAFC;font-family:sans-serif;display:flex;align-items:center;justify-content:center;min-height:100vh;padding:24px;box-sizing:border-box}
                .card{background:#141B27;border:1px solid #263348;border-radius:20px;padding:28px;max-width:360px;text-align:center}
                .badge{width:56px;height:56px;border-radius:50%;background:${color}22;color:$color;display:flex;align-items:center;justify-content:center;font-size:28px;font-weight:bold;margin:0 auto 16px}
                h2{margin:0 0 8px;font-size:18px}
                p{margin:0;color:#94A3B8;font-size:14px;line-height:1.5}
                .btn{display:inline-block;margin-top:20px;padding:12px 22px;border-radius:999px;background:#F8FAFC;color:#0B0F17;text-decoration:none;font-weight:bold;font-size:14px}
              </style>
            </head>
            <body>
              <div class="card">
                <div class="badge">$icon</div>
                <h2>QuotaPulse</h2>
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
                return "토큰 교환 차단됨 (HTTP $code · Cloudflare) — WEB LOGIN 사용"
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
                "토큰 교환 실패 (HTTP $code: $parsedDetail)"
            } else {
                "토큰 교환 실패 (HTTP $code)"
            }
        }
    }
}
