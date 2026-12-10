package com.quotapulse.app.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.PowerManager
import android.provider.Settings
import android.service.quicksettings.TileService
import androidx.annotation.RequiresApi
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.quotapulse.app.MainActivity
import com.quotapulse.app.QuotaPulseApp
import com.quotapulse.app.R
import com.quotapulse.app.data.model.DisplayMetricMode
import com.quotapulse.app.data.model.ProviderId
import com.quotapulse.app.data.model.ProviderStatus
import com.quotapulse.app.data.model.QuotaSnapshot
import com.quotapulse.app.data.model.QuotaWindow
import com.quotapulse.app.data.model.TimeFormatter
import com.quotapulse.app.data.model.WindowKind
import com.quotapulse.app.data.model.staleSinceMs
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
                        val st = app.store.loadSettings()
                        updateOngoingNotification(
                            snapshot = app.store.loadSnapshot(),
                            mode = st.displayMetricMode,
                            splitAntigravity = st.splitAntigravityGroups,
                            endAt = activeEnd,
                            intervalMinutes = st.vibeIntervalMinutes.coerceIn(1, 10),
                            pausedForScreenOff = false,
                            syncing = true
                        )
                        runSingleRefresh(forceAgyWeb = true)
                    }
                    return START_STICKY
                } else {
                    stopVibeMode()
                    return START_NOT_STICKY
                }
            }
            ACTION_REBUILD_NOTIFICATION -> {
                val activeEnd = resolveActiveEndAt(now)
                if (activeEnd > now) {
                    ensureForegroundStarted(app, activeEnd)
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
            splitAntigravity = settings.splitAntigravityGroups,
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
                        splitAntigravity = settings.splitAntigravityGroups,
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
                splitAntigravity = settings.splitAntigravityGroups,
                endAt = endAt,
                intervalMinutes = settings.vibeIntervalMinutes.coerceIn(1, 10),
                pausedForScreenOff = false
            )
        }
    }

    private fun updateOngoingNotification(
        snapshot: QuotaSnapshot,
        mode: DisplayMetricMode,
        splitAntigravity: Boolean,
        endAt: Long,
        intervalMinutes: Int,
        pausedForScreenOff: Boolean,
        syncing: Boolean = false
    ) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(
            NOTIFICATION_ID,
            buildNotification(snapshot, mode, splitAntigravity, endAt, intervalMinutes, pausedForScreenOff, syncing)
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
            enableVibration(false)
            setSound(null, null)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        nm.createNotificationChannel(channel)
    }

    private fun buildNotification(
        snapshot: QuotaSnapshot,
        mode: DisplayMetricMode,
        splitAntigravity: Boolean,
        endAtEpochMs: Long,
        intervalMinutes: Int,
        pausedForScreenOff: Boolean,
        syncing: Boolean = false
    ): Notification {
        val now = System.currentTimeMillis()

        val gptQ = snapshot[ProviderId.CODEX].withAutoResetApplied(now)
        val claudeQ = snapshot[ProviderId.CLAUDE].withAutoResetApplied(now)
        val agyQ = snapshot[ProviderId.ANTIGRAVITY].withAutoResetApplied(now)

        fun fmtNum(w: com.quotapulse.app.data.model.QuotaWindow?): String =
            w?.displayPercent(mode)?.roundToInt()?.toString() ?: "--"

        fun fmtLine(
            name: String,
            provider: ProviderId,
            w5: QuotaWindow?,
            w7: QuotaWindow?
        ): String {
            val q = snapshot[provider]
            val stale = q.staleSinceMs(now, intervalMinutes)
            if (stale != null) {
                return listOf("$name ${fmtNum(w5)}", "● ${TimeFormatter.formatAgo(stale, now)}")
                    .joinToString(" · ")
            }
            val reset = w5?.let { TimeFormatter.formatWindowReset(it, now) }.orEmpty()
            val wk = w7?.let { TimeFormatter.formatWeekly(it.displayPercent(mode).roundToInt(), it, now) }.orEmpty()
            return listOf("$name ${fmtNum(w5)}", reset, wk).filter { it.isNotBlank() }.joinToString(" · ")
        }

        val gpt5w = gptQ.windowFor(WindowKind.FIVE_HOUR)
        val claude5w = claudeQ.windowFor(WindowKind.FIVE_HOUR)
        val gem5w = if (splitAntigravity) {
            agyQ.windowFor(WindowKind.FIVE_HOUR, "Gemini") ?: agyQ.windowFor(WindowKind.FIVE_HOUR)
        } else {
            agyQ.windowFor(WindowKind.FIVE_HOUR)
        }
        val gem7w = if (splitAntigravity) {
            agyQ.windowFor(WindowKind.WEEKLY, "Gemini") ?: agyQ.windowFor(WindowKind.WEEKLY)
        } else {
            agyQ.windowFor(WindowKind.WEEKLY)
        }
        val agyCgpt5w = if (splitAntigravity) agyQ.windowFor(WindowKind.FIVE_HOUR, "Claude/GPT") else null
        val agyCgpt7w = if (splitAntigravity) agyQ.windowFor(WindowKind.WEEKLY, "Claude/GPT") else null

        val gpt5 = fmtNum(gpt5w)
        val claude5 = fmtNum(claude5w)
        val gem5 = fmtNum(gem5w)

        val expandedBody = buildString {
            appendLine(fmtLine("GPT", ProviderId.CODEX, gpt5w, gptQ.windowFor(WindowKind.WEEKLY)))
            appendLine(fmtLine("CLAUDE", ProviderId.CLAUDE, claude5w, claudeQ.windowFor(WindowKind.WEEKLY)))
            append(fmtLine("GEMINI", ProviderId.ANTIGRAVITY, gem5w, gem7w))
            if (agyCgpt5w != null || agyCgpt7w != null) {
                appendLine()
                append(fmtLine("AGY C/GPT", ProviderId.ANTIGRAVITY, agyCgpt5w, agyCgpt7w))
            }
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
        val clockLabel = when {
            syncing -> "$clock · SYNC…"
            pausedForScreenOff -> "$clock · SLEEP"
            else -> clock
        }
        val fallbackTitle = getString(R.string.notif_vive_title, clockLabel)
        val title = formatNowBarTitle(
            snapshot = snapshot,
            mode = mode,
            splitAntigravity = splitAntigravity,
            fallbackTitle = fallbackTitle,
            nowEpochMs = now
        )
        val lastSync = snapshot.lastSyncedEpochMs
        val subText = when {
            syncing -> "VIBE $clock · SYNC…"
            pausedForScreenOff -> "VIBE $clock · SLEEP"
            else -> "VIBE $clock · SYNC ${TimeFormatter.formatClockTime(lastSync)}"
        }
        val summaryBody = getString(R.string.notif_vive_body, gpt5, claude5, gem5)

        if (Build.VERSION.SDK_INT >= 36) {
            val shortChipText = formatShortCriticalText(
                snapshot = snapshot,
                mode = mode,
                splitAntigravity = splitAntigravity,
                nowEpochMs = now
            )
            return buildPromotedLiveNotification(
                title = title,
                summaryBody = summaryBody,
                expandedBody = expandedBody,
                subText = subText,
                shortChipText = shortChipText,
                openPi = openPi,
                refreshPi = refreshPi,
                extendPi = extendPi,
                stopPi = stopPi
            )
        }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_tile_vive)
            .setContentTitle(title)
            .setContentText(summaryBody)
            .setSubText(subText)
            .setStyle(NotificationCompat.BigTextStyle().bigText(expandedBody))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setContentIntent(openPi)
            .addAction(0, getString(R.string.notif_vive_action_refresh), refreshPi)
            .addAction(0, getString(R.string.notif_vive_action_extend), extendPi)
            .addAction(0, getString(R.string.notif_vive_action_stop), stopPi)
            .build()
    }

    /**
     * Android 16+ (API 36+) Live Updates notification for status bar chip, lock screen, and Samsung One UI 8+ Now Bar.
     * Meets all Android promoted ongoing notification requirements:
     * - BigTextStyle (no RemoteViews / customContentView)
     * - Ongoing (FLAG_ONGOING_EVENT), non-colorized, non-group-summary, non-empty contentTitle
     * - Channel importance LOW (!= IMPORTANCE_MIN)
     * - Requests promotion via EXTRA_REQUEST_PROMOTED_ONGOING ("android.requestPromotedOngoing")
     * - Displays lowest usable 5h quota in setShortCriticalText() (<= 6 chars) and contentTitle
     */
    @RequiresApi(36)
    private fun buildPromotedLiveNotification(
        title: String,
        summaryBody: String,
        expandedBody: String,
        subText: String,
        shortChipText: String,
        openPi: PendingIntent,
        refreshPi: PendingIntent,
        extendPi: PendingIntent,
        stopPi: PendingIntent
    ): Notification {
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_tile_vive)
            .setContentTitle(title)
            .setContentText(summaryBody)
            .setSubText(subText)
            .setStyle(Notification.BigTextStyle().bigText(expandedBody))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setAutoCancel(false)
            .setShowWhen(false)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setShortCriticalText(shortChipText)
            .setContentIntent(openPi)
            .addAction(Notification.Action.Builder(null, getString(R.string.notif_vive_action_refresh), refreshPi).build())
            .addAction(Notification.Action.Builder(null, getString(R.string.notif_vive_action_extend), extendPi).build())
            .addAction(Notification.Action.Builder(null, getString(R.string.notif_vive_action_stop), stopPi).build())
            .addExtras(
                Bundle().apply {
                    putBoolean(EXTRA_REQUEST_PROMOTED_ONGOING, true)
                }
            )
            .build()
    }

    companion object {
        const val CHANNEL_ID = "quotapulse_vive_coding"
        const val NOTIFICATION_ID = 77101
        const val ACTION_START = "com.quotapulse.app.VIVE_START"
        const val ACTION_STOP = "com.quotapulse.app.VIVE_STOP"
        const val ACTION_REFRESH_NOW = "com.quotapulse.app.VIVE_REFRESH"
        const val ACTION_REBUILD_NOTIFICATION = "com.quotapulse.app.VIVE_REBUILD_NOTIF"
        const val ACTION_EXTEND = "com.quotapulse.app.VIVE_EXTEND"

        /**
         * Matches android.app.Notification.EXTRA_REQUEST_PROMOTED_ONGOING (introduced in API 36.1).
         * Setting this boolean extra on API 36+ requests promotion into Android Live Updates / Samsung Now Bar.
         */
        const val EXTRA_REQUEST_PROMOTED_ONGOING = "android.requestPromotedOngoing"
        const val MAX_SHORT_CRITICAL_TEXT_LEN = 6

        const val EXTEND_STEP_MS = 60L * 60_000L // +1 hour
        const val MAX_REMAINING_MS = 5L * 60L * 60_000L // Keep below Android 15 6h/24h dataSync budget
        // Gemini (offscreen AGY WebView) now follows the Vibe interval (1 min by default). The small guard only
        // stops the screen-on refresh from scraping twice within the same minute.
        const val AGY_WEB_THROTTLE_MS = 45_000L

        private const val PREF_NAME = "quotapulse_vive_state"
        private const val KEY_ENDS_AT = "vive_ends_at_ms"

        private val _endsAtEpochMs = MutableStateFlow(0L)
        val endsAtEpochMs: StateFlow<Long> = _endsAtEpochMs.asStateFlow()

        data class NowBarTarget(
            val chipCode: String,
            val titleName: String,
            val status: ProviderStatus,
            val w5h: QuotaWindow,
            val w7d: QuotaWindow?
        ) {
            val isExhausted: Boolean
                get() = w5h.remainingPercent.roundToInt() <= 0 ||
                    (w7d != null && w7d.remainingPercent.roundToInt() <= 0)

            fun effectivePercent(mode: DisplayMetricMode): Int =
                if (isExhausted) {
                    when (mode) {
                        DisplayMetricMode.REMAINING -> 0
                        DisplayMetricMode.USED -> 100
                    }
                } else {
                    w5h.displayPercent(mode).roundToInt().coerceIn(0, 100)
                }
        }

        /**
         * Picks the active service with the lowest non-exhausted 5h remaining quota.
         * Any service with 0% remaining on either its 5h or weekly window is skipped automatically
         * unless every configured service is exhausted.
         */
        fun pickNowBarTarget(
            snapshot: QuotaSnapshot,
            splitAntigravity: Boolean = true,
            nowEpochMs: Long = System.currentTimeMillis()
        ): NowBarTarget? {
            val gptQ = snapshot[ProviderId.CODEX].withAutoResetApplied(nowEpochMs)
            val claudeQ = snapshot[ProviderId.CLAUDE].withAutoResetApplied(nowEpochMs)
            val agyQ = snapshot[ProviderId.ANTIGRAVITY].withAutoResetApplied(nowEpochMs)

            fun isActive(status: ProviderStatus) = status == ProviderStatus.OK || status == ProviderStatus.STALE

            val candidates = buildList {
                if (isActive(gptQ.status)) {
                    gptQ.windowFor(WindowKind.FIVE_HOUR)?.let { w5 ->
                        add(NowBarTarget("G", "GPT", gptQ.status, w5, gptQ.windowFor(WindowKind.WEEKLY)))
                    }
                }
                if (isActive(claudeQ.status)) {
                    claudeQ.windowFor(WindowKind.FIVE_HOUR)?.let { w5 ->
                        add(NowBarTarget("C", "CLAUDE", claudeQ.status, w5, claudeQ.windowFor(WindowKind.WEEKLY)))
                    }
                }
                if (isActive(agyQ.status)) {
                    if (splitAntigravity) {
                        val hasCgpt = agyQ.windowFor(WindowKind.FIVE_HOUR, "Claude/GPT") != null ||
                            agyQ.windowFor(WindowKind.WEEKLY, "Claude/GPT") != null
                        val gem5 = agyQ.windowFor(WindowKind.FIVE_HOUR, "Gemini")
                            ?: agyQ.windowFor(WindowKind.FIVE_HOUR).takeIf { !hasCgpt }
                        val gem7 = agyQ.windowFor(WindowKind.WEEKLY, "Gemini")
                            ?: agyQ.windowFor(WindowKind.WEEKLY).takeIf { !hasCgpt }
                        if (gem5 != null) {
                            add(NowBarTarget("GM", "GEMINI", agyQ.status, gem5, gem7))
                        }
                        agyQ.windowFor(WindowKind.FIVE_HOUR, "Claude/GPT")?.let { cgpt5 ->
                            add(
                                NowBarTarget(
                                    chipCode = "AG",
                                    titleName = "AGY C/GPT",
                                    status = agyQ.status,
                                    w5h = cgpt5,
                                    w7d = agyQ.windowFor(WindowKind.WEEKLY, "Claude/GPT")
                                )
                            )
                        }
                    } else {
                        agyQ.windowFor(WindowKind.FIVE_HOUR)?.let { agy5 ->
                            add(NowBarTarget("GM", "GEMINI", agyQ.status, agy5, agyQ.windowFor(WindowKind.WEEKLY)))
                        }
                    }
                }
            }

            if (candidates.isEmpty()) return null
            val usable = candidates.filterNot { it.isExhausted }
            if (usable.isNotEmpty()) {
                return usable.filter { it.status == ProviderStatus.OK }.ifEmpty { usable }
                    .minByOrNull { it.w5h.remainingPercent }
            }
            return candidates.filter { it.status == ProviderStatus.OK }.ifEmpty { candidates }
                .minByOrNull { it.w5h.remainingPercent }
        }

        /**
         * Formats the shortest, most urgent usable 5h quota summary for the Android 16 Live Update / Now Bar chip.
         * Skips exhausted (0% 5h or weekly) services and keeps text <= 6 chars
         * (e.g. "C 42%", "G 85%", "GM 72%", "GM100%", or "VIBE" when no data exists).
         */
        fun formatShortCriticalText(
            snapshot: QuotaSnapshot,
            mode: DisplayMetricMode = DisplayMetricMode.REMAINING,
            splitAntigravity: Boolean = true,
            nowEpochMs: Long = System.currentTimeMillis()
        ): String {
            val target = pickNowBarTarget(snapshot, splitAntigravity, nowEpochMs) ?: return "VIBE"
            val pct = target.effectivePercent(mode)
            val spaced = "${target.chipCode} $pct%"
            return if (spaced.length <= MAX_SHORT_CRITICAL_TEXT_LEN) spaced else "${target.chipCode}$pct%"
        }

        /**
         * Formats the collapsed Now Bar pill / notification title ("CLAUDE 42%", "GPT 62%", etc.).
         */
        fun formatNowBarTitle(
            snapshot: QuotaSnapshot,
            mode: DisplayMetricMode = DisplayMetricMode.REMAINING,
            splitAntigravity: Boolean = true,
            fallbackTitle: String = "VIBE",
            nowEpochMs: Long = System.currentTimeMillis()
        ): String {
            val target = pickNowBarTarget(snapshot, splitAntigravity, nowEpochMs) ?: return fallbackTitle
            val pct = target.effectivePercent(mode)
            return "${target.titleName} $pct%"
        }

        fun isLiveUpdatesSupported(): Boolean = Build.VERSION.SDK_INT >= 36

        fun canPostPromotedNotifications(context: Context): Boolean {
            if (Build.VERSION.SDK_INT < 36) return false
            return try {
                val nm = context.applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                nm?.canPostPromotedNotifications() == true
            } catch (_: Exception) {
                false
            }
        }

        /**
         * Opens the per-app Live Updates (promoted notifications) settings page on Android 16+,
         * falling back to standard app notification settings if unavailable on a given OEM build.
         */
        fun openPromotedNotificationSettings(context: Context): Boolean {
            val pkg = context.packageName
            if (Build.VERSION.SDK_INT >= 36) {
                val promoIntent = Intent(Settings.ACTION_APP_NOTIFICATION_PROMOTION_SETTINGS).apply {
                    putExtra(Settings.EXTRA_APP_PACKAGE, pkg)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                if (promoIntent.resolveActivity(context.packageManager) != null) {
                    try {
                        context.startActivity(promoIntent)
                        return true
                    } catch (_: ActivityNotFoundException) {
                    }
                }
            }
            val fallback = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                putExtra(Settings.EXTRA_APP_PACKAGE, pkg)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            return try {
                context.startActivity(fallback)
                false
            } catch (_: Exception) {
                false
            }
        }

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

        fun refreshNotificationIfRunning(context: Context) {
            if (!isRunningNow()) return
            val intent = Intent(context.applicationContext, ViveCodingService::class.java).apply {
                action = ACTION_REBUILD_NOTIFICATION
            }
            try {
                context.applicationContext.startService(intent)
            } catch (_: Exception) {
            }
        }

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
