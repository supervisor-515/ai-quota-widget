import unittest
from quotapulse_bridge import (
    _format_bits_ecc_l,
    build_pairing_uri,
    encode_qr_matrix,
    normalize_antigravity_summary,
    normalize_claude_usage,
    normalize_codex_wham,
    render_qr_terminal,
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

    def test_pairing_uri_and_qr_matrix(self):
        uri = build_pairing_uri("http://192.168.0.10:8765/", "secretToken123")
        self.assertTrue(uri.startswith("quotapulse://bridge?"))
        self.assertIn("url=http%3A%2F%2F192.168.0.10%3A8765", uri)
        self.assertIn("token=secretToken123", uri)

        # ISO/IEC 18004 Table C.1: ECC-L + Mask 0 format string must be 0x77C4
        self.assertEqual(_format_bits_ecc_l(0), 0x77C4)

        matrix = encode_qr_matrix(uri)
        self.assertIsNotNone(matrix)
        size = len(matrix)
        self.assertIn(size, (21, 25, 29, 33, 37, 41))
        # Finder corners & dark module checks
        self.assertTrue(matrix[0][0])
        self.assertTrue(matrix[0][size - 1])
        self.assertTrue(matrix[size - 1][0])

        rendered = render_qr_terminal(uri)
        self.assertIsNotNone(rendered)
        self.assertIn("█", rendered)


if __name__ == "__main__":
    unittest.main()
