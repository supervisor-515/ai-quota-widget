package com.quotapulse.app.notification

import com.quotapulse.app.data.model.AlertWindowState
import com.quotapulse.app.data.model.AppSettings
import com.quotapulse.app.data.model.ProviderId
import com.quotapulse.app.data.model.ProviderStatus
import com.quotapulse.app.data.model.QuotaSnapshot
import com.quotapulse.app.data.model.WindowKind

enum class AlertType {
    RESET_COMPLETED,
    THRESHOLD_REACHED
}

data class QuotaAlertEvent(
    val key: String,
    val provider: ProviderId,
    val windowLabel: String,
    val type: AlertType,
    val usedPercent: Double,
    val kind: WindowKind = WindowKind.OTHER,
    val group: String? = null,
    val resetsAtEpochMs: Long? = null
)

data class AlertEvaluationResult(
    val events: List<QuotaAlertEvent>,
    val updatedStates: Map<String, AlertWindowState>
)

/**
 * Pure edge-triggered alert evaluator:
 * - Fires RESET_COMPLETED once when usage drops from >=20% down to <=5% (or resetsAt advances while dropping >=15%).
 * - Fires THRESHOLD_REACHED once when usage crosses >= thresholdUsedPercent, and re-arms once usage drops below (threshold - 5%).
 */
object AlertEvaluator {

    fun evaluate(
        snapshot: QuotaSnapshot,
        previousStates: Map<String, AlertWindowState>,
        settings: AppSettings
    ): AlertEvaluationResult {
        if (snapshot.isDemoData) {
            return AlertEvaluationResult(emptyList(), previousStates)
        }

        val nextStates = previousStates.toMutableMap()
        val events = mutableListOf<QuotaAlertEvent>()
        val threshold = settings.thresholdUsedPercent.coerceIn(50, 99).toDouble()

        for ((providerId, quota) in snapshot.providers) {
            if (quota.status != ProviderStatus.OK) continue
            for (window in quota.windows) {
                if (window.kind != WindowKind.FIVE_HOUR && window.kind != WindowKind.WEEKLY) continue
                val stateKey = "${providerId.name}:${window.id}"
                val prev = previousStates[stateKey]
                val currentUsed = window.clampedUsedPercent

                if (prev == null) {
                    // Establish baseline without spamming notifications on very first sync
                    nextStates[stateKey] = AlertWindowState(
                        lastUsedPercent = currentUsed,
                        thresholdFired = currentUsed >= threshold,
                        lastResetsAtEpochMs = window.resetsAtEpochMs
                    )
                    continue
                }

                var thresholdFired = prev.thresholdFired

                // 1) Detect quota reset completion
                val droppedToFresh = prev.lastUsedPercent >= 20.0 && currentUsed <= 5.0
                val resetTimestampAdvanced = prev.lastResetsAtEpochMs != null &&
                    window.resetsAtEpochMs != null &&
                    window.resetsAtEpochMs > prev.lastResetsAtEpochMs + 60_000L &&
                    (prev.lastUsedPercent - currentUsed) >= 15.0

                if (droppedToFresh || resetTimestampAdvanced) {
                    thresholdFired = false
                    if (settings.notifyOnReset) {
                        val fullLabel = if (window.group != null && !window.label.contains(window.group, ignoreCase = true)) {
                            "${window.group} ${window.label}"
                        } else {
                            window.label
                        }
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

                // 2) Detect threshold crossing (edge-triggered with hysteresis)
                if (currentUsed >= threshold && !thresholdFired) {
                    thresholdFired = true
                    if (settings.notifyOnThreshold) {
                        val fullLabel = if (window.group != null && !window.label.contains(window.group, ignoreCase = true)) {
                            "${window.group} ${window.label}"
                        } else {
                            window.label
                        }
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
                    // Re-arm when usage drops safely below threshold
                    thresholdFired = false
                }

                nextStates[stateKey] = AlertWindowState(
                    lastUsedPercent = currentUsed,
                    thresholdFired = thresholdFired,
                    lastResetsAtEpochMs = window.resetsAtEpochMs
                )
            }
        }

        return AlertEvaluationResult(events = events, updatedStates = nextStates)
    }
}
