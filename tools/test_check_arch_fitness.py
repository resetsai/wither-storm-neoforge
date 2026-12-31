"""Unit tests (positive + negative controls) for tools/check_arch_fitness.py."""

from __future__ import annotations

from pathlib import Path
import sys
import tempfile
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parent))
import check_arch_fitness as fitness


class ArchFitnessTests(unittest.TestCase):
    def _write(self, root: Path, rel: Path, content: str) -> None:
        p = root / rel
        p.parent.mkdir(parents=True, exist_ok=True)
        p.write_text(content, encoding="utf-8")

    def _make_clean_tree(self, root: Path) -> None:
        self._write(root, fitness.FLEX_REL / "motion/SafeMotion.java", "class SafeMotion {}\n")
        self._write(root, fitness.FLEX_REL / "volume/SafeVolume.java", "class SafeVolume {}\n")
        self._write(
            root,
            fitness.FLEX_REL / "StormNativeMenu.java",
            "class StormNativeMenu { void f() { chunk.getBlockState(pos); } }\n",
        )
        self._write(root, fitness.TESTS_REL / "SafeTests.java", "class SafeTests {}\n")

    def test_real_repository_passes(self) -> None:
        errors, stats = fitness.check_architecture(fitness.ROOT)
        self.assertEqual(errors, [], f"真实仓库架构适应度检查失败: {errors}")
        self.assertGreater(stats["flex_files"], 200)
        self.assertGreater(stats["test_files"], 50)

    def test_rejects_setup_no_fog_and_debug_lines(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            self._make_clean_tree(root)
            self._write(
                root,
                fitness.FLEX_REL / "BadRender.java",
                "class BadRender { void r() { FogRenderer.setupNoFog(); var m = VertexFormat.Mode.DEBUG_LINES; } }\n",
            )
            errors, _ = fitness.check_architecture(root)
            self.assertTrue(any("setupNoFog" in e for e in errors), errors)
            self.assertTrue(any("DEBUG_LINES" in e for e in errors), errors)

    def test_rejects_new_weak_player_map_and_light_4_15(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            self._make_clean_tree(root)
            self._write(
                root,
                fitness.FLEX_REL / "BadCache.java",
                "class BadCache { WeakHashMap<ServerPlayer, Integer> m; int l = LightTexture.pack(4, 15); }\n",
            )
            errors, _ = fitness.check_architecture(root)
            self.assertTrue(any("WeakHashMap<ServerPlayer" in e for e in errors), errors)
            self.assertTrue(any("LightTexture.pack(4, 15)" in e for e in errors), errors)

    def test_rejects_client_import_in_server_subpackages(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            self._make_clean_tree(root)
            self._write(
                root,
                fitness.FLEX_REL / "motion/LeakyMotion.java",
                "import net.minecraft.client.Minecraft;\nclass LeakyMotion {}\n",
            )
            errors, _ = fitness.check_architecture(root)
            self.assertTrue(any("服务端安全子包" in e and "LeakyMotion.java" in e for e in errors), errors)

    def test_rejects_sync_chunk_load_in_hot_files(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            self._make_clean_tree(root)
            self._write(
                root,
                fitness.FLEX_REL / "StormNativeMenu.java",
                "class StormNativeMenu { void f() { level.getBlockState(pos); } }\n",
            )
            errors, _ = fitness.check_architecture(root)
            self.assertTrue(any("getChunkNow" in e and "StormNativeMenu.java" in e for e in errors), errors)

    def test_rejects_new_client_import_and_reflection_in_gametests(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            self._make_clean_tree(root)
            self._write(
                root,
                fitness.TESTS_REL / "BadTests.java",
                "import net.minecraft.client.renderer.MultiBufferSource;\n"
                "class BadTests { void t() { f.setAccessible(true); } }\n",
            )
            errors, _ = fitness.check_architecture(root)
            self.assertTrue(any("客户端包导入" in e for e in errors), errors)
            self.assertTrue(any("setAccessible(true)" in e for e in errors), errors)

    def test_ignores_commented_out_patterns(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            self._make_clean_tree(root)
            self._write(
                root,
                fitness.FLEX_REL / "CommentOnly.java",
                "// Never call setupNoFog() or WeakHashMap<ServerPlayer, X>\n"
                "/* level.getBlockState(pos) */\n"
                "class CommentOnly {}\n",
            )
            errors, _ = fitness.check_architecture(root)
            self.assertEqual(errors, [])


if __name__ == "__main__":
    unittest.main()
