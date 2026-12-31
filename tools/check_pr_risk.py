"""PR 风险分级与跨模型红队审计包生成器（Session-Agnostic，纯 Python 标准库）。

任何新 AI 会话接手仓库时，无需依赖历史聊天记忆，只需运行本脚本即可机械判定当前分支/PR 的风险等级：
- Tier A（低风险）：仅涉及文档、门禁、单测、CI 配置或非红区代码；满足 L1 云端 CI 全绿 + L2 独立对抗审查零 P0/P1 后可按仓库策略合入。
- Tier B（高危红区）：命中以下任一核心红区路径时，除 L1/L2 外必须生成紧凑跨模型红队审计包（--audit-packet）完成 1 轮异构模型终审并清零真缺陷：
  1. 持久化与守恒账本（StormEdits / StormScars / StormReserve / StageSupply* / StormStorage）
  2. 网络协议与广播（*Packet.java / FlowBroadcast）
  3. 区块加载、租约与多人同步（StormWorkset / StormNativeMenu / StormNativeAction / StormLease*）
  4. 核心渲染与光影管线（FlowRenderer / StormShadow / StormPipeline / FlexRenderer / StormExact*）
  5. 核心原稿资产、构建链、CI 工作流、ADR 与路线图（models/storm-v1/data/、.github/workflows/、build.gradle、gradle/、docs/decisions/、ROADMAP.md）
"""

from __future__ import annotations

import argparse
from pathlib import Path
import re
import subprocess
import sys


ROOT = Path(__file__).resolve().parent.parent

# (category_label, regex_pattern, invariant_checklist)
RED_ZONE_RULES: tuple[tuple[str, re.Pattern[str], str], ...] = (
    (
        "持久化与守恒账本",
        re.compile(
            r"(?:^|/)(?:StormEdits|StormScars|StormReserve|StageSupply[^/]*|StormStorage)\.java$"
        ),
        "核查旧版存档兼容、缺损/越界强负例拒收、实材唯一所有权守恒（零复制/零吞物/不静默回填空气）。",
    ),
    (
        "网络协议与广播",
        re.compile(r"(?:^|/)(?:[^/]*Packet|FlowBroadcast)\.java$"),
        "核查线格式前后兼容、字节边界与上限（如 FlowPacket.LIMIT=8192）、服务端权威校验与防畸形包崩溃。",
    ),
    (
        "区块强载/租约/多人同步",
        re.compile(
            r"(?:^|/)(?:StormWorkset|StormNativeMenu|StormNativeAction|StormLease[^/]*)\.java$"
        ),
        "核查冷区热路径零同步强载（仅用 getChunkNow）、并发/重登/换维租约释放、事务回滚原子性与 6 邻格失效。",
    ),
    (
        "核心渲染与光影管线",
        re.compile(
            r"(?:^|/)(?:FlowRenderer|StormShadow|StormPipeline|FlexRenderer|StormExact[^/]*)\.java$"
        ),
        "核查 M6.5a EXACT 逐格基线、ADR 010 光影/雾合规（零 setupNoFog / 零硬编码天空满光）、零逐格 GC 分配与 Iris 回退。",
    ),
    (
        "受保护原稿/构建链/CI工作流/架构决策",
        re.compile(
            r"^(?:models/storm-v1/data/|\.github/workflows/|gradle/|docs/decisions/|build\.gradle$|settings\.gradle$|gradle\.properties$|ROADMAP\.md$)"
        ),
        "核查不可变原稿完整性、最小权限 CI 安全边界、Sable SHA-512 校验、ADR 编号连续性与路线图整项验收证据。",
    ),
)


def classify_files(paths: list[str]) -> tuple[str, list[tuple[str, str, str]]]:
    """Classify changed repo-relative paths into Tier A or Tier B with matched red-zone reasons."""
    hits: list[tuple[str, str, str]] = []
    for raw in paths:
        rel = raw.strip().replace("\\", "/")
        if not rel:
            continue
        for category, pattern, invariant in RED_ZONE_RULES:
            if pattern.search(rel):
                hits.append((rel, category, invariant))
                break
    tier = "B" if hits else "A"
    return tier, hits


def _git_changed_files(root: Path, base_ref: str) -> list[str]:
    proc = subprocess.run(
        ["git", "diff", "--name-only", f"{base_ref}...HEAD"],
        cwd=root,
        capture_output=True,
        text=True,
        check=False,
    )
    if proc.returncode != 0:
        raise RuntimeError(f"git diff --name-only {base_ref}...HEAD 失败: {proc.stderr.strip()}")
    return [line.strip() for line in proc.stdout.splitlines() if line.strip()]


def _git_diff_patch(root: Path, base_ref: str, files: list[str], max_chars: int) -> str:
    if not files:
        return ""
    proc = subprocess.run(
        ["git", "diff", f"{base_ref}...HEAD", "--", *files],
        cwd=root,
        capture_output=True,
        text=True,
        check=False,
    )
    if proc.returncode != 0:
        raise RuntimeError(f"git diff 失败: {proc.stderr.strip()}")
    text = proc.stdout
    if len(text) > max_chars:
        text = text[:max_chars] + f"\n... [TRUNCATED: 原始 diff 共 {len(proc.stdout)} 字符，已截断至 {max_chars} 字符]\n"
    return text


def build_audit_packet(
    tier: str,
    hits: list[tuple[str, str, str]],
    all_files: list[str],
    diff_text: str,
) -> str:
    invariants: list[str] = []
    seen_cat: set[str] = set()
    for _, cat, inv in hits:
        if cat not in seen_cat:
            seen_cat.add(cat)
            invariants.append(f"- **{cat}**：{inv}")

    lines = [
        "# 跨模型红队单轮审计包（wither-storm-neoforge）",
        "",
        f"- **风险等级**：Tier {tier}",
        f"- **变更文件数**：{len(all_files)}（命中红区：{len(hits)}）",
        "- **红区命中清单**：",
    ]
    if hits:
        for rel, cat, _ in hits:
            lines.append(f"  - `{rel}` [{cat}]")
    else:
        lines.append("  - 无（Tier A 低风险变更，常规无需消耗跨模型额度）")

    lines.extend(
        [
            "",
            "## 必须守住的不变量（请按此反向寻找反例与漏洞）",
            *(invariants or ["- 仅检查逻辑回归、门禁绕过与边界条件。"]),
            "",
            "## 审计输出要求（仅 1 轮，禁止客套）",
            "仅列出真实可复现缺陷，按 `[P0-Blocker]` / `[P1-High]` / `[P2-Medium]` 分级，每条写明：`文件:行号`、触发路径、最小修复建议；若未发现真实缺陷，直接回复 `NO_BLOCKERS_FOUND`。",
            "",
            "## 精准 Diff",
            "```diff",
            diff_text.rstrip(),
            "```",
        ]
    )
    return "\n".join(lines)


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="机械判定 PR 风险等级（Tier A/B）并按需生成跨模型审计包。")
    parser.add_argument("--root", type=Path, default=ROOT, help="仓库根目录路径（默认当前仓库）")
    parser.add_argument("--base", default=None, help="对比的 Git 基线引用（如 origin/main）")
    parser.add_argument("--files", nargs="*", default=None, help="显式传入相对路径列表（替代 git diff）")
    parser.add_argument("--audit-packet", action="store_true", help="输出可直接复制给跨模型红队的单轮审计包")
    parser.add_argument("--max-diff-chars", type=int, default=24000, help="审计包内嵌 diff 最大字符数")
    args = parser.parse_args(argv)

    root = args.root.resolve()
    if args.files is not None:
        files = list(args.files)
    elif args.base:
        try:
            files = _git_changed_files(root, args.base)
        except RuntimeError as exc:
            print(f"PR_RISK_ERROR: {exc}", file=sys.stderr)
            return 2
    else:
        print("PR_RISK_ERROR: 必须提供 --base <ref> 或 --files <path...>", file=sys.stderr)
        return 2

    tier, hits = classify_files(files)
    if args.audit_packet:
        hit_set = {rel for rel, _, _ in hits}
        diff_files = [rel for rel, _, _ in hits] + [rel for rel in files if rel not in hit_set]
        diff_text = _git_diff_patch(root, args.base, diff_files, args.max_diff_chars) if args.base else ""
        print(build_audit_packet(tier, hits, files, diff_text))
        return 0

    print(f"PR_RISK_TIER={tier} changed={len(files)} red_zone_hits={len(hits)}")
    for rel, cat, _ in hits:
        print(f"RED_ZONE_HIT: {rel} [{cat}]")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
