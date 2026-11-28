package com.quotapulse.app.data.storage

import android.content.Context
import com.quotapulse.app.data.model.AlertWindowState
import com.quotapulse.app.data.model.AppSettings
import com.quotapulse.app.data.model.ProviderId
import com.quotapulse.app.data.model.ProviderQuota
import com.quotapulse.app.data.model.ProviderStatus
import com.quotapulse.app.data.model.QuotaSnapshot
import com.quotapulse.app.data.model.QuotaWindow
import com.quotapulse.app.data.model.SingleWidgetTarget
import com.quotapulse.app.data.model.WindowKind
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

class QuotaStore(context: Context) {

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
        return demo
    }

    companion object {
        private const val PREF_NAME = "quotapulse_state"
        private const val KEY_SNAPSHOT = "quota_snapshot_json"
        private const val KEY_SETTINGS = "app_settings_json"
        private const val KEY_ALERT_STATES = "alert_states_json"
        private const val KEY_SINGLE_WIDGET_PREFIX = "single_widget_target_"
    }
}
