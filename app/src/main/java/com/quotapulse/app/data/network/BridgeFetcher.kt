package com.quotapulse.app.data.network

import com.quotapulse.app.data.model.ProviderId
import com.quotapulse.app.data.model.ProviderQuota
import com.quotapulse.app.data.parser.QuotaParsers
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

data class BridgeFetchResult(
    val isSuccess: Boolean,
    val providers: Map<ProviderId, ProviderQuota> = emptyMap(),
    val detectedEndpoint: String? = null,
    val errorMessage: String? = null
)

/**
 * Connects to either:
 * 1. QuotaPulse lightweight PC bridge (`GET /api/v1/quota`)
 * 2. CodexBar serve (`GET /dashboard/v1/snapshot` or `GET /usage`)
 */
class BridgeFetcher(private val client: OkHttpClient) {

    suspend fun fetch(baseUrlRaw: String, bearerToken: String): BridgeFetchResult = withContext(Dispatchers.IO) {
        val base = normalizeBaseUrl(baseUrlRaw)
            ?: return@withContext BridgeFetchResult(false, errorMessage = "PC 브릿지 URL이 올바르지 않습니다")

        val candidateUrls = buildCandidateUrls(base)
        var lastError = "PC 브릿지에 연결할 수 없습니다"

        for (url in candidateUrls) {
            try {
                val reqBuilder = Request.Builder()
                    .url(url)
                    .header("Accept", "application/json")
                    .header("Cache-Control", "no-cache")
                    .get()
                if (bearerToken.isNotBlank()) {
                    reqBuilder.header("Authorization", "Bearer ${bearerToken.trim()}")
                }

                client.newCall(reqBuilder.build()).execute().use { res ->
                    val body = res.body?.string().orEmpty()
                    when {
                        res.isSuccessful && (body.trimStart().startsWith("{") || body.trimStart().startsWith("[")) -> {
                            val parsed = QuotaParsers.parseBridgeResponse(body)
                            return@withContext BridgeFetchResult(
                                isSuccess = true,
                                providers = parsed,
                                detectedEndpoint = url
                            )
                        }
                        res.code == 401 || res.code == 403 -> {
                            return@withContext BridgeFetchResult(
                                isSuccess = false,
                                errorMessage = "브릿지 인증 실패 (HTTP ${res.code}) — Bearer 토큰을 확인해 주세요"
                            )
                        }
                        res.code == 404 -> {
                            lastError = "엔드포인트를 찾을 수 없습니다 ($url)"
                        }
                        else -> {
                            lastError = "브릿지 오류 (HTTP ${res.code})"
                        }
                    }
                }
            } catch (e: Exception) {
                lastError = "연결 실패: ${e.message ?: e.javaClass.simpleName}"
            }
        }

        BridgeFetchResult(isSuccess = false, errorMessage = lastError)
    }

    private fun normalizeBaseUrl(raw: String): String? {
        val trimmed = raw.trim().trimEnd('/')
        if (trimmed.isBlank()) return null
        val withScheme = if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
            trimmed
        } else {
            "http://$trimmed"
        }
        return withScheme
    }

    private fun buildCandidateUrls(base: String): List<String> {
        val lower = base.lowercase()
        if (lower.endsWith("/api/v1/quota") ||
            lower.endsWith("/dashboard/v1/snapshot") ||
            lower.endsWith("/usage") ||
            lower.endsWith(".json")
        ) {
            return listOf(base)
        }
        return listOf(
            "$base/api/v1/quota",
            "$base/dashboard/v1/snapshot",
            "$base/usage"
        )
    }
}
