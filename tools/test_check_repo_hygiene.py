"""tools/check_repo_hygiene.py 正负例单元测试。"""

from __future__ import annotations

from pathlib import Path
import subprocess
import sys
import tempfile
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parent))
import check_repo_hygiene as hygiene  # noqa: E402


def _make_minimal_repo(tmp: Path) -> Path:
    for rel in hygiene.REQUIRED_GOVERNANCE_FILES:
        p = tmp / rel
        p.parent.mkdir(parents=True, exist_ok=True)
        p.write_text("# ok\n", encoding="utf-8")
    (tmp / "docs" / "archive" / "snapshots").mkdir(parents=True, exist_ok=True)
    (tmp / "docs" / "archive" / "snapshots" / "HANDOFF.md").write_text("# handoff\n", encoding="utf-8")
    (tmp / "docs" / "decisions").mkdir(parents=True, exist_ok=True)
    (tmp / "docs" / "decisions" / "0001-init.md").write_text("# 0001 init\n", encoding="utf-8")
    (tmp / "docs" / "INDEX.md").write_text(
        "# Index\n- [0001](decisions/0001-init.md)\n", encoding="utf-8"
    )
    return tmp


class CheckRepoHygieneTests(unittest.TestCase):
    def test_real_repo_passes(self) -> None:
        errors, stats = hygiene.check_repo(hygiene.ROOT)
        self.assertEqual(errors, [])
        self.assertGreater(stats["links"], 50)
        self.assertGreaterEqual(stats["adrs"], 11)

    def test_detects_broken_relative_and_reference_links_and_traversal(self) -> None:
        with tempfile.TemporaryDirectory() as td:
            root = _make_minimal_repo(Path(td))
            (root / "AGENTS.md").write_text(
                "# Agents\n"
                "[missing](docs/does-not-exist.md)\n"
                "[escape](../../etc/passwd)\n"
                "[ref][1]\n\n"
                "[1]: docs/missing-ref.md\n",
                encoding="utf-8",
            )
            errors, _ = hygiene.check_repo(root)
            self.assertTrue(any("失效相对链接" in e and "does-not-exist.md" in e for e in errors))
            self.assertTrue(any("相对链接越出仓库根目录" in e for e in errors))
            self.assertTrue(any("失效相对链接" in e and "missing-ref.md" in e for e in errors))

    def test_ignores_tilde_fences_and_handles_url_encoded_and_parenthesized_paths(self) -> None:
        with tempfile.TemporaryDirectory() as td:
            root = _make_minimal_repo(Path(td))
            (root / "docs" / "guides").mkdir(parents=True, exist_ok=True)
            (root / "docs" / "guides" / "note (v1).md").write_text("# ok\n", encoding="utf-8")
            (root / "AGENTS.md").write_text(
                "# Agents\n"
                "~~~\n[ignored](docs/not-real.md)\n~~~\n"
                "`[ignored-inline](docs/also-not-real.md)`\n"
                "[valid](docs/guides/note%20(v1).md)\n",
                encoding="utf-8",
            )
            errors, _ = hygiene.check_repo(root)
            self.assertEqual(errors, [])

    def test_detects_dead_branch_name(self) -> None:
        with tempfile.TemporaryDirectory() as td:
            root = _make_minimal_repo(Path(td))
            (root / "README.md").write_text("请切到 `feat/flexible-volume` 分支。\n", encoding="utf-8")
            errors, _ = hygiene.check_repo(root)
            self.assertTrue(any("残留死分支名" in e for e in errors))

    def test_detects_ghost_workflow_reference(self) -> None:
        with tempfile.TemporaryDirectory() as td:
            root = _make_minimal_repo(Path(td))
            (root / "CONTRIBUTING.md").write_text(
                "见 .github/workflows/nonexistent-ci.yml\n", encoding="utf-8"
            )
            errors, _ = hygiene.check_repo(root)
            self.assertTrue(any("幽灵工作流引用" in e for e in errors))

    def test_detects_adr_gap_duplicate_bad_name_missing_h1_and_unindexed(self) -> None:
        with tempfile.TemporaryDirectory() as td:
            root = _make_minimal_repo(Path(td))
            dec = root / "docs" / "decisions"
            (dec / "0003-skip.md").write_text("# 0003 skip\n", encoding="utf-8")
            (dec / "0001-dup.md").write_text("no h1 header\n", encoding="utf-8")
            (dec / "bad_name.md").write_text("# bad\n", encoding="utf-8")
            errors, _ = hygiene.check_repo(root)
            self.assertTrue(any("断层" in e and "0002" in e for e in errors))
            self.assertTrue(any("编号重复" in e and "0001" in e for e in errors))
            self.assertTrue(any("缺少一级标题" in e and "0001-dup.md" in e for e in errors))
            self.assertTrue(any("不符合 4 位编号规范" in e and "bad_name.md" in e for e in errors))
            self.assertTrue(any("未在 docs/INDEX.md 登记" in e and "0003-skip.md" in e for e in errors))

    def test_detects_guide_gametest_baseline_contradiction_with_or_without_prefix(self) -> None:
        with tempfile.TemporaryDirectory() as td:
            root = _make_minimal_repo(Path(td))
            # Exact PR #44 shape: line 1 has "基线 372/372", line 2 has "柔性 374/374 GameTest" without "基线"
            (root / "docs" / "agent-engineering-guide.md").write_text(
                "GameTest 当前 main 基线 372/372。\n"
                "基础 12/12 + 柔性 374/374 GameTest 全量通过。\n",
                encoding="utf-8",
            )
            errors, _ = hygiene.check_repo(root)
            self.assertTrue(any("基线数字矛盾" in e and "372/372" in e and "374/374" in e for e in errors))

    def test_base_diff_blocks_protected_storm_model_data(self) -> None:
        with tempfile.TemporaryDirectory() as td:
            root = _make_minimal_repo(Path(td))
            asset = root / "models" / "storm-v1" / "data" / "grid.bin"
            asset.parent.mkdir(parents=True, exist_ok=True)
            asset.write_text("v1\n", encoding="utf-8")

            subprocess.run(["git", "init", "-q"], cwd=root, check=True)
            subprocess.run(["git", "config", "user.email", "t@example.com"], cwd=root, check=True)
            subprocess.run(["git", "config", "user.name", "t"], cwd=root, check=True)
            subprocess.run(["git", "add", "."], cwd=root, check=True)
            subprocess.run(["git", "commit", "-q", "-m", "init"], cwd=root, check=True)
            base_sha = subprocess.check_output(["git", "rev-parse", "HEAD"], cwd=root, text=True).strip()

            asset.write_text("tampered\n", encoding="utf-8")
            subprocess.run(["git", "add", "."], cwd=root, check=True)
            subprocess.run(["git", "commit", "-q", "-m", "tamper"], cwd=root, check=True)

            errors, stats = hygiene.check_repo(root, base_ref=base_sha)
            self.assertEqual(stats["diff_files"], 1)
            self.assertTrue(any("受保护原稿资产" in e for e in errors))



    def test_blocks_unregistered_flat_files_in_docs_root(self) -> None:
        with tempfile.TemporaryDirectory() as td:
            root = _make_minimal_repo(Path(td))
            (root / "docs" / "flex-random-dump.md").write_text("# stray\n", encoding="utf-8")
            (root / "docs" / "random-log.txt").write_text("log\n", encoding="utf-8")
            errors, _ = hygiene.check_repo(root)
            self.assertTrue(any("docs/flex-random-dump.md" in e for e in errors))
            self.assertTrue(any("docs/random-log.txt" in e for e in errors))

            # Moving them into archive/ passes cleanly
            (root / "docs" / "archive" / "reports").mkdir(parents=True, exist_ok=True)
            (root / "docs" / "archive" / "logs").mkdir(parents=True, exist_ok=True)
            (root / "docs" / "flex-random-dump.md").rename(root / "docs" / "archive" / "reports" / "flex-random-dump.md")
            (root / "docs" / "random-log.txt").rename(root / "docs" / "archive" / "logs" / "random-log.txt")
            errors, _ = hygiene.check_repo(root)
            self.assertEqual(errors, [])

if __name__ == "__main__":
    unittest.main()
