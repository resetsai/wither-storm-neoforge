"""tools/gen_repo_map.py 正负例单元测试。"""

from __future__ import annotations

from pathlib import Path
import sys
import tempfile
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parent))
import gen_repo_map as repo_map  # noqa: E402


class GenRepoMapTests(unittest.TestCase):
    def test_real_repo_map_is_up_to_date_and_compact(self) -> None:
        rendered, stats = repo_map.render_repo_map(repo_map.ROOT)
        self.assertGreaterEqual(stats["total_files"], 200)
        self.assertGreaterEqual(stats["core_primitives"], 40)
        self.assertLessEqual(stats["lines"], 220)
        target = repo_map.ROOT / repo_map.MAP_REL
        self.assertTrue(target.is_file(), "docs/REPO_MAP.md must exist")
        self.assertEqual(target.read_text(encoding="utf-8"), rendered)

    def test_detects_stale_map_on_add_rename_delete(self) -> None:
        with tempfile.TemporaryDirectory() as td:
            root = Path(td)
            flex = root / repo_map.FLEX_REL
            (flex / "motion").mkdir(parents=True)
            (flex / "StormChart.java").write_text(
                "/** Affine chart. */\npublic final class StormChart { static int affineBasis() { return 1; } }\n",
                encoding="utf-8",
            )
            (flex / "motion" / "StormRig.java").write_text(
                "@SuppressWarnings(\"all\")\npublic class StormRig { public void local() {} }\n",
                encoding="utf-8",
            )

            self.assertEqual(repo_map.main(["--root", str(root), "--write"]), 0)
            self.assertEqual(repo_map.main(["--root", str(root), "--check"]), 0)

            # Adding a new file must fail --check until regenerated
            (flex / "StormExtra.java").write_text("class StormExtra {}\n", encoding="utf-8")
            self.assertEqual(repo_map.main(["--root", str(root), "--check"]), 1)

            # Re-writing makes --check pass again
            self.assertEqual(repo_map.main(["--root", str(root), "--write"]), 0)
            self.assertEqual(repo_map.main(["--root", str(root), "--check"]), 0)

            # CRLF line endings in docs/REPO_MAP.md must fail --check
            map_path = root / repo_map.MAP_REL
            map_path.write_bytes(map_path.read_bytes().replace(b"\n", b"\r\n"))
            self.assertEqual(repo_map.main(["--root", str(root), "--check"]), 1)
            self.assertEqual(repo_map.main(["--root", str(root), "--write"]), 0)
            self.assertEqual(repo_map.main(["--root", str(root), "--check"]), 0)

            # Deleting a file must fail --check
            (flex / "StormExtra.java").unlink()
            self.assertEqual(repo_map.main(["--root", str(root), "--check"]), 1)

    def test_ignores_inner_classes_and_handles_records_and_annotations(self) -> None:
        with tempfile.TemporaryDirectory() as td:
            root = Path(td)
            flex = root / repo_map.FLEX_REL
            flex.mkdir(parents=True)
            sample = flex / "StormRay.java"
            sample.write_text(
                "/** Aperture-axis ray cast. */\n"
                "@Deprecated(\n"
                "  since = \"0.1\"\n"
                ")\n"
                "public record StormRay(int x, int y) {\n"
                "  static StormRay cast() { return null; }\n"
                "  private void secret() {}\n"
                "  static final class InnerHelper {\n"
                "    static void innerOnly() {}\n"
                "  }\n"
                "}\n",
                encoding="utf-8",
            )
            info = repo_map.parse_java_file(sample, flex)
            self.assertEqual(info.kind, "record")
            self.assertEqual(info.name, "StormRay")
            self.assertIn("cast()", info.key_methods)
            self.assertNotIn("secret()", info.key_methods)
            self.assertNotIn("innerOnly()", info.key_methods)


if __name__ == "__main__":
    unittest.main()
