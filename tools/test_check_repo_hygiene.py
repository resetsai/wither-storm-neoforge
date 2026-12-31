"""Unit tests (positive + negative controls) for tools/check_repo_hygiene.py."""

from __future__ import annotations

from pathlib import Path
import shutil
import sys
import tempfile
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parent))
import check_repo_hygiene as hygiene


class RepoHygieneTests(unittest.TestCase):
    def _make_clean_repo(self, root: Path) -> None:
        files = {
            "AGENTS.md": "# AGENTS\n见 [索引](docs/INDEX.md) 与 [CI](.github/workflows/build.yml)。\n",
            "CONTRIBUTING.md": "# CONTRIBUTING\n主线在 `main`。\n",
            "README.md": "# README\n主线 `main`。\n",
            "ROADMAP.md": "# ROADMAP\n",
            ".github/copilot-instructions.md": "# Copilot\n见 [AGENTS](../AGENTS.md)。\n",
            ".github/pull_request_template.md": "## 改动与范围\n",
            ".github/workflows/build.yml": "name: build\n",
            "docs/INDEX.md": "# INDEX\n- [0001](decisions/0001-superseded.md)\n- [0002](decisions/0002-unified-volume.md)\n",
            "docs/agent-engineering-guide.md": (
                "# Guide\n"
                "- 必须看到 `All <N> required tests passed :)`（当前 `main` 基线 `372/372`）。\n"
                "- 柔性 GameTest 基线 `372/372` 全量通过。\n"
            ),
            "docs/DECISIONS.md": "# DECISIONS\n",
            "docs/HANDOFF.md": "# HANDOFF\n",
            "docs/architecture.md": "# ARCH\n",
            "docs/decisions/0001-superseded.md": "# ADR 001\n",
            "docs/decisions/0002-unified-volume.md": "# ADR 002\n",
            "tools/ci_config.json": "{}\n",
            "tools/ci_run.py": "# ci_run\n",
            "tools/check_arch_fitness.py": "# arch\n",
            "docs/industrial-standards.md": "# Standards\n",
            "CHANGELOG.md": "# Changelog\n",
            ".github/CODEOWNERS": "* @resetsai\n",
        }
        for rel, content in files.items():
            p = root / rel
            p.parent.mkdir(parents=True, exist_ok=True)
            p.write_text(content, encoding="utf-8")

    def test_real_repository_passes(self) -> None:
        errors, stats = hygiene.check_repo(hygiene.ROOT)
        self.assertEqual(errors, [], f"真实仓库卫生检查失败: {errors}")
        self.assertGreater(stats["links"], 20)
        self.assertGreaterEqual(stats["adrs"], 11)

    def test_rejects_missing_governance_file(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            self._make_clean_repo(root)
            (root / "docs" / "INDEX.md").unlink()
            errors, _ = hygiene.check_repo(root)
            self.assertTrue(any("docs/INDEX.md" in e for e in errors), errors)

    def test_rejects_broken_relative_link(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            self._make_clean_repo(root)
            (root / "AGENTS.md").write_text("# AGENTS\n[坏链接](docs/does-not-exist.md)\n", encoding="utf-8")
            errors, _ = hygiene.check_repo(root)
            self.assertTrue(any("失效相对链接" in e and "does-not-exist.md" in e for e in errors), errors)

    def test_rejects_dead_branch_name(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            self._make_clean_repo(root)
            (root / "CONTRIBUTING.md").write_text("# CONTRIBUTING\n当前主线在 `feat/flexible-volume`。\n", encoding="utf-8")
            errors, _ = hygiene.check_repo(root)
            self.assertTrue(any("feat/flexible-volume" in e for e in errors), errors)

    def test_rejects_ghost_workflow_reference(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            self._make_clean_repo(root)
            (root / "AGENTS.md").write_text("# AGENTS\n参考 `.github/workflows/ghost-ci.yml`。\n", encoding="utf-8")
            errors, _ = hygiene.check_repo(root)
            self.assertTrue(any("幽灵工作流" in e and "ghost-ci.yml" in e for e in errors), errors)

    def test_rejects_adr_gap_and_unindexed_adr(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            self._make_clean_repo(root)
            (root / "docs" / "decisions" / "0004-new-rule.md").write_text("# ADR 004\n", encoding="utf-8")
            errors, _ = hygiene.check_repo(root)
            self.assertTrue(any("0003" in e and "断层" in e for e in errors), errors)
            self.assertTrue(any("0004-new-rule.md" in e and "未在 docs/INDEX.md 登记" in e for e in errors), errors)

    def test_rejects_guide_gametest_baseline_contradiction(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            self._make_clean_repo(root)
            (root / "docs" / "agent-engineering-guide.md").write_text(
                "# Guide\n"
                "- 必须看到 `All <N> required tests passed :)`（当前基线 `370/370`）。\n"
                "- 柔性 GameTest 基线 `372/372` 全量通过。\n",
                encoding="utf-8",
            )
            errors, _ = hygiene.check_repo(root)
            self.assertTrue(any("基线数字矛盾" in e for e in errors), errors)


if __name__ == "__main__":
    unittest.main()
