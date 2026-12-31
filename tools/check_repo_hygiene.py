"""仓库规范与文档卫生机械门禁（纯 Python 标准库）。

校验范围：
1. Tier 0/1/2 必需治理文件完整性；
2. 治理文档与 ADR 中的相对 Markdown 链接零断链；
3. 活跃治理文档禁止残留死分支名（如 feat/flexible-volume）；
4. 活跃治理文档引用的 .github/workflows/*.yml|yaml 必须真实存在（零幽灵工作流）；
5. docs/decisions/ 编号连续性（从 0001 起无断号、无重号、含一级标题）且全量登记于 docs/INDEX.md；
6. docs/agent-engineering-guide.md 内部 GameTest 基线数字自洽（防旧数字残留）。
"""

from __future__ import annotations

import argparse
from pathlib import Path
import re
import subprocess
import sys


ROOT = Path(__file__).resolve().parent.parent

REQUIRED_GOVERNANCE_FILES = (
    "AGENTS.md",
    "CONTRIBUTING.md",
    "README.md",
    "ROADMAP.md",
    ".github/copilot-instructions.md",
    ".github/pull_request_template.md",
    ".github/workflows/build.yml",
    "docs/INDEX.md",
    "docs/agent-engineering-guide.md",
    "docs/DECISIONS.md",
    "docs/architecture.md",
    "tools/ci_config.json",
    "tools/ci_run.py",
    "tools/check_arch_fitness.py",
    "docs/industrial-standards.md",
    "CHANGELOG.md",
    ".github/CODEOWNERS",
)

ACTIVE_GOVERNANCE_DOCS = (
    "AGENTS.md",
    "CONTRIBUTING.md",
    "README.md",
    ".github/copilot-instructions.md",
    ".github/pull_request_template.md",
    "docs/INDEX.md",
    "docs/agent-engineering-guide.md",
    "docs/industrial-standards.md",
    "CHANGELOG.md",
)

LINK_CHECK_DOCS = ACTIVE_GOVERNANCE_DOCS + (
    "ROADMAP.md",
    "docs/DECISIONS.md",
    "docs/HANDOFF.md",
    "docs/architecture.md",
)

DEAD_BRANCH_NAMES = ("feat/flexible-volume",)

FENCED_BLOCK_RE = re.compile(r"```.*?```", re.DOTALL)
INLINE_CODE_RE = re.compile(r"`[^`\n]+`")
MD_LINK_RE = re.compile(r"\[[^\]]*\]\(([^)]+)\)")
WORKFLOW_PATH_RE = re.compile(r"\.github/workflows/[A-Za-z0-9._-]+\.ya?ml")
ADR_NAME_RE = re.compile(r"^(\d{4})-[a-z0-9][a-z0-9-]*\.md$")
GUIDE_GT_BASELINE_RE = re.compile(r"基线\s*`?(\d+)/\1`?")


def _strip_code(text: str) -> str:
    text = FENCED_BLOCK_RE.sub("", text)
    return INLINE_CODE_RE.sub("", text)


def _check_required_files(root: Path, errors: list[str]) -> None:
    for rel in REQUIRED_GOVERNANCE_FILES:
        if not (root / rel).is_file():
            errors.append(f"缺少必需治理文件: {rel}")


def _check_links(root: Path, errors: list[str]) -> int:
    targets: list[Path] = []
    for rel in LINK_CHECK_DOCS:
        p = root / rel
        if p.is_file():
            targets.append(p)
    decisions_dir = root / "docs" / "decisions"
    if decisions_dir.is_dir():
        targets.extend(sorted(decisions_dir.glob("*.md")))

    checked = 0
    for doc in targets:
        rel_doc = doc.relative_to(root).as_posix()
        cleaned = _strip_code(doc.read_text(encoding="utf-8"))
        for m in MD_LINK_RE.finditer(cleaned):
            raw_target = m.group(1).strip()
            if not raw_target or raw_target.startswith(("http://", "https://", "mailto:", "#")):
                continue
            # Strip optional markdown link title: path "title"
            path_part = raw_target.split()[0].split("#", 1)[0]
            if not path_part:
                continue
            checked += 1
            resolved = (doc.parent / path_part).resolve()
            try:
                resolved.relative_to(root.resolve())
            except ValueError:
                errors.append(f"相对链接越出仓库根目录: {rel_doc} -> {raw_target}")
                continue
            if not resolved.exists():
                errors.append(f"失效相对链接: {rel_doc} -> {raw_target}")
    return checked


def _check_dead_branches_and_ghost_workflows(root: Path, errors: list[str]) -> None:
    for rel in ACTIVE_GOVERNANCE_DOCS:
        p = root / rel
        if not p.is_file():
            continue
        text = p.read_text(encoding="utf-8")
        # Dead branch check ignores explicit rule mentions describing the ban itself
        for lineno, line in enumerate(text.splitlines(), 1):
            for dead in DEAD_BRANCH_NAMES:
                if dead in line and "死分支" not in line and "禁止" not in line:
                    errors.append(f"活跃治理文档残留死分支名 `{dead}`: {rel}:{lineno}")
        for wf in sorted(set(WORKFLOW_PATH_RE.findall(text))):
            if not (root / wf).is_file():
                errors.append(f"幽灵工作流引用（文件不存在）: {rel} -> {wf}")


def _check_adrs(root: Path, errors: list[str]) -> int:
    decisions_dir = root / "docs" / "decisions"
    if not decisions_dir.is_dir():
        errors.append("缺少 ADR 目录: docs/decisions")
        return 0

    adr_files = sorted(decisions_dir.glob("*.md"))
    if not adr_files:
        errors.append("docs/decisions 目录下无任何 ADR 文件")
        return 0

    index_path = root / "docs" / "INDEX.md"
    index_text = index_path.read_text(encoding="utf-8") if index_path.is_file() else ""

    seen_nums: dict[int, str] = {}
    for adr in adr_files:
        m = ADR_NAME_RE.match(adr.name)
        if not m:
            errors.append(f"ADR 文件名不符合 4 位编号规范 (NNNN-slug.md): docs/decisions/{adr.name}")
            continue
        num = int(m.group(1))
        if num in seen_nums:
            errors.append(f"ADR 编号重复 {num:04d}: {seen_nums[num]} 与 {adr.name}")
        else:
            seen_nums[num] = adr.name

        first_line = adr.read_text(encoding="utf-8").splitlines()[0] if adr.stat().st_size > 0 else ""
        if not first_line.startswith("# "):
            errors.append(f"ADR 首行缺少一级标题 `# `: docs/decisions/{adr.name}")

        if index_text and adr.name not in index_text:
            errors.append(f"ADR 未在 docs/INDEX.md 登记: docs/decisions/{adr.name}")

    if seen_nums:
        max_num = max(seen_nums)
        for expected in range(1, max_num + 1):
            if expected not in seen_nums:
                errors.append(f"ADR 编号存在未说明断层: 缺少 {expected:04d}-*.md")

    return len(seen_nums)


def _check_guide_consistency(root: Path, errors: list[str]) -> None:
    guide = root / "docs" / "agent-engineering-guide.md"
    if not guide.is_file():
        return
    text = guide.read_text(encoding="utf-8")
    # Extract GameTest baseline numbers (e.g. 372/372) mentioned alongside "基线"
    found: set[str] = set()
    for line in text.splitlines():
        if "GameTest" in line or "required tests passed" in line:
            for m in GUIDE_GT_BASELINE_RE.finditer(line):
                val = int(m.group(1))
                # Ignore small base-suite counts like 12/12; check flex GameTest counts (>= 100)
                if val >= 100:
                    found.add(f"{val}/{val}")
    if len(found) > 1:
        errors.append(
            "docs/agent-engineering-guide.md 内部柔性 GameTest 基线数字矛盾: "
            + ", ".join(sorted(found))
        )


def _check_base_diff(root: Path, base_ref: str, errors: list[str]) -> int:
    proc = subprocess.run(
        ["git", "diff", "--name-only", f"{base_ref}...HEAD"],
        cwd=root,
        capture_output=True,
        text=True,
        check=False,
    )
    if proc.returncode != 0:
        errors.append(f"无法计算相对基线 {base_ref} 的提交差异: {proc.stderr.strip()}")
        return 0
    changed = [line.strip() for line in proc.stdout.splitlines() if line.strip()]
    for rel in changed:
        if rel.startswith("models/storm-v1/data/"):
            errors.append(f"相对 {base_ref} 修改了受保护原稿资产: {rel}")
    return len(changed)


def check_repo(root: Path, base_ref: str | None = None) -> tuple[list[str], dict[str, int]]:
    errors: list[str] = []
    _check_required_files(root, errors)
    links_checked = _check_links(root, errors)
    _check_dead_branches_and_ghost_workflows(root, errors)
    adrs_checked = _check_adrs(root, errors)
    _check_guide_consistency(root, errors)
    diff_files = _check_base_diff(root, base_ref, errors) if base_ref else 0
    return errors, {
        "links": links_checked,
        "adrs": adrs_checked,
        "diff_files": diff_files,
    }


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="检查仓库文档规范、链接、ADR 连续性与治理卫生。")
    parser.add_argument("--root", type=Path, default=ROOT, help="仓库根目录路径（默认当前仓库）")
    parser.add_argument("--base", default=None, help="可选：核对相对指定 Git 基线引用的提交级 diff")
    args = parser.parse_args(argv)

    errors, stats = check_repo(args.root.resolve(), args.base)
    if errors:
        for err in errors:
            print(f"HYGIENE_FAIL: {err}", file=sys.stderr)
        return 1
    print(
        f"REPO_HYGIENE_OK links={stats['links']} adrs={stats['adrs']}"
        + (f" diff_files={stats['diff_files']}" if args.base else "")
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
