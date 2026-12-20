package com.quotapulse.app.data.network

import android.app.Activity
import android.content.Context
import com.quotapulse.app.data.model.ProviderId
import com.quotapulse.app.data.model.ProviderQuota
import com.quotapulse.app.data.model.ProviderStatus
import com.quotapulse.app.data.model.QuotaSnapshot
import com.quotapulse.app.data.storage.QuotaStore
import com.quotapulse.app.data.storage.SecurePrefs
import com.quotapulse.app.notification.QuotaNotificationManager
import com.quotapulse.app.widget.WidgetUpdater
import com.quotapulse.app.worker.ResetAlarmWorker
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

data class RefreshStatus(
    val running: Boolean = false,
    val finishedAtMs: Long = 0L,
    val ok: Boolean = true
)

/** Phone-only quota repository (no PC bridge): Codex OAuth/web, Claude web/OAuth, Antigravity web. */
class QuotaRepository(
    private val context: Context,
    val store: QuotaStore,
    private val foregroundActivityProvider: () -> Activity? = { null }
) {
    private val okHttpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(12, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private val codexDirectFetcher = CodexDirectFetcher(okHttpClient, store.secure)
    private val claudeDirectFetcher = ClaudeDirectFetcher(okHttpClient, store.secure)
    private val agyWebScraper = AntigravityWebScraper(context.applicationContext, foregroundActivityProvider)
    val notificationManager = QuotaNotificationManager(context, store)

    /** Global refresh state so every surface (app, standby, notification) can show feedback. */
    private val _refreshStatus = MutableStateFlow(RefreshStatus())
    val refreshStatus: StateFlow<RefreshStatus> = _refreshStatus.asStateFlow()

    private val refreshLock = Mutex()
    private var inFlightRefresh: CompletableDeferred<QuotaSnapshot>? = null

    @Volatile
    private var lastAgyWebScrapeEpochMs: Long = 0L

    /**
     * Single-flight refresh across WorkManager, widgets, Vibe service and the dashboard.
     * [minAgyWebIntervalMs] throttles offscreen WebView scraping during high-frequency Vibe polling.
     */
    suspend fun refreshAll(minAgyWebIntervalMs: Long = 0L): QuotaSnapshot {
        val existing: CompletableDeferred<QuotaSnapshot>?
        val owned: CompletableDeferred<QuotaSnapshot>?

        refreshLock.withLock {
            val current = inFlightRefresh
            if (current != null && !current.isCompleted) {
                existing = current
                owned = null
            } else {
                val created = CompletableDeferred<QuotaSnapshot>()
                inFlightRefresh = created
                existing = null
                owned = created
            }
        }

        if (existing != null) return existing.await()

        val deferred = owned!!
        val startedAt = System.currentTimeMillis()
        _refreshStatus.value = _refreshStatus.value.copy(running = true)
        var ok = false
        return try {
            val result = performRefreshAll(minAgyWebIntervalMs)
            ok = result.providers.values.none { it.status == ProviderStatus.ERROR || it.status == ProviderStatus.STALE }
            deferred.complete(result)
            result
        } catch (t: Throwable) {
            deferred.completeExceptionally(t)
            throw t
        } finally {
            // Keep the spinner up long enough to be seen even when the fetch is instant.
            val elapsed = System.currentTimeMillis() - startedAt
            if (elapsed < MIN_VISIBLE_REFRESH_MS) delay(MIN_VISIBLE_REFRESH_MS - elapsed)
            _refreshStatus.value = RefreshStatus(running = false, finishedAtMs = System.currentTimeMillis(), ok = ok)
            refreshLock.withLock {
                if (inFlightRefresh === deferred) inFlightRefresh = null
            }
        }
    }

    private suspend fun performRefreshAll(minAgyWebIntervalMs: Long): QuotaSnapshot = withContext(Dispatchers.IO) {
        val settings = store.loadSettings()
        val previous = store.loadSnapshot()
        val now = System.currentTimeMillis()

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
            resolveAntigravity(previous = previous[ProviderId.ANTIGRAVITY], minWebIntervalMs = minAgyWebIntervalMs)
        }

        val nextProviders = mapOf(
            ProviderId.CODEX to codexDeferred.await(),
            ProviderId.CLAUDE to claudeDeferred.await(),
            ProviderId.ANTIGRAVITY to agyDeferred.await()
        )

        val anyLiveConfigured = nextProviders.values.any { it.status != ProviderStatus.NOT_CONFIGURED }
        val finalSnapshot = if (!anyLiveConfigured && previous.isDemoData) {
            // Keep demo snapshot intact until the user connects at least one service
            previous
        } else {
            QuotaSnapshot(providers = nextProviders, lastSyncedEpochMs = now, isDemoData = false)
        }

        store.saveSnapshot(finalSnapshot)
        store.recordSnapshotHistory(finalSnapshot, now)
        notificationManager.evaluateAndNotify(finalSnapshot, settings)
        ResetAlarmWorker.scheduleForSnapshot(context, finalSnapshot, settings, now)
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
            if (direct.status == ProviderStatus.OK) return direct
            return preserveStaleOrError(provider, previous, direct.errorMessage, true, direct.status)
        }
        return ProviderQuota(
            provider = provider,
            status = ProviderStatus.NOT_CONFIGURED,
            errorMessage = "NOT CONNECTED"
        )
    }

    private suspend fun resolveAntigravity(previous: ProviderQuota, minWebIntervalMs: Long): ProviderQuota {
        val now = System.currentTimeMillis()
        val projectedPrev = previous.withAutoResetApplied(now)

        // Direct fetch via the official antigravity.google.com/remote web session.
        // Gated by KEY_AGY_WEB_CONNECTED so disconnecting AGY stops background scraping cleanly.
        if (store.secure.hasSecret(SecurePrefs.KEY_AGY_WEB_CONNECTED)) {
            if (minWebIntervalMs > 0L &&
                projectedPrev.status == ProviderStatus.OK &&
                projectedPrev.sourceUsed == "agy-web" &&
                projectedPrev.windows.isNotEmpty() &&
                (now - lastAgyWebScrapeEpochMs) < minWebIntervalMs
            ) {
                // Reuse the fresh AGY snapshot between high-frequency Vibe ticks.
                return projectedPrev
            }
            lastAgyWebScrapeEpochMs = now
            val scraped = agyWebScraper.fetch()
            if (scraped.status == ProviderStatus.OK) return scraped
            return preserveStaleOrError(ProviderId.ANTIGRAVITY, projectedPrev, scraped.errorMessage, true, scraped.status)
        }

        return ProviderQuota(
            provider = ProviderId.ANTIGRAVITY,
            status = ProviderStatus.NOT_CONFIGURED,
            errorMessage = "NOT CONNECTED"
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
            return projected.copy(status = ProviderStatus.STALE, errorMessage = errorMessage)
        }
        return ProviderQuota(
            provider = provider,
            status = if (configured) explicitStatus else ProviderStatus.NOT_CONFIGURED,
            errorMessage = errorMessage
        )
    }

    /** Saves an Antigravity quota scraped by the in-app web login screen. */
    fun saveManualAntigravityQuota(quota: ProviderQuota) {
        val now = System.currentTimeMillis()
        val prev = store.loadSnapshot()
        val updatedProviders = prev.providers.toMutableMap()
        updatedProviders[ProviderId.ANTIGRAVITY] = quota
        val next = prev.copy(providers = updatedProviders, lastSyncedEpochMs = now, isDemoData = false)
        val settings = store.loadSettings()
        store.saveSnapshot(next)
        store.recordSnapshotHistory(next, now)
        notificationManager.evaluateAndNotify(next, settings)
        ResetAlarmWorker.scheduleForSnapshot(context, next, settings, now)
        WidgetUpdater.updateAllWidgets(context)
    }

    companion object {
        const val MIN_VISIBLE_REFRESH_MS = 700L
    }

    /** Resets a single provider back to NOT_CONFIGURED immediately after the user disconnects it. */
    fun clearProviderState(providerId: ProviderId) {
        val prev = store.loadSnapshot()
        val updatedProviders = prev.providers.toMutableMap()
        updatedProviders[providerId] = ProviderQuota(
            provider = providerId,
            status = ProviderStatus.NOT_CONFIGURED,
            errorMessage = "NOT CONNECTED"
        )
        val next = prev.copy(providers = updatedProviders)
        store.saveSnapshot(next)
        store.clearHistoryForProvider(providerId)

        val alertPrefix = "${providerId.name}:"
        store.saveAlertStates(store.loadAlertStates().filterKeys { !it.startsWith(alertPrefix) })

        ResetAlarmWorker.scheduleForSnapshot(context, next, store.loadSettings())
        WidgetUpdater.updateAllWidgets(context)
    }
}
