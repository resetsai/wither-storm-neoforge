"""仓库架构适应度静态门禁（Architecture Fitness Functions，纯 Python 标准库）。

把 docs/agent-engineering-guide.md 与 AGENTS.md 中的核心代码红线机械化，采用
“零新增违规 + 历史遗留棘轮白名单（ratchet）”机制：
1. 硬禁令（零例外）：
   - src/flex 禁止 setupNoFog( 与 DEBUG_LINES / LINE_STRIP；
   - src/flex/motion/** 与 src/flex/volume/** 严禁导入 net.minecraft.client.* / com.mojang.blaze3d.*；
   - 服务端冷区热路径（StormNativeMenu / StormNativeAction / StormWorkset）严禁调用 level.getBlockState( 或 level.getBlockEntity(。
2. 历史遗留棘轮（禁止新增，修完即收缩）：
   - src/flex 禁止新增 WeakHashMap<ServerPlayer（统一用 StormSupport.actorMap()）；
   - src/flex 禁止新增 RenderType.lines(；
   - src/flex 禁止新增硬编码光照 LightTexture.pack(4, 15)；
   - src/flexTests 禁止新增客户端包导入（防 DEDICATED_SERVER 崩溃）与 setAccessible(true) 反射绕过。
"""

from __future__ import annotations

import argparse
from pathlib import Path
import re
import sys


ROOT = Path(__file__).resolve().parent.parent
FLEX_REL = Path("src/flex/java/io/github/resetsai/witherstorm/flex")
TESTS_REL = Path("src/flexTests/java/io/github/resetsai/witherstorm/flex")

HOT_NO_SYNC_LOAD_FILES = frozenset(
    {
        "StormNativeMenu.java",
        "StormNativeAction.java",
        "StormWorkset.java",
    }
)

# Frozen legacy ratchets — never add new entries; remove once the legacy file is cleaned up.
RATCHET_WEAK_PLAYER_MAP = frozenset({"EscapeRoute.java"})
RATCHET_RENDER_LINES = frozenset({"FlexRenderer.java"})
RATCHET_HARDCODED_LIGHT_4_15 = frozenset({"FlowRenderer.java"})
RATCHET_TEST_CLIENT_IMPORTS = frozenset({"ViewProbe.java"})
RATCHET_TEST_REFLECTION = frozenset({"LatticeCostTests.java", "NativePatternTests.java"})

LINE_COMMENT_RE = re.compile(r"//[^\n]*")
BLOCK_COMMENT_RE = re.compile(r"/\*.*?\*/", re.DOTALL)

PAT_SETUP_NO_FOG = re.compile(r"\bsetupNoFog\s*\(")
PAT_DEBUG_LINES = re.compile(r"\b(?:DEBUG_LINES|LINE_STRIP)\b")
PAT_RENDER_LINES = re.compile(r"\bRenderType\.lines\s*\(")
PAT_LIGHT_4_15 = re.compile(r"\bLightTexture\.pack\s*\(\s*4\s*,\s*15\s*\)")
PAT_WEAK_PLAYER = re.compile(r"\bWeakHashMap\s*<\s*ServerPlayer\b")
PAT_CLIENT_IMPORT = re.compile(
    r"^\s*import\s+(?:net\.minecraft\.client\.|com\.mojang\.blaze3d\.)",
    re.MULTILINE,
)
PAT_HOT_SYNC_LOAD = re.compile(r"\blevel\.getBlock(?:State|Entity)\s*\(")
PAT_REFLECTION = re.compile(r"\bsetAccessible\s*\(\s*true\s*\)")


def _strip_comments(source: str) -> str:
    return LINE_COMMENT_RE.sub("", BLOCK_COMMENT_RE.sub("", source))


def check_architecture(root: Path) -> tuple[list[str], dict[str, int]]:
    errors: list[str] = []
    flex_dir = root / FLEX_REL
    tests_dir = root / TESTS_REL

    if not flex_dir.is_dir():
        errors.append(f"缺少柔性源码目录: {FLEX_REL.as_posix()}")
        return errors, {"flex_files": 0, "test_files": 0}

    flex_files = sorted(flex_dir.rglob("*.java"))
    for jf in flex_files:
        rel = jf.relative_to(flex_dir).as_posix()
        raw = jf.read_text(encoding="utf-8")
        code = _strip_comments(raw)

        if PAT_SETUP_NO_FOG.search(code):
            errors.append(f"禁止调用 setupNoFog()（违反 ADR 010）: {rel}")

        if PAT_DEBUG_LINES.search(code):
            errors.append(f"禁止使用 DEBUG_LINES / LINE_STRIP 线条渲染: {rel}")

        if PAT_RENDER_LINES.search(code) and rel not in RATCHET_RENDER_LINES:
            errors.append(f"禁止新增 RenderType.lines() 调用（超出历史棘轮白名单）: {rel}")

        if PAT_LIGHT_4_15.search(code) and rel not in RATCHET_HARDCODED_LIGHT_4_15:
            errors.append(f"禁止新增硬编码 LightTexture.pack(4, 15)（违反 ADR 010）: {rel}")

        if PAT_WEAK_PLAYER.search(code) and rel not in RATCHET_WEAK_PLAYER_MAP:
            errors.append(f"禁止新增 WeakHashMap<ServerPlayer, ...>（须改用 StormSupport.actorMap()）: {rel}")

        if rel.startswith(("motion/", "volume/")) and PAT_CLIENT_IMPORT.search(code):
            errors.append(f"服务端安全子包严禁导入客户端渲染类: {rel}")

        if jf.name in HOT_NO_SYNC_LOAD_FILES and PAT_HOT_SYNC_LOAD.search(code):
            errors.append(
                f"服务端冷区热路径禁止直接调用 level.getBlockState/Entity（须用 getChunkNow）: {rel}"
            )

    test_files: list[Path] = []
    if tests_dir.is_dir():
        test_files = sorted(tests_dir.rglob("*.java"))
        for tf in test_files:
            rel = tf.relative_to(tests_dir).as_posix()
            code = _strip_comments(tf.read_text(encoding="utf-8"))

            if PAT_CLIENT_IMPORT.search(code) and rel not in RATCHET_TEST_CLIENT_IMPORTS:
                errors.append(f"GameTest 禁止新增客户端包导入（防 DEDICATED_SERVER 崩溃）: {rel}")

            if PAT_REFLECTION.search(code) and rel not in RATCHET_TEST_REFLECTION:
                errors.append(f"GameTest 禁止新增 setAccessible(true) 反射绕过（须用同包可见性）: {rel}")

    return errors, {"flex_files": len(flex_files), "test_files": len(test_files)}


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="检查 src/flex 与 src/flexTests 的架构适应度红线。")
    parser.add_argument("--root", type=Path, default=ROOT, help="仓库根目录路径（默认当前仓库）")
    args = parser.parse_args(argv)

    errors, stats = check_architecture(args.root.resolve())
    if errors:
        for err in errors:
            print(f"ARCH_FITNESS_FAIL: {err}", file=sys.stderr)
        return 1
    print(f"ARCH_FITNESS_OK flex_files={stats['flex_files']} test_files={stats['test_files']}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
