package com.quotapulse.app.data.network

import android.content.Context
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

    private val codexDirectFetcher = CodexDirectFetcher(okHttpClient, store.secure)
    private val claudeDirectFetcher = ClaudeDirectFetcher(okHttpClient, store.secure)
    private val agyWebScraper = AntigravityWebScraper(context.applicationContext)
    val notificationManager = QuotaNotificationManager(context, store)

    suspend fun refreshAll(): QuotaSnapshot = withContext(Dispatchers.IO) {
        val settings = store.loadSettings()
        val previous = store.loadSnapshot()
        val now = System.currentTimeMillis()

        val nextProviders = mutableMapOf<ProviderId, ProviderQuota>()

        // Resolve Codex, Claude, and Antigravity concurrently directly on-device
        val codexDeferred = async {
            resolveProvider(
                provider = ProviderId.CODEX,
                previous = previous[ProviderId.CODEX],
                directFetch = { codexDirectFetcher.fetch() },
                hasDirectCredentials = codexDirectFetcher.hasCredentials()
            )
        }

        val claudeDeferred = async {
            resolveProvider(
                provider = ProviderId.CLAUDE,
                previous = previous[ProviderId.CLAUDE],
                directFetch = { claudeDirectFetcher.fetch() },
                hasDirectCredentials = claudeDirectFetcher.hasCredentials()
            )
        }

        val agyDeferred = async {
            resolveAntigravity(previous = previous[ProviderId.ANTIGRAVITY])
        }

        nextProviders[ProviderId.CODEX] = codexDeferred.await()
        nextProviders[ProviderId.CLAUDE] = claudeDeferred.await()
        nextProviders[ProviderId.ANTIGRAVITY] = agyDeferred.await()

        val anyLiveConfigured = nextProviders.values.any { it.status != ProviderStatus.NOT_CONFIGURED }
        val finalSnapshot = if (!anyLiveConfigured && previous.isDemoData) {
            // Keep demo snapshot intact until the user connects at least one service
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
        previous: ProviderQuota,
        directFetch: suspend () -> ProviderQuota,
        hasDirectCredentials: Boolean
    ): ProviderQuota {
        if (hasDirectCredentials) {
            val direct = directFetch()
            if (direct.status == ProviderStatus.OK) {
                return direct
            }
            return preserveStaleOrError(provider, previous, direct.errorMessage, true, direct.status)
        }

        return ProviderQuota(
            provider = provider,
            status = ProviderStatus.NOT_CONFIGURED,
            errorMessage = "연동 탭에서 ${provider.displayName} 계정을 연결해 주세요"
        )
    }

    private suspend fun resolveAntigravity(previous: ProviderQuota): ProviderQuota {
        val now = System.currentTimeMillis()
        val projectedPrev = previous.withAutoResetApplied(now)

        // 1) Direct fetch via official antigravity.google.com/remote web session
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

        // 2) Keep manual entry if user recorded it
        if (projectedPrev.sourceUsed == "manual" && projectedPrev.windows.isNotEmpty()) {
            return projectedPrev.copy(status = ProviderStatus.OK)
        }

        return ProviderQuota(
            provider = ProviderId.ANTIGRAVITY,
            status = ProviderStatus.NOT_CONFIGURED,
            errorMessage = "연동 탭에서 Antigravity 계정을 연결해 주세요"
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
