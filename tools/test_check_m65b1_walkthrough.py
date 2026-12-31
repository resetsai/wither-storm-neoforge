"""Unit tests for tools/check_m65b1_walkthrough.py."""

from __future__ import annotations

import unittest

import check_m65b1_walkthrough as checker


SAMPLE_LOG = """
[INFO] M65B1_INIT t=581 uuid=11111111-2222-3333-4444-555555555555 invCobble=5 invLadder=8 bodyChunks=0 force=0
[INFO] STORM_LEASE t=984 cols=4 users=1 tickets=[[-8, 14], [-8, 15], [-7, 15], [-7, 14]]
[INFO] M65B1_LAND_TENTACLE t=1119 site=-115, -601, 237 pos=(868.1,175.2,423.9)
[INFO] M65B1_TENTACLE t=1135 uuid=11111111-2222-3333-4444-555555555555 mode=LIVE group=4 supported=true ground=true vertErr=0.0120 horizErr=0.0450 supportStreak=10 clientMatch=true bodyChunks=576 invCobble=5 invLadder=8 site=-115, -601, 237
[INFO] M65B1_HOLE t=1150 uuid=11111111-2222-3333-4444-555555555555 mode=LIVE dropped=true dropY=1.0120 invCobble=5 invLadder=8
[INFO] M65B1_REFILL t=1195 uuid=11111111-2222-3333-4444-555555555555 mode=LIVE supported=true ground=true vertErr=0.0180 horizErr=0.0620 supportStreak=8 clientMatch=true invCobble=5 invLadder=8
[INFO] M65B1_LADDER t=1245 uuid=11111111-2222-3333-4444-555555555555 mode=LIVE ladder=true onClimbable=true ladderCount=3 climbTicks=16 ladderStreak=16 climbY=1.8420 invCobble=5 invLadder=5
[INFO] STORM_LEASE_MOVE t=1280 actor=Dev joint=1279 checked=1279 from=-115, -601, 237 to=-114, -605, 236 old=5.40 new=1.20 cols=4 end=2184
[INFO] M65B1_TORSO t=1295 uuid=11111111-2222-3333-4444-555555555555 mode=LIVE group=0 supported=true ground=true vertErr=0.0210 horizErr=0.0880 supportStreak=9 clientMatch=true invCobble=5 invLadder=5
[INFO] M65B1_JUMPOFF t=1320 uuid=11111111-2222-3333-4444-555555555555 supported=false ladder=false onClimbable=false invCobble=5 invLadder=5
[INFO] STORM_LEASE t=1330 cols=0 users=0 tickets=[]
[INFO] M65B1_RELEASE t=1420 uuid=11111111-2222-3333-4444-555555555555 bodyChunks=0 force=0 invCobble=5 invLadder=5
"""


class M65b1WalkthroughCheckerTests(unittest.TestCase):
    def test_valid_log_and_all_negative_controls(self) -> None:
        parsed = checker.parse_log(SAMPLE_LOG)
        self.assertEqual(parsed.events["M65B1_TENTACLE"]["site"], "-115, -601, 237")
        self.assertEqual(parsed.lease_moves[0]["to"], "-114, -605, 236")
        summary = checker.verify_log(parsed)
        self.assertIn("PASS M65B1_WALKTHROUGH", summary)
        self.assertIn("group=4->0", summary)
        self.assertIn("ladders=3", summary)
        self.assertIn("leaseMoves=1", summary)
        self.assertIn("invLadder=8->5", summary)
        rejected = checker.run_negative_controls(parsed)
        self.assertEqual(rejected, 23)

    def test_missing_stage_rejected(self) -> None:
        parsed = checker.parse_log(SAMPLE_LOG)
        parsed.events.pop("M65B1_LADDER")
        with self.assertRaises(checker.VerificationError):
            checker.verify_log(parsed)

    def test_rejects_inflated_world_climb_and_hover_log(self) -> None:
        parsed = checker.parse_log(SAMPLE_LOG)
        parsed.events["M65B1_LADDER"]["climbY"] = "8.0095"
        with self.assertRaises(checker.VerificationError):
            checker.verify_log(parsed)


if __name__ == "__main__":
    unittest.main()
