"""Unit tests for tools/check_m65b1_walkthrough.py."""

from __future__ import annotations

import unittest

import check_m65b1_walkthrough as checker


SAMPLE_LOG = """
[INFO] M65B1_INIT uuid=11111111-2222-3333-4444-555555555555 invCobble=5 invLadder=8 bodyChunks=0 force=0
[INFO] M65B1_TENTACLE uuid=11111111-2222-3333-4444-555555555555 mode=LIVE group=4 supported=true clientMatch=true bodyChunks=9 invCobble=5 invLadder=8 site=-115,-601,237
[INFO] M65B1_HOLE uuid=11111111-2222-3333-4444-555555555555 mode=LIVE dropped=true dropY=1.8420 invCobble=5 invLadder=8
[INFO] M65B1_REFILL uuid=11111111-2222-3333-4444-555555555555 mode=LIVE supported=true clientMatch=true invCobble=5 invLadder=8
[INFO] M65B1_LADDER uuid=11111111-2222-3333-4444-555555555555 mode=LIVE ladder=true onClimbable=true climbY=0.9120 invCobble=5 invLadder=7
[INFO] M65B1_TORSO uuid=11111111-2222-3333-4444-555555555555 mode=LIVE group=0 supported=true clientMatch=true invCobble=5 invLadder=7
[INFO] M65B1_JUMPOFF uuid=11111111-2222-3333-4444-555555555555 supported=false ladder=false onClimbable=false invCobble=5 invLadder=7
[INFO] M65B1_RELEASE uuid=11111111-2222-3333-4444-555555555555 bodyChunks=0 force=0 invCobble=5 invLadder=7
"""


class M65b1WalkthroughCheckerTests(unittest.TestCase):
    def test_valid_log_and_all_negative_controls(self) -> None:
        events = checker.parse_events(SAMPLE_LOG)
        summary = checker.verify_events(events)
        self.assertIn("PASS M65B1_WALKTHROUGH", summary)
        self.assertIn("group=4->0", summary)
        rejected = checker.run_negative_controls(events)
        self.assertEqual(rejected, 11)

    def test_missing_stage_rejected(self) -> None:
        events = checker.parse_events(SAMPLE_LOG)
        events.pop("M65B1_LADDER")
        with self.assertRaises(checker.VerificationError):
            checker.verify_events(events)


if __name__ == "__main__":
    unittest.main()
