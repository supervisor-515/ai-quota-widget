package com.quotapulse.app.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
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
 * Foreground service for "Vibe 코딩" mode:
 * - Shows a silent ongoing notification with live GPT / Claude / Gemini 5h & 7d quota summary.
 * - Refreshes quotas on the configured interval (default 1m) for the configured duration (default 2h).
 * - Automatically pauses network polling while screen is off (when enabled) and refreshes on screen-on.
 * - Throttles offscreen Antigravity WebView scraping to once every 3 minutes to protect battery/memory.
 * - Properly restores remaining end timestamp across OS START_STICKY restarts.
 */
class ViveCodingService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var loopJob: Job? = null
    private var screenReceiverRegistered = false

    private val screenOnReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == Intent.ACTION_SCREEN_ON && isRunningNow()) {
                serviceScope.launch {
                    runSingleRefresh(forceAgyWeb = false)
                }
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        registerScreenReceiver()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val app = application as QuotaPulseApp
        val settings = app.store.loadSettings()
        val now = System.currentTimeMillis()

        when (intent?.action) {
            ACTION_STOP -> {
                stopVibeMode()
                return START_NOT_STICKY
            }
            ACTION_REFRESH_NOW -> {
                val activeEnd = resolveActiveEndAt(now)
                if (activeEnd > now) {
                    ensureForegroundStarted(app, activeEnd)
                    serviceScope.launch {
                        runSingleRefresh(forceAgyWeb = true)
                    }
                    return START_STICKY
                } else {
                    stopVibeMode()
                    return START_NOT_STICKY
                }
            }
            ACTION_EXTEND -> {
                val baseEnd = max(now, resolveActiveEndAt(now))
                val maxAllowedEnd = now + MAX_REMAINING_MS
                val extendedEnd = minOf(baseEnd + EXTEND_STEP_MS, maxAllowedEnd)
                _endsAtEpochMs.value = extendedEnd
                persistEndsAt(this, extendedEnd)
                ensureForegroundStarted(app, extendedEnd)
                notifyTileChanged(this)
                startPollingLoop(extendedEnd)
                return START_STICKY
            }
            null -> {
                // OS START_STICKY restart: restore persisted end time instead of resetting a fresh session!
                val persistedEnd = loadPersistedEndsAt(this)
                if (persistedEnd <= now) {
                    stopVibeMode()
                    return START_NOT_STICKY
                }
                _endsAtEpochMs.value = persistedEnd
                ensureForegroundStarted(app, persistedEnd)
                notifyTileChanged(this)
                startPollingLoop(persistedEnd)
                return START_STICKY
            }
        }

        // ACTION_START
        val durationMs = settings.vibeDurationMinutes.coerceIn(15, 240) * 60_000L
        val endAt = now + durationMs
        _endsAtEpochMs.value = endAt
        persistEndsAt(this, endAt)

        ensureForegroundStarted(app, endAt)
        notifyTileChanged(this)
        startPollingLoop(endAt)
        return START_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        stopVibeMode()
    }

    override fun onDestroy() {
        unregisterScreenReceiver()
        loopJob?.cancel()
        serviceScope.cancel()
        _endsAtEpochMs.value = 0L
        persistEndsAt(this, 0L)
        notifyTileChanged(this)
        super.onDestroy()
    }

    private fun resolveActiveEndAt(now: Long): Long {
        val mem = _endsAtEpochMs.value
        if (mem > now) return mem
        val disk = loadPersistedEndsAt(this)
        if (disk > now) {
            _endsAtEpochMs.value = disk
            return disk
        }
        return 0L
    }

    private fun ensureForegroundStarted(app: QuotaPulseApp, endAt: Long) {
        ensureChannel()
        val settings = app.store.loadSettings()
        val initialNotif = buildNotification(
            snapshot = app.store.loadSnapshot(),
            mode = settings.displayMetricMode,
            endAtEpochMs = endAt,
            intervalMinutes = settings.vibeIntervalMinutes.coerceIn(1, 10),
            pausedForScreenOff = false
        )
        val fgType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        } else {
            0
        }
        ServiceCompat.startForeground(this, NOTIFICATION_ID, initialNotif, fgType)
    }

    private fun startPollingLoop(endAtEpochMs: Long) {
        loopJob?.cancel()
        loopJob = serviceScope.launch {
            while (isActive) {
                val now = System.currentTimeMillis()
                if (now >= endAtEpochMs) {
                    stopVibeMode()
                    break
                }

                val app = application as QuotaPulseApp
                val settings = app.store.loadSettings()
                val intervalMs = settings.vibeIntervalMinutes.coerceIn(1, 10) * 60_000L
                val isScreenOn = isScreenInteractive()

                if (settings.vibePauseWhenScreenOff && !isScreenOn) {
                    // Skip network fetch while screen is off to save battery & rate-limit budget
                    updateOngoingNotification(
                        snapshot = app.store.loadSnapshot(),
                        mode = settings.displayMetricMode,
                        endAt = endAtEpochMs,
                        intervalMinutes = settings.vibeIntervalMinutes.coerceIn(1, 10),
                        pausedForScreenOff = true
                    )
                } else {
                    runSingleRefresh(forceAgyWeb = false)
                }
                notifyTileChanged(this@ViveCodingService)

                val remaining = endAtEpochMs - System.currentTimeMillis()
                if (remaining <= 0L) {
                    stopVibeMode()
                    break
                }
                delay(minOf(intervalMs, remaining))
            }
        }
    }

    private suspend fun runSingleRefresh(forceAgyWeb: Boolean) {
        val app = application as QuotaPulseApp
        val agyThrottle = if (forceAgyWeb) 0L else AGY_WEB_THROTTLE_MS
        val snapshot = try {
            app.repository.refreshAll(minAgyWebIntervalMs = agyThrottle)
        } catch (_: Exception) {
            app.store.loadSnapshot()
        }
        val endAt = _endsAtEpochMs.value
        if (endAt > System.currentTimeMillis()) {
            val settings = app.store.loadSettings()
            updateOngoingNotification(
                snapshot = snapshot,
                mode = settings.displayMetricMode,
                endAt = endAt,
                intervalMinutes = settings.vibeIntervalMinutes.coerceIn(1, 10),
                pausedForScreenOff = false
            )
        }
    }

    private fun updateOngoingNotification(
        snapshot: QuotaSnapshot,
        mode: DisplayMetricMode,
        endAt: Long,
        intervalMinutes: Int,
        pausedForScreenOff: Boolean
    ) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(
            NOTIFICATION_ID,
            buildNotification(snapshot, mode, endAt, intervalMinutes, pausedForScreenOff)
        )
    }

    private fun isScreenInteractive(): Boolean {
        return try {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            pm.isInteractive
        } catch (_: Exception) {
            true
        }
    }

    private fun registerScreenReceiver() {
        if (screenReceiverRegistered) return
        try {
            val filter = IntentFilter(Intent.ACTION_SCREEN_ON)
            ContextCompat.registerReceiver(this, screenOnReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
            screenReceiverRegistered = true
        } catch (_: Exception) {
        }
    }

    private fun unregisterScreenReceiver() {
        if (!screenReceiverRegistered) return
        try {
            unregisterReceiver(screenOnReceiver)
        } catch (_: Exception) {
        } finally {
            screenReceiverRegistered = false
        }
    }

    private fun stopVibeMode() {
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
        endAtEpochMs: Long,
        intervalMinutes: Int,
        pausedForScreenOff: Boolean
    ): Notification {
        val now = System.currentTimeMillis()

        val gptQ = snapshot[ProviderId.CODEX].withAutoResetApplied(now)
        val claudeQ = snapshot[ProviderId.CLAUDE].withAutoResetApplied(now)
        val agyQ = snapshot[ProviderId.ANTIGRAVITY].withAutoResetApplied(now)

        fun fmtNum(w: com.quotapulse.app.data.model.QuotaWindow?): String =
            w?.displayPercent(mode)?.roundToInt()?.toString() ?: "--"

        fun fmtLine(name: String, w5: com.quotapulse.app.data.model.QuotaWindow?, w7: com.quotapulse.app.data.model.QuotaWindow?): String {
            val reset = w5?.let { TimeFormatter.formatResetShort(it.resetsAtEpochMs, now) }.orEmpty()
            val wk = w7?.let { getString(R.string.unit_weekly, it.displayPercent(mode).roundToInt()) }.orEmpty()
            return listOf("$name ${fmtNum(w5)}", reset, wk).filter { it.isNotBlank() }.joinToString(" · ")
        }

        val gpt5 = fmtNum(gptQ.windowFor(WindowKind.FIVE_HOUR))
        val claude5 = fmtNum(claudeQ.windowFor(WindowKind.FIVE_HOUR))
        val gem5 = fmtNum(agyQ.windowFor(WindowKind.FIVE_HOUR, "Gemini") ?: agyQ.windowFor(WindowKind.FIVE_HOUR))

        val expandedBody = buildString {
            appendLine(fmtLine("GPT", gptQ.windowFor(WindowKind.FIVE_HOUR), gptQ.windowFor(WindowKind.WEEKLY)))
            appendLine(fmtLine("CLAUDE", claudeQ.windowFor(WindowKind.FIVE_HOUR), claudeQ.windowFor(WindowKind.WEEKLY)))
            append(fmtLine("GEMINI", agyQ.windowFor(WindowKind.FIVE_HOUR, "Gemini"), agyQ.windowFor(WindowKind.WEEKLY, "Gemini")))
        }

        // Tapping the ongoing notification opens the landscape standby screen.
        val openPi = PendingIntent.getActivity(
            this,
            6001,
            com.quotapulse.app.ui.standby.ViveStandbyActivity.createIntent(this),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopPi = PendingIntent.getService(
            this,
            6002,
            Intent(this, ViveCodingService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val refreshPi = PendingIntent.getService(
            this,
            6003,
            Intent(this, ViveCodingService::class.java).apply { action = ACTION_REFRESH_NOW },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val extendPi = PendingIntent.getService(
            this,
            6004,
            Intent(this, ViveCodingService::class.java).apply { action = ACTION_EXTEND },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val clock = TimeFormatter.formatViveClock(endAtEpochMs - now)
        val title = getString(R.string.notif_vive_title, if (pausedForScreenOff) "$clock · SLEEP" else clock)
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_tile_vive)
            .setContentTitle(title)
            .setContentText(getString(R.string.notif_vive_body, gpt5, claude5, gem5))
            .setStyle(NotificationCompat.BigTextStyle().bigText(expandedBody))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setContentIntent(openPi)
            .addAction(0, getString(R.string.notif_vive_action_refresh), refreshPi)
            .addAction(0, getString(R.string.notif_vive_action_extend), extendPi)
            .addAction(0, getString(R.string.notif_vive_action_stop), stopPi)
            .build()
    }

    companion object {
        const val CHANNEL_ID = "quotapulse_vive_coding"
        const val NOTIFICATION_ID = 77101
        const val ACTION_START = "com.quotapulse.app.VIVE_START"
        const val ACTION_STOP = "com.quotapulse.app.VIVE_STOP"
        const val ACTION_REFRESH_NOW = "com.quotapulse.app.VIVE_REFRESH"
        const val ACTION_EXTEND = "com.quotapulse.app.VIVE_EXTEND"

        const val EXTEND_STEP_MS = 60L * 60_000L // +1 hour
        const val MAX_REMAINING_MS = 5L * 60L * 60_000L // Keep below Android 15 6h/24h dataSync budget
        const val AGY_WEB_THROTTLE_MS = 3L * 60_000L // Throttle heavy offscreen WebView to once per 3 min

        private const val PREF_NAME = "quotapulse_vive_state"
        private const val KEY_ENDS_AT = "vive_ends_at_ms"

        private val _endsAtEpochMs = MutableStateFlow(0L)
        val endsAtEpochMs: StateFlow<Long> = _endsAtEpochMs.asStateFlow()

        fun restorePersistedState(context: Context) {
            val disk = loadPersistedEndsAt(context)
            if (disk > System.currentTimeMillis()) {
                _endsAtEpochMs.value = disk
            } else {
                _endsAtEpochMs.value = 0L
                if (disk != 0L) persistEndsAt(context, 0L)
            }
        }

        fun isRunningNow(): Boolean = _endsAtEpochMs.value > System.currentTimeMillis()

        fun start(context: Context) {
            val app = context.applicationContext as? QuotaPulseApp
            val durationMin = app?.store?.loadSettings()?.vibeDurationMinutes?.coerceIn(15, 240) ?: 120
            val optimisticEnd = System.currentTimeMillis() + durationMin * 60_000L
            _endsAtEpochMs.value = optimisticEnd
            persistEndsAt(context, optimisticEnd)

            val intent = Intent(context.applicationContext, ViveCodingService::class.java).apply {
                action = ACTION_START
            }
            ContextCompat.startForegroundService(context.applicationContext, intent)
        }

        fun stop(context: Context) {
            _endsAtEpochMs.value = 0L
            persistEndsAt(context, 0L)
            val intent = Intent(context.applicationContext, ViveCodingService::class.java).apply {
                action = ACTION_STOP
            }
            context.applicationContext.startService(intent)
        }

        fun extendOneHour(context: Context) {
            val intent = Intent(context.applicationContext, ViveCodingService::class.java).apply {
                action = ACTION_EXTEND
            }
            ContextCompat.startForegroundService(context.applicationContext, intent)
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

        fun loadPersistedEndsAt(context: Context): Long =
            context.applicationContext
                .getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
                .getLong(KEY_ENDS_AT, 0L)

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
