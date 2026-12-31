"""自动生成并校验 docs/REPO_MAP.md（防重复造轮子的紧凑仓库原语地图，纯 Python 标准库）。

设计目标：
1. 任何新 AI 会话（Gemini / Copilot / Codex 等）只需 1 秒扫读 docs/REPO_MAP.md（~120–180 行，<= 3,000 token），
   即可掌握 src/flex 全部 5 个子包、核心复用原语与完整类名清单，杜绝“不知已有底层类而重复造轮子”。
2. 零外部依赖、纯静态词法扫描（跟踪大括号深度 depth==0 提取顶层类型，depth==1 提取直接成员方法，
   忽略内部类、注释与字符串字面量）、严格确定性排序与 UTF-8 LF 输出。
3. CI 中运行 `python3 -B tools/gen_repo_map.py --check`：只要 src/flex 新增、重命名或删除任何 Java 类，
   或者核心原语签名变化导致地图过期，门禁立即失败并提示运行 `--write` 同步。
"""

from __future__ import annotations

import argparse
from dataclasses import dataclass
from pathlib import Path
import re
import sys


ROOT = Path(__file__).resolve().parent.parent
FLEX_REL = Path("src/flex/java/io/github/resetsai/witherstorm/flex")
MAP_REL = Path("docs/REPO_MAP.md")

PACKAGE_ORDER = (".", "motion", "volume", "skin", "mixin")
PACKAGE_LABELS = {
    ".": ("flex（根包）", "核心运行态、网络包、渲染、持久化、原格交互、方块环与工程臂"),
    "motion": ("motion/（服务端安全）", "纯服务端运动学、姿态帧、肢体/眼/口编排与空间查询（禁客户端导入）"),
    "volume": ("volume/（服务端安全）", "SVOL1LE 不可变原稿快照、BVH 索引与稀疏偏离投影（禁客户端导入）"),
    "skin": ("skin/", "CPU 侧表面网格化、M6.5a ExactPage 切片与战损索引"),
    "mixin": ("mixin/", "薄壳原版钩子（移动、爬梯、潜行、门、压板、跨维菜单与原稿切片）"),
}

# Curated core reusable primitives grouped by domain: (domain, rel_path, fallback_summary)
CORE_PRIMITIVES: tuple[tuple[str, str, str], ...] = (
    # Math / Affine / Coords
    ("数学/坐标/投影", "StormChart.java", "原稿方块坐标映射与局部仿射基（无 LOD 近似）"),
    ("数学/坐标/投影", "Lattice.java", "分段仿射体积基网格与正体积判定"),
    ("数学/坐标/投影", "CellGrid.java", "只读可重建方块缓存（渲染与空间查询共用）"),
    ("数学/坐标/投影", "GridLayout.java", "材质地址与数据包索引布局（X 轴最快）"),
    ("数学/坐标/投影", "ProjectedGrid.java", "不可变材质快照+姿态对与世界空间射线拾取"),
    ("数学/坐标/投影", "TriangleClip.java", "3D Sutherland–Hodgman 三角形裁剪器"),
    ("数学/坐标/投影", "StormRay.java", "跨冷区边界不强载区块的射线投射"),
    ("数学/坐标/投影", "StormDepth.java", "眼空间投影与深度分层换算（M6.5a 对齐必用）"),
    ("数学/坐标/投影", "Facet.java", "静态坐标三角形面片与边遍历原语"),
    # Non-Loading Access
    ("非强载区块访问", "VolumeAccess.java", "服务端体积交互共享上下文记录"),
    ("非强载区块访问", "StormWorkset.java", "服务端热路径工作集（严禁同步强载区块）"),
    ("非强载区块访问", "PairedAccess.java", "双格方块（门/伴生格）可见性与破坏校验"),
    ("非强载区块访问", "BlockEdits.java", "有界服务端放置与采集适配器"),
    # Identity & Lease
    ("身份/租约/权限", "StormSupport.java", "材质与姿态版本记录；玩家状态映射统一用 actorMap()"),
    ("身份/租约/权限", "GridLease.java", "激活态派生注册表租约票据（崩溃后不复活）"),
    ("身份/租约/权限", "StormLandingLease.java", "短命落脚预取租约（不授予碰撞或编辑特权）"),
    ("身份/租约/权限", "StormPolicy.java", "主动索敌策略（与世界编辑授权分离）"),
    ("身份/租约/权限", "StormStorage.java", "容器形状匹配与原始维度所有权校验"),
    # Rendering (M6.5a Exact / Shader)
    ("M6.5a渲染与光影", "StormExactRenderer.java", "M6.5a 全身原格逐格表面（EXACT）主渲染器"),
    ("M6.5a渲染与光影", "StormPipeline.java", "可选 Iris 公开 v0 API 桥接与安全回退"),
    ("M6.5a渲染与光影", "StormShadow.java", "光影包正交太阳运动体素阴影通道"),
    ("M6.5a渲染与光影", "StormMaterialPass.java", "光影包实体材质绘制（不篡改全局投影矩阵）"),
    ("M6.5a渲染与光影", "StormAtlas.java", "近场 1×1 原版图集 UV 融合与光照辅助"),
    ("M6.5a渲染与光影", "StormUnpack.java", "可选 GL 4.3 计算解包辅助（零私有扩展）"),
    ("M6.5a渲染与光影", "skin/ExactPages.java", "CPU 工作线程安全的原格单位面页索引"),
    ("M6.5a渲染与光影", "skin/StormPatch.java", "已签名区块的整区逐格单位面重烘焙"),
    ("M6.5a渲染与光影", "skin/VolumeSurface.java", "自适应面连通预览网格构建"),
    # Persistence / Ledger
    ("持久化与守恒账本", "GrowthLedger.java", "单实体单在途方块账本（零代理实体/二份库存）"),
    ("持久化与守恒账本", "GrowthChunk.java", "同步收据：核验单个已加载完整区块状态"),
    ("持久化与守恒账本", "StageSupply.java", "服务端唯一实材供应所有者（含方块环吸料）"),
    ("持久化与守恒账本", "StageSupplyFile.java", "单写者账本文件存储（损坏时拒绝空回退）"),
    ("持久化与守恒账本", "StormReserve.java", "紧凑私密储备账本（归属唯一 GrowthLedger）"),
    ("持久化与守恒账本", "TissueBook.java", "局部组织来源登记（独立于材质与库存）"),
    # Rig / Volume / Motion
    ("骨架/原稿/运动学", "volume/StormVolume.java", "不可变线程安全 SVOL1LE 原稿快照"),
    ("骨架/原稿/运动学", "volume/SvolIndex.java", "按分组构建的原始数组 BVH 包围盒索引"),
    ("骨架/原稿/运动学", "volume/StormEdits.java", "body_v1 材质偏离稀疏投影"),
    ("骨架/原稿/运动学", "motion/StormRig.java", "完整体积 21 分组绑定与局部坐标转换"),
    ("骨架/原稿/运动学", "motion/StormFrame.java", "纯运动学姿态帧（模型空间偏移与旋转）"),
    ("骨架/原稿/运动学", "motion/StormSpatial.java", "已接受姿态下的局部射线/包围盒/光束查询"),
    ("骨架/原稿/运动学", "FlexRig.java", "服务端主装配注册表与持久地址管理"),
    ("骨架/原稿/运动学", "StormStage.java", "创造模式纯方块本体总控协调器"),
    # Native Interaction & Flow
    ("原格交互与方块环", "StormNativeAction.java", "服务端原格射程、破坏与多格原子放置权威复核"),
    ("原格交互与方块环", "StormNativeMenu.java", "防重生撞号的跨维原生/模组容器菜单会话代理"),
    ("原格交互与方块环", "StormNativeAim.java", "已加载无歧义坐标系内的首个真实原格拾取"),
    ("原格交互与方块环", "FlowPath.java", "方块环单位立方体纯数学轨迹（无相机/实体态）"),
)

TYPE_DECL_RE = re.compile(
    r"\b(?:(?:public|protected|private|abstract|final|sealed|non-sealed|static)\s+)*"
    r"(class|interface|enum|record)\s+([A-Za-z_][A-Za-z0-9_]*)\b"
)
METHOD_DECL_RE = re.compile(
    r"^\s*(?:(?:public|protected|private|static|final|abstract|synchronized|default|native|strictfp)\s+)*"
    r"(?:<[^>{;]+>\s+)?"
    r"([A-Za-z0-9_$.<>\[\], ?]+?)\s+"
    r"([a-z][A-Za-z0-9_]*)\s*\(([^)]*)\)"
)
CONTROL_KEYWORDS = frozenset({"if", "for", "while", "switch", "catch", "synchronized", "return", "new", "throw"})
SKIP_METHOD_NAMES = frozenset({"equals", "hashCode", "toString", "compareTo", "clone"})
ENTRY_VERBS = frozenset(
    {
        "actorMap",
        "affineBasis",
        "of",
        "load",
        "save",
        "read",
        "write",
        "open",
        "close",
        "build",
        "cast",
        "pick",
        "ray",
        "box",
        "beam",
        "bind",
        "clear",
        "handle",
        "tick",
        "render",
        "draw",
        "project",
        "bake",
        "confirm",
        "verify",
        "find",
        "register",
        "place",
        "destroy",
        "breakable",
        "sample",
        "unpack",
        "invalidate",
        "reload",
        "fallback",
        "active",
        "supported",
        "accepts",
        "canPlace",
        "canBreak",
        "contains",
        "local",
        "contact",
        "extendAll",
        "retain",
        "update",
    }
)


@dataclass(frozen=True)
class JavaTypeInfo:
    rel_path: str
    package_key: str
    kind: str
    name: str
    lines: int
    javadoc: str
    key_methods: tuple[str, ...]


def _extract_first_javadoc(source: str) -> str:
    """Extract the first sentence of the top-level Javadoc comment preceding the class declaration."""
    m = re.search(r"/\*\*(.*?)\*/", source, re.DOTALL)
    if not m:
        return ""
    body = m.group(1)
    # Ignore license headers if any; stop before @param/@return/@author tags
    cleaned_lines: list[str] = []
    for raw_line in body.splitlines():
        line = re.sub(r"^\s*\*?\s?", "", raw_line).strip()
        if line.startswith("@"):
            break
        if line:
            cleaned_lines.append(line)
    if not cleaned_lines:
        return ""
    text = " ".join(cleaned_lines)
    text = re.sub(r"\s+", " ", text).strip()
    # Keep first sentence cleanly
    sent = re.split(r"(?<=[.。!?])\s+", text, maxsplit=1)[0]
    if len(sent) > 100:
        sent = sent[:97].rstrip() + "..."
    return sent


def _lex_with_depth(source: str) -> list[tuple[int, str]]:
    """Strip comments & string interiors, returning (brace_depth_at_line_start, cleaned_line)."""
    out: list[tuple[int, str]] = []
    buf: list[str] = []
    depth = 0
    line_start_depth = 0
    i = 0
    n = len(source)

    def flush_line() -> None:
        nonlocal line_start_depth
        out.append((line_start_depth, "".join(buf)))
        buf.clear()
        line_start_depth = depth

    while i < n:
        ch = source[i]
        nxt = source[i + 1] if i + 1 < n else ""

        if ch == "\n":
            flush_line()
            i += 1
            continue

        # Line comment
        if ch == "/" and nxt == "/":
            i += 2
            while i < n and source[i] != "\n":
                i += 1
            continue

        # Block comment
        if ch == "/" and nxt == "*":
            i += 2
            buf.append(" ")
            while i < n:
                if source[i] == "*" and i + 1 < n and source[i + 1] == "/":
                    i += 2
                    break
                if source[i] == "\n":
                    flush_line()
                i += 1
            continue

        # Text block """..."""
        if ch == '"' and source[i : i + 3] == '"""':
            i += 3
            buf.append('""')
            while i < n:
                if source[i] == "\\" and i + 1 < n:
                    if source[i + 1] == "\n":
                        flush_line()
                    i += 2
                    continue
                if source[i : i + 3] == '"""':
                    i += 3
                    break
                if source[i] == "\n":
                    flush_line()
                i += 1
            continue

        # String literal
        if ch == '"':
            i += 1
            buf.append('""')
            while i < n:
                if source[i] == "\\" and i + 1 < n:
                    i += 2
                    continue
                if source[i] == '"':
                    i += 1
                    break
                if source[i] == "\n":
                    flush_line()
                    i += 1
                    break
                i += 1
            continue

        # Char literal
        if ch == "'":
            i += 1
            buf.append("''")
            while i < n:
                if source[i] == "\\" and i + 1 < n:
                    i += 2
                    continue
                if source[i] == "'":
                    i += 1
                    break
                if source[i] == "\n":
                    flush_line()
                    i += 1
                    break
                i += 1
            continue

        if ch == "{":
            depth += 1
        elif ch == "}":
            depth = max(0, depth - 1)
        buf.append(ch)
        i += 1

    if buf:
        flush_line()
    return out


def parse_java_file(path: Path, flex_dir: Path) -> JavaTypeInfo:
    raw = path.read_text(encoding="utf-8")
    rel_path = path.relative_to(flex_dir).as_posix()
    parent = path.relative_to(flex_dir).parent.as_posix()
    package_key = "." if parent == "." else parent
    line_count = len(raw.splitlines())
    javadoc = _extract_first_javadoc(raw)

    lexed = _lex_with_depth(raw)

    # Extract top-level type at depth == 0
    kind = "class"
    type_name = path.stem
    depth0_lines = [line for d, line in lexed if d == 0]
    depth0_text = "\n".join(depth0_lines)
    # Strip annotations like @Foo(...) before matching type declaration
    depth0_no_ann = re.sub(r"@[A-Za-z_][A-Za-z0-9_.]*(?:\s*\([^)]*\))?", " ", depth0_text)
    for m in TYPE_DECL_RE.finditer(depth0_no_ann):
        k, nm = m.group(1), m.group(2)
        if nm == path.stem:
            kind, type_name = k, nm
            break
    else:
        m = TYPE_DECL_RE.search(depth0_no_ann)
        if m:
            kind, type_name = m.group(1), m.group(2)

    # Extract direct member methods at depth == 1 (ignoring inner classes at depth >= 2)
    methods_scored: list[tuple[int, str]] = []
    seen_names: set[str] = set()
    for d, line in lexed:
        if d != 1:
            continue
        stripped = line.strip()
        if not stripped or stripped.startswith(("@", "return ", "if ", "for ", "while ", "switch ")):
            continue
        if "private " in stripped.split("(")[0]:
            continue
        if "=" in stripped.split("(")[0]:
            continue
        m = METHOD_DECL_RE.match(line)
        if not m:
            continue
        ret_type, m_name = m.group(1).strip(), m.group(2).strip()
        if m_name in CONTROL_KEYWORDS or m_name in SKIP_METHOD_NAMES or m_name == type_name:
            continue
        if ret_type in CONTROL_KEYWORDS or "class " in ret_type or "record " in ret_type:
            continue
        if m_name in seen_names:
            continue
        seen_names.add(m_name)
        is_static = "static " in stripped.split("(")[0]
        score = (0 if m_name in ENTRY_VERBS else 1) * 2 + (0 if is_static else 1)
        methods_scored.append((score, f"{m_name}()"))

    methods_scored.sort(key=lambda item: (item[0], item[1]))
    key_methods = tuple(name for _, name in methods_scored[:4])

    return JavaTypeInfo(
        rel_path=rel_path,
        package_key=package_key,
        kind=kind,
        name=type_name,
        lines=line_count,
        javadoc=javadoc,
        key_methods=key_methods,
    )


def _wrap_names(names: list[str], width: int = 104) -> list[str]:
    lines: list[str] = []
    cur = ""
    for name in names:
        piece = f"`{name}`"
        if not cur:
            cur = piece
        elif len(cur) + 2 + len(piece) <= width:
            cur += ", " + piece
        else:
            lines.append(cur)
            cur = piece
    if cur:
        lines.append(cur)
    return lines


def render_repo_map(root: Path) -> tuple[str, dict[str, int]]:
    flex_dir = root / FLEX_REL
    if not flex_dir.is_dir():
        raise FileNotFoundError(f"缺少柔性源码目录: {FLEX_REL.as_posix()}")

    java_files = sorted(flex_dir.rglob("*.java"), key=lambda p: p.relative_to(flex_dir).as_posix())
    infos = [parse_java_file(p, flex_dir) for p in java_files]
    by_rel = {info.rel_path: info for info in infos}

    by_pkg: dict[str, list[JavaTypeInfo]] = {}
    for info in infos:
        by_pkg.setdefault(info.package_key, []).append(info)

    ordered_pkgs = [p for p in PACKAGE_ORDER if p in by_pkg] + sorted(
        p for p in by_pkg if p not in PACKAGE_ORDER
    )

    out: list[str] = [
        "# 仓库核心原语与源码地图（REPO_MAP · 自动生成，勿手改）",
        "",
        "本文件由 [`tools/gen_repo_map.py`](../tools/gen_repo_map.py) 静态扫描 `src/flex` 自动生成，并由云端 CI 执行 `--check` 强校验防过期。",
        "**防重复造轮子铁律**：任何新 AI 会话在新建工具类、坐标变换、区块访问、渲染通道或账本逻辑前，**必须先检索本表确认是否已有现成原语可复用**。",
        "",
        "## 1. 源码规模与子包分布",
        "",
        f"- **总计**：`{len(infos)}` 个 Java 源码文件（`src/flex/java/io/github/resetsai/witherstorm/flex/`），受 [`tools/check_arch_fitness.py`](../tools/check_arch_fitness.py) 机械守卫。",
        "",
        "| 子包 | 文件数 | 职责与边界 |",
        "|---|---:|---|",
    ]

    for pkg in ordered_pkgs:
        label, role = PACKAGE_LABELS.get(pkg, (f"{pkg}/", "领域子包"))
        out.append(f"| `{label}` | {len(by_pkg[pkg])} | {role} |")

    out.extend(
        [
            "",
            "## 2. 核心可复用底层原语（按领域）",
            "",
            "| 领域 | 类 / 文件 | 类型 | 核心职责 | 关键入口方法 |",
            "|---|---|---|---|---|",
        ]
    )

    core_count = 0
    for domain, rel_path, zh_summary in CORE_PRIMITIVES:
        info = by_rel.get(rel_path)
        if info is None:
            continue
        core_count += 1
        methods_col = ", ".join(f"`{m}`" for m in info.key_methods) if info.key_methods else "—"
        out.append(f"| {domain} | `{info.rel_path}` | `{info.kind}` | {zh_summary} | {methods_col} |")

    out.extend(
        [
            "",
            "## 3. 完整类名清单（CI 漂移检测锚点）",
            "",
            "以下清单覆盖 `src/flex` 全部类；任意新增、重命名或删除均会触发 `tools/gen_repo_map.py --check` 报错，同步命令：`python3 -B tools/gen_repo_map.py --write`。",
            "",
        ]
    )

    for pkg in ordered_pkgs:
        label = PACKAGE_LABELS.get(pkg, (f"{pkg}/", ""))[0]
        names = [info.name for info in sorted(by_pkg[pkg], key=lambda x: x.name)]
        out.append(f"### `{label}` ({len(names)})")
        out.extend(_wrap_names(names))
        out.append("")

    content = "\n".join(out).rstrip() + "\n"
    stats = {
        "total_files": len(infos),
        "core_primitives": core_count,
        "packages": len(ordered_pkgs),
        "lines": len(content.splitlines()),
    }
    return content, stats


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="生成或校验 docs/REPO_MAP.md 紧凑仓库原语地图。")
    parser.add_argument("--root", type=Path, default=ROOT, help="仓库根目录路径（默认当前仓库）")
    mode = parser.add_mutually_exclusive_group(required=True)
    mode.add_argument("--write", action="store_true", help="重新生成并覆盖 docs/REPO_MAP.md")
    mode.add_argument("--check", action="store_true", help="校验 docs/REPO_MAP.md 是否与 src/flex 字节一致")
    args = parser.parse_args(argv)

    root = args.root.resolve()
    try:
        rendered, stats = render_repo_map(root)
    except FileNotFoundError as exc:
        print(f"REPO_MAP_FAIL: {exc}", file=sys.stderr)
        return 1

    target = root / MAP_REL
    if args.write:
        target.parent.mkdir(parents=True, exist_ok=True)
        with target.open("w", encoding="utf-8", newline="\n") as fh:
            fh.write(rendered)
        print(
            f"REPO_MAP_WRITTEN files={stats['total_files']} core={stats['core_primitives']} "
            f"lines={stats['lines']}"
        )
        return 0

    if not target.is_file():
        print(
            f"REPO_MAP_STALE: 缺少 {MAP_REL.as_posix()}，请运行 python3 -B tools/gen_repo_map.py --write",
            file=sys.stderr,
        )
        return 1

    existing = target.read_bytes().decode("utf-8")
    if existing != rendered:
        exp_lines = rendered.splitlines()
        got_lines = existing.splitlines()
        diff_line = 1
        for idx, (a, b) in enumerate(zip(exp_lines, got_lines), 1):
            if a != b:
                diff_line = idx
                break
        else:
            diff_line = min(len(exp_lines), len(got_lines)) + 1
        print(
            f"REPO_MAP_STALE: {MAP_REL.as_posix()}:{diff_line} 与 src/flex 不一致，"
            f"请运行 python3 -B tools/gen_repo_map.py --write",
            file=sys.stderr,
        )
        return 1

    print(
        f"REPO_MAP_OK files={stats['total_files']} core={stats['core_primitives']} "
        f"lines={stats['lines']}"
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
