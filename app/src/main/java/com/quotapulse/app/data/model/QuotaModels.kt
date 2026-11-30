package com.quotapulse.app.data.model

import kotlinx.serialization.Serializable

@Serializable
enum class ProviderId(
    val displayName: String,
    val shortName: String
) {
    CODEX("Codex", "Codex"),
    CLAUDE("Claude Code", "Claude"),
    ANTIGRAVITY("Antigravity", "AGY")
}

@Serializable
enum class WindowKind {
    FIVE_HOUR,
    WEEKLY,
    OTHER
}

@Serializable
enum class ProviderStatus {
    OK,
    STALE,
    UNAUTHENTICATED,
    NOT_CONFIGURED,
    ERROR
}

@Serializable
enum class DataSourceMode(val label: String, val description: String) {
    AUTO(
        "하이브리드 자동 (추천)",
        "PC 브릿지가 연결되면 3개 모두 브릿지에서 가져오고, 실패 시 Codex/Claude는 폰 단독 조회로 폴백합니다."
    ),
    BRIDGE_ONLY(
        "PC 브릿지 전용",
        "CodexBar serve 또는 경량 PC 브릿지에서만 3개 서비스 한도를 가져옵니다."
    ),
    DIRECT_ONLY(
        "폰 단독 전용",
        "PC 브릿지 없이 Codex·Claude Code·Antigravity를 폰에서 직접 조회합니다."
    )
}

@Serializable
enum class DisplayMetricMode(val label: String) {
    REMAINING("남은 한도 (%)"),
    USED("사용량 (%)")
}

@Serializable
enum class WidgetTheme(val label: String) {
    DARK("다크"),
    LIGHT("라이트"),
    SYSTEM("시스템 자동")
}

@Serializable
enum class SingleWidgetTarget(
    val label: String,
    val shortTitle: String,
    val compactLabel: String,
    val provider: ProviderId,
    val groupFilter: String? = null
) {
    CODEX("Codex (5h · 주간)", "● Codex", "GPT", ProviderId.CODEX, null),
    CLAUDE("Claude Code (5h · 주간)", "● Claude", "Claude", ProviderId.CLAUDE, null),
    ANTIGRAVITY_COMBINED("Antigravity 통합 (가장 낮은 잔여율)", "● Antigravity", "AGY", ProviderId.ANTIGRAVITY, null),
    ANTIGRAVITY_GEMINI("Antigravity · Gemini 그룹", "● AGY · Gemini", "Gemini", ProviderId.ANTIGRAVITY, "Gemini"),
    ANTIGRAVITY_CLAUDE_GPT("Antigravity · Claude/GPT 그룹", "● AGY · C/GPT", "C/GPT", ProviderId.ANTIGRAVITY, "Claude/GPT")
}

@Serializable
data class QuotaHistoryPoint(
    val epochMs: Long,
    val usedPercent: Double
)

@Serializable
data class QuotaWindow(
    val id: String,
    val label: String,
    val group: String? = null,
    val kind: WindowKind = WindowKind.OTHER,
    val usedPercent: Double,
    val resetsAtEpochMs: Long? = null,
    val resetText: String? = null
) {
    val clampedUsedPercent: Double
        get() = usedPercent.coerceIn(0.0, 100.0)

    val remainingPercent: Double
        get() = (100.0 - clampedUsedPercent).coerceIn(0.0, 100.0)

    fun displayPercent(mode: DisplayMetricMode): Double =
        when (mode) {
            DisplayMetricMode.REMAINING -> remainingPercent
            DisplayMetricMode.USED -> clampedUsedPercent
        }

    /**
     * When offline/PC-off and resetsAt has already passed, project the window as reset (0% used / 100% remaining).
     */
    fun withAutoResetApplied(nowEpochMs: Long = System.currentTimeMillis()): QuotaWindow {
        val resetAt = resetsAtEpochMs ?: return this
        return if (nowEpochMs >= resetAt && clampedUsedPercent > 0.0) {
            copy(usedPercent = 0.0, resetText = "리셋됨")
        } else {
            this
        }
    }
}

@Serializable
data class ProviderQuota(
    val provider: ProviderId,
    val status: ProviderStatus = ProviderStatus.NOT_CONFIGURED,
    val planLabel: String? = null,
    val accountLabel: String? = null,
    val sourceUsed: String? = null,
    val windows: List<QuotaWindow> = emptyList(),
    val updatedAtEpochMs: Long = 0L,
    val errorMessage: String? = null,
    val limitReached: Boolean = false
) {
    fun withAutoResetApplied(nowEpochMs: Long = System.currentTimeMillis()): ProviderQuota {
        if (windows.isEmpty()) return this
        val projected = windows.map { it.withAutoResetApplied(nowEpochMs) }
        return copy(
            windows = projected,
            limitReached = projected.any { it.clampedUsedPercent >= 100.0 }
        )
    }

    fun windowFor(kind: WindowKind, group: String? = null): QuotaWindow? {
        val candidates = windows.filter { w ->
            w.kind == kind && (group == null || w.group.equals(group, ignoreCase = true))
        }
        return candidates.maxByOrNull { it.clampedUsedPercent }
    }

    /**
     * For Antigravity split view: returns distinct groups (Gemini, Claude/GPT) in stable order.
     */
    fun antigravityGroups(): List<String> {
        val present = windows.mapNotNull { it.group }.distinct()
        val ordered = mutableListOf<String>()
        if (present.any { it.equals("Gemini", ignoreCase = true) }) ordered.add("Gemini")
        if (present.any { it.equals("Claude/GPT", ignoreCase = true) }) ordered.add("Claude/GPT")
        for (g in present) {
            if (ordered.none { it.equals(g, ignoreCase = true) }) ordered.add(g)
        }
        return ordered
    }
}

@Serializable
data class QuotaSnapshot(
    val providers: Map<ProviderId, ProviderQuota> = mapOf(
        ProviderId.CODEX to ProviderQuota(ProviderId.CODEX),
        ProviderId.CLAUDE to ProviderQuota(ProviderId.CLAUDE),
        ProviderId.ANTIGRAVITY to ProviderQuota(ProviderId.ANTIGRAVITY)
    ),
    val lastSyncedEpochMs: Long = 0L,
    val isDemoData: Boolean = false
) {
    operator fun get(provider: ProviderId): ProviderQuota =
        providers[provider] ?: ProviderQuota(provider)
}

@Serializable
data class AppSettings(
    val sourceMode: DataSourceMode = DataSourceMode.AUTO,
    val displayMetricMode: DisplayMetricMode = DisplayMetricMode.REMAINING,
    val splitAntigravityGroups: Boolean = true,
    val refreshIntervalMinutes: Int = 30, // 0 = manual only, 15, 30, 60
    val notifyOnReset: Boolean = true,
    val notifyOnThreshold: Boolean = true,
    val thresholdUsedPercent: Int = 80,
    val notifyOnCritical: Boolean = true,
    val criticalThresholdUsedPercent: Int = 95,
    val notifyProviders: Set<ProviderId> = setOf(ProviderId.CODEX, ProviderId.CLAUDE, ProviderId.ANTIGRAVITY),
    val notifyFiveHour: Boolean = true,
    val notifyWeekly: Boolean = true,
    val quietHoursEnabled: Boolean = false,
    val quietStartHour: Int = 23,
    val quietEndHour: Int = 8,
    val bridgeBaseUrl: String = "",
    val widgetTheme: WidgetTheme = WidgetTheme.DARK,
    val widgetOpacityPercent: Int = 92,
    val compactThreeSlots: List<SingleWidgetTarget> = listOf(
        SingleWidgetTarget.CODEX,
        SingleWidgetTarget.CLAUDE,
        SingleWidgetTarget.ANTIGRAVITY_GEMINI
    ),
    val compactThreeShowReset: Boolean = false,
    val vibeDurationMinutes: Int = 120,
    val vibeIntervalMinutes: Int = 1,
    val vibePauseWhenScreenOff: Boolean = true
) {
    fun normalizedCompactSlots(): List<SingleWidgetTarget> {
        val defaults = listOf(
            SingleWidgetTarget.CODEX,
            SingleWidgetTarget.CLAUDE,
            SingleWidgetTarget.ANTIGRAVITY_GEMINI
        )
        return (0 until 3).map { idx -> compactThreeSlots.getOrNull(idx) ?: defaults[idx] }
    }
}

@Serializable
data class AlertWindowState(
    val lastUsedPercent: Double = 0.0,
    val thresholdFired: Boolean = false,
    val criticalFired: Boolean = false,
    val lastResetsAtEpochMs: Long? = null
)
