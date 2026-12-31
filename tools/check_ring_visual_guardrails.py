#!/usr/bin/env python3
"""Mechanical anti-drift guardrail checker for feat/ring-visual-v3."""
import argparse
import re
import subprocess
import sys
from pathlib import Path

REPO = Path(__file__).resolve().parent.parent

PHASE_ALLOWLIST = {
    "A": {
        "src/flex/java/io/github/resetsai/witherstorm/flex/FlowPath.java",
        "src/flex/java/io/github/resetsai/witherstorm/flex/FlowReplica.java",
        "src/flex/java/io/github/resetsai/witherstorm/flex/FlowRenderer.java",
        "src/flex/java/io/github/resetsai/witherstorm/flex/StormView.java",
        "src/flexTests/java/io/github/resetsai/witherstorm/flex/FlowFlightTests.java",
    },
    "B": {
        "src/flex/java/io/github/resetsai/witherstorm/flex/FlowPath.java",
        "src/flex/java/io/github/resetsai/witherstorm/flex/FlowPacket.java",
        "src/flex/java/io/github/resetsai/witherstorm/flex/FlowBroadcast.java",
        "src/flex/java/io/github/resetsai/witherstorm/flex/FlowReplica.java",
        "src/flex/java/io/github/resetsai/witherstorm/flex/FlowRenderer.java",
        "src/flex/java/io/github/resetsai/witherstorm/flex/StormView.java",
        "src/flexTests/java/io/github/resetsai/witherstorm/flex/FlowFlightTests.java",
    },
    "C": {
        "src/flex/java/io/github/resetsai/witherstorm/flex/StageSupply.java",
        "src/flex/java/io/github/resetsai/witherstorm/flex/StormReserve.java",
        "src/flex/java/io/github/resetsai/witherstorm/flex/WoundFront.java",
        "src/flex/java/io/github/resetsai/witherstorm/flex/TissueRepair.java",
        "src/flex/java/io/github/resetsai/witherstorm/flex/StageHand.java",
        "src/flexTests/java/io/github/resetsai/witherstorm/flex/RingFlowLifecycleTests.java",
    },
    "D": {
        "src/flex/java/io/github/resetsai/witherstorm/flex/FlexEvents.java",
        "src/flex/java/io/github/resetsai/witherstorm/flex/FlowPacket.java",
        "src/flex/java/io/github/resetsai/witherstorm/flex/FlowPath.java",
        "src/flex/java/io/github/resetsai/witherstorm/flex/FlowReplica.java",
        "src/flex/java/io/github/resetsai/witherstorm/flex/FlowRenderer.java",
        "src/flex/java/io/github/resetsai/witherstorm/flex/StageSupply.java",
        "src/flex/java/io/github/resetsai/witherstorm/flex/StormReserve.java",
        "src/flex/java/io/github/resetsai/witherstorm/flex/StormView.java",
        "src/flex/java/io/github/resetsai/witherstorm/flex/TissueRepair.java",
        "src/flex/java/io/github/resetsai/witherstorm/flex/WoundFront.java",
        "src/flexTests/java/io/github/resetsai/witherstorm/flex/FlowFlightTests.java",
        "src/flexTests/java/io/github/resetsai/witherstorm/flex/RingFlowLifecycleTests.java",
        "src/flexShowcase/java/io/github/resetsai/witherstorm/flex/RingShowcase.java",
        "tools/recipes/ring-v3-phase-d.txt",
        "tools/recipes/ring-v3-fullscale.txt",
        "tools/check_ring_visual_guardrails.py",
        "ROADMAP.md",
        "README.md",
        "docs/INDEX.md",
        "docs/architecture.md",
        "docs/REPO_MAP.md",
        "docs/industrial-standards.md",
        "docs/decisions/0012-ring-knockdown-replaces-grab.md",
        "tools/check_arch_fitness.py",
    },
}

FORBIDDEN_FILES = {
    "docs/decisions/0006-interception.md",
    "docs/archive/snapshots/DECISIONS.md",
}

FORBIDDEN_PATTERNS_IN_FLOW_RENDERER = [
    (r"setupNoFog", "禁止调用 setupNoFog() 破坏自然距离雾化"),
    (r"RenderType\.lines\s*\(", "禁止在环带渲染中绘制矢量辅助线"),
    (r"DEBUG_LINES|LINE_STRIP", "禁止在环带渲染中绘制线框或丝带"),
]


def run_git(*args: str) -> str:
    return subprocess.check_output(["git", *args], cwd=REPO, text=True).rstrip("\n")


def main() -> int:
    ap = argparse.ArgumentParser(description="Check feat/ring-visual-v3 art & scope guardrails.")
    ap.add_argument("--phase", choices=["init", "A", "B", "C", "D"], default="init")
    args = ap.parse_args()

    errors = []

    branch = run_git("rev-parse", "--abbrev-ref", "HEAD").strip()
    if branch != "feat/ring-visual-v3":
        errors.append(f"分支锁失败: 当前在 '{branch}'，必须在 'feat/ring-visual-v3'")

    changed = run_git("status", "--porcelain").splitlines()
    changed_paths = []
    for line in changed:
        if not line.strip():
            continue
        p = line[3:].strip()
        if " -> " in p:
            p = p.split(" -> ")[-1]
        changed_paths.append(p)

    for p in changed_paths:
        if p in FORBIDDEN_FILES or "StormTunnelTests" in p:
            errors.append(f"触碰禁区文件: {p}")
        if args.phase in PHASE_ALLOWLIST and p not in PHASE_ALLOWLIST[args.phase]:
            if not (p.startswith("docs/rendering/ring-visual-") or p.startswith("docs/archive/reports/ring-visual-")) and p != "tools/check_ring_visual_guardrails.py":
                errors.append(f"Phase {args.phase} 越界修改文件: {p}")

    fp = REPO / "src/flex/java/io/github/resetsai/witherstorm/flex/FlowPacket.java"
    if fp.exists():
        txt = fp.read_text(encoding="utf-8")
        if not re.search(r"static\s+final\s+int\s+LIMIT\s*=\s*8192\s*;", txt):
            errors.append("FlowPacket.LIMIT != 8192 守恒上限被破坏")

    fr = REPO / "src/flex/java/io/github/resetsai/witherstorm/flex/FlowRenderer.java"
    if fr.exists():
        txt = fr.read_text(encoding="utf-8")
        for pat, msg in FORBIDDEN_PATTERNS_IN_FLOW_RENDERER:
            if re.search(pat, txt):
                errors.append(f"FlowRenderer 美术红线违规: {msg}")
        if args.phase in ("A", "B", "C", "D") and "LightTexture.pack(4,15)" in txt.replace(" ", ""):
            errors.append("FlowRenderer 仍残留硬编码满天光 LightTexture.pack(4,15)")

    if errors:
        print("GUARDRAIL FAIL:")
        for e in errors:
            print(f"  - {e}")
        return 1

    print(f"GUARDRAIL OK (branch={branch}, phase={args.phase}, changed={len(changed_paths)})")
    return 0


if __name__ == "__main__":
    sys.exit(main())
