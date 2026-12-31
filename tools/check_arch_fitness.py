"""仓库架构适应度与反熵增静态门禁（Architecture Fitness Functions，纯 Python 标准库）。

把 docs/agent-engineering-guide.md 与 AGENTS.md 中的核心代码红线与风格纪律机械化，采用
“零新增违规 + 历史遗留棘轮白名单（自动防过期收缩）”机制：
1. 硬禁令（零例外）：
   - src/flex 禁止 setupNoFog( 与 DEBUG_LINES / LINE_STRIP；
   - src/flex/motion/** 与 src/flex/volume/** 严禁导入或全限定引用 net.minecraft.client.* / com.mojang.blaze3d.*；
   - 服务端冷区热路径（StormNativeMenu / StormNativeAction / StormWorkset）严禁直接调用
     level/serverLevel/world/强转后的 .getBlockState( 或 .getBlockEntity(；
   - src/flex 禁止泛化废话命名后缀（Manager / Helper / Util / Utils / Service / Impl）；
   - src/flex 禁止非 static 通配符导入（import foo.*;，保留合法的 import static ...*;）；
   - src/flex 禁止单文件重复 import 语句；
   - src/flex 禁止 CRLF（\\r\\n）换行与行首制表符（\\t）缩进。
2. 历史遗留棘轮（只减不增，清债后自动强制收缩）：
   - src/flex 禁止新增 WeakHashMap<ServerPlayer（统一用 StormSupport.actorMap()）；
   - src/flex 禁止新增 RenderType.lines(；
   - src/flex 禁止新增硬编码天空满光 LightTexture.pack(<int>, 15)；
   - src/flex 禁止新增超过 600 行的巨型源文件（已有 5 个历史大文件冻结在白名单内）；
   - src/flexTests 禁止新增客户端包导入/全限定引用（防 DEDICATED_SERVER 崩溃）与 setAccessible(true) 反射绕过；
   - 若白名单中的历史文件已不存在或不再触发对应违规，门禁报错提示及时移除，防止回归静默重新进入。
"""

from __future__ import annotations

import argparse
from pathlib import Path
import re
import sys


ROOT = Path(__file__).resolve().parent.parent
FLEX_REL = Path("src/flex/java/io/github/resetsai/witherstorm/flex")
TESTS_REL = Path("src/flexTests/java/io/github/resetsai/witherstorm/flex")

MAX_FLEX_FILE_LINES = 600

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
RATCHET_LARGE_FILES_600 = frozenset(
    {
        "StormStage.java",
        "StormFloor.java",
        "StormNativeAction.java",
        "StormSupport.java",
        "StormExactRenderer.java",
    }
)
RATCHET_TEST_CLIENT_IMPORTS = frozenset({"ViewProbe.java"})
RATCHET_TEST_REFLECTION = frozenset({"LatticeCostTests.java", "NativePatternTests.java"})

DEFAULT_RATCHETS: dict[str, frozenset[str]] = {
    "RATCHET_WEAK_PLAYER_MAP": RATCHET_WEAK_PLAYER_MAP,
    "RATCHET_RENDER_LINES": RATCHET_RENDER_LINES,
    "RATCHET_HARDCODED_LIGHT_4_15": RATCHET_HARDCODED_LIGHT_4_15,
    "RATCHET_LARGE_FILES_600": RATCHET_LARGE_FILES_600,
    "RATCHET_TEST_CLIENT_IMPORTS": RATCHET_TEST_CLIENT_IMPORTS,
    "RATCHET_TEST_REFLECTION": RATCHET_TEST_REFLECTION,
}

PAT_SETUP_NO_FOG = re.compile(r"\bsetupNoFog\s*\(")
PAT_DEBUG_LINES = re.compile(r"\b(?:DEBUG_LINES|LINE_STRIP)\b")
PAT_RENDER_LINES = re.compile(r"\bRenderType\.lines\s*\(")
PAT_HARDCODED_SKY_15 = re.compile(r"\bLightTexture\.pack\s*\(\s*\d+\s*,\s*15\s*\)")
PAT_WEAK_PLAYER = re.compile(r"\bWeakHashMap\s*<\s*ServerPlayer\b")
PAT_CLIENT_IMPORT = re.compile(
    r"^\s*import\s+(?:static\s+)?(?:net\.minecraft\.client\.|com\.mojang\.blaze3d\.)",
    re.MULTILINE,
)
PAT_CLIENT_FQN = re.compile(r"\b(?:net\.minecraft\.client|com\.mojang\.blaze3d)\.(?:[a-z0-9_]+\.)*[A-Z]")
PAT_HOT_SYNC_LOAD = re.compile(
    r"(?:\b(?:level|serverLevel|world)\b|\))\s*\.\s*getBlock(?:State|Entity)\s*\("
)
PAT_REFLECTION = re.compile(r"\bsetAccessible\s*\(\s*true\s*\)")

# Zero-debt anti-entropy & style rules on src/flex
PAT_GENERIC_FILENAME = re.compile(r"(?:Manager|Helper|Utils?|Service|Impl)\.java$")
PAT_WILDCARD_IMPORT = re.compile(r"\bimport\s+(?!static\s+)[\w.]+\.\*\s*;")
PAT_IMPORT_STMT = re.compile(r"\bimport\s+(static\s+)?([\w.*]+)\s*;")
PAT_LEADING_TAB = re.compile(r"^\t", re.MULTILINE)


def _strip_comments(source: str) -> str:
    """Single-pass Java lexer stripping comments and string/char interiors while preserving newlines."""
    out: list[str] = []
    i = 0
    n = len(source)

    while i < n:
        ch = source[i]
        nxt = source[i + 1] if i + 1 < n else ""

        # Line comment: // ... \n
        if ch == "/" and nxt == "/":
            i += 2
            while i < n and source[i] != "\n":
                i += 1
            if i < n:
                out.append("\n")
                i += 1
            continue

        # Block comment: /* ... */
        if ch == "/" and nxt == "*":
            i += 2
            out.append(" ")
            while i < n:
                if source[i] == "*" and i + 1 < n and source[i + 1] == "/":
                    i += 2
                    break
                if source[i] == "\n":
                    out.append("\n")
                i += 1
            continue

        # Java 15+ text block: """ ... """
        if ch == '"' and source[i : i + 3] == '"""':
            i += 3
            out.append('""')
            while i < n:
                if source[i] == "\\" and i + 1 < n:
                    if source[i + 1] == "\n":
                        out.append("\n")
                    i += 2
                    continue
                if source[i : i + 3] == '"""':
                    i += 3
                    break
                if source[i] == "\n":
                    out.append("\n")
                i += 1
            continue

        # Regular string literal: "..."
        if ch == '"':
            i += 1
            out.append('""')
            while i < n:
                if source[i] == "\\" and i + 1 < n:
                    i += 2
                    continue
                if source[i] == '"':
                    i += 1
                    break
                if source[i] == "\n":
                    out.append("\n")
                    i += 1
                    break
                i += 1
            continue

        # Character literal: '...'
        if ch == "'":
            i += 1
            out.append("''")
            while i < n:
                if source[i] == "\\" and i + 1 < n:
                    i += 2
                    continue
                if source[i] == "'":
                    i += 1
                    break
                if source[i] == "\n":
                    out.append("\n")
                    i += 1
                    break
                i += 1
            continue

        out.append(ch)
        i += 1

    return "".join(out)


def _has_client_ref(code: str) -> bool:
    return bool(PAT_CLIENT_IMPORT.search(code) or PAT_CLIENT_FQN.search(code))


def _find_duplicate_imports(code: str) -> list[str]:
    seen: set[tuple[bool, str]] = set()
    dups: list[str] = []
    for m in PAT_IMPORT_STMT.finditer(code):
        key = (bool(m.group(1)), m.group(2))
        if key in seen:
            label = f"static {key[1]}" if key[0] else key[1]
            if label not in dups:
                dups.append(label)
        else:
            seen.add(key)
    return dups


def check_architecture(
    root: Path,
    *,
    check_stale_ratchets: bool = True,
    ratchets: dict[str, frozenset[str]] | None = None,
) -> tuple[list[str], dict[str, int]]:
    errors: list[str] = []
    flex_dir = root / FLEX_REL
    tests_dir = root / TESTS_REL

    active_ratchets = DEFAULT_RATCHETS if ratchets is None else ratchets
    r_weak = active_ratchets.get("RATCHET_WEAK_PLAYER_MAP", frozenset())
    r_lines = active_ratchets.get("RATCHET_RENDER_LINES", frozenset())
    r_light = active_ratchets.get("RATCHET_HARDCODED_LIGHT_4_15", frozenset())
    r_large_600 = active_ratchets.get("RATCHET_LARGE_FILES_600", frozenset())
    r_test_client = active_ratchets.get("RATCHET_TEST_CLIENT_IMPORTS", frozenset())
    r_test_refl = active_ratchets.get("RATCHET_TEST_REFLECTION", frozenset())

    seen_ratchets: dict[str, set[str]] = {k: set() for k in active_ratchets}

    if not flex_dir.is_dir():
        errors.append(f"缺少柔性源码目录: {FLEX_REL.as_posix()}")
        return errors, {"flex_files": 0, "test_files": 0}

    flex_files = sorted(flex_dir.rglob("*.java"))
    for jf in flex_files:
        rel = jf.relative_to(flex_dir).as_posix()
        # Decode raw bytes so CRLF (\r\n) is preserved across Python 3.10+ without Path.read_text(newline=...).
        raw = jf.read_bytes().decode("utf-8")
        code = _strip_comments(raw)

        if PAT_GENERIC_FILENAME.search(jf.name):
            errors.append(
                f"禁止泛化废话命名后缀（Manager/Helper/Util(s)/Service/Impl，请先检索 docs/REPO_MAP.md 并用领域名词命名）: {rel}"
            )

        if "\r" in raw:
            errors.append(f"禁止 CRLF/CR 换行符（全库统一 LF）: {rel}")

        if PAT_LEADING_TAB.search(raw):
            errors.append(f"禁止行首制表符缩进（全库统一 4 空格）: {rel}")

        if PAT_WILDCARD_IMPORT.search(code):
            errors.append(f"禁止非 static 通配符导入 import foo.*（保留 import static）: {rel}")

        dup_imports = _find_duplicate_imports(code)
        if dup_imports:
            errors.append(f"存在重复 import 语句（{', '.join(dup_imports)}）: {rel}")

        line_count = len(raw.splitlines())
        if line_count > MAX_FLEX_FILE_LINES:
            if rel in r_large_600:
                seen_ratchets.setdefault("RATCHET_LARGE_FILES_600", set()).add(rel)
            else:
                errors.append(
                    f"禁止新增超过 {MAX_FLEX_FILE_LINES} 行的巨型源文件（当前 {line_count} 行，须拆分为小类或复用 docs/REPO_MAP.md 原语）: {rel}"
                )

        if PAT_SETUP_NO_FOG.search(code):
            errors.append(f"禁止调用 setupNoFog()（违反 ADR 010）: {rel}")

        if PAT_DEBUG_LINES.search(code):
            errors.append(f"禁止使用 DEBUG_LINES / LINE_STRIP 线条渲染: {rel}")

        if PAT_RENDER_LINES.search(code):
            if rel in r_lines:
                seen_ratchets.setdefault("RATCHET_RENDER_LINES", set()).add(rel)
            else:
                errors.append(f"禁止新增 RenderType.lines() 调用（超出历史棘轮白名单）: {rel}")

        if PAT_HARDCODED_SKY_15.search(code):
            if rel in r_light:
                seen_ratchets.setdefault("RATCHET_HARDCODED_LIGHT_4_15", set()).add(rel)
            else:
                errors.append(
                    f"禁止新增硬编码天空满光 LightTexture.pack(<int>, 15)（违反 ADR 010）: {rel}"
                )

        if PAT_WEAK_PLAYER.search(code):
            if rel in r_weak:
                seen_ratchets.setdefault("RATCHET_WEAK_PLAYER_MAP", set()).add(rel)
            else:
                errors.append(
                    f"禁止新增 WeakHashMap<ServerPlayer, ...>（须改用 StormSupport.actorMap()）: {rel}"
                )

        if rel.startswith(("motion/", "volume/")) and _has_client_ref(code):
            errors.append(f"服务端安全子包严禁导入或引用客户端渲染类: {rel}")

        if jf.name in HOT_NO_SYNC_LOAD_FILES and PAT_HOT_SYNC_LOAD.search(code):
            errors.append(
                f"服务端冷区热路径禁止直接调用 getBlockState/Entity（须用 getChunkNow）: {rel}"
            )

    test_files: list[Path] = []
    if tests_dir.is_dir():
        test_files = sorted(tests_dir.rglob("*.java"))
        for tf in test_files:
            rel = tf.relative_to(tests_dir).as_posix()
            code = _strip_comments(tf.read_text(encoding="utf-8"))

            if _has_client_ref(code):
                if rel in r_test_client:
                    seen_ratchets.setdefault("RATCHET_TEST_CLIENT_IMPORTS", set()).add(rel)
                else:
                    errors.append(f"GameTest 禁止新增客户端包导入或引用（防 DEDICATED_SERVER 崩溃）: {rel}")

            if PAT_REFLECTION.search(code):
                if rel in r_test_refl:
                    seen_ratchets.setdefault("RATCHET_TEST_REFLECTION", set()).add(rel)
                else:
                    errors.append(f"GameTest 禁止新增 setAccessible(true) 反射绕过（须用同包可见性）: {rel}")

    if check_stale_ratchets:
        for rule_name, allowed_files in active_ratchets.items():
            stale = sorted(allowed_files - seen_ratchets.get(rule_name, set()))
            for rel in stale:
                errors.append(
                    f"棘轮白名单已过期（文件已删除或不再触发违规，请从 tools/check_arch_fitness.py 移除）: "
                    f"{rule_name} -> {rel}"
                )

    return errors, {"flex_files": len(flex_files), "test_files": len(test_files)}


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="检查 src/flex 与 src/flexTests 的架构适应度与反熵增红线。")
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
