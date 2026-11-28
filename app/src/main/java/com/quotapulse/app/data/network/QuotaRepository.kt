package com.quotapulse.app.data.network

import android.content.Context
import com.quotapulse.app.data.model.DataSourceMode
import com.quotapulse.app.data.model.ProviderId
import com.quotapulse.app.data.model.ProviderQuota
import com.quotapulse.app.data.model.ProviderStatus
import com.quotapulse.app.data.model.QuotaSnapshot
import com.quotapulse.app.data.storage.QuotaStore
import com.quotapulse.app.data.storage.SecurePrefs
import com.quotapulse.app.notification.QuotaNotificationManager
import com.quotapulse.app.widget.WidgetUpdater
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

class QuotaRepository(
    private val context: Context,
    val store: QuotaStore
) {
    private val okHttpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(12, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private val bridgeFetcher = BridgeFetcher(okHttpClient)
    private val codexDirectFetcher = CodexDirectFetcher(okHttpClient, store.secure)
    private val claudeDirectFetcher = ClaudeDirectFetcher(okHttpClient, store.secure)
    private val agyWebScraper = AntigravityWebScraper(context.applicationContext)
    val notificationManager = QuotaNotificationManager(context, store)

    suspend fun testBridgeConnection(baseUrl: String, token: String): BridgeFetchResult =
        bridgeFetcher.fetch(baseUrl, token)

    suspend fun refreshAll(): QuotaSnapshot = withContext(Dispatchers.IO) {
        val settings = store.loadSettings()
        val previous = store.loadSnapshot()
        val now = System.currentTimeMillis()

        val bridgeConfigured = settings.bridgeBaseUrl.isNotBlank()
        val bridgeToken = store.secure.getSecret(SecurePrefs.KEY_BRIDGE_TOKEN)

        var bridgeResult: BridgeFetchResult? = null
        if (bridgeConfigured && settings.sourceMode != DataSourceMode.DIRECT_ONLY) {
            bridgeResult = bridgeFetcher.fetch(settings.bridgeBaseUrl, bridgeToken)
        }

        val nextProviders = mutableMapOf<ProviderId, ProviderQuota>()

        // Resolve Codex, Claude, and Antigravity concurrently
        val codexDeferred = async {
            resolveProvider(
                provider = ProviderId.CODEX,
                mode = settings.sourceMode,
                bridgeConfigured = bridgeConfigured,
                bridgeResult = bridgeResult,
                previous = previous[ProviderId.CODEX],
                directFetch = { codexDirectFetcher.fetch() },
                hasDirectCredentials = codexDirectFetcher.hasCredentials()
            )
        }

        val claudeDeferred = async {
            resolveProvider(
                provider = ProviderId.CLAUDE,
                mode = settings.sourceMode,
                bridgeConfigured = bridgeConfigured,
                bridgeResult = bridgeResult,
                previous = previous[ProviderId.CLAUDE],
                directFetch = { claudeDirectFetcher.fetch() },
                hasDirectCredentials = claudeDirectFetcher.hasCredentials()
            )
        }

        val agyDeferred = async {
            resolveAntigravity(
                mode = settings.sourceMode,
                bridgeConfigured = bridgeConfigured,
                bridgeResult = bridgeResult,
                previous = previous[ProviderId.ANTIGRAVITY]
            )
        }

        nextProviders[ProviderId.CODEX] = codexDeferred.await()
        nextProviders[ProviderId.CLAUDE] = claudeDeferred.await()
        nextProviders[ProviderId.ANTIGRAVITY] = agyDeferred.await()

        val anyLiveConfigured = nextProviders.values.any { it.status != ProviderStatus.NOT_CONFIGURED }
        val finalSnapshot = if (!anyLiveConfigured && previous.isDemoData) {
            // Keep demo snapshot intact until the user connects at least one source
            previous
        } else {
            QuotaSnapshot(
                providers = nextProviders,
                lastSyncedEpochMs = now,
                isDemoData = false
            )
        }

        store.saveSnapshot(finalSnapshot)
        notificationManager.evaluateAndNotify(finalSnapshot, settings)
        WidgetUpdater.updateAllWidgets(context)
        finalSnapshot
    }

    private suspend fun resolveProvider(
        provider: ProviderId,
        mode: DataSourceMode,
        bridgeConfigured: Boolean,
        bridgeResult: BridgeFetchResult?,
        previous: ProviderQuota,
        directFetch: suspend () -> ProviderQuota,
        hasDirectCredentials: Boolean
    ): ProviderQuota {
        // 1) Try bridge result first if AUTO or BRIDGE_ONLY
        val fromBridge = bridgeResult?.takeIf { it.isSuccess }?.providers?.get(provider)
        if (fromBridge != null && fromBridge.status == ProviderStatus.OK) {
            return fromBridge
        }

        // 2) If BRIDGE_ONLY, don't call direct APIs
        if (mode == DataSourceMode.BRIDGE_ONLY) {
            val err = when {
                !bridgeConfigured -> "PC 브릿지 URL을 설정해 주세요"
                bridgeResult != null && !bridgeResult.isSuccess -> bridgeResult.errorMessage
                fromBridge?.errorMessage != null -> fromBridge.errorMessage
                else -> "PC 브릿지에서 ${provider.displayName} 데이터를 찾지 못했습니다"
            }
            return preserveStaleOrError(provider, previous, err, bridgeConfigured)
        }

        // 3) Direct phone fetch (AUTO fallback or DIRECT_ONLY)
        if (hasDirectCredentials) {
            val direct = directFetch()
            if (direct.status == ProviderStatus.OK) {
                return direct
            }
            return preserveStaleOrError(provider, previous, direct.errorMessage, true, direct.status)
        }

        // 4) No direct credentials: surface bridge error if bridge was attempted
        if (bridgeConfigured && bridgeResult != null && !bridgeResult.isSuccess) {
            return preserveStaleOrError(provider, previous, bridgeResult.errorMessage, true)
        }

        return ProviderQuota(
            provider = provider,
            status = ProviderStatus.NOT_CONFIGURED,
            errorMessage = "연동 탭에서 웹 로그인 또는 PC 브릿지를 설정하세요"
        )
    }

    private suspend fun resolveAntigravity(
        mode: DataSourceMode,
        bridgeConfigured: Boolean,
        bridgeResult: BridgeFetchResult?,
        previous: ProviderQuota
    ): ProviderQuota {
        val now = System.currentTimeMillis()
        val projectedPrev = previous.withAutoResetApplied(now)

        // 1) Bridge result first in AUTO / BRIDGE_ONLY
        if (mode != DataSourceMode.DIRECT_ONLY) {
            val fromBridge = bridgeResult?.takeIf { it.isSuccess }?.providers?.get(ProviderId.ANTIGRAVITY)
            if (fromBridge != null && fromBridge.status == ProviderStatus.OK) {
                return fromBridge
            }
            if (mode == DataSourceMode.BRIDGE_ONLY) {
                if (!bridgeConfigured) {
                    return ProviderQuota(
                        provider = ProviderId.ANTIGRAVITY,
                        status = ProviderStatus.NOT_CONFIGURED,
                        errorMessage = "PC 브릿지 URL을 설정해 주세요"
                    )
                }
                return preserveStaleOrError(
                    ProviderId.ANTIGRAVITY,
                    projectedPrev,
                    bridgeResult?.errorMessage ?: "PC 브릿지에서 Antigravity 데이터를 찾지 못했습니다",
                    true
                )
            }
        }

        // 2) Phone-only direct fetch via official antigravity.google.com/remote web session!
        val agyWebEnabled = store.secure.hasSecret(SecurePrefs.KEY_AGY_WEB_CONNECTED) || agyWebScraper.hasSessionCookies()
        if (agyWebEnabled) {
            val scraped = agyWebScraper.fetch()
            if (scraped.status == ProviderStatus.OK) {
                return scraped
            }
            return preserveStaleOrError(
                ProviderId.ANTIGRAVITY,
                projectedPrev,
                scraped.errorMessage,
                true,
                scraped.status
            )
        }

        // 3) Keep manual entry if user recorded it
        if (projectedPrev.sourceUsed == "manual" && projectedPrev.windows.isNotEmpty()) {
            return projectedPrev.copy(status = ProviderStatus.OK)
        }

        return ProviderQuota(
            provider = ProviderId.ANTIGRAVITY,
            status = ProviderStatus.NOT_CONFIGURED,
            errorMessage = "연동 탭에서 'Antigravity 웹 로그인'으로 PC 없이 바로 연동하세요"
        )
    }

    private fun preserveStaleOrError(
        provider: ProviderId,
        previous: ProviderQuota,
        errorMessage: String?,
        configured: Boolean,
        explicitStatus: ProviderStatus = ProviderStatus.ERROR
    ): ProviderQuota {
        val projected = previous.withAutoResetApplied()
        if (projected.windows.isNotEmpty() && projected.sourceUsed != "demo") {
            return projected.copy(
                status = ProviderStatus.STALE,
                errorMessage = errorMessage
            )
        }
        return ProviderQuota(
            provider = provider,
            status = if (configured) explicitStatus else ProviderStatus.NOT_CONFIGURED,
            errorMessage = errorMessage
        )
    }

    fun saveManualAntigravityQuota(quota: ProviderQuota) {
        val prev = store.loadSnapshot()
        val updatedProviders = prev.providers.toMutableMap()
        updatedProviders[ProviderId.ANTIGRAVITY] = quota
        val next = prev.copy(
            providers = updatedProviders,
            lastSyncedEpochMs = System.currentTimeMillis(),
            isDemoData = false
        )
        store.saveSnapshot(next)
        notificationManager.evaluateAndNotify(next, store.loadSettings())
        WidgetUpdater.updateAllWidgets(context)
    }
}
