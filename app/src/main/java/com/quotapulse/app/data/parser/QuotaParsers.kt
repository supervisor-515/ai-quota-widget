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
            errorMessage = if (windows.isEmpty() && rateLimit == null) "사용량 윈도우 정보가 없습니다" else null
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
            errorMessage = if (windows.isEmpty()) "Claude 구독 한도 정보가 없습니다 (Free 플랜이거나 만료됨)" else null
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
        val windows = mutableListOf<QuotaWindow>()
        var currentGroup = "Gemini"

        val lines = rawText.lines().map { it.trim() }.filter { it.isNotBlank() }
        val pctRegex = Regex("""(\d+(?:\.\d+)?)\s*%""")
        val resetRegex = Regex("""(?:resets?\s+in|리셋|남음)\s*[:：]?\s*((?:\d+\s*[d일]\s*)?(?:\d+\s*[h시간]\s*)?(?:\d+\s*[m분])?)""", RegexOption.IGNORE_CASE)

        fun addOrReplace(group: String, kind: WindowKind, pct: Double, resetMs: Long?) {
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
                    resetsAtEpochMs = resetMs
                )
            )
        }

        for (line in lines) {
            val lower = line.lowercase()
            if (lower.contains("claude") || lower.contains("gpt")) {
                currentGroup = "Claude/GPT"
            } else if (lower.contains("gemini")) {
                currentGroup = "Gemini"
            }

            // Split inline comma-separated clauses like "Weekly 99.7% (resets in 104h 26m), Five Hour 100%"
            val clauses = line.split(",", "|", "·")
            for (clause in clauses) {
                val cLower = clause.lowercase()
                val pctMatch = pctRegex.find(clause) ?: continue
                val pct = pctMatch.groupValues[1].toDoubleOrNull() ?: continue
                val resetDur = resetRegex.find(clause)?.groupValues?.getOrNull(1)
                val resetMs = parseDurationToMs(resetDur)?.let { nowEpochMs + it }

                val kind = when {
                    cLower.contains("week") || cLower.contains("7d") || cLower.contains("주간") || cLower.contains("7일") -> WindowKind.WEEKLY
                    cLower.contains("5h") || cLower.contains("five") || cLower.contains("session") || cLower.contains("5시간") -> WindowKind.FIVE_HOUR
                    else -> continue
                }
                addOrReplace(currentGroup, kind, pct, resetMs)
            }
        }

        if (windows.isEmpty()) return null
        return ProviderQuota(
            provider = ProviderId.ANTIGRAVITY,
            status = ProviderStatus.OK,
            planLabel = "수동/붙여넣기",
            sourceUsed = "manual",
            windows = windows,
            updatedAtEpochMs = nowEpochMs,
            limitReached = windows.any { it.clampedUsedPercent >= 100.0 }
        )
    }

    /**
     * Parses rendered innerText from https://antigravity.google.com/remote?settingsOpen=true&settingsScreen=Models
     * Example text:
     *   Plan
     *   Your plan: Google AI Pro
     *   Gemini Models
     *   Weekly Limit Remaining
     *   You have used some of your weekly limit, it will fully refresh in 5 days, 8 hours.
     *   73%
     *   Five Hour Limit Remaining
     *   You have used some of your 5-hour limit, it will fully refresh in 2 hours, 47 minutes.
     *   79%
     *   Claude and GPT models
     *   Weekly Limit Remaining
     *   100%
     *   Five Hour Limit Remaining
     *   100%
     */
    fun parseAntigravityWebPageText(
        pageText: String,
        nowEpochMs: Long = System.currentTimeMillis()
    ): ProviderQuota? {
        if (pageText.isBlank()) return null

        val lines = pageText.lines().map { it.trim() }.filter { it.isNotBlank() }
        var planLabel: String? = null
        var currentGroup: String? = null
        var pendingKind: WindowKind? = null
        var pendingResetMs: Long? = null
        var pendingResetText: String? = null

        val windows = mutableListOf<QuotaWindow>()
        val pctRegex = Regex("""(\d+(?:\.\d+)?)\s*%""")
        val planRegex = Regex("""(?:Your plan|내 플랜|현재 플랜)\s*[:：]\s*(.+)""", RegexOption.IGNORE_CASE)
        val refreshRegex = Regex(
            """(?:refresh\s+in|resets?\s+in|초기화|리셋)\s*[:：]?\s*([^\.\n]+)""",
            RegexOption.IGNORE_CASE
        )

        fun commitWindow(group: String, kind: WindowKind, remainingPct: Double, resetMs: Long?, resetText: String?) {
            val clampedRem = remainingPct.coerceIn(0.0, 100.0)
            val used = (100.0 - clampedRem).coerceIn(0.0, 100.0)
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

            // Plan line
            val planMatch = planRegex.find(line)
            if (planMatch != null) {
                planLabel = planMatch.groupValues[1].trim().take(40)
                continue
            }

            // Group headers
            if (lower.startsWith("gemini model") || lower == "gemini" || lower.startsWith("gemini group")) {
                currentGroup = "Gemini"
                pendingKind = null
                pendingResetMs = null
                pendingResetText = null
                continue
            }
            if ((lower.contains("claude") && lower.contains("gpt")) ||
                lower.startsWith("claude and gpt") ||
                lower.startsWith("claude/gpt") ||
                lower.startsWith("claude + gpt")
            ) {
                currentGroup = "Claude/GPT"
                pendingKind = null
                pendingResetMs = null
                pendingResetText = null
                continue
            }

            if (currentGroup == null) continue

            // Window heading lines
            val isWeeklyHeading = lower.contains("weekly limit") || lower.contains("주간 한도")
            val isFiveHourHeading = lower.contains("five hour limit") || lower.contains("5-hour limit") || lower.contains("5시간 한도")

            if (isWeeklyHeading || isFiveHourHeading) {
                pendingKind = if (isWeeklyHeading) WindowKind.WEEKLY else WindowKind.FIVE_HOUR
                pendingResetMs = null
                pendingResetText = null
                // Check if percentage is on the very same line
                pctRegex.find(line)?.let { m ->
                    val pct = m.groupValues[1].toDoubleOrNull()
                    if (pct != null) {
                        val resetIn = refreshRegex.find(line)?.groupValues?.getOrNull(1)
                        val rMs = parseDurationToMs(resetIn)?.let { nowEpochMs + it }
                        commitWindow(currentGroup, pendingKind!!, pct, rMs, resetIn?.trim())
                        pendingKind = null
                    }
                }
                continue
            }

            if (pendingKind != null) {
                // Capture refresh duration prose (may wrap across lines, e.g. "will fully refresh in 5 days, 8 hours.")
                refreshRegex.find(line)?.let { m ->
                    val durText = m.groupValues[1].trim()
                    val durMs = parseDurationToMs(durText)
                    if (durMs != null) {
                        pendingResetMs = nowEpochMs + durMs
                        pendingResetText = durText
                    }
                }
                // Also handle lines containing duration even if "refresh in" was on the previous line
                if (pendingResetMs == null) {
                    val durMs = parseDurationToMs(line)
                    if (durMs != null && (lower.contains("day") || lower.contains("hour") || lower.contains("min") || lower.contains("시간") || lower.contains("분") || lower.contains("일"))) {
                        pendingResetMs = nowEpochMs + durMs
                        pendingResetText = line.trim().trimEnd('.')
                    }
                }

                // Capture percentage value
                pctRegex.find(line)?.let { m ->
                    val pct = m.groupValues[1].toDoubleOrNull()
                    if (pct != null) {
                        commitWindow(currentGroup, pendingKind!!, pct, pendingResetMs, pendingResetText)
                        pendingKind = null
                        pendingResetMs = null
                        pendingResetText = null
                    }
                }
            }
        }

        if (windows.isEmpty()) return null
        return ProviderQuota(
            provider = ProviderId.ANTIGRAVITY,
            status = ProviderStatus.OK,
            planLabel = planLabel ?: "Antigravity Web",
            sourceUsed = "agy-web",
            windows = windows,
            updatedAtEpochMs = nowEpochMs,
            limitReached = windows.any { it.clampedUsedPercent >= 100.0 }
        )
    }

    fun parseDurationToMs(raw: String?): Long? {
        if (raw.isNullOrBlank()) return null
        var totalMs = 0L
        var matched = false
        Regex("""(\d+)\s*(?:days?|d|일)\b""", RegexOption.IGNORE_CASE).find(raw)?.let {
            totalMs += it.groupValues[1].toLong() * 86_400_000L
            matched = true
        }
        Regex("""(\d+)\s*(?:hours?|hrs?|h|시간)\b""", RegexOption.IGNORE_CASE).find(raw)?.let {
            totalMs += it.groupValues[1].toLong() * 3_600_000L
            matched = true
        }
        Regex("""(\d+)\s*(?:minutes?|mins?|m|분)\b""", RegexOption.IGNORE_CASE).find(raw)?.let {
            totalMs += it.groupValues[1].toLong() * 60_000L
            matched = true
        }
        // Korean units don't use ASCII word boundaries consistently, fallback check without \b
        if (!matched) {
            Regex("""(\d+)\s*일""").find(raw)?.let {
                totalMs += it.groupValues[1].toLong() * 86_400_000L
                matched = true
            }
            Regex("""(\d+)\s*시간""").find(raw)?.let {
                totalMs += it.groupValues[1].toLong() * 3_600_000L
                matched = true
            }
            Regex("""(\d+)\s*분""").find(raw)?.let {
                totalMs += it.groupValues[1].toLong() * 60_000L
                matched = true
            }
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
