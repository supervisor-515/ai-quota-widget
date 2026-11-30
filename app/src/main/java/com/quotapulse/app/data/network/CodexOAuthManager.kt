package com.quotapulse.app.data.network

import android.net.Uri
import android.util.Base64
import com.quotapulse.app.data.storage.SecurePrefs
import kotlinx.coroutines.Dispatchers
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
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketTimeoutException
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

/**
 * Implements OpenAI Codex CLI's official OAuth 2.0 + PKCE loopback flow
 * using the device's system browser (Chrome), so Google/Apple/Passkey sign-in works reliably.
 */
class CodexOAuthManager(
    private val secure: SecurePrefs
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
            .build()

        return OAuthFlowSession(
            authorizeUrl = uri.toString(),
            codeVerifier = verifier,
            state = state
        )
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
     * Listens on 127.0.0.1:1455 for the OAuth redirect callback and exchanges the code for tokens.
     */
    suspend fun awaitCallbackAndExchange(
        session: OAuthFlowSession,
        timeoutMs: Int = 180_000
    ): OAuthExchangeResult = withContext(Dispatchers.IO) {
        cancelServer()
        var server: ServerSocket? = null
        try {
            server = ServerSocket(CALLBACK_PORT, 5, InetAddress.getByName("127.0.0.1")).apply {
                reuseAddress = true
                soTimeout = timeoutMs
            }
            activeServer = server

            val socket = server.accept()
            socket.use { clientSock ->
                clientSock.soTimeout = 5000
                val reader = BufferedReader(InputStreamReader(clientSock.getInputStream()))
                val requestLine = reader.readLine().orEmpty()
                // Drain remaining request headers quickly
                while (true) {
                    val line = reader.readLine() ?: break
                    if (line.isBlank()) break
                }

                val path = requestLine.split(" ").getOrNull(1).orEmpty()
                val callbackUri = Uri.parse("http://localhost:$CALLBACK_PORT$path")
                val error = callbackUri.getQueryParameter("error")
                val code = callbackUri.getQueryParameter("code")
                val returnedState = callbackUri.getQueryParameter("state")

                val html: String
                val result: OAuthExchangeResult
                if (!error.isNullOrBlank()) {
                    html = buildResultHtml(false, "로그인이 취소되었거나 오류가 발생했습니다 ($error).")
                    result = OAuthExchangeResult(false, "OpenAI 로그인 오류: $error")
                } else if (code.isNullOrBlank()) {
                    html = buildResultHtml(false, "인증 코드가 전달되지 않았습니다.")
                    result = OAuthExchangeResult(false, "인증 코드가 없습니다")
                } else if (returnedState != session.state) {
                    html = buildResultHtml(false, "보안 상태(state) 검증에 실패했습니다.")
                    result = OAuthExchangeResult(false, "OAuth state 불일치")
                } else {
                    result = exchangeCodeForTokens(code, session.codeVerifier)
                    html = buildResultHtml(
                        result.success,
                        if (result.success) "Codex 연동이 완료되었습니다! QuotaPulse 앱으로 돌아가세요."
                        else result.message
                    )
                }

                val bodyBytes = html.toByteArray(Charsets.UTF_8)
                val response = buildString {
                    append("HTTP/1.1 200 OK\r\n")
                    append("Content-Type: text/html; charset=utf-8\r\n")
                    append("Content-Length: ${bodyBytes.size}\r\n")
                    append("Connection: close\r\n\r\n")
                }
                clientSock.getOutputStream().apply {
                    write(response.toByteArray(Charsets.US_ASCII))
                    write(bodyBytes)
                    flush()
                }
                result
            }
        } catch (_: SocketTimeoutException) {
            OAuthExchangeResult(false, "로그인 대기 시간이 초과되었습니다. 다시 시도해 주세요.")
        } catch (e: Exception) {
            if (activeServer == null) {
                OAuthExchangeResult(false, "로그인이 취소되었습니다")
            } else {
                OAuthExchangeResult(false, "로컬 콜백 오류: ${e.message}")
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
     * Fallback: if the user copied the http://localhost:1455/auth/callback?code=... URL manually.
     */
    suspend fun completeFromRedirectUrl(
        rawUrl: String,
        session: OAuthFlowSession
    ): OAuthExchangeResult = withContext(Dispatchers.IO) {
        val uri = Uri.parse(rawUrl.trim())
        val error = uri.getQueryParameter("error")
        if (!error.isNullOrBlank()) {
            return@withContext OAuthExchangeResult(false, "OpenAI 로그인 오류: $error")
        }
        val code = uri.getQueryParameter("code")
            ?: return@withContext OAuthExchangeResult(false, "콜백 URL에서 code 파라미터를 찾을 수 없습니다")
        val returnedState = uri.getQueryParameter("state")
        if (!returnedState.isNullOrBlank() && returnedState != session.state) {
            return@withContext OAuthExchangeResult(false, "OAuth 보안 상태(state)가 일치하지 않습니다. 다시 로그인해 주세요.")
        }
        exchangeCodeForTokens(code, session.codeVerifier)
    }

    private fun exchangeCodeForTokens(code: String, codeVerifier: String): OAuthExchangeResult {
        return try {
            val form = FormBody.Builder()
                .add("grant_type", "authorization_code")
                .add("client_id", CLIENT_ID)
                .add("code", code)
                .add("redirect_uri", REDIRECT_URI)
                .add("code_verifier", codeVerifier)
                .build()
            val req = Request.Builder()
                .url(TOKEN_URL)
                .post(form)
                .build()

            httpClient.newCall(req).execute().use { res ->
                val body = res.body?.string().orEmpty()
                if (!res.isSuccessful) {
                    return OAuthExchangeResult(false, "토큰 교환 실패 (HTTP ${res.code})")
                }
                val obj = json.parseToJsonElement(body).jsonObject
                val accessToken = obj["access_token"]?.jsonPrimitive?.contentOrNull
                val refreshToken = obj["refresh_token"]?.jsonPrimitive?.contentOrNull
                val idToken = obj["id_token"]?.jsonPrimitive?.contentOrNull

                if (accessToken.isNullOrBlank()) {
                    return OAuthExchangeResult(false, "응답에 access_token이 없습니다")
                }
                secure.putSecret(SecurePrefs.KEY_CODEX_ACCESS_TOKEN, accessToken)
                if (!refreshToken.isNullOrBlank()) {
                    secure.putSecret(SecurePrefs.KEY_CODEX_REFRESH_TOKEN, refreshToken)
                }
                extractAccountIdFromJwt(idToken)?.let { accId ->
                    secure.putSecret(SecurePrefs.KEY_CODEX_ACCOUNT_ID, accId)
                }
                OAuthExchangeResult(true, "Codex OAuth 로그인이 완료되었습니다!")
            }
        } catch (e: Exception) {
            OAuthExchangeResult(false, "토큰 교환 네트워크 오류: ${e.message}")
        }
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

    private fun base64Url(bytes: ByteArray): String =
        Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)

    private fun buildResultHtml(success: Boolean, message: String): String {
        val color = if (success) "#10B981" else "#EF4444"
        val icon = if (success) "✓" else "!"
        return """
            <!doctype html>
            <html lang="ko">
            <head>
              <meta charset="utf-8" />
              <meta name="viewport" content="width=device-width,initial-scale=1" />
              <title>QuotaPulse</title>
              <style>
                body{margin:0;background:#0B0F17;color:#F8FAFC;font-family:sans-serif;display:flex;align-items:center;justify-content:center;min-height:100vh;padding:24px;box-sizing:border-box}
                .card{background:#141B27;border:1px solid #263348;border-radius:20px;padding:28px;max-width:360px;text-align:center}
                .badge{width:56px;height:56px;border-radius:50%;background:${color}22;color:$color;display:flex;align-items:center;justify-content:center;font-size:28px;font-weight:bold;margin:0 auto 16px}
                h2{margin:0 0 8px;font-size:18px}
                p{margin:0;color:#94A3B8;font-size:14px;line-height:1.5}
              </style>
            </head>
            <body>
              <div class="card">
                <div class="badge">$icon</div>
                <h2>QuotaPulse</h2>
                <p>$message</p>
              </div>
            </body>
            </html>
        """.trimIndent()
    }

    companion object {
        private const val CLIENT_ID = "app_EMoamEEZ73f0CkXaXp7hrann"
        private const val AUTHORIZE_URL = "https://auth.openai.com/oauth/authorize"
        private const val TOKEN_URL = "https://auth.openai.com/oauth/token"
        private const val CALLBACK_PORT = 1455
        private const val REDIRECT_URI = "http://localhost:$CALLBACK_PORT/auth/callback"
        private const val SCOPE = "openid profile email offline_access"
    }
}
