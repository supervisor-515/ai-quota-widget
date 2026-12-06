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
                errorMessage = "NOT CONNECTED"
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
            errorMessage = "LOGIN REQUIRED"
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
                            "CLOUDFLARE → WEB LOGIN"
                        } else {
                            "ORG HTTP ${res.code}"
                        }
                    )
                }
                QuotaParsers.parseClaudeOrganizationId(body)
            } ?: return ProviderQuota(
                provider = ProviderId.CLAUDE,
                status = ProviderStatus.ERROR,
                sourceUsed = "web-cookie",
                errorMessage = "NO ORG ID"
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
                            errorMessage = if (res.code == 429) "HTTP 429" else "LOGIN EXPIRED"
                        )
                    }
                }
            }

            ProviderQuota(
                provider = ProviderId.CLAUDE,
                status = ProviderStatus.ERROR,
                sourceUsed = "web-cookie",
                errorMessage = "HTTP $lastCode"
            )
        } catch (e: Exception) {
            ProviderQuota(
                provider = ProviderId.CLAUDE,
                status = ProviderStatus.ERROR,
                sourceUsed = "web-cookie",
                errorMessage = "OFFLINE"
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
                    401 -> "OAUTH EXPIRED → WEB LOGIN"
                    403 -> "OAUTH HTTP 403"
                    429 -> "OAUTH HTTP 429 → WEB LOGIN"
                    else -> "OAUTH HTTP ${res.code}"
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
                errorMessage = "OFFLINE"
            )
        }
    }

    companion object {
        private const val WEB_USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
    }
}
