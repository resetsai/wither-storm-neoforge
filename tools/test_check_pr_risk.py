"""tools/check_pr_risk.py 单元测试。"""

from __future__ import annotations

from pathlib import Path
import sys
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parent))
import check_pr_risk as risk  # noqa: E402


class CheckPrRiskTests(unittest.TestCase):
    def test_low_risk_docs_and_tools_are_tier_a(self) -> None:
        tier, hits = risk.classify_files(
            [
                "AGENTS.md",
                "docs/INDEX.md",
                "docs/industrial-standards.md",
                "tools/check_repo_hygiene.py",
                "tools/test_check_repo_hygiene.py",
                "src/flexTests/java/io/github/resetsai/witherstorm/flex/MinorTests.java",
            ]
        )
        self.assertEqual(tier, "A")
        self.assertEqual(hits, [])

    def test_persistence_packet_sync_renderer_and_governance_red_zones_are_tier_b(self) -> None:
        samples = [
            ("src/flex/java/io/github/resetsai/witherstorm/flex/StormReserve.java", "持久化与守恒账本"),
            ("src/flex/java/io/github/resetsai/witherstorm/flex/FlowPacket.java", "网络协议与广播"),
            ("src/flex/java/io/github/resetsai/witherstorm/flex/StormNativeAction.java", "区块强载/租约/多人同步"),
            ("src/flex/java/io/github/resetsai/witherstorm/flex/FlowRenderer.java", "核心渲染与光影管线"),
            ("docs/decisions/0012-ring-knockdown-replaces-grab.md", "受保护原稿/构建链/CI工作流/架构决策"),
            (".github/workflows/build.yml", "受保护原稿/构建链/CI工作流/架构决策"),
            ("models/storm-v1/data/body.bin", "受保护原稿/构建链/CI工作流/架构决策"),
            ("ROADMAP.md", "受保护原稿/构建链/CI工作流/架构决策"),
        ]
        for path, expected_cat in samples:
            tier, hits = risk.classify_files([path])
            self.assertEqual(tier, "B", msg=path)
            self.assertEqual(len(hits), 1, msg=path)
            self.assertEqual(hits[0][1], expected_cat, msg=path)

    def test_audit_packet_contains_invariants_and_diff(self) -> None:
        tier, hits = risk.classify_files(["src/flex/java/io/github/resetsai/witherstorm/flex/FlowPacket.java"])
        packet = risk.build_audit_packet(
            tier,
            hits,
            ["src/flex/java/io/github/resetsai/witherstorm/flex/FlowPacket.java"],
            "+int flags = 0;\n",
        )
        self.assertIn("Tier B", packet)
        self.assertIn("网络协议与广播", packet)
        self.assertIn("FlowPacket.LIMIT=8192", packet)
        self.assertIn("+int flags = 0;", packet)


if __name__ == "__main__":
    unittest.main()
