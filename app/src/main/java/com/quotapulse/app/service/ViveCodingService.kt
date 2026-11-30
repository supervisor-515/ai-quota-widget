package com.quotapulse.app.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.service.quicksettings.TileService
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.quotapulse.app.MainActivity
import com.quotapulse.app.QuotaPulseApp
import com.quotapulse.app.R
import com.quotapulse.app.data.model.DisplayMetricMode
import com.quotapulse.app.data.model.ProviderId
import com.quotapulse.app.data.model.QuotaSnapshot
import com.quotapulse.app.data.model.TimeFormatter
import com.quotapulse.app.data.model.WindowKind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Foreground service for "Vive 코딩" mode:
 * - Shows a silent ongoing notification with live GPT / Claude / Gemini quota summary and remaining time.
 * - Refreshes all quotas every 60 seconds for 2 hours, then automatically stops to protect battery.
 */
class ViveCodingService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var loopJob: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopViveMode()
                return START_NOT_STICKY
            }
            ACTION_REFRESH_NOW -> {
                if (isRunningNow()) {
                    serviceScope.launch {
                        runSingleRefresh()
                    }
                    return START_STICKY
                }
            }
        }

        ensureChannel()
        val endAt = System.currentTimeMillis() + DURATION_MS
        _endsAtEpochMs.value = endAt
        persistEndsAt(this, endAt)

        val app = application as QuotaPulseApp
        val initialNotif = buildNotification(app.store.loadSnapshot(), app.store.loadSettings().displayMetricMode, endAt)
        val fgType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        } else {
            0
        }
        ServiceCompat.startForeground(this, NOTIFICATION_ID, initialNotif, fgType)
        notifyTileChanged(this)

        startPollingLoop(endAt)
        return START_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        stopViveMode()
    }

    override fun onDestroy() {
        loopJob?.cancel()
        serviceScope.cancel()
        _endsAtEpochMs.value = 0L
        persistEndsAt(this, 0L)
        notifyTileChanged(this)
        super.onDestroy()
    }

    private fun startPollingLoop(endAtEpochMs: Long) {
        loopJob?.cancel()
        loopJob = serviceScope.launch {
            while (isActive) {
                val now = System.currentTimeMillis()
                if (now >= endAtEpochMs) {
                    stopViveMode()
                    break
                }
                runSingleRefresh()
                notifyTileChanged(this@ViveCodingService)

                val remaining = endAtEpochMs - System.currentTimeMillis()
                if (remaining <= 0L) {
                    stopViveMode()
                    break
                }
                delay(minOf(POLL_INTERVAL_MS, remaining))
            }
        }
    }

    private suspend fun runSingleRefresh() {
        val app = application as QuotaPulseApp
        val snapshot = try {
            app.repository.refreshAll()
        } catch (_: Exception) {
            app.store.loadSnapshot()
        }
        val endAt = _endsAtEpochMs.value
        if (endAt > System.currentTimeMillis()) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val mode = app.store.loadSettings().displayMetricMode
            nm.notify(NOTIFICATION_ID, buildNotification(snapshot, mode, endAt))
        }
    }

    private fun stopViveMode() {
        loopJob?.cancel()
        _endsAtEpochMs.value = 0L
        persistEndsAt(this, 0L)
        notifyTileChanged(this)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun ensureChannel() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notif_channel_vive_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.notif_channel_vive_desc)
            setShowBadge(false)
        }
        nm.createNotificationChannel(channel)
    }

    private fun buildNotification(
        snapshot: QuotaSnapshot,
        mode: DisplayMetricMode,
        endAtEpochMs: Long
    ): Notification {
        val now = System.currentTimeMillis()

        val gpt5 = snapshot[ProviderId.CODEX].withAutoResetApplied(now)
            .windowFor(WindowKind.FIVE_HOUR)?.displayPercent(mode)?.roundToInt()?.let { "${it}%" } ?: "--"
        val claude5 = snapshot[ProviderId.CLAUDE].withAutoResetApplied(now)
            .windowFor(WindowKind.FIVE_HOUR)?.displayPercent(mode)?.roundToInt()?.let { "${it}%" } ?: "--"
        val gem5 = snapshot[ProviderId.ANTIGRAVITY].withAutoResetApplied(now)
            .windowFor(WindowKind.FIVE_HOUR, "Gemini")?.displayPercent(mode)?.roundToInt()?.let { "${it}%" } ?: "--"

        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPi = PendingIntent.getActivity(
            this,
            6001,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, ViveCodingService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPi = PendingIntent.getService(
            this,
            6002,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val refreshIntent = Intent(this, ViveCodingService::class.java).apply {
            action = ACTION_REFRESH_NOW
        }
        val refreshPi = PendingIntent.getService(
            this,
            6003,
            refreshIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val standbyPi = PendingIntent.getActivity(
            this,
            6004,
            com.quotapulse.app.ui.standby.ViveStandbyActivity.createIntent(this),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_tile_vive)
            .setContentTitle(getString(R.string.notif_vive_title, TimeFormatter.formatViveClock(endAtEpochMs - now)))
            .setContentText(getString(R.string.notif_vive_body, gpt5.trimEnd('%'), claude5.trimEnd('%'), gem5.trimEnd('%')))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setContentIntent(openPi)
            .addAction(0, getString(R.string.notif_vive_action_standby), standbyPi)
            .addAction(0, getString(R.string.notif_vive_action_refresh), refreshPi)
            .addAction(0, getString(R.string.notif_vive_action_stop), stopPi)
            .build()
    }

    companion object {
        const val CHANNEL_ID = "quotapulse_vive_coding"
        const val NOTIFICATION_ID = 77101
        const val ACTION_START = "com.quotapulse.app.VIVE_START"
        const val ACTION_STOP = "com.quotapulse.app.VIVE_STOP"
        const val ACTION_REFRESH_NOW = "com.quotapulse.app.VIVE_REFRESH"

        const val DURATION_MS = 2L * 60L * 60L * 1000L // 2 hours
        const val POLL_INTERVAL_MS = 60_000L // 1 minute

        private const val PREF_NAME = "quotapulse_vive_state"
        private const val KEY_ENDS_AT = "vive_ends_at_ms"

        private val _endsAtEpochMs = MutableStateFlow(0L)
        val endsAtEpochMs: StateFlow<Long> = _endsAtEpochMs.asStateFlow()

        fun isRunningNow(): Boolean = _endsAtEpochMs.value > System.currentTimeMillis()

        fun start(context: Context) {
            val intent = Intent(context.applicationContext, ViveCodingService::class.java).apply {
                action = ACTION_START
            }
            ContextCompat.startForegroundService(context.applicationContext, intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context.applicationContext, ViveCodingService::class.java).apply {
                action = ACTION_STOP
            }
            context.applicationContext.startService(intent)
        }

        fun toggle(context: Context) {
            if (isRunningNow()) stop(context) else start(context)
        }

        fun formatRemainingMinutes(totalMinutes: Long): String {
            val h = totalMinutes / 60L
            val m = totalMinutes % 60L
            return when {
                h > 0L && m > 0L -> "${h}시간 ${m}분"
                h > 0L -> "${h}시간"
                else -> "${m}분"
            }
        }

        private fun persistEndsAt(context: Context, value: Long) {
            context.applicationContext
                .getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
                .edit()
                .putLong(KEY_ENDS_AT, value)
                .apply()
        }

        fun notifyTileChanged(context: Context) {
            try {
                TileService.requestListeningState(
                    context.applicationContext,
                    ComponentName(context.applicationContext, ViveCodingTileService::class.java)
                )
            } catch (_: Exception) {
            }
        }
    }
}
