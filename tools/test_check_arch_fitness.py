"""tools/check_arch_fitness.py 正负例单元测试。"""

from __future__ import annotations

from pathlib import Path
import sys
import tempfile
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parent))
import check_arch_fitness as arch  # noqa: E402


EMPTY_RATCHETS: dict[str, frozenset[str]] = {k: frozenset() for k in arch.DEFAULT_RATCHETS}


def _scaffold(tmp: Path) -> tuple[Path, Path]:
    flex = tmp / arch.FLEX_REL
    tests = tmp / arch.TESTS_REL
    flex.mkdir(parents=True)
    tests.mkdir(parents=True)
    (flex / "Clean.java").write_text("public class Clean {}\n", encoding="utf-8")
    return flex, tests


class CheckArchFitnessTests(unittest.TestCase):
    def test_real_repo_passes(self) -> None:
        errors, stats = arch.check_architecture(arch.ROOT)
        self.assertEqual(errors, [])
        self.assertGreater(stats["flex_files"], 100)
        self.assertGreater(stats["test_files"], 50)

    def test_blocks_setup_no_fog_and_debug_lines(self) -> None:
        with tempfile.TemporaryDirectory() as td:
            flex, _ = _scaffold(Path(td))
            (flex / "BadRender.java").write_text(
                "class BadRender { void f() { FogRenderer.setupNoFog(); var m = VertexFormat.Mode.DEBUG_LINES; } }\n",
                encoding="utf-8",
            )
            errors, _ = arch.check_architecture(Path(td), ratchets=EMPTY_RATCHETS)
            self.assertTrue(any("setupNoFog" in e for e in errors))
            self.assertTrue(any("DEBUG_LINES" in e for e in errors))

    def test_ignores_commented_and_string_mentions_but_blocks_string_comment_bypass(self) -> None:
        with tempfile.TemporaryDirectory() as td:
            flex, _ = _scaffold(Path(td))
            (flex / "CommentOnly.java").write_text(
                "// FogRenderer.setupNoFog();\n"
                "/* RenderType.lines(); */\n"
                'class CommentOnly { String s = "setupNoFog() LightTexture.pack(4, 15)"; }\n',
                encoding="utf-8",
            )
            errors, _ = arch.check_architecture(Path(td), ratchets=EMPTY_RATCHETS)
            self.assertEqual(errors, [])

            # String literal containing "//" must NOT comment out subsequent real code
            (flex / "UrlBypass.java").write_text(
                'class UrlBypass { void f() { String u = "https://example.com"; FogRenderer.setupNoFog(); } }\n',
                encoding="utf-8",
            )
            errors, _ = arch.check_architecture(Path(td), ratchets=EMPTY_RATCHETS)
            self.assertTrue(any("setupNoFog" in e and "UrlBypass.java" in e for e in errors))

            # String literal containing "/*" ... "*/" must NOT swallow real code between strings
            (flex / "BlockBypass.java").write_text(
                'class BlockBypass { void f() { String a = "/*"; var m = VertexFormat.Mode.LINE_STRIP; String b = "*/"; } }\n',
                encoding="utf-8",
            )
            errors, _ = arch.check_architecture(Path(td), ratchets=EMPTY_RATCHETS)
            self.assertTrue(any("LINE_STRIP" in e and "BlockBypass.java" in e for e in errors))

            # Line comment "// /*" must NOT start a block comment swallowing subsequent lines
            (flex / "LineBlockBypass.java").write_text(
                "class LineBlockBypass {\n"
                "  // /*\n"
                "  void f() { RenderType.lines(); }\n"
                "  /* end */\n"
                "}\n",
                encoding="utf-8",
            )
            errors, _ = arch.check_architecture(Path(td), ratchets=EMPTY_RATCHETS)
            self.assertTrue(any("RenderType.lines" in e and "LineBlockBypass.java" in e for e in errors))

    def test_blocks_client_import_static_and_fqn_in_motion_and_volume(self) -> None:
        with tempfile.TemporaryDirectory() as td:
            flex, _ = _scaffold(Path(td))
            (flex / "motion").mkdir()
            (flex / "volume").mkdir()
            (flex / "motion" / "BadImport.java").write_text(
                "import static net.minecraft.client.Minecraft.getInstance;\nclass BadImport {}\n",
                encoding="utf-8",
            )
            (flex / "volume" / "BadFqn.java").write_text(
                "class BadFqn { Object x = com.mojang.blaze3d.systems.RenderSystem.class; }\n",
                encoding="utf-8",
            )
            errors, _ = arch.check_architecture(Path(td), ratchets=EMPTY_RATCHETS)
            self.assertTrue(any("motion/BadImport.java" in e for e in errors))
            self.assertTrue(any("volume/BadFqn.java" in e for e in errors))

    def test_blocks_hot_path_sync_block_load_variants(self) -> None:
        with tempfile.TemporaryDirectory() as td:
            flex, _ = _scaffold(Path(td))
            (flex / "StormWorkset.java").write_text(
                "class StormWorkset { void f(ServerLevel serverLevel) { serverLevel.getBlockEntity(pos); } }\n",
                encoding="utf-8",
            )
            (flex / "StormNativeMenu.java").write_text(
                "class StormNativeMenu { void f(Object level) { ((ServerLevel) level).getBlockState(pos); } }\n",
                encoding="utf-8",
            )
            (flex / "StormNativeAction.java").write_text(
                "class StormNativeAction { void f(Level world) { world.getBlockState(pos); } }\n",
                encoding="utf-8",
            )
            errors, _ = arch.check_architecture(Path(td), ratchets=EMPTY_RATCHETS)
            self.assertTrue(any("StormWorkset.java" in e for e in errors))
            self.assertTrue(any("StormNativeMenu.java" in e for e in errors))
            self.assertTrue(any("StormNativeAction.java" in e for e in errors))

    def test_blocks_new_weak_player_map_multiline_and_hardcoded_sky_light(self) -> None:
        with tempfile.TemporaryDirectory() as td:
            flex, _ = _scaffold(Path(td))
            (flex / "NewLease.java").write_text(
                "class NewLease {\n"
                "  WeakHashMap<\n"
                "    ServerPlayer, Integer> m;\n"
                "  int a = LightTexture.pack(0, 15);\n"
                "  int dynamicOk = LightTexture.pack(state.getLightEmission(g, p), 15);\n"
                "}\n",
                encoding="utf-8",
            )
            errors, _ = arch.check_architecture(Path(td), ratchets=EMPTY_RATCHETS)
            self.assertTrue(any("WeakHashMap<ServerPlayer" in e for e in errors))
            self.assertTrue(any("LightTexture.pack" in e for e in errors))

    def test_blocks_new_test_client_import_and_reflection(self) -> None:
        with tempfile.TemporaryDirectory() as td:
            _, tests = _scaffold(Path(td))
            (tests / "BadTest.java").write_text(
                "import com.mojang.blaze3d.vertex.PoseStack;\n"
                "class BadTest { void t(Field f) { f.setAccessible(true); } }\n",
                encoding="utf-8",
            )
            errors, _ = arch.check_architecture(Path(td), ratchets=EMPTY_RATCHETS)
            self.assertTrue(any("客户端包导入" in e and "BadTest.java" in e for e in errors))
            self.assertTrue(any("setAccessible(true)" in e and "BadTest.java" in e for e in errors))

    def test_ratchet_allows_legacy_and_fails_when_stale(self) -> None:
        with tempfile.TemporaryDirectory() as td:
            flex, _ = _scaffold(Path(td))
            ratchets = dict(EMPTY_RATCHETS)
            ratchets["RATCHET_HARDCODED_LIGHT_4_15"] = frozenset({"LegacyFlow.java"})

            # Legacy violation present -> passes
            (flex / "LegacyFlow.java").write_text(
                "class LegacyFlow { int l = LightTexture.pack(4, 15); }\n",
                encoding="utf-8",
            )
            errors, _ = arch.check_architecture(Path(td), ratchets=ratchets)
            self.assertEqual(errors, [])

            # Legacy violation cleaned up -> stale ratchet must fail to force tightening
            (flex / "LegacyFlow.java").write_text(
                "class LegacyFlow { int l = LightTexture.pack(b, s); }\n",
                encoding="utf-8",
            )
            errors, _ = arch.check_architecture(Path(td), ratchets=ratchets)
            self.assertTrue(any("棘轮白名单已过期" in e and "LegacyFlow.java" in e for e in errors))

    def test_blocks_generic_antipattern_filenames(self) -> None:
        with tempfile.TemporaryDirectory() as td:
            flex, _ = _scaffold(Path(td))
            for bad in (
                "StormManager.java",
                "BlockHelper.java",
                "MathUtil.java",
                "GridUtils.java",
                "ChunkService.java",
                "FlowImpl.java",
            ):
                (flex / bad).write_text("class X {}\n", encoding="utf-8")
            errors, _ = arch.check_architecture(Path(td), ratchets=EMPTY_RATCHETS)
            for bad in (
                "StormManager.java",
                "BlockHelper.java",
                "MathUtil.java",
                "GridUtils.java",
                "ChunkService.java",
                "FlowImpl.java",
            ):
                self.assertTrue(any("泛化废话命名后缀" in e and bad in e for e in errors), bad)

    def test_blocks_non_static_wildcard_and_duplicate_imports_but_allows_static_wildcard(self) -> None:
        with tempfile.TemporaryDirectory() as td:
            flex, _ = _scaffold(Path(td))
            (flex / "GoodStatic.java").write_text(
                "import static java.lang.Math.*;\n"
                "// import java.util.*;\n"
                "// import java.util.List;\n"
                "import java.util.List;\n"
                "class GoodStatic {}\n",
                encoding="utf-8",
            )
            errors, _ = arch.check_architecture(Path(td), ratchets=EMPTY_RATCHETS)
            self.assertEqual(errors, [])

            (flex / "BadImports.java").write_text(
                "import java.io.File; import java.util.*; import java.io.File;\n"
                "class BadImports {}\n",
                encoding="utf-8",
            )
            errors, _ = arch.check_architecture(Path(td), ratchets=EMPTY_RATCHETS)
            self.assertTrue(any("通配符导入" in e and "BadImports.java" in e for e in errors))
            self.assertTrue(any("重复 import" in e and "java.io.File" in e for e in errors))

    def test_blocks_crlf_and_leading_tabs(self) -> None:
        with tempfile.TemporaryDirectory() as td:
            flex, _ = _scaffold(Path(td))
            (flex / "WinCrlf.java").write_bytes(b"class WinCrlf {\r\n    int x;\r\n}\r\n")
            (flex / "TabIndent.java").write_text("class TabIndent {\n\tint x;\n}\n", encoding="utf-8")
            errors, _ = arch.check_architecture(Path(td), ratchets=EMPTY_RATCHETS)
            self.assertTrue(any("CRLF" in e and "WinCrlf.java" in e for e in errors))
            self.assertTrue(any("制表符缩进" in e and "TabIndent.java" in e for e in errors))

    def test_large_file_600_ratchet_blocks_new_and_shrinks_stale(self) -> None:
        with tempfile.TemporaryDirectory() as td:
            flex, _ = _scaffold(Path(td))
            ratchets = dict(EMPTY_RATCHETS)
            ratchets["RATCHET_LARGE_FILES_600"] = frozenset({"LegacyBig.java"})

            # Exactly 600 lines is allowed; 601 lines is blocked
            (flex / "AtLimit.java").write_text("class AtLimit {\n" + "// line\n" * 598 + "}\n", encoding="utf-8")
            (flex / "LegacyBig.java").write_text("class LegacyBig {\n" + "// line\n" * 640 + "}\n", encoding="utf-8")
            errors, _ = arch.check_architecture(Path(td), ratchets=ratchets)
            self.assertEqual(errors, [])

            (flex / "TooBig.java").write_text("class TooBig {\n" + "// line\n" * 599 + "}\n", encoding="utf-8")
            errors, _ = arch.check_architecture(Path(td), ratchets=ratchets)
            self.assertTrue(any("超过 600 行" in e and "TooBig.java" in e for e in errors))

            # Clean up TooBig and shrink LegacyBig <= 600 -> stale ratchet must fail
            (flex / "TooBig.java").unlink()
            (flex / "LegacyBig.java").write_text("class LegacyBig {\n" + "// line\n" * 100 + "}\n", encoding="utf-8")
            errors, _ = arch.check_architecture(Path(td), ratchets=ratchets)
            self.assertTrue(any("RATCHET_LARGE_FILES_600" in e and "LegacyBig.java" in e for e in errors))


if __name__ == "__main__":
    unittest.main()
