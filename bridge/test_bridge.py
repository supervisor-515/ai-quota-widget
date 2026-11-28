import unittest
from quotapulse_bridge import (
    normalize_antigravity_summary,
    normalize_claude_usage,
    normalize_codex_wham,
)


class BridgeNormalizationTest(unittest.TestCase):
    def test_normalize_codex_wham(self):
        payload = {
            "plan_type": "plus",
            "email": "user@example.com",
            "rate_limit": {
                "primary_window": {"used_percent": 25, "limit_window_seconds": 18000, "reset_at": 1790000000},
                "secondary_window": {"used_percent": 60, "limit_window_seconds": 604800, "reset_at": 1790500000},
            },
        }
        res = normalize_codex_wham(payload)
        self.assertEqual(res["status"], "OK")
        self.assertEqual(res["plan"], "Plus")
        self.assertEqual(len(res["windows"]), 2)
        self.assertEqual(res["windows"][0]["kind"], "FIVE_HOUR")
        self.assertEqual(res["windows"][1]["kind"], "WEEKLY")

    def test_normalize_claude_usage(self):
        payload = {
            "five_hour": {"utilization": 42.5, "resets_at": "2026-11-28T05:00:00Z"},
            "seven_day": {"utilization": 71.0, "resets_at": "2026-12-03T00:00:00Z"},
        }
        res = normalize_claude_usage(payload, source="pc-bridge-web")
        self.assertEqual(res["status"], "OK")
        self.assertEqual(len(res["windows"]), 2)
        self.assertEqual(res["windows"][0]["usedPercent"], 42.5)

    def test_normalize_antigravity_split_groups(self):
        payload = {
            "groups": [
                {
                    "displayName": "Gemini",
                    "buckets": [
                        {"bucketId": "gemini-5h", "displayName": "Five Hour", "remaining": {"remainingFraction": 0.85}},
                        {"bucketId": "gemini-weekly", "displayName": "Weekly", "remaining": {"remainingFraction": 0.60}},
                    ],
                },
                {
                    "displayName": "Claude + GPT",
                    "buckets": [
                        {"bucketId": "cg-5h", "displayName": "Five Hour", "remaining": {"remainingFraction": 0.10}},
                        {"bucketId": "cg-weekly", "displayName": "Weekly", "remaining": {"remainingFraction": 0.35}},
                    ],
                },
            ]
        }
        res = normalize_antigravity_summary(payload)
        self.assertEqual(res["status"], "OK")
        self.assertEqual(len(res["windows"]), 4)
        groups = {w["group"] for w in res["windows"]}
        self.assertEqual(groups, {"Gemini", "Claude/GPT"})
        cg_5h = next(w for w in res["windows"] if w["id"] == "cg-5h")
        self.assertAlmostEqual(cg_5h["usedPercent"], 90.0, places=1)


if __name__ == "__main__":
    unittest.main()
