package com.quotapulse.app.data.network

import com.quotapulse.app.data.model.ProviderId
import com.quotapulse.app.data.model.ProviderQuota
import com.quotapulse.app.data.model.ProviderStatus
import com.quotapulse.app.data.parser.QuotaParsers
import com.quotapulse.app.data.storage.SecurePrefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request

class CodexDirectFetcher(
    private val client: OkHttpClient,
    private val secure: SecurePrefs
) {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun hasCredentials(): Boolean =
        secure.hasSecret(SecurePrefs.KEY_CODEX_ACCESS_TOKEN) ||
            secure.hasSecret(SecurePrefs.KEY_CODEX_REFRESH_TOKEN) ||
            secure.hasSecret(SecurePrefs.KEY_CODEX_COOKIE)

    suspend fun fetch(): ProviderQuota = withContext(Dispatchers.IO) {
        val accessToken = secure.getSecret(SecurePrefs.KEY_CODEX_ACCESS_TOKEN)
        val refreshToken = secure.getSecret(SecurePrefs.KEY_CODEX_REFRESH_TOKEN)
        val accountId = secure.getSecret(SecurePrefs.KEY_CODEX_ACCOUNT_ID)
        val cookie = secure.getSecret(SecurePrefs.KEY_CODEX_COOKIE)

        if (accessToken.isBlank() && refreshToken.isBlank() && cookie.isBlank()) {
            return@withContext ProviderQuota(
                provider = ProviderId.CODEX,
                status = ProviderStatus.NOT_CONFIGURED,
                errorMessage = "ChatGPT 웹 로그인 또는 OAuth 토큰을 설정해 주세요"
            )
        }

        // Strategy 1: OAuth access token (with automatic refresh)
        if (accessToken.isNotBlank() || refreshToken.isNotBlank()) {
            var tokenToUse = accessToken
            if (tokenToUse.isBlank() && refreshToken.isNotBlank()) {
                tokenToUse = refreshAccessToken(refreshToken).orEmpty()
            }
            if (tokenToUse.isNotBlank()) {
                val resp = callWhamUsage(tokenToUse, accountId.ifBlank { null }, null)
                if (resp.code == 401 && refreshToken.isNotBlank()) {
                    val refreshed = refreshAccessToken(refreshToken)
                    if (!refreshed.isNullOrBlank()) {
                        val retry = callWhamUsage(refreshed, accountId.ifBlank { null }, null)
                        if (retry.isSuccessful) {
                            return@withContext QuotaParsers.parseCodexWhamUsage(retry.body, "oauth")
                        }
                    }
                } else if (resp.isSuccessful) {
                    return@withContext QuotaParsers.parseCodexWhamUsage(resp.body, "oauth")
                } else if (cookie.isBlank()) {
                    return@withContext ProviderQuota(
                        provider = ProviderId.CODEX,
                        status = if (resp.code == 401 || resp.code == 403) ProviderStatus.UNAUTHENTICATED else ProviderStatus.ERROR,
                        sourceUsed = "oauth",
                        errorMessage = "Codex API 오류 (HTTP ${resp.code})"
                    )
                }
            }
        }

        // Strategy 2: WebView session cookies -> /api/auth/session -> /backend-api/wham/usage
        if (cookie.isNotBlank()) {
            val sessionToken = fetchSessionAccessToken(cookie)
            if (sessionToken != null) {
                val resp = callWhamUsage(sessionToken, accountId.ifBlank { null }, cookie)
                if (resp.isSuccessful) {
                    return@withContext QuotaParsers.parseCodexWhamUsage(resp.body, "web-cookie")
                }
                return@withContext ProviderQuota(
                    provider = ProviderId.CODEX,
                    status = if (resp.code == 401 || resp.code == 403) ProviderStatus.UNAUTHENTICATED else ProviderStatus.ERROR,
                    sourceUsed = "web-cookie",
                    errorMessage = "ChatGPT 사용량 조회 실패 (HTTP ${resp.code}) — 웹 로그인을 다시 시도해 주세요"
                )
            }
            return@withContext ProviderQuota(
                provider = ProviderId.CODEX,
                status = ProviderStatus.UNAUTHENTICATED,
                sourceUsed = "web-cookie",
                errorMessage = "ChatGPT 웹 세션이 만료되었습니다. 다시 로그인해 주세요."
            )
        }

        ProviderQuota(
            provider = ProviderId.CODEX,
            status = ProviderStatus.UNAUTHENTICATED,
            errorMessage = "Codex 인증이 만료되었습니다"
        )
    }

    private fun fetchSessionAccessToken(cookieHeader: String): String? {
        return try {
            val req = Request.Builder()
                .url("https://chatgpt.com/api/auth/session")
                .header("Cookie", cookieHeader)
                .header("Accept", "application/json")
                .header("User-Agent", WEB_USER_AGENT)
                .get()
                .build()
            client.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return null
                val body = res.body?.string().orEmpty()
                val obj = json.parseToJsonElement(body).jsonObject
                (obj["accessToken"] as? JsonPrimitive)?.contentOrNull
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun refreshAccessToken(refreshToken: String): String? {
        return try {
            val form = FormBody.Builder()
                .add("grant_type", "refresh_token")
                .add("client_id", CODEX_OAUTH_CLIENT_ID)
                .add("refresh_token", refreshToken)
                .build()
            val req = Request.Builder()
                .url("https://auth.openai.com/oauth/token")
                .header("Accept", "application/json")
                .header("User-Agent", OAUTH_USER_AGENT)
                .post(form)
                .build()
            client.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return null
                val body = res.body?.string().orEmpty()
                val obj = json.parseToJsonElement(body).jsonObject
                val newAccess = obj["access_token"]?.jsonPrimitive?.contentOrNull
                val newRefresh = obj["refresh_token"]?.jsonPrimitive?.contentOrNull
                if (!newAccess.isNullOrBlank()) {
                    secure.putSecret(SecurePrefs.KEY_CODEX_ACCESS_TOKEN, newAccess)
                }
                if (!newRefresh.isNullOrBlank()) {
                    secure.putSecret(SecurePrefs.KEY_CODEX_REFRESH_TOKEN, newRefresh)
                }
                newAccess
            }
        } catch (_: Exception) {
            null
        }
    }

    private data class SimpleHttpResult(val code: Int, val body: String) {
        val isSuccessful: Boolean get() = code in 200..299 && body.trimStart().startsWith("{")
    }

    private fun callWhamUsage(
        bearerToken: String,
        accountId: String?,
        cookieHeader: String?
    ): SimpleHttpResult {
        return try {
            val builder = Request.Builder()
                .url("https://chatgpt.com/backend-api/wham/usage")
                .header("Authorization", "Bearer $bearerToken")
                .header("Accept", "application/json")
                .header("User-Agent", WEB_USER_AGENT)
                .get()
            if (!accountId.isNullOrBlank()) {
                builder.header("ChatGPT-Account-Id", accountId)
            }
            if (!cookieHeader.isNullOrBlank()) {
                builder.header("Cookie", cookieHeader)
            }
            client.newCall(builder.build()).execute().use { res ->
                SimpleHttpResult(res.code, res.body?.string().orEmpty())
            }
        } catch (e: Exception) {
            SimpleHttpResult(-1, e.message ?: "network error")
        }
    }

    companion object {
        private const val CODEX_OAUTH_CLIENT_ID = "app_EMoamEEZ73f0CkXaXp7hrann"
        private const val OAUTH_USER_AGENT = "codex_cli_rs/0.1.0"
        private const val WEB_USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
    }
}
