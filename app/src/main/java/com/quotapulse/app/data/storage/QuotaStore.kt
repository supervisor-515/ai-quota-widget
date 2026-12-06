package com.quotapulse.app.data.storage

import android.content.Context
import com.quotapulse.app.data.model.AlertWindowState
import com.quotapulse.app.data.model.AppSettings
import com.quotapulse.app.data.model.ProviderId
import com.quotapulse.app.data.model.ProviderQuota
import com.quotapulse.app.data.model.ProviderStatus
import com.quotapulse.app.data.model.QuotaAnalytics
import com.quotapulse.app.data.model.QuotaHistoryPoint
import com.quotapulse.app.data.model.QuotaSnapshot
import com.quotapulse.app.data.model.QuotaWindow
import com.quotapulse.app.data.model.SingleWidgetTarget
import com.quotapulse.app.data.model.UsageBucket
import com.quotapulse.app.data.model.UsageLog
import com.quotapulse.app.data.model.WindowKind
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.math.abs

class QuotaStore(context: Context) {

    private val usageLogFile = java.io.File(context.applicationContext.filesDir, "usage_log.json")
    private val prefs = context.applicationContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
    val secure = SecurePrefs(context.applicationContext)

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val _snapshotFlow = MutableStateFlow(loadSnapshot())
    val snapshotFlow: StateFlow<QuotaSnapshot> = _snapshotFlow.asStateFlow()

    private val _settingsFlow = MutableStateFlow(loadSettings())
    val settingsFlow: StateFlow<AppSettings> = _settingsFlow.asStateFlow()

    private val _historyFlow = MutableStateFlow(loadHistory())
    val historyFlow: StateFlow<Map<String, List<QuotaHistoryPoint>>> = _historyFlow.asStateFlow()

    private val _usageLogFlow = MutableStateFlow(loadUsageLog())
    val usageLogFlow: StateFlow<UsageLog> = _usageLogFlow.asStateFlow()

    fun loadUsageLog(): UsageLog = synchronized(usageLogFile) {
        if (!usageLogFile.exists()) return UsageLog()
        try {
            json.decodeFromString<UsageLog>(usageLogFile.readText())
        } catch (_: Exception) {
            UsageLog()
        }
    }

    private fun saveUsageLog(log: UsageLog) = synchronized(usageLogFile) {
        try {
            val tmp = java.io.File(usageLogFile.parentFile, usageLogFile.name + ".tmp")
            tmp.writeText(json.encodeToString(log))
            tmp.renameTo(usageLogFile)
        } catch (_: Exception) {
        }
        _usageLogFlow.value = log
    }

    /** Folds a fresh snapshot into the 90-day usage log behind the analytics tab. */
    fun recordUsage(snapshot: QuotaSnapshot, nowMs: Long = System.currentTimeMillis()) {
        if (snapshot.isDemoData) return
        synchronized(usageLogFile) {
            saveUsageLog(UsageLog.record(loadUsageLog(), snapshot, nowMs))
        }
    }

    fun loadSnapshot(): QuotaSnapshot {
        val raw = prefs.getString(KEY_SNAPSHOT, null) ?: return QuotaSnapshot()
        return try {
            json.decodeFromString<QuotaSnapshot>(raw)
        } catch (_: Exception) {
            QuotaSnapshot()
        }
    }

    fun saveSnapshot(snapshot: QuotaSnapshot) {
        prefs.edit().putString(KEY_SNAPSHOT, json.encodeToString(snapshot)).apply()
        _snapshotFlow.value = snapshot
    }

    fun loadSettings(): AppSettings {
        val raw = prefs.getString(KEY_SETTINGS, null) ?: return AppSettings()
        return try {
            json.decodeFromString<AppSettings>(raw)
        } catch (_: Exception) {
            AppSettings()
        }
    }

    fun saveSettings(settings: AppSettings) {
        prefs.edit().putString(KEY_SETTINGS, json.encodeToString(settings)).apply()
        _settingsFlow.value = settings
    }

    fun loadAlertStates(): Map<String, AlertWindowState> {
        val raw = prefs.getString(KEY_ALERT_STATES, null) ?: return emptyMap()
        return try {
            json.decodeFromString<Map<String, AlertWindowState>>(raw)
        } catch (_: Exception) {
            emptyMap()
        }
    }

    fun saveAlertStates(states: Map<String, AlertWindowState>) {
        prefs.edit().putString(KEY_ALERT_STATES, json.encodeToString(states)).apply()
    }

    fun loadHistory(): Map<String, List<QuotaHistoryPoint>> {
        val raw = prefs.getString(KEY_HISTORY, null) ?: return emptyMap()
        return try {
            json.decodeFromString<Map<String, List<QuotaHistoryPoint>>>(raw)
        } catch (_: Exception) {
            emptyMap()
        }
    }

    fun saveHistory(history: Map<String, List<QuotaHistoryPoint>>) {
        prefs.edit().putString(KEY_HISTORY, json.encodeToString(history)).apply()
        _historyFlow.value = history
    }

    /**
     * Appends current OK windows into the 7-day rolling usage history (deduplicated).
     */
    fun recordSnapshotHistory(snapshot: QuotaSnapshot, nowMs: Long = System.currentTimeMillis()) {
        if (snapshot.isDemoData) return
        recordUsage(snapshot, nowMs)
        val cutoff = nowMs - HISTORY_RETENTION_MS
        val mutable = loadHistory().mapValues { it.value.filter { pt -> pt.epochMs >= cutoff }.toMutableList() }.toMutableMap()
        var changed = false

        for ((providerId, quota) in snapshot.providers) {
            if (quota.status != ProviderStatus.OK) continue
            for (window in quota.windows) {
                if (window.kind != WindowKind.FIVE_HOUR && window.kind != WindowKind.WEEKLY) continue
                val key = QuotaAnalytics.historyKey(providerId, window.id)
                val list = mutable.getOrPut(key) { mutableListOf() }
                val last = list.lastOrNull()
                val shouldRecord = last == null ||
                    (nowMs - last.epochMs) >= HISTORY_MIN_INTERVAL_MS ||
                    abs(window.clampedUsedPercent - last.usedPercent) >= 1.0
                if (shouldRecord) {
                    list.add(QuotaHistoryPoint(nowMs, window.clampedUsedPercent))
                    if (list.size > HISTORY_MAX_POINTS_PER_WINDOW) {
                        val drop = list.size - HISTORY_MAX_POINTS_PER_WINDOW
                        repeat(drop) { list.removeAt(0) }
                    }
                    changed = true
                }
            }
        }
        if (changed) {
            saveHistory(mutable)
        }
    }

    fun clearHistoryForProvider(providerId: ProviderId) {
        val prefix = "${providerId.name}:"
        val filtered = loadHistory().filterKeys { !it.startsWith(prefix) }
        saveHistory(filtered)
        // The usage log keeps its long-term analytics, but drops the "last sample" so a reconnect starts clean.
        synchronized(usageLogFile) {
            val log = loadUsageLog()
            val labels = when (providerId) {
                ProviderId.CODEX -> listOf(UsageLog.GPT)
                ProviderId.CLAUDE -> listOf(UsageLog.CLAUDE)
                ProviderId.ANTIGRAVITY -> listOf(UsageLog.GEMINI, UsageLog.AGY_CGPT)
            }
            saveUsageLog(log.copy(last = log.last.filterKeys { k -> labels.none { k.startsWith("$it:") } }))
        }
    }

    fun saveSingleWidgetTarget(appWidgetId: Int, target: SingleWidgetTarget) {
        prefs.edit().putString("$KEY_SINGLE_WIDGET_PREFIX$appWidgetId", target.name).apply()
    }

    fun loadSingleWidgetTarget(appWidgetId: Int): SingleWidgetTarget {
        val raw = prefs.getString("$KEY_SINGLE_WIDGET_PREFIX$appWidgetId", null)
        return SingleWidgetTarget.entries.firstOrNull { it.name == raw } ?: SingleWidgetTarget.CODEX
    }

    fun deleteSingleWidgetTarget(appWidgetId: Int) {
        prefs.edit().remove("$KEY_SINGLE_WIDGET_PREFIX$appWidgetId").apply()
    }

    fun loadSampleDemoSnapshot(nowMs: Long = System.currentTimeMillis()): QuotaSnapshot {
        val demo = QuotaSnapshot(
            providers = mapOf(
                ProviderId.CODEX to ProviderQuota(
                    provider = ProviderId.CODEX,
                    status = ProviderStatus.OK,
                    planLabel = "Plus",
                    accountLabel = "demo@example.com",
                    sourceUsed = "demo",
                    windows = listOf(
                        QuotaWindow(
                            id = "codex_5h",
                            label = "5시간",
                            kind = WindowKind.FIVE_HOUR,
                            usedPercent = 28.0,
                            resetsAtEpochMs = nowMs + 2L * 3600_000L + 15L * 60_000L
                        ),
                        QuotaWindow(
                            id = "codex_weekly",
                            label = "주간",
                            kind = WindowKind.WEEKLY,
                            usedPercent = 44.0,
                            resetsAtEpochMs = nowMs + 3L * 86400_000L + 6L * 3600_000L
                        )
                    ),
                    updatedAtEpochMs = nowMs
                ),
                ProviderId.CLAUDE to ProviderQuota(
                    provider = ProviderId.CLAUDE,
                    status = ProviderStatus.OK,
                    planLabel = "Max 5x",
                    accountLabel = "demo@example.com",
                    sourceUsed = "demo",
                    windows = listOf(
                        QuotaWindow(
                            id = "claude_5h",
                            label = "5시간",
                            kind = WindowKind.FIVE_HOUR,
                            usedPercent = 76.0,
                            resetsAtEpochMs = nowMs + 1L * 3600_000L + 42L * 60_000L
                        ),
                        QuotaWindow(
                            id = "claude_weekly",
                            label = "주간",
                            kind = WindowKind.WEEKLY,
                            usedPercent = 52.0,
                            resetsAtEpochMs = nowMs + 4L * 86400_000L + 11L * 3600_000L
                        )
                    ),
                    updatedAtEpochMs = nowMs
                ),
                ProviderId.ANTIGRAVITY to ProviderQuota(
                    provider = ProviderId.ANTIGRAVITY,
                    status = ProviderStatus.OK,
                    planLabel = "Google AI Pro",
                    accountLabel = "demo@gmail.com",
                    sourceUsed = "demo",
                    windows = listOf(
                        QuotaWindow(
                            id = "gemini_5h",
                            label = "Gemini 5h",
                            group = "Gemini",
                            kind = WindowKind.FIVE_HOUR,
                            usedPercent = 18.0,
                            resetsAtEpochMs = nowMs + 3L * 3600_000L + 50L * 60_000L
                        ),
                        QuotaWindow(
                            id = "gemini_weekly",
                            label = "Gemini 주간",
                            group = "Gemini",
                            kind = WindowKind.WEEKLY,
                            usedPercent = 31.0,
                            resetsAtEpochMs = nowMs + 5L * 86400_000L + 2L * 3600_000L
                        ),
                        QuotaWindow(
                            id = "claude_gpt_5h",
                            label = "Claude/GPT 5h",
                            group = "Claude/GPT",
                            kind = WindowKind.FIVE_HOUR,
                            usedPercent = 91.0,
                            resetsAtEpochMs = nowMs + 48L * 60_000L
                        ),
                        QuotaWindow(
                            id = "claude_gpt_weekly",
                            label = "Claude/GPT 주간",
                            group = "Claude/GPT",
                            kind = WindowKind.WEEKLY,
                            usedPercent = 64.0,
                            resetsAtEpochMs = nowMs + 2L * 86400_000L + 19L * 3600_000L
                        )
                    ),
                    updatedAtEpochMs = nowMs
                )
            ),
            lastSyncedEpochMs = nowMs,
            isDemoData = true
        )
        saveSnapshot(demo)

        // Seed synthetic demo history so sparklines & burn-rate ETA are immediately previewable
        val demoHistory = mapOf(
            QuotaAnalytics.historyKey(ProviderId.CODEX, "codex_5h") to listOf(
                QuotaHistoryPoint(nowMs - 120 * 60_000L, 4.0),
                QuotaHistoryPoint(nowMs - 90 * 60_000L, 11.0),
                QuotaHistoryPoint(nowMs - 60 * 60_000L, 18.0),
                QuotaHistoryPoint(nowMs - 30 * 60_000L, 23.0),
                QuotaHistoryPoint(nowMs, 28.0)
            ),
            QuotaAnalytics.historyKey(ProviderId.CLAUDE, "claude_5h") to listOf(
                QuotaHistoryPoint(nowMs - 120 * 60_000L, 22.0),
                QuotaHistoryPoint(nowMs - 90 * 60_000L, 38.0),
                QuotaHistoryPoint(nowMs - 60 * 60_000L, 52.0),
                QuotaHistoryPoint(nowMs - 30 * 60_000L, 65.0),
                QuotaHistoryPoint(nowMs, 76.0)
            ),
            QuotaAnalytics.historyKey(ProviderId.ANTIGRAVITY, "gemini_5h") to listOf(
                QuotaHistoryPoint(nowMs - 90 * 60_000L, 5.0),
                QuotaHistoryPoint(nowMs - 60 * 60_000L, 9.0),
                QuotaHistoryPoint(nowMs - 30 * 60_000L, 14.0),
                QuotaHistoryPoint(nowMs, 18.0)
            ),
            QuotaAnalytics.historyKey(ProviderId.ANTIGRAVITY, "claude_gpt_5h") to listOf(
                QuotaHistoryPoint(nowMs - 100 * 60_000L, 35.0),
                QuotaHistoryPoint(nowMs - 60 * 60_000L, 60.0),
                QuotaHistoryPoint(nowMs - 30 * 60_000L, 79.0),
                QuotaHistoryPoint(nowMs, 91.0)
            )
        )
        _historyFlow.value = demoHistory
        _usageLogFlow.value = demoUsageLog(nowMs)
        return demo
    }

    /** Synthetic 30-day usage so the analytics tab is previewable in SAMPLE mode (never persisted). */
    private fun demoUsageLog(nowMs: Long): UsageLog {
        val hourMs = 3_600_000L
        val nowHour = nowMs / hourMs
        val rnd = java.util.Random(42)
        val series = mutableMapOf<String, MutableList<UsageBucket>>()
        val weights = mapOf(UsageLog.GPT to 0.7, UsageLog.CLAUDE to 1.0, UsageLog.GEMINI to 0.4, UsageLog.AGY_CGPT to 0.25)
        val zone = java.time.ZoneId.systemDefault()
        for (h in (nowHour - 30 * 24)..nowHour) {
            val t = java.time.Instant.ofEpochMilli(h * hourMs).atZone(zone)
            val workHour = t.hour in 10..12 || t.hour in 14..18 || t.hour in 21..23
            val weekend = t.dayOfWeek.value >= 6
            val p = when { workHour && !weekend -> 0.75; workHour -> 0.35; t.hour in 1..7 -> 0.02; else -> 0.12 }
            for ((key, w) in weights) {
                if (rnd.nextDouble() > p * w) continue
                val active = 10.0 + rnd.nextDouble() * 50.0
                val rate = 12.0 + rnd.nextDouble() * 18.0 * w
                series.getOrPut(key) { mutableListOf() }.add(UsageBucket(h, active / 60.0 * rate, active / 60.0 * rate / 9.0, active))
            }
        }
        val depl = mapOf(
            "${UsageLog.CLAUDE}:5H" to listOf(nowMs - 2 * 86_400_000L, nowMs - 9 * 86_400_000L, nowMs - 16 * 86_400_000L),
            "${UsageLog.GPT}:5H" to listOf(nowMs - 5 * 86_400_000L),
            "${UsageLog.CLAUDE}:WK" to listOf(nowMs - 20 * 86_400_000L)
        )
        return UsageLog(series = series, depletions = depl, firstSampleMs = nowMs - 30L * 86_400_000L)
    }

    companion object {
        private const val PREF_NAME = "quotapulse_state"
        private const val KEY_SNAPSHOT = "quota_snapshot_json"
        private const val KEY_SETTINGS = "app_settings_json"
        private const val KEY_ALERT_STATES = "alert_states_json"
        private const val KEY_HISTORY = "quota_history_json"
        private const val KEY_SINGLE_WIDGET_PREFIX = "single_widget_target_"

        private const val HISTORY_RETENTION_MS = 7L * 86400_000L
        private const val HISTORY_MIN_INTERVAL_MS = 5L * 60_000L
        private const val HISTORY_MAX_POINTS_PER_WINDOW = 500
    }
}
