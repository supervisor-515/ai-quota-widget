package com.quotapulse.app.data.parser

import com.quotapulse.app.data.model.ProviderId
import com.quotapulse.app.data.model.ProviderStatus
import com.quotapulse.app.data.model.WindowKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QuotaParsersTest {

    @Test
    fun parseCodexWhamUsage_plusPlan_maps5hAndWeeklyByDuration() {
        val body = """
            {
              "email": "dev@example.com",
              "plan_type": "plus",
              "rate_limit": {
                "allowed": true,
                "limit_reached": false,
                "primary_window": {
                  "used_percent": 32,
                  "limit_window_seconds": 18000,
                  "reset_after_seconds": 7200,
                  "reset_at": 1790000000
                },
                "secondary_window": {
                  "used_percent": 65,
                  "limit_window_seconds": 604800,
                  "reset_after_seconds": 400000,
                  "reset_at": 1790400000
                }
              }
            }
        """.trimIndent()

        val quota = QuotaParsers.parseCodexWhamUsage(body, "oauth", nowEpochMs = 1789992800_000L)
        assertEquals(ProviderStatus.OK, quota.status)
        assertEquals("Plus", quota.planLabel)
        assertEquals("dev@example.com", quota.accountLabel)

        val w5h = quota.windowFor(WindowKind.FIVE_HOUR)
        val w7d = quota.windowFor(WindowKind.WEEKLY)
        assertNotNull(w5h)
        assertNotNull(w7d)
        assertEquals(32.0, w5h!!.usedPercent, 0.01)
        assertEquals(68.0, w5h.remainingPercent, 0.01)
        assertEquals(1790000000_000L, w5h.resetsAtEpochMs)
        assertEquals(65.0, w7d!!.usedPercent, 0.01)
    }

    @Test
    fun parseCodexWhamUsage_teamPlan_primaryIsWeeklyOnly() {
        val body = """
            {
              "plan_type": "team",
              "rate_limit": {
                "allowed": true,
                "limit_reached": false,
                "primary_window": {
                  "used_percent": 108,
                  "limit_window_seconds": 604800,
                  "reset_at": 1790500000
                },
                "secondary_window": null
              }
            }
        """.trimIndent()

        val quota = QuotaParsers.parseCodexWhamUsage(body, "web-cookie")
        assertEquals(ProviderStatus.OK, quota.status)
        assertNull(quota.windowFor(WindowKind.FIVE_HOUR))
        val weekly = quota.windowFor(WindowKind.WEEKLY)
        assertNotNull(weekly)
        assertEquals(100.0, weekly!!.clampedUsedPercent, 0.01) // clamped from 108
    }

    @Test
    fun parseClaudeUsage_standardAndUltraPlans() {
        val body = """
            {
              "five_hour": {
                "utilization": 41.5,
                "resets_at": "2026-11-28T05:00:00Z"
              },
              "seven_day": {
                "utilization": 78.0,
                "resets_at": "2026-12-03T00:00:00Z"
              },
              "seven_day_opus": {
                "utilization": 0,
                "resets_at": null
              },
              "seven_day_sonnet": {
                "utilization": 22.0,
                "resets_at": "2026-12-03T00:00:00Z"
              }
            }
        """.trimIndent()

        val quota = QuotaParsers.parseClaudeUsage(body, "web-cookie", planLabel = "Max")
        assertEquals(ProviderStatus.OK, quota.status)
        assertEquals(41.5, quota.windowFor(WindowKind.FIVE_HOUR)!!.usedPercent, 0.01)
        assertEquals(78.0, quota.windowFor(WindowKind.WEEKLY)!!.usedPercent, 0.01)
        // Opus with 0% and null resets_at should be skipped, Sonnet kept
        assertEquals(3, quota.windows.size)
        assertTrue(quota.windows.any { it.id == "claude_sonnet_weekly" })
    }

    @Test
    fun parseClaudeOrganizations_extractsUuidAndPlan() {
        val body = """
            [
              {
                "uuid": "org-1234-abcd",
                "name": "Personal",
                "capabilities": ["chat", "claude_max"]
              }
            ]
        """.trimIndent()

        val parsed = QuotaParsers.parseClaudeOrganizationId(body)
        assertNotNull(parsed)
        assertEquals("org-1234-abcd", parsed!!.first)
        assertEquals("Max", parsed.second)
    }

    @Test
    fun parseBridgeResponse_parsesQuotaPulseAndAntigravityGroups() {
        val body = """
            {
              "schemaVersion": 1,
              "generatedAt": "2026-11-28T04:00:00Z",
              "providers": [
                {
                  "id": "codex",
                  "status": "OK",
                  "plan": "Plus",
                  "source": "bridge",
                  "windows": [
                    {"id": "codex_5h", "label": "5시간", "kind": "FIVE_HOUR", "usedPercent": 15.0, "resetsAt": "2026-11-28T07:00:00Z"},
                    {"id": "codex_weekly", "label": "주간", "kind": "WEEKLY", "usedPercent": 40.0, "resetsAt": "2026-12-02T00:00:00Z"}
                  ]
                },
                {
                  "id": "antigravity",
                  "status": "OK",
                  "plan": "Google AI Pro",
                  "source": "agy-local",
                  "windows": [
                    {"id": "gemini-5h", "label": "Gemini Session", "group": "Gemini", "windowMinutes": 300, "remainingPercent": 82.0},
                    {"id": "gemini-weekly", "label": "Gemini Weekly", "group": "Gemini", "windowMinutes": 10080, "remainingPercent": 70.0},
                    {"id": "claude-5h", "label": "Claude + GPT Session", "group": "Claude/GPT", "windowMinutes": 300, "remainingPercent": 12.0},
                    {"id": "claude-weekly", "label": "Claude + GPT Weekly", "group": "Claude/GPT", "windowMinutes": 10080, "remainingPercent": 45.0}
                  ]
                }
              ]
            }
        """.trimIndent()

        val map = QuotaParsers.parseBridgeResponse(body)
        assertEquals(2, map.size)

        val agy = map[ProviderId.ANTIGRAVITY]!!
        assertEquals(ProviderStatus.OK, agy.status)
        assertEquals(listOf("Gemini", "Claude/GPT"), agy.antigravityGroups())

        val gemini5h = agy.windowFor(WindowKind.FIVE_HOUR, "Gemini")!!
        val cg5h = agy.windowFor(WindowKind.FIVE_HOUR, "Claude/GPT")!!
        val worst5h = agy.windowFor(WindowKind.FIVE_HOUR)!!

        assertEquals(18.0, gemini5h.usedPercent, 0.01)
        assertEquals(88.0, cg5h.usedPercent, 0.01)
        // Combined summary picks the most constrained group (Claude/GPT at 88% used)
        assertEquals(88.0, worst5h.usedPercent, 0.01)
    }

    @Test
    fun parseAntigravityTextPaste_parsesGroupsAndResetTimers() {
        val sample = """
            Gemini group: Weekly 99.5% (resets in 104h 26m), Five Hour 80% (resets in 3h 10m)
            Claude/GPT group: Weekly 64% (resets in 2d 5h), Five Hour 15% (resets in 45m)
        """.trimIndent()

        val now = 1_790_000_000_000L
        val quota = QuotaParsers.parseAntigravityTextPaste(sample, inputIsRemaining = true, nowEpochMs = now)
        assertNotNull(quota)
        assertEquals(ProviderStatus.OK, quota!!.status)
        assertEquals(4, quota.windows.size)

        val g5 = quota.windowFor(WindowKind.FIVE_HOUR, "Gemini")!!
        val cg5 = quota.windowFor(WindowKind.FIVE_HOUR, "Claude/GPT")!!
        assertEquals(20.0, g5.usedPercent, 0.01) // 80% remaining -> 20% used
        assertEquals(85.0, cg5.usedPercent, 0.01) // 15% remaining -> 85% used
        assertEquals(now + 45 * 60_000L, cg5.resetsAtEpochMs)

        // When reset timestamp elapses offline, auto-reset projects usage back to 0% (100% remaining)
        val afterReset = quota.withAutoResetApplied(now + 46 * 60_000L)
        assertEquals(0.0, afterReset.windowFor(WindowKind.FIVE_HOUR, "Claude/GPT")!!.usedPercent, 0.01)
        assertEquals(20.0, afterReset.windowFor(WindowKind.FIVE_HOUR, "Gemini")!!.usedPercent, 0.01)
    }

    @Test
    fun parseAntigravityWebPageText_matchesRealRemoteModelsScreen() {
        val pageText = """
            Back
            Plan
            Your plan: Google AI Pro
            You can upgrade to a Google AI Ultra plan to receive higher rate limits.
            Upgrade
            Gemini Models
            Weekly Limit Remaining
            You have used some of your weekly limit, it
            will fully refresh in 5 days, 8 hours.
            73%
            Five Hour Limit Remaining
            You have used some of your 5-hour limit, it
            will fully refresh in 2 hours, 47 minutes.
            79%
            Claude and GPT models
            Weekly Limit Remaining
            100%
            Five Hour Limit Remaining
            100%
        """.trimIndent()

        val now = 1_790_000_000_000L
        val quota = QuotaParsers.parseAntigravityWebPageText(pageText, nowEpochMs = now)
        assertNotNull(quota)
        assertEquals(ProviderStatus.OK, quota!!.status)
        assertEquals("Google AI Pro", quota.planLabel)
        assertEquals("agy-web", quota.sourceUsed)
        assertEquals(4, quota.windows.size)

        val gem7d = quota.windowFor(WindowKind.WEEKLY, "Gemini")!!
        val gem5h = quota.windowFor(WindowKind.FIVE_HOUR, "Gemini")!!
        val cg7d = quota.windowFor(WindowKind.WEEKLY, "Claude/GPT")!!
        val cg5h = quota.windowFor(WindowKind.FIVE_HOUR, "Claude/GPT")!!

        assertEquals(73.0, gem7d.remainingPercent, 0.01)
        assertEquals(27.0, gem7d.usedPercent, 0.01)
        assertEquals(now + (5L * 24 + 8L) * 3_600_000L, gem7d.resetsAtEpochMs)

        assertEquals(79.0, gem5h.remainingPercent, 0.01)
        assertEquals(21.0, gem5h.usedPercent, 0.01)
        assertEquals(now + (2L * 60 + 47L) * 60_000L, gem5h.resetsAtEpochMs)

        assertEquals(100.0, cg7d.remainingPercent, 0.01)
        assertEquals(100.0, cg5h.remainingPercent, 0.01)
    }

    @Test
    fun parseAntigravityWebPageText_handlesOrchestratorSectionAboveQuota() {
        val pageText = """
            Back
            Models & Usage
            Manage your model quota and credits.
            Plan
            Your plan: Google AI Pro
            You can upgrade to a Google AI Ultra plan to receive higher rate limits.
            Upgrade to AI Ultra
            Orchestrator Settings
            Choose the models Orchestrator uses. A larger, smarter orchestrator model with a faster, cheaper executor gives high quality for fewer tokens.
            Orchestrator Model
            Plans the work, makes design decisions, and reviews the result. Pick a top-tier model. You can also pick one per conversation from the Orchestrator row in the model menu.
            Gemini Neon High
            Executor Model
            Carries out the plan: searches, edits, builds, and tests. Pick a faster, cheaper model.
            Gemini Helium High
            Gemini Models
            Weekly Limit Remaining
            You have used some of your weekly limit, it will fully refresh in 10 hours, 18 minutes.
            4%
            Five Hour Limit Remaining
            100%
            Claude and GPT models
            Weekly Limit Remaining
            100%
            Five Hour Limit Remaining
            100%
        """.trimIndent()

        val now = 1_790_000_000_000L
        val quota = QuotaParsers.parseAntigravityWebPageText(pageText, nowEpochMs = now)
        assertNotNull(quota)
        assertEquals("Google AI Pro", quota!!.planLabel)
        assertEquals(4, quota.windows.size)
        val gem7d = quota.windowFor(WindowKind.WEEKLY, "Gemini")!!
        assertEquals(4.0, gem7d.remainingPercent, 0.01)
        assertEquals(now + (10L * 60 + 18L) * 60_000L, gem7d.resetsAtEpochMs)
        assertEquals(100.0, quota.windowFor(WindowKind.FIVE_HOUR, "Gemini")!!.remainingPercent, 0.01)
        assertEquals(100.0, quota.windowFor(WindowKind.WEEKLY, "Claude/GPT")!!.remainingPercent, 0.01)
        assertEquals(100.0, quota.windowFor(WindowKind.FIVE_HOUR, "Claude/GPT")!!.remainingPercent, 0.01)
    }

    @Test
    fun parseAntigravityWebPageText_capturesResetWhenPercentAppearsBeforeDescription() {
        val pageText = """
            Gemini Models
            Weekly Limit Remaining
            73%
            Refreshes in 5 days, 8 hours.
            Five Hour Limit Remaining
            79%
            Refreshes in 2 hours, 47 minutes.
            Claude and GPT models
            Weekly Limit Remaining
            60%
            Resets in 3d 4h
            Five Hour Limit Remaining
            40%
            Resets in 1h 15m
        """.trimIndent()

        val now = 1_790_000_000_000L
        val quota = QuotaParsers.parseAntigravityWebPageText(pageText, nowEpochMs = now)
        assertNotNull(quota)

        assertEquals(now + (5L * 24 + 8L) * 3_600_000L, quota!!.windowFor(WindowKind.WEEKLY, "Gemini")!!.resetsAtEpochMs)
        assertEquals(now + (2L * 60 + 47L) * 60_000L, quota.windowFor(WindowKind.FIVE_HOUR, "Gemini")!!.resetsAtEpochMs)
        assertEquals(now + (3L * 24 + 4L) * 3_600_000L, quota.windowFor(WindowKind.WEEKLY, "Claude/GPT")!!.resetsAtEpochMs)
        assertEquals(now + (1L * 60 + 15L) * 60_000L, quota.windowFor(WindowKind.FIVE_HOUR, "Claude/GPT")!!.resetsAtEpochMs)
    }

    @Test
    fun parseAntigravityWebPageText_singleLineProseParagraphsDoNotSwallowResetTimes() {
        // Real browser innerText does NOT wrap <p> tags with newlines — the whole sentence is one line!
        val pageText = """
            Plan
            Your plan: Google AI Pro
            Gemini Models
            Weekly Limit Remaining
            You have used some of your weekly limit, it will fully refresh in 5 days, 8 hours.
            73%
            Five Hour Limit Remaining
            You have used some of your 5-hour limit, it will fully refresh in 2 hours, 47 minutes.
            79%
            Claude and GPT models
            Weekly Limit Remaining
            100%
            Five Hour Limit Remaining
            100%
        """.trimIndent()

        val now = 1_790_000_000_000L
        val quota = QuotaParsers.parseAntigravityWebPageText(pageText, nowEpochMs = now)
        assertNotNull(quota)

        assertEquals(now + (5L * 24 + 8L) * 3_600_000L, quota!!.windowFor(WindowKind.WEEKLY, "Gemini")!!.resetsAtEpochMs)
        assertEquals(now + (2L * 60 + 47L) * 60_000L, quota.windowFor(WindowKind.FIVE_HOUR, "Gemini")!!.resetsAtEpochMs)
    }

    @Test
    fun parseAntigravityWebPageText_parsesKoreanAndAbsoluteResetTimes() {
        val pageText = """
            내 플랜: Google AI Pro
            Gemini 모델
            주간 한도 남음
            70%
            주간 한도의 일부를 사용했으며 5일 8시간 후에 완전히 초기화됩니다.
            5시간 한도 남음
            5시간 한도의 일부를 사용했으며 2시간 47분 후에 새로고침됩니다.
            85%
            Claude 및 GPT 모델
            주간 한도 남음
            50%
            12월 4일 오후 3:00에 초기화
            5시간 한도 남음
            90%
            Refreshes at 5:30 PM
        """.trimIndent()

        val zone = java.time.ZoneId.of("Asia/Seoul")
        val now = java.time.ZonedDateTime.of(2026, 11, 29, 14, 0, 0, 0, zone).toInstant().toEpochMilli()
        val quota = QuotaParsers.parseAntigravityWebPageText(pageText, nowEpochMs = now, zoneId = zone)
        assertNotNull(quota)
        assertEquals("Google AI Pro", quota!!.planLabel)

        val g7 = quota.windowFor(WindowKind.WEEKLY, "Gemini")!!
        val g5 = quota.windowFor(WindowKind.FIVE_HOUR, "Gemini")!!
        val cg7 = quota.windowFor(WindowKind.WEEKLY, "Claude/GPT")!!
        val cg5 = quota.windowFor(WindowKind.FIVE_HOUR, "Claude/GPT")!!

        assertEquals(now + (5L * 24 + 8L) * 3_600_000L, g7.resetsAtEpochMs)
        assertEquals(now + (2L * 60 + 47L) * 60_000L, g5.resetsAtEpochMs)
        assertEquals(
            java.time.ZonedDateTime.of(2026, 12, 4, 15, 0, 0, 0, zone).toInstant().toEpochMilli(),
            cg7.resetsAtEpochMs
        )
        assertEquals(
            java.time.ZonedDateTime.of(2026, 11, 29, 17, 30, 0, 0, zone).toInstant().toEpochMilli(),
            cg5.resetsAtEpochMs
        )
    }

    @Test
    fun parseAntigravityWebPageText_handlesSplitPercentAndNarrowSpaces() {
        val pageText = "Gemini Models\n" +
            "Weekly Limit Remaining\n" +
            "73\n%\n" +
            "Refreshes at 5:30\u202FPM\n" +
            "Five Hour Limit Remaining\n" +
            "82\u00A0%\n" +
            "Resets in 1\u00A0hour,\u202F20\u00A0minutes"

        val zone = java.time.ZoneId.of("Asia/Seoul")
        val now = java.time.ZonedDateTime.of(2026, 11, 29, 14, 0, 0, 0, zone).toInstant().toEpochMilli()
        val quota = QuotaParsers.parseAntigravityWebPageText(pageText, nowEpochMs = now, zoneId = zone)
        assertNotNull(quota)

        val g7 = quota!!.windowFor(WindowKind.WEEKLY, "Gemini")!!
        val g5 = quota.windowFor(WindowKind.FIVE_HOUR, "Gemini")!!
        assertEquals(73.0, g7.remainingPercent, 0.01)
        assertEquals(
            java.time.ZonedDateTime.of(2026, 11, 29, 17, 30, 0, 0, zone).toInstant().toEpochMilli(),
            g7.resetsAtEpochMs
        )
        assertEquals(82.0, g5.remainingPercent, 0.01)
        assertEquals(now + 80L * 60_000L, g5.resetsAtEpochMs)
    }

    @Test
    fun parseAntigravityWebPageText_handlesExpandedHeadingsAndUsedSemantics() {
        val pageText = """
            Orchestrator Settings
            Orchestrator Model
            Gemini Neon High
            Executor Model
            Gemini Helium High
            Gemini Quota
            Weekly usage
            25%
            5-hour quota
            80%
            Third-party models
            Weekly Limit Remaining
            60%
        """.trimIndent()

        val quota = QuotaParsers.parseAntigravityWebPageText(pageText)
        assertNotNull(quota)
        assertEquals(3, quota!!.windows.size)

        val g7 = quota.windowFor(WindowKind.WEEKLY, "Gemini")!!
        val g5 = quota.windowFor(WindowKind.FIVE_HOUR, "Gemini")!!
        val tp7 = quota.windowFor(WindowKind.WEEKLY, "Claude/GPT")!!

        // "Weekly usage" contains "used"? No — only "used"/"사용됨" switches to used semantics.
        assertEquals(75.0, g7.usedPercent, 0.01)
        assertEquals(80.0, g5.remainingPercent, 0.01)
        assertEquals(60.0, tp7.remainingPercent, 0.01)
    }

    @Test
    fun parseAntigravityWebPageText_handlesUsedHeadingSemantics() {
        val pageText = """
            Gemini Models
            Weekly Limit Used
            30%
            Five Hour Limit Remaining
            90%
        """.trimIndent()

        val quota = QuotaParsers.parseAntigravityWebPageText(pageText)
        assertNotNull(quota)
        assertEquals(30.0, quota!!.windowFor(WindowKind.WEEKLY, "Gemini")!!.usedPercent, 0.01)
        assertEquals(70.0, quota.windowFor(WindowKind.WEEKLY, "Gemini")!!.remainingPercent, 0.01)
        assertEquals(10.0, quota.windowFor(WindowKind.FIVE_HOUR, "Gemini")!!.usedPercent, 0.01)
    }

    @Test
    fun parseAntigravityNetworkPayloads_parsesXssiGroupsAndBatchexecuteAndIgnoresNonQuota() {
        val xssiPayload = ")]}'\n" + """
            {
              "planName": "Google AI Pro",
              "groups": [
                {
                  "displayName": "Gemini Models",
                  "buckets": [
                    {
                      "bucketId": "gemini_weekly",
                      "displayName": "Weekly Limit",
                      "remaining": { "remainingFraction": 0.4 },
                      "resetTime": "2026-12-25T10:00:00Z"
                    },
                    {
                      "bucketId": "gemini_5h",
                      "displayName": "Five Hour Limit",
                      "remainingFraction": 0.85,
                      "resetTime": "2026-12-20T05:00:00Z"
                    }
                  ]
                }
              ]
            }
        """.trimIndent()

        val nestedInner = """{"groups":[{"displayName":"Claude and GPT","buckets":[{"bucketId":"claude_weekly","displayName":"Weekly Limit","remainingFraction":0.7,"resetTime":"2026-12-26T00:00:00Z"}]}]}"""
        val batchExecutePayload = ")]}'\n" + """[["wrb.fr","abc",${kotlinx.serialization.json.Json.encodeToString(kotlinx.serialization.serializer(), nestedInner)},null,null,null,"generic"]]"""
        val nonQuotaPayload = """{"status":"ok","items":[{"id":1,"name":"hello"}]}"""

        val payloadsJson = kotlinx.serialization.json.Json.encodeToString(
            kotlinx.serialization.serializer(),
            listOf(nonQuotaPayload, xssiPayload, batchExecutePayload)
        )

        val quota = QuotaParsers.parseAntigravityNetworkPayloads(payloadsJson)
        assertNotNull(quota)
        assertEquals("Google AI Pro", quota!!.planLabel)
        assertEquals("agy-web", quota.sourceUsed)
        assertEquals(3, quota.windows.size)

        val g7 = quota.windowFor(WindowKind.WEEKLY, "Gemini")!!
        val g5 = quota.windowFor(WindowKind.FIVE_HOUR, "Gemini")!!
        val c7 = quota.windowFor(WindowKind.WEEKLY, "Claude/GPT")!!
        assertEquals(60.0, g7.usedPercent, 0.01)
        assertEquals(40.0, g7.remainingPercent, 0.01)
        assertNotNull(g7.resetsAtEpochMs)
        assertEquals(15.0, g5.usedPercent, 0.01)
        assertEquals(30.0, c7.usedPercent, 0.01)

        val onlyNonQuota = kotlinx.serialization.json.Json.encodeToString(
            kotlinx.serialization.serializer(),
            listOf(nonQuotaPayload)
        )
        assertNull(QuotaParsers.parseAntigravityNetworkPayloads(onlyNonQuota))
    }

    @Test
    fun decodeJsString_decodesUnicodeSpacesAnglesNewlinesAndKorean() {
        val raw = "\"5:30\\u202FPM\\n\\u003Cdiv\\u003E\\u00A0\\uD55C\\uB3C4 73%\""
        val decoded = com.quotapulse.app.data.network.AntigravityWebScraper.decodeJsString(raw)
        assertEquals("5:30\u202FPM\n<div>\u00A0한도 73%", decoded)
        assertEquals("", com.quotapulse.app.data.network.AntigravityWebScraper.decodeJsString("null"))
        assertEquals("", com.quotapulse.app.data.network.AntigravityWebScraper.decodeJsString(null))
    }

    private fun payloads(vararg bodies: String): String =
        kotlinx.serialization.json.Json.encodeToString(kotlinx.serialization.serializer(), bodies.toList())

    @Test
    fun parseAntigravityNetworkPayloads_readsSummaryBucketIds() {
        val body = """{"groups":[{"buckets":[
            {"bucketId":"gemini-argon-wtu-weekly","window":"weekly","remainingFraction":0.1,"resetTime":"2026-12-30T00:00:00Z"},
            {"bucketId":"gemini-weekly","window":"weekly","remainingFraction":0.6,"resetTime":"2026-12-30T00:00:00Z"},
            {"bucketId":"gemini-5h","window":"5h","resetTime":"2026-12-24T05:00:00Z"},
            {"bucketId":"3p-weekly","window":"weekly","remainingFraction":0.9,"resetTime":"2026-12-30T00:00:00Z"},
            {"bucketId":"3p-5h","window":"5h","disabled":true}
        ]}]}"""
        val quota = QuotaParsers.parseAntigravityNetworkPayloads(payloads(body))!!
        assertEquals(3, quota.windows.size)
        assertEquals(60.0, quota.windowFor(WindowKind.WEEKLY, "Gemini")!!.remainingPercent, 0.01)
        assertEquals(0.0, quota.windowFor(WindowKind.FIVE_HOUR, "Gemini")!!.remainingPercent, 0.01)
        assertEquals(90.0, quota.windowFor(WindowKind.WEEKLY, "Claude/GPT")!!.remainingPercent, 0.01)
    }

    @Test
    fun parseAntigravityWebPageText_handlesTypographicHyphenAndUsedSuffix() {
        val quota = QuotaParsers.parseAntigravityWebPageText("Gemini Models\n5\u2011hour limit\n27% used")!!
        assertEquals(73.0, quota.windowFor(WindowKind.FIVE_HOUR, "Gemini")!!.remainingPercent, 0.01)
    }

    @Test
    fun modelsScreenDetection_ignoresMenuEntryAlone() {
        val scraper = com.quotapulse.app.data.network.AntigravityWebScraper
        assertEquals(false, scraper.isModelsScreenText("Settings\nGeneral\nModels & Usage"))
        assertEquals(true, scraper.isModelsScreenText("Models & Usage\nYour plan: Google AI Pro"))
    }

    @Test
    fun buildDiagnostic_dropsPageBehindSettingsAndMasksEmail() {
        val report = com.quotapulse.app.data.network.AntigravityWebScraper.buildDiagnostic(
            "QUOTA ROWS MISSING", "https://antigravity.google.com/remote?x=1",
            "My private chat\nYour plan: Google AI Pro\nme@example.com\nNew layout",
            payloads("""{"groups":[],"secret":"abc"}""")
        )
        assertEquals(false, report.contains("private chat"))
        assertEquals(false, report.contains("me@example.com"))
        assertEquals(false, report.contains("abc"))
        assertEquals(true, report.contains("New layout"))
    }
}
