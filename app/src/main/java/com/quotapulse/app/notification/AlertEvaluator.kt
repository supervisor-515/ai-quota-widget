package com.quotapulse.app.notification

import com.quotapulse.app.data.model.AlertWindowState
import com.quotapulse.app.data.model.AppSettings
import com.quotapulse.app.data.model.ProviderId
import com.quotapulse.app.data.model.ProviderStatus
import com.quotapulse.app.data.model.QuotaAnalytics
import com.quotapulse.app.data.model.QuotaHistoryPoint
import com.quotapulse.app.data.model.QuotaSnapshot
import com.quotapulse.app.data.model.WindowKind
import java.util.Calendar

enum class AlertType {
    RESET_COMPLETED,
    THRESHOLD_REACHED,
    CRITICAL_THRESHOLD_REACHED,
    /** Usage-time forecast: at the current pace the window runs out within settings.etaAlertMinutes of use. */
    ETA_DEPLETION
}

data class QuotaAlertEvent(
    val key: String,
    val provider: ProviderId,
    val windowLabel: String,
    val type: AlertType,
    val usedPercent: Double,
    val kind: WindowKind = WindowKind.OTHER,
    val group: String? = null,
    val resetsAtEpochMs: Long? = null,
    val etaMs: Long? = null
)

data class AlertEvaluationResult(
    val events: List<QuotaAlertEvent>,
    val updatedStates: Map<String, AlertWindowState>
)

/**
 * Pure edge-triggered alert evaluator:
 * - Fires RESET_COMPLETED once when usage drops from >=20% down to <=5% (or resetsAt advances while dropping >=15%).
 * - Fires THRESHOLD_REACHED once when usage crosses >= thresholdUsedPercent, re-arming below (threshold - 5%).
 * - Fires CRITICAL_THRESHOLD_REACHED once when usage crosses >= criticalThresholdUsedPercent, re-arming below (critical - 5%).
 * - Fires ETA_DEPLETION once per cycle when the usage-time forecast drops to etaAlertMinutes or less.
 * - Respects per-provider toggles, 5h/7d window toggles, and quiet hours schedule.
 */
object AlertEvaluator {

    fun evaluate(
        snapshot: QuotaSnapshot,
        previousStates: Map<String, AlertWindowState>,
        settings: AppSettings,
        currentHour: Int = Calendar.getInstance().get(Calendar.HOUR_OF_DAY),
        includeProjectedStale: Boolean = false,
        nowEpochMs: Long = System.currentTimeMillis(),
        history: Map<String, List<QuotaHistoryPoint>> = emptyMap()
    ): AlertEvaluationResult {
        if (snapshot.isDemoData) {
            return AlertEvaluationResult(emptyList(), previousStates)
        }

        val inQuietHours = settings.quietHoursEnabled &&
            QuotaAnalytics.isWithinQuietHours(currentHour, settings.quietStartHour, settings.quietEndHour)

        val nextStates = previousStates.toMutableMap()
        val events = mutableListOf<QuotaAlertEvent>()
        val threshold = settings.thresholdUsedPercent.coerceIn(50, 95).toDouble()
        val critical = settings.criticalThresholdUsedPercent
            .coerceIn((threshold.toInt() + 5).coerceAtMost(99), 99)
            .toDouble()

        for ((providerId, rawQuota) in snapshot.providers) {
            val isEligibleStatus = rawQuota.status == ProviderStatus.OK ||
                (includeProjectedStale && rawQuota.status == ProviderStatus.STALE)
            if (!isEligibleStatus) continue

            val quota = if (includeProjectedStale) rawQuota.withAutoResetApplied(nowEpochMs) else rawQuota
            val providerEnabled = providerId in settings.notifyProviders

            for (window in quota.windows) {
                if (window.kind != WindowKind.FIVE_HOUR && window.kind != WindowKind.WEEKLY) continue
                val windowEnabled = when (window.kind) {
                    WindowKind.FIVE_HOUR -> settings.notifyFiveHour
                    WindowKind.WEEKLY -> settings.notifyWeekly
                    WindowKind.OTHER -> false
                }
                val stateKey = "${providerId.name}:${window.id}"
                val prev = previousStates[stateKey]
                val currentUsed = window.clampedUsedPercent

                if (prev == null) {
                    // Establish baseline without spamming notifications on very first sync
                    nextStates[stateKey] = AlertWindowState(
                        lastUsedPercent = currentUsed,
                        thresholdFired = currentUsed >= threshold,
                        criticalFired = currentUsed >= critical,
                        lastResetsAtEpochMs = window.resetsAtEpochMs,
                        etaFired = false
                    )
                    continue
                }

                var thresholdFired = prev.thresholdFired
                var criticalFired = prev.criticalFired
                var etaFired = prev.etaFired
                val canEmit = providerEnabled && windowEnabled && !inQuietHours

                val fullLabel = if (window.group != null && !window.label.contains(window.group, ignoreCase = true)) {
                    "${window.group} ${window.label}"
                } else {
                    window.label
                }

                // 1) Detect quota reset completion
                val droppedToFresh = prev.lastUsedPercent >= 20.0 && currentUsed <= 5.0
                val resetTimestampAdvanced = prev.lastResetsAtEpochMs != null &&
                    window.resetsAtEpochMs != null &&
                    window.resetsAtEpochMs > prev.lastResetsAtEpochMs + 60_000L &&
                    (prev.lastUsedPercent - currentUsed) >= 15.0

                if (droppedToFresh || resetTimestampAdvanced) {
                    thresholdFired = false
                    criticalFired = false
                    etaFired = false
                    if (canEmit && settings.notifyOnReset) {
                        events.add(
                            QuotaAlertEvent(
                                key = "$stateKey:reset",
                                provider = providerId,
                                windowLabel = fullLabel,
                                type = AlertType.RESET_COMPLETED,
                                usedPercent = currentUsed,
                                kind = window.kind,
                                group = window.group,
                                resetsAtEpochMs = window.resetsAtEpochMs
                            )
                        )
                    }
                }

                // 2) Detect critical threshold crossing (2nd urgent tier)
                val firedCriticalThisStep = if (settings.notifyOnCritical && currentUsed >= critical && !criticalFired) {
                    criticalFired = true
                    thresholdFired = true // avoid double-firing both warning & critical at the exact same sync
                    if (canEmit) {
                        events.add(
                            QuotaAlertEvent(
                                key = "$stateKey:critical",
                                provider = providerId,
                                windowLabel = fullLabel,
                                type = AlertType.CRITICAL_THRESHOLD_REACHED,
                                usedPercent = currentUsed,
                                kind = window.kind,
                                group = window.group,
                                resetsAtEpochMs = window.resetsAtEpochMs
                            )
                        )
                    }
                    true
                } else {
                    if (currentUsed <= (critical - 5.0)) {
                        criticalFired = false
                    }
                    false
                }

                // 3) Detect warning threshold crossing (1st tier)
                if (!firedCriticalThisStep && currentUsed >= threshold && !thresholdFired) {
                    thresholdFired = true
                    if (canEmit && settings.notifyOnThreshold) {
                        events.add(
                            QuotaAlertEvent(
                                key = "$stateKey:threshold",
                                provider = providerId,
                                windowLabel = fullLabel,
                                type = AlertType.THRESHOLD_REACHED,
                                usedPercent = currentUsed,
                                kind = window.kind,
                                group = window.group,
                                resetsAtEpochMs = window.resetsAtEpochMs
                            )
                        )
                    }
                } else if (currentUsed <= (threshold - 5.0)) {
                    thresholdFired = false
                }

                // 4) Usage-time forecast: fire once per cycle when the window would run out within N minutes of use
                val eta = QuotaAnalytics.windowUsageEtaMs(
                    window, history[QuotaAnalytics.historyKey(providerId, window.id)].orEmpty(), nowEpochMs
                )
                val etaLimitMs = settings.etaAlertMinutes.coerceIn(10, 180) * 60_000L
                if (eta != null && eta <= etaLimitMs && !etaFired && currentUsed < 99.5) {
                    etaFired = true
                    if (canEmit && settings.notifyOnEta) {
                        events.add(
                            QuotaAlertEvent(
                                key = "$stateKey:eta",
                                provider = providerId,
                                windowLabel = fullLabel,
                                type = AlertType.ETA_DEPLETION,
                                usedPercent = currentUsed,
                                kind = window.kind,
                                group = window.group,
                                resetsAtEpochMs = window.resetsAtEpochMs,
                                etaMs = eta
                            )
                        )
                    }
                } else if (eta == null || eta > etaLimitMs * 2) {
                    etaFired = false
                }

                nextStates[stateKey] = AlertWindowState(
                    lastUsedPercent = currentUsed,
                    thresholdFired = thresholdFired,
                    criticalFired = criticalFired,
                    lastResetsAtEpochMs = window.resetsAtEpochMs,
                    etaFired = etaFired
                )
            }
        }

        return AlertEvaluationResult(events = events, updatedStates = nextStates)
    }
}
