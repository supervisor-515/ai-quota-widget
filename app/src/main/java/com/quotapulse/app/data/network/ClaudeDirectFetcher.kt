package com.quotapulse.app.data.network

import com.quotapulse.app.data.model.ProviderId
import com.quotapulse.app.data.model.ProviderQuota
import com.quotapulse.app.data.model.ProviderStatus
import com.quotapulse.app.data.parser.QuotaParsers
import com.quotapulse.app.data.storage.SecurePrefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

class ClaudeDirectFetcher(
    private val client: OkHttpClient,
    private val secure: SecurePrefs
) {
    fun hasCredentials(): Boolean =
        secure.hasSecret(SecurePrefs.KEY_CLAUDE_COOKIE) ||
            secure.hasSecret(SecurePrefs.KEY_CLAUDE_SESSION_KEY) ||
            secure.hasSecret(SecurePrefs.KEY_CLAUDE_OAUTH_TOKEN)

    suspend fun fetch(): ProviderQuota = withContext(Dispatchers.IO) {
        val rawCookie = secure.getSecret(SecurePrefs.KEY_CLAUDE_COOKIE)
        val sessionKey = secure.getSecret(SecurePrefs.KEY_CLAUDE_SESSION_KEY)
        val oauthToken = secure.getSecret(SecurePrefs.KEY_CLAUDE_OAUTH_TOKEN)

        if (rawCookie.isBlank() && sessionKey.isBlank() && oauthToken.isBlank()) {
            return@withContext ProviderQuota(
                provider = ProviderId.CLAUDE,
                status = ProviderStatus.NOT_CONFIGURED,
                errorMessage = "Claude 웹 로그인 또는 OAuth 토큰을 설정해 주세요"
            )
        }

        // Strategy 1: Web session cookie (avoids Anthropic /api/oauth/usage 429 rate-limits)
        val cookieHeader = buildCookieHeader(rawCookie, sessionKey)
        var webError: ProviderQuota? = null
        if (cookieHeader != null) {
            val webResult = fetchViaWebCookies(cookieHeader)
            if (webResult.status == ProviderStatus.OK) {
                return@withContext webResult
            }
            webError = webResult
        }

        // Strategy 2: OAuth token fallback
        if (oauthToken.isNotBlank()) {
            val oauthResult = fetchViaOAuth(oauthToken)
            if (oauthResult.status == ProviderStatus.OK) {
                return@withContext oauthResult
            }
            return@withContext oauthResult
        }

        webError ?: ProviderQuota(
            provider = ProviderId.CLAUDE,
            status = ProviderStatus.UNAUTHENTICATED,
            errorMessage = "Claude 인증이 필요합니다"
        )
    }

    private fun buildCookieHeader(fullCookie: String, sessionKey: String): String? {
        if (fullCookie.isNotBlank()) {
            return if (fullCookie.contains("sessionKey=")) {
                fullCookie
            } else if (sessionKey.isNotBlank()) {
                "$fullCookie; sessionKey=$sessionKey"
            } else {
                fullCookie
            }
        }
        if (sessionKey.isNotBlank()) {
            val cleaned = sessionKey.removePrefix("sessionKey=").trim()
            return "sessionKey=$cleaned"
        }
        return null
    }

    private fun fetchViaWebCookies(cookieHeader: String): ProviderQuota {
        return try {
            val orgReq = Request.Builder()
                .url("https://claude.ai/api/organizations")
                .header("Cookie", cookieHeader)
                .header("Accept", "application/json")
                .header("Referer", "https://claude.ai/settings/usage")
                .header("User-Agent", WEB_USER_AGENT)
                .get()
                .build()

            val orgInfo = client.newCall(orgReq).execute().use { res ->
                val body = res.body?.string().orEmpty()
                if (!res.isSuccessful) {
                    val isChallenge = res.code == 403 && (body.contains("Just a moment") || body.contains("cloudflare", ignoreCase = true))
                    return ProviderQuota(
                        provider = ProviderId.CLAUDE,
                        status = if (res.code == 401 || res.code == 403) ProviderStatus.UNAUTHENTICATED else ProviderStatus.ERROR,
                        sourceUsed = "web-cookie",
                        errorMessage = if (isChallenge) {
                            "Cloudflare 보안 확인 필요 — Claude 웹 로그인을 다시 열어주세요 (또는 PC 브릿지 사용)"
                        } else {
                            "Claude 조직 조회 실패 (HTTP ${res.code})"
                        }
                    )
                }
                QuotaParsers.parseClaudeOrganizationId(body)
            } ?: return ProviderQuota(
                provider = ProviderId.CLAUDE,
                status = ProviderStatus.ERROR,
                sourceUsed = "web-cookie",
                errorMessage = "Claude 조직 ID를 찾을 수 없습니다"
            )

            val (orgId, planLabel) = orgInfo
            val usageUrls = listOf(
                "https://claude.ai/api/organizations/$orgId/usage?cedar_ember=1",
                "https://claude.ai/api/organizations/$orgId/usage"
            )

            var lastCode = 0
            for (url in usageUrls) {
                val req = Request.Builder()
                    .url(url)
                    .header("Cookie", cookieHeader)
                    .header("Accept", "application/json")
                    .header("Referer", "https://claude.ai/settings/usage")
                    .header("User-Agent", WEB_USER_AGENT)
                    .get()
                    .build()
                client.newCall(req).execute().use { res ->
                    lastCode = res.code
                    val body = res.body?.string().orEmpty()
                    if (res.isSuccessful && body.trimStart().startsWith("{")) {
                        return QuotaParsers.parseClaudeUsage(
                            body = body,
                            sourceTag = "web-cookie",
                            planLabel = planLabel
                        )
                    }
                    if (res.code == 401 || res.code == 429) {
                        return ProviderQuota(
                            provider = ProviderId.CLAUDE,
                            status = if (res.code == 401) ProviderStatus.UNAUTHENTICATED else ProviderStatus.ERROR,
                            sourceUsed = "web-cookie",
                            errorMessage = if (res.code == 429) "Claude 요청 한도 초과(429) — 잠시 후 재시도" else "Claude 웹 세션 만료 (HTTP 401)"
                        )
                    }
                }
            }

            ProviderQuota(
                provider = ProviderId.CLAUDE,
                status = ProviderStatus.ERROR,
                sourceUsed = "web-cookie",
                errorMessage = "Claude 사용량 조회 실패 (HTTP $lastCode)"
            )
        } catch (e: Exception) {
            ProviderQuota(
                provider = ProviderId.CLAUDE,
                status = ProviderStatus.ERROR,
                sourceUsed = "web-cookie",
                errorMessage = "Claude 네트워크 오류: ${e.message}"
            )
        }
    }

    private fun fetchViaOAuth(token: String): ProviderQuota {
        return try {
            val req = Request.Builder()
                .url("https://api.anthropic.com/api/oauth/usage")
                .header("Authorization", "Bearer ${token.trim()}")
                .header("anthropic-beta", "oauth-2025-04-20")
                .header("Accept", "application/json")
                .header("User-Agent", "claude-code/2.1.0")
                .get()
                .build()

            client.newCall(req).execute().use { res ->
                val body = res.body?.string().orEmpty()
                if (res.isSuccessful && body.trimStart().startsWith("{")) {
                    return QuotaParsers.parseClaudeUsage(body = body, sourceTag = "oauth")
                }
                val message = when (res.code) {
                    401 -> "Claude OAuth 토큰 만료(401) — 웹 로그인 전환을 권장합니다"
                    403 -> "Claude OAuth 권한 부족(403) — user:profile 스코프가 필요합니다"
                    429 -> "Anthropic OAuth 사용량 API 제한(429) — Claude 웹 로그인 또는 PC 브릿지를 권장합니다"
                    else -> "Claude OAuth 오류 (HTTP ${res.code})"
                }
                ProviderQuota(
                    provider = ProviderId.CLAUDE,
                    status = if (res.code == 401 || res.code == 403) ProviderStatus.UNAUTHENTICATED else ProviderStatus.ERROR,
                    sourceUsed = "oauth",
                    errorMessage = message
                )
            }
        } catch (e: Exception) {
            ProviderQuota(
                provider = ProviderId.CLAUDE,
                status = ProviderStatus.ERROR,
                sourceUsed = "oauth",
                errorMessage = "Claude OAuth 네트워크 오류: ${e.message}"
            )
        }
    }

    companion object {
        private const val WEB_USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
    }
}
