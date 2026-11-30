package com.quotapulse.app.worker

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.quotapulse.app.QuotaPulseApp
import com.quotapulse.app.data.model.AppSettings
import com.quotapulse.app.data.model.ProviderStatus
import com.quotapulse.app.data.model.QuotaSnapshot
import com.quotapulse.app.data.model.WindowKind
import com.quotapulse.app.widget.WidgetUpdater
import java.util.concurrent.TimeUnit

/**
 * Exact-time reset check worker:
 * Scheduled to fire ~15 seconds after a window's `resetsAtEpochMs` so users receive
 * "한도 리셋 완료" right when the quota resets instead of waiting for the next 15~60 min poll.
 */
class ResetAlarmWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext as QuotaPulseApp
        return try {
            val latest = try {
                app.repository.refreshAll()
            } catch (_: Exception) {
                app.store.loadSnapshot()
            }
            // If offline or PC bridge is sleeping, still project auto-reset on STALE entries and notify
            app.repository.notificationManager.evaluateAndNotify(
                snapshot = latest,
                settings = app.store.loadSettings(),
                includeProjectedStale = true
            )
            WidgetUpdater.updateAllWidgets(applicationContext)
            Result.success()
        } catch (_: Exception) {
            Result.success()
        }
    }

    companion object {
        private const val WORK_PREFIX = "quotapulse_reset_alarm_"
        private const val POST_RESET_BUFFER_MS = 15_000L
        private const val MAX_SCHEDULE_HORIZON_MS = 8L * 86400_000L

        fun scheduleForSnapshot(
            context: Context,
            snapshot: QuotaSnapshot,
            settings: AppSettings,
            nowMs: Long = System.currentTimeMillis()
        ) {
            if (snapshot.isDemoData) return
            val wm = WorkManager.getInstance(context.applicationContext)

            for ((providerId, quota) in snapshot.providers) {
                val eligibleStatus = quota.status == ProviderStatus.OK || quota.status == ProviderStatus.STALE
                val providerEnabled = providerId in settings.notifyProviders

                for (window in quota.windows) {
                    if (window.kind != WindowKind.FIVE_HOUR && window.kind != WindowKind.WEEKLY) continue
                    val workName = "$WORK_PREFIX${providerId.name}_${window.id}"
                    val windowEnabled = when (window.kind) {
                        WindowKind.FIVE_HOUR -> settings.notifyFiveHour
                        WindowKind.WEEKLY -> settings.notifyWeekly
                        WindowKind.OTHER -> false
                    }
                    val resetsAt = window.resetsAtEpochMs
                    val delayMs = if (resetsAt != null) (resetsAt - nowMs) + POST_RESET_BUFFER_MS else -1L

                    val shouldSchedule = settings.notifyOnReset &&
                        eligibleStatus &&
                        providerEnabled &&
                        windowEnabled &&
                        window.clampedUsedPercent >= 15.0 &&
                        delayMs in 5_000L..MAX_SCHEDULE_HORIZON_MS

                    if (shouldSchedule) {
                        val req = OneTimeWorkRequestBuilder<ResetAlarmWorker>()
                            .setInitialDelay(delayMs, TimeUnit.MILLISECONDS)
                            .build()
                        wm.enqueueUniqueWork(workName, ExistingWorkPolicy.REPLACE, req)
                    } else {
                        wm.cancelUniqueWork(workName)
                    }
                }
            }
        }
    }
}
