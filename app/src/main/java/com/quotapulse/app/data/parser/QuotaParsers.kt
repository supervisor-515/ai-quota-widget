package com.quotapulse.app.data.parser

import com.quotapulse.app.data.model.ProviderId
import com.quotapulse.app.data.model.ProviderQuota
import com.quotapulse.app.data.model.ProviderStatus
import com.quotapulse.app.data.model.QuotaWindow
import com.quotapulse.app.data.model.TimeFormatter
import com.quotapulse.app.data.model.WindowKind
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

object QuotaParsers {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    /**
     * Parses OpenAI Codex / ChatGPT backend response from:
     * GET https://chatgpt.com/backend-api/wham/usage
     *
     * Identifies window type via limit_window_seconds (18000 = 5h, 604800 = 7d)
     * rather than blindly assuming primary = 5h and secondary = weekly.
     */
    fun parseCodexWhamUsage(
        body: String,
        sourceTag: String,
        nowEpochMs: Long = System.currentTimeMillis()
    ): ProviderQuota {
        val root = json.parseToJsonElement(body).jsonObject
        val planType = root.str("plan_type")?.replaceFirstChar { it.uppercase() }
        val email = root.str("email")
        val rateLimit = root.obj("rate_limit")
        val allowed = rateLimit?.bool("allowed") ?: true
        val limitReached = rateLimit?.bool("limit_reached") ?: !allowed

        val windows = mutableListOf<QuotaWindow>()
        fun extractWindow(winObj: JsonObject?, fallbackSlot: String) {
            if (winObj == null) return
            val usedPct = winObj.num("used_percent") ?: return
            val durationSec = winObj.long("limit_window_seconds")
            val resetAtSec = winObj.long("reset_at")
            val resetAfterSec = winObj.long("reset_after_seconds")

            val resetsAtMs = when {
                resetAtSec != null && resetAtSec > 0L -> resetAtSec * 1000L
                resetAfterSec != null && resetAfterSec > 0L -> nowEpochMs + resetAfterSec * 1000L
                else -> null
            }

            val kind = classifyDurationSeconds(durationSec, fallbackSlot)
            val id = when (kind) {
                WindowKind.FIVE_HOUR -> "codex_5h"
                WindowKind.WEEKLY -> "codex_weekly"
                WindowKind.OTHER -> "codex_$fallbackSlot"
            }
            val label = when (kind) {
                WindowKind.FIVE_HOUR -> "5시간"
                WindowKind.WEEKLY -> "주간"
                WindowKind.OTHER -> fallbackSlot
            }

            // Avoid duplicate window kind if server repeats it
            if (windows.none { it.id == id }) {
                windows.add(
                    QuotaWindow(
                        id = id,
                        label = label,
                        kind = kind,
                        usedPercent = usedPct.coerceIn(0.0, 100.0),
                        resetsAtEpochMs = resetsAtMs
                    )
                )
            }
        }

        extractWindow(rateLimit?.obj("primary_window"), "primary")
        extractWindow(rateLimit?.obj("secondary_window"), "secondary")

        return ProviderQuota(
            provider = ProviderId.CODEX,
            status = if (windows.isNotEmpty() || rateLimit != null) ProviderStatus.OK else ProviderStatus.ERROR,
            planLabel = planType,
            accountLabel = email,
            sourceUsed = sourceTag,
            windows = windows,
            updatedAtEpochMs = nowEpochMs,
            limitReached = limitReached,
            errorMessage = if (windows.isEmpty() && rateLimit == null) "NO QUOTA DATA" else null
        )
    }

    /**
     * Parses Claude usage JSON from either:
     * - Web API: GET https://claude.ai/api/organizations/{orgId}/usage
     * - OAuth API: GET https://api.anthropic.com/api/oauth/usage
     */
    fun parseClaudeUsage(
        body: String,
        sourceTag: String,
        planLabel: String? = null,
        accountLabel: String? = null,
        nowEpochMs: Long = System.currentTimeMillis()
    ): ProviderQuota {
        val root = json.parseToJsonElement(body).jsonObject
        val windows = mutableListOf<QuotaWindow>()

        fun parseBucket(obj: JsonObject?, id: String, label: String, kind: WindowKind, skipIfZeroAndNullReset: Boolean = false) {
            if (obj == null) return
            val used = obj.num("utilization") ?: obj.num("used_percentage") ?: obj.num("percent") ?: return
            val resetMs = obj.timestampMs("resets_at")
            if (skipIfZeroAndNullReset && used == 0.0 && resetMs == null) return
            windows.add(
                QuotaWindow(
                    id = id,
                    label = label,
                    kind = kind,
                    usedPercent = used.coerceIn(0.0, 100.0),
                    resetsAtEpochMs = resetMs
                )
            )
        }

        parseBucket(root.obj("five_hour"), "claude_5h", "5시간", WindowKind.FIVE_HOUR)

        val weeklyObj = root.obj("seven_day") ?: root.obj("seven_day_oauth_apps")
        if (weeklyObj != null) {
            parseBucket(weeklyObj, "claude_weekly", "주간", WindowKind.WEEKLY)
        } else {
            // Fallback to limits[] array if present
            root.arr("limits")?.forEach { elem ->
                val obj = elem as? JsonObject ?: return@forEach
                val kindStr = obj.str("kind")?.lowercase().orEmpty()
                if (kindStr == "weekly_all" || kindStr == "seven_day") {
                    parseBucket(obj, "claude_weekly", "주간", WindowKind.WEEKLY)
                }
            }
        }

        parseBucket(root.obj("seven_day_opus"), "claude_opus_weekly", "Opus 주간", WindowKind.OTHER, skipIfZeroAndNullReset = true)
        parseBucket(root.obj("seven_day_sonnet"), "claude_sonnet_weekly", "Sonnet 주간", WindowKind.OTHER, skipIfZeroAndNullReset = true)

        val limitReached = windows.any { it.clampedUsedPercent >= 100.0 }
        return ProviderQuota(
            provider = ProviderId.CLAUDE,
            status = if (windows.isNotEmpty()) ProviderStatus.OK else ProviderStatus.ERROR,
            planLabel = planLabel,
            accountLabel = accountLabel,
            sourceUsed = sourceTag,
            windows = windows,
            updatedAtEpochMs = nowEpochMs,
            limitReached = limitReached,
            errorMessage = if (windows.isEmpty()) "NO QUOTA DATA · FREE PLAN?" else null
        )
    }

    /**
     * Parses first organization UUID from GET https://claude.ai/api/organizations
     */
    fun parseClaudeOrganizationId(body: String): Pair<String, String?>? {
        val arr = json.parseToJsonElement(body).jsonArray
        for (elem in arr) {
            val obj = elem as? JsonObject ?: continue
            val uuid = obj.str("uuid") ?: obj.str("id") ?: continue
            val capabilities = obj.arr("capabilities")?.mapNotNull { it.jsonPrimitive.contentOrNull }.orEmpty()
            val plan = when {
                capabilities.any { it.contains("max", ignoreCase = true) } -> "Max"
                capabilities.any { it.contains("pro", ignoreCase = true) } -> "Pro"
                capabilities.any { it.contains("team", ignoreCase = true) } -> "Team"
                else -> obj.str("rate_limit_tier")
            }
            return uuid to plan
        }
        return null
    }

    /**
     * Universal Bridge / CodexBar parser supporting:
     * 1. QuotaPulse Bridge JSON (`GET /api/v1/quota`)
     * 2. CodexBar Serve Dashboard Snapshot (`GET /dashboard/v1/snapshot`)
     * 3. CodexBar Usage JSON (`GET /usage`)
     */
    fun parseBridgeResponse(
        body: String,
        nowEpochMs: Long = System.currentTimeMillis()
    ): Map<ProviderId, ProviderQuota> {
        val rootElem = json.parseToJsonElement(body)
        val result = mutableMapOf<ProviderId, ProviderQuota>()

        if (rootElem is JsonArray) {
            // CodexBar `GET /usage` can return a JSON array of provider rows
            for (item in rootElem) {
                val obj = item as? JsonObject ?: continue
                parseBridgeProviderObject(obj, nowEpochMs)?.let { result[it.provider] = it }
            }
            return result
        }

        val root = rootElem.jsonObject
        val providersElem = root["providers"]
        when (providersElem) {
            is JsonArray -> {
                for (item in providersElem) {
                    val obj = item as? JsonObject ?: continue
                    parseBridgeProviderObject(obj, nowEpochMs)?.let { result[it.provider] = it }
                }
            }
            is JsonObject -> {
                for ((key, value) in providersElem) {
                    val obj = value as? JsonObject ?: continue
                    val providerId = mapProviderId(key) ?: continue
                    parseBridgeProviderObject(obj, nowEpochMs, forcedProvider = providerId)?.let {
                        result[it.provider] = it
                    }
                }
            }
            else -> {
                // Single-provider payload fallback
                parseBridgeProviderObject(root, nowEpochMs)?.let { result[it.provider] = it }
            }
        }
        return result
    }

    private fun parseBridgeProviderObject(
        obj: JsonObject,
        nowEpochMs: Long,
        forcedProvider: ProviderId? = null
    ): ProviderQuota? {
        val rawId = obj.str("id") ?: obj.str("provider") ?: obj.str("name")
        val provider = forcedProvider ?: mapProviderId(rawId) ?: return null

        val errorMsg = obj.str("error") ?: obj.str("errorMessage")
        val plan = obj.str("plan")
            ?: obj.str("planLabel")
            ?: obj.obj("identity")?.str("plan")
            ?: obj.obj("identity")?.str("tier")
        val account = obj.str("account")
            ?: obj.str("accountLabel")
            ?: obj.obj("identity")?.str("email")
        val source = obj.str("source") ?: obj.str("sourceUsed") ?: "bridge"
        val updatedAt = obj.timestampMs("updatedAt")
            ?: obj.timestampMs("updatedAtEpochMs")
            ?: nowEpochMs

        val windows = mutableListOf<QuotaWindow>()

        // 1) Standard windows[] array (QuotaPulse bridge & CodexBar dashboard-v1)
        val windowsArr = obj.arr("windows")
            ?: obj.obj("usage")?.arr("windows")
            ?: obj.arr("buckets")
        if (windowsArr != null) {
            windowsArr.forEachIndexed { idx, elem ->
                val wObj = elem as? JsonObject ?: return@forEachIndexed
                parseGenericWindow(provider, wObj, idx)?.let { windows.add(it) }
            }
        }

        // 2) CodexBar legacy/usage primary/secondary/tertiary/extraRateWindows shape
        val usageObj = obj.obj("usage") ?: obj
        if (windows.isEmpty()) {
            usageObj.obj("primary")?.let {
                parseCodexBarLane(provider, it, "primary", WindowKind.FIVE_HOUR)?.let(windows::add)
            }
            usageObj.obj("secondary")?.let {
                parseCodexBarLane(provider, it, "secondary", WindowKind.WEEKLY)?.let(windows::add)
            }
            usageObj.obj("tertiary")?.let {
                parseCodexBarLane(provider, it, "tertiary", WindowKind.OTHER)?.let(windows::add)
            }
            usageObj.arr("extraRateWindows")?.forEachIndexed { idx, elem ->
                val wObj = elem as? JsonObject ?: return@forEachIndexed
                parseGenericWindow(provider, wObj, idx + 10)?.let(windows::add)
            }
        }

        // 3) Antigravity RetrieveUserQuotaSummary direct groups[] shape if passed through
        val groupsArr = obj.arr("groups") ?: usageObj.arr("groups")
        if (provider == ProviderId.ANTIGRAVITY && groupsArr != null && windows.isEmpty()) {
            for (gElem in groupsArr) {
                val gObj = gElem as? JsonObject ?: continue
                val gName = normalizeAntigravityGroup(gObj.str("displayName") ?: gObj.str("id"))
                gObj.arr("buckets")?.forEachIndexed { bIdx, bElem ->
                    val bObj = bElem as? JsonObject ?: return@forEachIndexed
                    val bucketId = bObj.str("bucketId") ?: "bucket_$bIdx"
                    val displayName = bObj.str("displayName") ?: bucketId
                    val remainingFrac = bObj.obj("remaining")?.num("remainingFraction")
                        ?: bObj.num("remainingFraction")
                        ?: return@forEachIndexed
                    val usedPct = ((1.0 - remainingFrac.coerceIn(0.0, 1.0)) * 100.0)
                    val kind = classifyWindowName("$bucketId $displayName", null)
                    val resetMs = bObj.timestampMs("resetTime") ?: bObj.timestampMs("resetsAt")
                    val desc = bObj.str("description")
                    windows.add(
                        QuotaWindow(
                            id = "${gName.lowercase()}_${kind.name.lowercase()}_$bIdx",
                            label = if (kind == WindowKind.FIVE_HOUR) "$gName 5h" else "$gName 주간",
                            group = gName,
                            kind = kind,
                            usedPercent = usedPct,
                            resetsAtEpochMs = resetMs,
                            resetText = desc
                        )
                    )
                }
            }
        }

        val statusStr = obj.str("status")?.uppercase()
        val status = when {
            statusStr == "NOT_CONFIGURED" -> ProviderStatus.NOT_CONFIGURED
            statusStr == "UNAUTHENTICATED" -> ProviderStatus.UNAUTHENTICATED
            !errorMsg.isNullOrBlank() && windows.isEmpty() -> ProviderStatus.ERROR
            windows.isNotEmpty() -> ProviderStatus.OK
            else -> ProviderStatus.NOT_CONFIGURED
        }

        return ProviderQuota(
            provider = provider,
            status = status,
            planLabel = plan,
            accountLabel = account,
            sourceUsed = source,
            windows = windows,
            updatedAtEpochMs = updatedAt,
            errorMessage = errorMsg,
            limitReached = windows.any { it.clampedUsedPercent >= 100.0 }
        )
    }

    private fun parseGenericWindow(
        provider: ProviderId,
        wObj: JsonObject,
        index: Int
    ): QuotaWindow? {
        val usedPct = wObj.num("usedPercent")
            ?: wObj.num("used_percent")
            ?: wObj.num("utilization")
            ?: wObj.num("remainingPercent")?.let { 100.0 - it }
            ?: wObj.num("remaining_percent")?.let { 100.0 - it }
            ?: wObj.num("remainingFraction")?.let { (1.0 - it.coerceIn(0.0, 1.0)) * 100.0 }
            ?: return null

        val rawId = wObj.str("id") ?: wObj.str("bucketId") ?: "w_$index"
        val rawLabel = wObj.str("label") ?: wObj.str("title") ?: wObj.str("displayName") ?: rawId
        val windowMinutes = wObj.long("windowMinutes") ?: wObj.long("window_minutes")
        val explicitKind = wObj.str("kind")?.uppercase()
        val kind = when (explicitKind) {
            "FIVE_HOUR", "SESSION", "5H" -> WindowKind.FIVE_HOUR
            "WEEKLY", "SEVEN_DAY", "7D" -> WindowKind.WEEKLY
            else -> classifyWindowName("$rawId $rawLabel", windowMinutes)
        }

        val group = if (provider == ProviderId.ANTIGRAVITY) {
            normalizeAntigravityGroup(wObj.str("group") ?: "$rawId $rawLabel")
        } else {
            wObj.str("group")
        }

        val resetMs = wObj.timestampMs("resetsAt")
            ?: wObj.timestampMs("resetsAtEpochMs")
            ?: wObj.timestampMs("resets_at")
            ?: wObj.timestampMs("resetTime")
        val resetText = wObj.str("resetText") ?: wObj.str("resetDescription") ?: wObj.str("description")

        return QuotaWindow(
            id = rawId,
            label = rawLabel,
            group = group,
            kind = kind,
            usedPercent = usedPct.coerceIn(0.0, 100.0),
            resetsAtEpochMs = resetMs,
            resetText = resetText
        )
    }

    private fun parseCodexBarLane(
        provider: ProviderId,
        laneObj: JsonObject,
        slot: String,
        defaultKind: WindowKind
    ): QuotaWindow? {
        val usedPct = laneObj.num("usedPercent")
            ?: laneObj.num("used_percent")
            ?: laneObj.num("remainingPercent")?.let { 100.0 - it }
            ?: return null
        val windowMinutes = laneObj.long("windowMinutes")
        val label = laneObj.str("label") ?: if (defaultKind == WindowKind.FIVE_HOUR) "5시간" else "주간"
        val kind = if (windowMinutes != null) {
            classifyDurationSeconds(windowMinutes * 60L, slot)
        } else {
            defaultKind
        }
        val group = if (provider == ProviderId.ANTIGRAVITY) {
            normalizeAntigravityGroup(laneObj.str("group") ?: label)
        } else null
        return QuotaWindow(
            id = "${provider.name.lowercase()}_$slot",
            label = label,
            group = group,
            kind = kind,
            usedPercent = usedPct.coerceIn(0.0, 100.0),
            resetsAtEpochMs = laneObj.timestampMs("resetsAt") ?: laneObj.timestampMs("resets_at"),
            resetText = laneObj.str("resetDescription")
        )
    }

    fun mapProviderId(raw: String?): ProviderId? {
        val normalized = raw?.trim()?.lowercase() ?: return null
        return when {
            normalized == "codex" || normalized == "openai" || normalized == "chatgpt" -> ProviderId.CODEX
            normalized == "claude" || normalized == "claude-code" || normalized == "claudecode" || normalized == "anthropic" -> ProviderId.CLAUDE
            normalized == "antigravity" || normalized == "agy" -> ProviderId.ANTIGRAVITY
            else -> null
        }
    }

    fun normalizeAntigravityGroup(raw: String?): String {
        val lower = raw?.lowercase().orEmpty()
        return when {
            lower.contains("claude") || lower.contains("gpt") || lower.contains("openai") -> "Claude/GPT"
            lower.contains("gemini") -> "Gemini"
            else -> "Gemini"
        }
    }

    private fun classifyDurationSeconds(durationSec: Long?, fallbackSlot: String): WindowKind {
        if (durationSec != null && durationSec > 0L) {
            return when {
                durationSec <= 25_200L -> WindowKind.FIVE_HOUR // up to 7h (5h = 18000s)
                durationSec in 400_000L..800_000L -> WindowKind.WEEKLY // 7d = 604800s
                else -> WindowKind.OTHER
            }
        }
        return when (fallbackSlot) {
            "primary" -> WindowKind.FIVE_HOUR
            "secondary" -> WindowKind.WEEKLY
            else -> WindowKind.OTHER
        }
    }

    private fun classifyWindowName(text: String, windowMinutes: Long?): WindowKind {
        if (windowMinutes != null && windowMinutes > 0L) {
            return when {
                windowMinutes <= 420L -> WindowKind.FIVE_HOUR
                windowMinutes in 7200L..12000L -> WindowKind.WEEKLY
                else -> WindowKind.OTHER
            }
        }
        val lower = text.lowercase()
        return when {
            lower.contains("5h") || lower.contains("five_hour") || lower.contains("five hour") || lower.contains("session") || lower.contains("5시간") -> WindowKind.FIVE_HOUR
            lower.contains("week") || lower.contains("7d") || lower.contains("seven_day") || lower.contains("주간") -> WindowKind.WEEKLY
            else -> WindowKind.OTHER
        }
    }

    // --- Safe JsonObject helpers ---

    private fun JsonObject.obj(key: String): JsonObject? =
        (this[key] as? JsonObject)

    private fun JsonObject.arr(key: String): JsonArray? =
        (this[key] as? JsonArray)

    private fun JsonObject.str(key: String): String? {
        val elem = this[key] ?: return null
        if (elem is JsonNull) return null
        return (elem as? JsonPrimitive)?.takeIf { it.isString }?.content
    }

    private fun JsonObject.num(key: String): Double? {
        val elem = this[key] as? JsonPrimitive ?: return null
        if (elem is JsonNull || elem.isString) return null
        return elem.doubleOrNull
    }

    private fun JsonObject.long(key: String): Long? {
        val elem = this[key] as? JsonPrimitive ?: return null
        if (elem is JsonNull || elem.isString) return null
        return elem.longOrNull
    }

    private fun JsonObject.bool(key: String): Boolean? {
        val elem = this[key] as? JsonPrimitive ?: return null
        if (elem is JsonNull || elem.isString) return null
        return elem.booleanOrNull
    }

    /**
     * Parses pasted text from Antigravity Settings > Models or `agy /usage`, e.g.:
     * "Gemini group: Weekly 99.73% (resets in 104h 26m), Five Hour 100% (resets in 3h 10m)"
     * "Claude/GPT group: Weekly 64% (resets in 2d 5h), Five Hour 12% (resets in 45m)"
     */
    fun parseAntigravityTextPaste(
        rawText: String,
        inputIsRemaining: Boolean = true,
        nowEpochMs: Long = System.currentTimeMillis()
    ): ProviderQuota? {
        if (rawText.isBlank()) return null

        // If user pasted directly from antigravity.google.com/remote Models screen, handle that seamlessly
        if (inputIsRemaining) {
            parseAntigravityWebPageText(rawText, nowEpochMs)?.let { parsed ->
                return parsed.copy(planLabel = parsed.planLabel ?: "수동 입력", sourceUsed = "manual")
            }
        }

        val windows = mutableListOf<QuotaWindow>()
        var currentGroup = "Gemini"

        val lines = rawText.lines().map { it.trim() }.filter { it.isNotBlank() }
        val pctRegex = Regex("""(\d+(?:\.\d+)?)\s*%""")

        fun addOrReplace(group: String, kind: WindowKind, pct: Double, resetMs: Long?, resetText: String?) {
            val clamped = pct.coerceIn(0.0, 100.0)
            val used = if (inputIsRemaining) (100.0 - clamped) else clamped
            val id = "${group.lowercase().replace("/", "_")}_${if (kind == WindowKind.FIVE_HOUR) "5h" else "weekly"}"
            val label = "$group ${if (kind == WindowKind.FIVE_HOUR) "5h" else "주간"}"
            windows.removeAll { it.id == id }
            windows.add(
                QuotaWindow(
                    id = id,
                    label = label,
                    group = group,
                    kind = kind,
                    usedPercent = used,
                    resetsAtEpochMs = resetMs,
                    resetText = resetText
                )
            )
        }

        for (line in lines) {
            val lower = line.lowercase()
            if (lower.contains("claude") || lower.contains("gpt") || lower.contains("클로드")) {
                currentGroup = "Claude/GPT"
            } else if (lower.contains("gemini") || lower.contains("제미나이")) {
                currentGroup = "Gemini"
            }

            // Split inline comma-separated clauses like "Weekly 99.7% (resets in 104h 26m), Five Hour 100%"
            val clauses = line.split(",", "|", "·")
            for (clause in clauses) {
                val cLower = clause.lowercase()
                val pctMatch = pctRegex.find(clause) ?: continue
                val pct = pctMatch.groupValues[1].toDoubleOrNull() ?: continue
                val kind = when {
                    cLower.contains("week") || cLower.contains("7d") || cLower.contains("주간") || cLower.contains("7일") -> WindowKind.WEEKLY
                    cLower.contains("5h") || cLower.contains("five") || cLower.contains("session") || cLower.contains("5시간") -> WindowKind.FIVE_HOUR
                    else -> continue
                }
                val (resetMs, resetTxt) = extractResetTimeFromLine(clause, nowEpochMs)
                addOrReplace(currentGroup, kind, pct, resetMs, resetTxt)
            }
        }

        if (windows.isEmpty()) return null
        return ProviderQuota(
            provider = ProviderId.ANTIGRAVITY,
            status = ProviderStatus.OK,
            planLabel = "수동 입력",
            sourceUsed = "manual",
            windows = windows,
            updatedAtEpochMs = nowEpochMs,
            limitReached = windows.any { it.clampedUsedPercent >= 100.0 }
        )
    }

    /**
     * Parses rendered innerText from https://antigravity.google.com/remote?settingsOpen=true&settingsScreen=Models
     * Supports both English and Korean UI, reset prose appearing either BEFORE or AFTER the percentage,
     * relative durations ("in 5 days, 8 hours", "2시간 47분 후 초기화"), and absolute date/clock times.
     */
    fun parseAntigravityWebPageText(
        pageText: String,
        nowEpochMs: Long = System.currentTimeMillis(),
        zoneId: ZoneId = ZoneId.systemDefault()
    ): ProviderQuota? {
        if (pageText.isBlank()) return null

        val normalizedText = pageText
            .replace('\u00A0', ' ')
            .replace('\u202F', ' ')
            .replace(Regex("[\u2010-\u2013]"), "-")
            .replace(Regex("""(\d+(?:\.\d+)?)\s*\n\s*%"""), "$1%")

        val lines = normalizedText.lines().map { it.trim() }.filter { it.isNotBlank() }
        var planLabel: String? = null
        var currentGroup: String? = null
        var pendingKind: WindowKind? = null
        var pendingIsUsed = false
        var pendingResetMs: Long? = null
        var pendingResetText: String? = null
        var lastCommittedId: String? = null

        val windows = mutableListOf<QuotaWindow>()
        val pctRegex = Regex("""(\d+(?:\.\d+)?)\s*%""")
        val pctUsedRegex = Regex("""%\s*(?:used|사용(?!\s*가능))""", RegexOption.IGNORE_CASE)
        val planRegex = Regex("""(?:Your plan|내 플랜|현재 플랜|요금제)\s*[:：]\s*(.+)""", RegexOption.IGNORE_CASE)

        fun commitWindow(
            group: String,
            kind: WindowKind,
            pctValue: Double,
            isUsed: Boolean,
            resetMs: Long?,
            resetText: String?
        ): String {
            val clampedPct = pctValue.coerceIn(0.0, 100.0)
            val used = (if (isUsed) clampedPct else 100.0 - clampedPct).coerceIn(0.0, 100.0)
            val id = "${group.lowercase().replace("/", "_")}_${if (kind == WindowKind.FIVE_HOUR) "5h" else "weekly"}"
            val label = "$group ${if (kind == WindowKind.FIVE_HOUR) "5h" else "주간"}"
            val existing = windows.firstOrNull { it.id == id }
            windows.removeAll { it.id == id }
            windows.add(
                QuotaWindow(
                    id = id,
                    label = label,
                    group = group,
                    kind = kind,
                    usedPercent = used,
                    resetsAtEpochMs = resetMs ?: existing?.resetsAtEpochMs,
                    resetText = resetText ?: existing?.resetText
                )
            )
            return id
        }

        fun attachResetToLastCommitted(resetMs: Long?, resetText: String?) {
            val targetId = lastCommittedId ?: return
            if (resetMs == null && resetText.isNullOrBlank()) return
            val idx = windows.indexOfFirst { it.id == targetId }
            if (idx >= 0 && windows[idx].resetsAtEpochMs == null) {
                windows[idx] = windows[idx].copy(
                    resetsAtEpochMs = resetMs ?: windows[idx].resetsAtEpochMs,
                    resetText = resetText ?: windows[idx].resetText
                )
            }
        }

        for (line in lines) {
            val lower = line.lowercase()

            // Plan line
            val planMatch = planRegex.find(line)
            if (planMatch != null) {
                planLabel = planMatch.groupValues[1].trim().take(40)
                continue
            }

            // Group headers (EN & KO)
            val isClaudeGptHeader =
                (lower.contains("claude") && lower.contains("gpt")) ||
                    lower.startsWith("claude and gpt") ||
                    lower.startsWith("claude & gpt") ||
                    lower.startsWith("claude, gpt") ||
                    lower.startsWith("claude/gpt") ||
                    lower.startsWith("claude + gpt") ||
                    lower.startsWith("claude 및 gpt") ||
                    lower.startsWith("claude와 gpt") ||
                    lower.startsWith("third-party model") ||
                    lower.startsWith("partner model") ||
                    lower.startsWith("서드파티 모델") ||
                    lower.startsWith("파트너 모델") ||
                    (lower.contains("클로드") && lower.contains("gpt"))
            if (isClaudeGptHeader && !pctRegex.containsMatchIn(line)) {
                currentGroup = "Claude/GPT"
                pendingKind = null
                pendingIsUsed = false
                pendingResetMs = null
                pendingResetText = null
                lastCommittedId = null
                continue
            }

            val isGeminiHeader =
                (lower.startsWith("gemini model") ||
                    lower == "gemini" ||
                    lower.startsWith("gemini group") ||
                    lower.startsWith("gemini quota") ||
                    lower.startsWith("gemini usage") ||
                    lower.startsWith("gemini 모델") ||
                    lower.startsWith("제미나이")) &&
                    !lower.contains("claude") && !lower.contains("gpt")
            if (isGeminiHeader && !pctRegex.containsMatchIn(line)) {
                currentGroup = "Gemini"
                pendingKind = null
                pendingIsUsed = false
                pendingResetMs = null
                pendingResetText = null
                lastCommittedId = null
                continue
            }

            if (currentGroup == null) continue

            // Window heading lines (EN & KO) — never treat full usage/refresh prose sentences as headings!
            val isProseSentence = lower.contains("you have used") ||
                lower.contains("will fully refresh") ||
                lower.contains("refresh") ||
                lower.contains("reset") ||
                lower.contains("초기화") ||
                lower.contains("새로고침") ||
                lower.contains("일부를 사용") ||
                lower.contains("사용했") ||
                line.length > 48
            val isWeeklyHeading = !isProseSentence && (
                lower.contains("weekly limit") ||
                    lower.contains("weekly quota") ||
                    lower.contains("weekly usage") ||
                    lower.contains("7-day limit") ||
                    lower.contains("7 day limit") ||
                    lower.contains("7-day quota") ||
                    lower.contains("주간 한도") ||
                    lower.contains("주간 남은 한도") ||
                    lower.contains("남은 주간 한도") ||
                    lower.contains("주간 사용량") ||
                    lower.contains("7일 한도") ||
                    lower == "weekly" ||
                    lower == "주간"
                )
            val isFiveHourHeading = !isProseSentence && (
                lower.contains("five hour limit") ||
                    lower.contains("five-hour limit") ||
                    lower.contains("5-hour limit") ||
                    lower.contains("5 hour limit") ||
                    lower.contains("5h limit") ||
                    lower.contains("five hour quota") ||
                    lower.contains("five-hour quota") ||
                    lower.contains("5-hour quota") ||
                    lower.contains("5-hour usage") ||
                    lower.contains("five hour usage") ||
                    lower.contains("session limit") ||
                    lower.contains("session quota") ||
                    lower.contains("5시간 한도") ||
                    lower.contains("5시간 남은 한도") ||
                    lower.contains("남은 5시간 한도") ||
                    lower.contains("5시간 사용량") ||
                    lower == "five hour" ||
                    lower == "five-hour" ||
                    lower == "5-hour" ||
                    lower == "5 hour" ||
                    lower == "5시간"
                )

            if (isWeeklyHeading || isFiveHourHeading) {
                pendingKind = if (isWeeklyHeading) WindowKind.WEEKLY else WindowKind.FIVE_HOUR
                pendingIsUsed = (lower.contains("used") || lower.contains("사용됨")) &&
                    !(lower.contains("remaining") || lower.contains("남음"))
                pendingResetMs = null
                pendingResetText = null
                lastCommittedId = null
                // Check if percentage (and possibly reset time) is on the very same line
                pctRegex.find(line)?.let { m ->
                    val pct = m.groupValues[1].toDoubleOrNull()
                    if (pct != null) {
                        val (rMs, rTxt) = extractResetTimeFromLine(line, nowEpochMs, zoneId)
                        lastCommittedId = commitWindow(currentGroup, pendingKind!!, pct, pendingIsUsed, rMs, rTxt)
                        pendingKind = null
                        pendingIsUsed = false
                    }
                }
                continue
            }

            // Extract reset time whether it appears BEFORE '%' (pendingKind != null) OR AFTER '%' (lastCommittedId != null)
            if (pendingKind != null) {
                if (pendingResetMs == null) {
                    val (rMs, rTxt) = extractResetTimeFromLine(line, nowEpochMs, zoneId)
                    if (rMs != null || !rTxt.isNullOrBlank()) {
                        pendingResetMs = rMs
                        pendingResetText = rTxt
                    }
                }

                // Capture percentage value
                pctRegex.find(line)?.let { m ->
                    val pct = m.groupValues[1].toDoubleOrNull()
                    if (pct != null) {
                        val isUsed = pendingIsUsed || pctUsedRegex.containsMatchIn(line)
                        lastCommittedId = commitWindow(currentGroup, pendingKind!!, pct, isUsed, pendingResetMs, pendingResetText)
                        pendingKind = null
                        pendingIsUsed = false
                        pendingResetMs = null
                        pendingResetText = null
                    }
                }
            } else if (lastCommittedId != null) {
                // Handle layouts where percentage is rendered BEFORE the reset description line
                val (rMs, rTxt) = extractResetTimeFromLine(line, nowEpochMs, zoneId)
                if (rMs != null || !rTxt.isNullOrBlank()) {
                    attachResetToLastCommitted(rMs, rTxt)
                }
            }
        }

        if (windows.isEmpty()) return null
        return ProviderQuota(
            provider = ProviderId.ANTIGRAVITY,
            status = ProviderStatus.OK,
            planLabel = planLabel ?: "Antigravity",
            sourceUsed = "agy-web",
            windows = windows,
            updatedAtEpochMs = nowEpochMs,
            limitReached = windows.any { it.clampedUsedPercent >= 100.0 }
        )
    }

    /**
     * Parses quota-related fetch/XHR payloads captured from https://antigravity.google.com/remote.
     * Supports standard JSON (with optional XSSI prefix `)]}'`), `RetrieveUserQuotaSummary`
     * `groups[] -> buckets[]` shapes, generic quota objects, and Google `batchexecute` arrays
     * containing nested JSON strings.
     */
    fun parseAntigravityNetworkPayloads(
        payloadsJson: String,
        nowEpochMs: Long = System.currentTimeMillis()
    ): ProviderQuota? {
        if (payloadsJson.isBlank()) return null
        val payloadArr = runCatching {
            json.parseToJsonElement(payloadsJson) as? JsonArray
        }.getOrNull() ?: return null

        val windowsById = linkedMapOf<String, QuotaWindow>()
        var planLabel: String? = null

        fun recordWindow(w: QuotaWindow) {
            val prev = windowsById[w.id]
            if (prev == null || (prev.resetsAtEpochMs == null && w.resetsAtEpochMs != null)) {
                windowsById[w.id] = if (prev != null && w.resetsAtEpochMs == null) {
                    w.copy(resetsAtEpochMs = prev.resetsAtEpochMs, resetText = w.resetText ?: prev.resetText)
                } else {
                    w
                }
            }
        }

        fun extractFromJson(elem: JsonElement, groupHint: String?, depth: Int) {
            if (depth > 8) return
            when (elem) {
                is JsonPrimitive -> {
                    if (elem.isString) {
                        val s = elem.content.trim()
                        if (s.length >= 2 && (s.startsWith("{") || s.startsWith("[") || s.startsWith(")]}'"))) {
                            val stripped = stripXssiPrefix(s)
                            val nested = runCatching { json.parseToJsonElement(stripped) }.getOrNull()
                            if (nested != null && nested != elem) {
                                extractFromJson(nested, groupHint, depth + 1)
                            }
                        }
                    }
                }
                is JsonArray -> {
                    for (item in elem) {
                        extractFromJson(item, groupHint, depth + 1)
                    }
                }
                is JsonObject -> {
                    if (planLabel == null) {
                        val candidatePlan = elem.str("planLabel")
                            ?: elem.str("planName")
                            ?: elem.str("tierName")
                            ?: elem.str("subscriptionTier")
                        if (!candidatePlan.isNullOrBlank() && candidatePlan.length <= 40) {
                            planLabel = candidatePlan
                        }
                    }

                    // Shape 1: groups[] -> buckets[] (RetrieveUserQuotaSummary)
                    val groupsArr = elem.arr("groups")
                    if (groupsArr != null) {
                        for (gElem in groupsArr) {
                            val gObj = gElem as? JsonObject ?: continue
                            val gName = normalizeAntigravityGroup(gObj.str("displayName") ?: gObj.str("name") ?: gObj.str("id") ?: groupHint)
                            val buckets = gObj.arr("buckets")
                            if (buckets != null) {
                                for (bElem in buckets) {
                                    val bObj = bElem as? JsonObject ?: continue
                                    val bucketId = bObj.str("bucketId") ?: bObj.str("id") ?: ""
                                    val displayName = bObj.str("displayName") ?: bObj.str("name") ?: bucketId
                                    // Argon has its own weekly pool; it must not stand in for the shared Gemini one.
                                    if (bObj.bool("disabled") == true || bucketId.contains("argon", ignoreCase = true)) continue
                                    val bucketGroup = when {
                                        bucketId.startsWith("3p-") -> "Claude/GPT"
                                        bucketId.startsWith("gemini-") -> "Gemini"
                                        else -> gName
                                    }
                                    val remainingFrac = bObj.obj("remaining")?.num("remainingFraction")
                                        ?: bObj.obj("remaining")?.num("remaining_fraction")
                                        ?: bObj.num("remainingFraction")
                                        ?: bObj.num("remaining_fraction")
                                    val remainingPct = bObj.num("remainingPercent") ?: bObj.num("remaining_percent")
                                    val usedPctDirect = bObj.num("usedPercent") ?: bObj.num("used_percent")
                                    val usedPct = when {
                                        remainingFrac != null -> (1.0 - remainingFrac.coerceIn(0.0, 1.0)) * 100.0
                                        remainingPct != null -> 100.0 - remainingPct.coerceIn(0.0, 100.0)
                                        usedPctDirect != null -> usedPctDirect.coerceIn(0.0, 100.0)
                                        // Protobuf JSON omits zero values, so a known bucket without a fraction is used up.
                                        bucketId in AGY_BUCKET_IDS && bObj["remainingAmount"] == null &&
                                            bObj["remaining"] == null && bObj.timestampMs("resetTime") != null -> 100.0
                                        else -> continue
                                    }
                                    val kind = classifyWindowName("$bucketId $displayName", bObj.long("windowMinutes") ?: bObj.long("window_minutes"))
                                    if (kind == WindowKind.OTHER) continue
                                    val resetMs = bObj.timestampMs("resetTime")
                                        ?: bObj.timestampMs("resetsAt")
                                        ?: bObj.timestampMs("resets_at")
                                    val id = "${bucketGroup.lowercase().replace("/", "_")}_${if (kind == WindowKind.FIVE_HOUR) "5h" else "weekly"}"
                                    val label = "$bucketGroup ${if (kind == WindowKind.FIVE_HOUR) "5h" else "주간"}"
                                    recordWindow(
                                        QuotaWindow(
                                            id = id,
                                            label = label,
                                            group = bucketGroup,
                                            kind = kind,
                                            usedPercent = usedPct.coerceIn(0.0, 100.0),
                                            resetsAtEpochMs = resetMs,
                                            resetText = bObj.str("description")
                                        )
                                    )
                                }
                            } else {
                                extractFromJson(gObj, gName, depth + 1)
                            }
                        }
                    }

                    // Shape 2: generic quota object
                    val remainingFrac = elem.obj("remaining")?.num("remainingFraction")
                        ?: elem.obj("remaining")?.num("remaining_fraction")
                        ?: elem.num("remainingFraction")
                        ?: elem.num("remaining_fraction")
                    val remainingPct = elem.num("remainingPercent") ?: elem.num("remaining_percent")
                    val usedPctDirect = elem.num("usedPercent") ?: elem.num("used_percent")
                    val usedPct = when {
                        remainingFrac != null -> (1.0 - remainingFrac.coerceIn(0.0, 1.0)) * 100.0
                        remainingPct != null -> 100.0 - remainingPct.coerceIn(0.0, 100.0)
                        usedPctDirect != null -> usedPctDirect.coerceIn(0.0, 100.0)
                        else -> null
                    }
                    if (usedPct != null) {
                        val idStr = elem.str("bucketId") ?: elem.str("id") ?: ""
                        val nameStr = elem.str("displayName") ?: elem.str("label") ?: elem.str("name") ?: ""
                        val winMinutes = elem.long("windowMinutes") ?: elem.long("window_minutes")
                        val kind = classifyWindowName("$idStr $nameStr", winMinutes)
                        if (kind != WindowKind.OTHER) {
                            val rawGroup = elem.str("group") ?: elem.str("modelGroup") ?: groupHint ?: "$idStr $nameStr"
                            val gName = normalizeAntigravityGroup(rawGroup)
                            val resetMs = elem.timestampMs("resetTime")
                                ?: elem.timestampMs("resetsAt")
                                ?: elem.timestampMs("resets_at")
                            val id = "${gName.lowercase().replace("/", "_")}_${if (kind == WindowKind.FIVE_HOUR) "5h" else "weekly"}"
                            val label = "$gName ${if (kind == WindowKind.FIVE_HOUR) "5h" else "주간"}"
                            recordWindow(
                                QuotaWindow(
                                    id = id,
                                    label = label,
                                    group = gName,
                                    kind = kind,
                                    usedPercent = usedPct.coerceIn(0.0, 100.0),
                                    resetsAtEpochMs = resetMs,
                                    resetText = elem.str("description")
                                )
                            )
                        }
                    }

                    val nextHint = elem.str("displayName")?.takeIf {
                        it.contains("gemini", ignoreCase = true) ||
                            it.contains("claude", ignoreCase = true) ||
                            it.contains("gpt", ignoreCase = true)
                    } ?: groupHint

                    for ((key, value) in elem) {
                        if (key == "groups") continue
                        extractFromJson(value, nextHint, depth + 1)
                    }
                }
            }
        }

        for (item in payloadArr) {
            val raw = (item as? JsonPrimitive)?.contentOrNull ?: continue
            val stripped = stripXssiPrefix(raw)
            val parsed = runCatching { json.parseToJsonElement(stripped) }.getOrNull() ?: continue
            extractFromJson(parsed, null, 0)
        }

        if (windowsById.isEmpty()) return null
        val windows = windowsById.values.toList()
        return ProviderQuota(
            provider = ProviderId.ANTIGRAVITY,
            status = ProviderStatus.OK,
            planLabel = planLabel ?: "Antigravity",
            sourceUsed = "agy-web",
            windows = windows,
            updatedAtEpochMs = nowEpochMs,
            limitReached = windows.any { it.clampedUsedPercent >= 100.0 }
        )
    }

    private val AGY_BUCKET_IDS = setOf("gemini-5h", "gemini-weekly", "3p-5h", "3p-weekly")

    private fun stripXssiPrefix(raw: String): String {
        val trimmed = raw.trimStart()
        return if (trimmed.startsWith(")]}'")) {
            val nl = trimmed.indexOf('\n')
            if (nl >= 0) trimmed.substring(nl + 1).trimStart() else trimmed.removePrefix(")]}'").trimStart()
        } else {
            trimmed
        }
    }

    /**
     * Extracts reset timestamp and short label from a single prose line (English or Korean).
     * Strips window-name tokens like "5-hour limit" / "5시간 한도" first so they never trigger false matches.
     */
    fun extractResetTimeFromLine(
        line: String,
        nowEpochMs: Long = System.currentTimeMillis(),
        zoneId: ZoneId = ZoneId.systemDefault()
    ): Pair<Long?, String?> {
        if (line.isBlank()) return null to null

        // Strip window title phrases so "5-hour limit" / "5시간 한도" / "7일 한도" are not mistaken for reset durations
        val sanitized = line
            .replace(Regex("""(?:5|five)[\s-]*hours?\s*(?:limit|quota|window)""", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("""7[\s-]*days?\s*(?:limit|quota|window)""", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("""5\s*시간\s*(?:한도|세션|남은\s*한도)"""), " ")
            .replace(Regex("""7\s*일\s*(?:한도|남은\s*한도)"""), " ")
            .trim()
        if (sanitized.isBlank()) return null to null

        val lower = sanitized.lowercase()

        // 1) "less than a minute" / "1분 미만" / "곧 초기화"
        if (lower.contains("less than a min") ||
            lower.contains("less than 1 min") ||
            lower.contains("under a min") ||
            lower.contains("1분 미만") ||
            lower.contains("잠시 후") ||
            lower.contains("곧 초기화") ||
            lower.contains("곧 리셋")
        ) {
            return (nowEpochMs + 60_000L) to "곧 초기화"
        }

        // 2) Explicit "refresh(es)/reset(s) in <duration>" clause
        val afterCueRegex = Regex(
            """(?:refresh(?:es)?\s+in|resets?\s+in|초기화\s*까지|리셋\s*까지|초기화\s*[:：]|리셋\s*[:：])\s*([^\.\n\)]+)""",
            RegexOption.IGNORE_CASE
        )
        afterCueRegex.find(sanitized)?.let { m ->
            val chunk = m.groupValues[1].trim()
            parseDurationToMs(chunk)?.let { durMs ->
                return (nowEpochMs + durMs) to chunk
            }
            parseAbsoluteResetToEpochMs(chunk, nowEpochMs, zoneId)?.let { absMs ->
                return absMs to chunk
            }
        }

        // 3) Absolute date / clock time BEFORE relative duration so "12월 4일" isn't mistaken for "4일" duration
        val hasCalendarOrClock = Regex("""\d{1,2}\s*월\s*\d{1,2}\s*일""").containsMatchIn(sanitized) ||
            Regex("""\b(?:[01]?\d|2[0-3]):[0-5]\d\b""").containsMatchIn(sanitized) ||
            Regex("""\b\d{1,2}(?::\d{2})?\s*(?:am|pm)\b""", RegexOption.IGNORE_CASE).containsMatchIn(sanitized) ||
            lower.contains("오전") ||
            lower.contains("오후") ||
            lower.contains("오늘") ||
            lower.contains("내일") ||
            lower.contains("today") ||
            lower.contains("tomorrow")
        val hasAbsoluteHint = hasCalendarOrClock && (
            lower.contains("refresh") ||
                lower.contains("reset") ||
                lower.contains("초기화") ||
                lower.contains("새로고침") ||
                lower.contains("리셋") ||
                lower.contains("at ") ||
                lower.contains("on ") ||
                lower.contains("오전") ||
                lower.contains("오후") ||
                lower.contains("오늘") ||
                lower.contains("내일") ||
                lower.contains("월")
            )
        if (hasAbsoluteHint) {
            parseAbsoluteResetToEpochMs(sanitized, nowEpochMs, zoneId)?.let { absMs ->
                return absMs to sanitized.trimEnd('.')
            }
        }

        // 4) Relative duration (EN/KO: "5 days, 8 hours", "2시간 47분 후 초기화", "in 45m", etc.)
        val hasDurationHint = lower.contains("refresh") ||
            lower.contains("reset") ||
            lower.contains("초기화") ||
            lower.contains("새로고침") ||
            lower.contains("리셋") ||
            lower.contains("후") ||
            lower.contains("뒤") ||
            lower.contains("남음") ||
            lower.contains(" in ") ||
            lower.startsWith("in ") ||
            Regex("""\d+\s*(?:days?|hours?|hrs?|minutes?|mins?|d\b|h\b|m\b|일|시간|분)""", RegexOption.IGNORE_CASE)
                .containsMatchIn(sanitized)

        if (hasDurationHint) {
            parseDurationToMs(sanitized)?.let { durMs ->
                return (nowEpochMs + durMs) to sanitized.trimEnd('.')
            }
        }

        // 5) Fallback absolute date/time without explicit clock (e.g., "Refreshes on Dec 4")
        if (lower.contains("refresh") || lower.contains("reset") || lower.contains("초기화") || lower.contains("새로고침") || lower.contains("리셋")) {
            parseAbsoluteResetToEpochMs(sanitized, nowEpochMs, zoneId)?.let { absMs ->
                return absMs to sanitized.trimEnd('.')
            }
        }

        return null to null
    }

    /**
     * Parses absolute date/time strings such as:
     * - "Dec 4, 3:00 PM" / "Dec 4 at 15:30" / "4 Dec, 3:00 PM"
     * - "12월 4일 오후 3:00" / "2026. 12. 4. 15:00" / "12/4 15:00"
     * - "tomorrow at 2:30 AM" / "내일 오전 2:30" / "at 5:30 PM" / "오후 5:30"
     */
    fun parseAbsoluteResetToEpochMs(
        raw: String?,
        nowEpochMs: Long = System.currentTimeMillis(),
        zoneId: ZoneId = ZoneId.systemDefault()
    ): Long? {
        if (raw.isNullOrBlank()) return null
        val text = raw.trim()
        val nowZdt = ZonedDateTime.ofInstant(Instant.ofEpochMilli(nowEpochMs), zoneId)

        // Extract clock time (HH:mm with optional AM/PM or 오전/오후)
        val clockTime = parseClockTime(text)

        // 1) Korean "M월 D일"
        Regex("""(\d{1,2})\s*월\s*(\d{1,2})\s*일""").find(text)?.let { m ->
            val month = m.groupValues[1].toIntOrNull()
            val day = m.groupValues[2].toIntOrNull()
            if (month in 1..12 && day in 1..31) {
                return resolveMonthDayTime(nowZdt, month!!, day!!, clockTime ?: LocalTime.MIDNIGHT)
            }
        }

        // 2) English Month + Day ("Dec 4" / "December 4") or Day + Month ("4 Dec")
        val months = mapOf(
            "jan" to 1, "january" to 1,
            "feb" to 2, "february" to 2,
            "mar" to 3, "march" to 3,
            "apr" to 4, "april" to 4,
            "may" to 5,
            "jun" to 6, "june" to 6,
            "jul" to 7, "july" to 7,
            "aug" to 8, "august" to 8,
            "sep" to 9, "sept" to 9, "september" to 9,
            "oct" to 10, "october" to 10,
            "nov" to 11, "november" to 11,
            "dec" to 12, "december" to 12
        )
        val monthPattern = months.keys.sortedByDescending { it.length }.joinToString("|")
        Regex("""\b($monthPattern)\.?\s+(\d{1,2})\b""", RegexOption.IGNORE_CASE).find(text)?.let { m ->
            val month = months[m.groupValues[1].lowercase()]
            val day = m.groupValues[2].toIntOrNull()
            if (month != null && day in 1..31) {
                return resolveMonthDayTime(nowZdt, month, day!!, clockTime ?: LocalTime.MIDNIGHT)
            }
        }
        Regex("""\b(\d{1,2})\s+($monthPattern)\.?\b""", RegexOption.IGNORE_CASE).find(text)?.let { m ->
            val day = m.groupValues[1].toIntOrNull()
            val month = months[m.groupValues[2].lowercase()]
            if (month != null && day in 1..31) {
                return resolveMonthDayTime(nowZdt, month, day!!, clockTime ?: LocalTime.MIDNIGHT)
            }
        }

        // 3) Numeric "YYYY. M. D" or "M/D" with clock time
        Regex("""(?:(\d{4})\s*[./-]\s*)?(\d{1,2})\s*[./-]\s*(\d{1,2})""").find(text)?.let { m ->
            val year = m.groupValues[1].toIntOrNull()
            val month = m.groupValues[2].toIntOrNull()
            val day = m.groupValues[3].toIntOrNull()
            if (month in 1..12 && day in 1..31 && (year != null || clockTime != null)) {
                return if (year != null) {
                    runCatching {
                        ZonedDateTime.of(LocalDate.of(year, month!!, day!!), clockTime ?: LocalTime.MIDNIGHT, zoneId)
                            .toInstant().toEpochMilli()
                    }.getOrNull()
                } else {
                    resolveMonthDayTime(nowZdt, month!!, day!!, clockTime ?: LocalTime.MIDNIGHT)
                }
            }
        }

        // 4) Clock time only (with optional today/tomorrow/오늘/내일)
        if (clockTime != null) {
            val lower = text.lowercase()
            val baseDate = when {
                lower.contains("tomorrow") || lower.contains("내일") -> nowZdt.toLocalDate().plusDays(1)
                lower.contains("today") || lower.contains("오늘") -> nowZdt.toLocalDate()
                else -> {
                    val candidateToday = ZonedDateTime.of(nowZdt.toLocalDate(), clockTime, zoneId)
                    if (candidateToday.toInstant().toEpochMilli() > nowEpochMs) {
                        nowZdt.toLocalDate()
                    } else {
                        nowZdt.toLocalDate().plusDays(1)
                    }
                }
            }
            return ZonedDateTime.of(baseDate, clockTime, zoneId).toInstant().toEpochMilli()
        }

        return null
    }

    private fun parseClockTime(text: String): LocalTime? {
        // Korean "오전/오후 H:mm" or "오전/오후 H시 M분"
        Regex("""(오전|오후)\s*(\d{1,2})\s*(?::|시)\s*(\d{1,2})?""").find(text)?.let { m ->
            val isPm = m.groupValues[1] == "오후"
            var hour = m.groupValues[2].toIntOrNull() ?: return@let
            val minute = m.groupValues[3].toIntOrNull() ?: 0
            if (hour in 1..12 && minute in 0..59) {
                hour = when {
                    isPm && hour < 12 -> hour + 12
                    !isPm && hour == 12 -> 0
                    else -> hour
                }
                return LocalTime.of(hour, minute)
            }
        }
        // English "H:mm AM/PM" or "H AM/PM"
        Regex("""\b(\d{1,2})(?::(\d{2}))?\s*(am|pm)\b""", RegexOption.IGNORE_CASE).find(text)?.let { m ->
            var hour = m.groupValues[1].toIntOrNull() ?: return@let
            val minute = m.groupValues[2].toIntOrNull() ?: 0
            val isPm = m.groupValues[3].equals("pm", ignoreCase = true)
            if (hour in 1..12 && minute in 0..59) {
                hour = when {
                    isPm && hour < 12 -> hour + 12
                    !isPm && hour == 12 -> 0
                    else -> hour
                }
                return LocalTime.of(hour, minute)
            }
        }
        // 24-hour "HH:mm"
        Regex("""\b([01]?\d|2[0-3]):([0-5]\d)\b""").find(text)?.let { m ->
            val hour = m.groupValues[1].toIntOrNull() ?: return@let
            val minute = m.groupValues[2].toIntOrNull() ?: return@let
            return LocalTime.of(hour, minute)
        }
        return null
    }

    private fun resolveMonthDayTime(nowZdt: ZonedDateTime, month: Int, day: Int, time: LocalTime): Long? {
        val candidateThisYear = runCatching {
            ZonedDateTime.of(LocalDateTime.of(LocalDate.of(nowZdt.year, month, day), time), nowZdt.zone)
        }.getOrNull() ?: return null
        val adjusted = if (candidateThisYear.isBefore(nowZdt.minusHours(12))) {
            runCatching {
                ZonedDateTime.of(LocalDateTime.of(LocalDate.of(nowZdt.year + 1, month, day), time), nowZdt.zone)
            }.getOrDefault(candidateThisYear)
        } else {
            candidateThisYear
        }
        return adjusted.toInstant().toEpochMilli()
    }

    fun parseDurationToMs(raw: String?): Long? {
        if (raw.isNullOrBlank()) return null
        var totalMs = 0L
        var matched = false

        val dayMatch = Regex("""(\d+)\s*(?:days?|d\b)""", RegexOption.IGNORE_CASE).find(raw)
            ?: Regex("""(\d+)\s*일""").find(raw)
        dayMatch?.let {
            totalMs += it.groupValues[1].toLong() * 86_400_000L
            matched = true
        }

        val hourMatch = Regex("""(\d+)\s*(?:hours?|hrs?|h\b)""", RegexOption.IGNORE_CASE).find(raw)
            ?: Regex("""(\d+)\s*시간""").find(raw)
        hourMatch?.let {
            totalMs += it.groupValues[1].toLong() * 3_600_000L
            matched = true
        }

        val minMatch = Regex("""(\d+)\s*(?:minutes?|mins?|m\b)""", RegexOption.IGNORE_CASE).find(raw)
            ?: Regex("""(\d+)\s*분""").find(raw)
        minMatch?.let {
            totalMs += it.groupValues[1].toLong() * 60_000L
            matched = true
        }

        return if (matched && totalMs > 0L) totalMs else null
    }

    private fun JsonObject.timestampMs(key: String): Long? {
        val elem = this[key] as? JsonPrimitive ?: return null
        if (elem is JsonNull) return null
        return if (elem.isString) {
            TimeFormatter.parseTimestampToEpochMs(elem.content)
        } else {
            elem.doubleOrNull?.let { num ->
                if (num <= 0) null
                else if (num > 1_000_000_000_000.0) num.toLong()
                else (num * 1000.0).toLong()
            }
        }
    }
}
