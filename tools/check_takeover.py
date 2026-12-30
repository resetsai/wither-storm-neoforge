#!/usr/bin/env python3
"""Mechanical guards for Codex invariants that a careless edit could erase."""

from __future__ import annotations

import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]

DECISIONS = [
    "0002-unified-volume.md",
    "0003-wound-lining.md",
    "0004-assimilation.md",
    "0005-full-size-intake.md",
    "0006-interception.md",
    "0007-authored-model.md",
    "0008-motion-and-reach.md",
    "0009-local-damage.md",
    "0010-pack-lighting.md",
    "0011-storm-protection.md",
    "0012-sparse-wound-ledger.md",
    "0013-ring-lifecycle-and-no-hand-grab.md",
    "0014-ring-knockdown-and-disk.md",
    "0015-ring-waves-and-tuning.md",
]

WOUND_REASONS = [
    "READY",
    "UNREGISTERED",
    "INTACT",
    "PROTECTED",
    "GLASS",
    "OCCUPIED",
    "DISCONNECTED",
    "PROTECTED_FACE",
    "GLASS_FACE",
    "NO_FACE",
]

ALLOWED_TOP = {
    ".cursor",
    ".github",
    "docs",
    "gradle",
    "models",
    "scripts",
    "src",
    "tools",
}
ALLOWED_ROOT_FILES = {
    ".gitattributes",
    ".gitignore",
    "AGENTS.md",
    "CONTRIBUTING.md",
    "README.md",
    "ROADMAP.md",
    "TEMPLATE_LICENSE.txt",
    "build.gradle",
    "gradle.properties",
    "gradlew",
    "gradlew.bat",
    "settings.gradle",
}
FORBIDDEN_NAMES = {
    "record_showcase.sh",
    "flex-tissue-lining.md",
}


def read(rel: str) -> str:
    path = ROOT / rel
    if not path.is_file():
        raise SystemExit(f"missing {rel}")
    return path.read_text(encoding="utf-8")


def check_decisions() -> None:
    folder = ROOT / "docs/decisions"
    for name in DECISIONS:
        if not (folder / name).is_file():
            raise SystemExit(f"missing decision {name}")
    agents = read("AGENTS.md")
    for needle in ("0002-unified-volume.md", "0003-wound-lining.md", "0004-assimilation.md", "WoundFront"):
        if needle not in agents:
            raise SystemExit(f"AGENTS.md no longer mentions {needle}")


def check_wound_and_repair() -> None:
    wound = read("src/flex/java/io/github/resetsai/witherstorm/flex/WoundFront.java")
    for reason in WOUND_REASONS:
        if f"{reason}(" not in wound:
            raise SystemExit(f"WoundFront lost reason {reason}")
    repair = read("src/flex/java/io/github/resetsai/witherstorm/flex/TissueRepair.java")
    if "WoundFront.Reason.READY" not in repair:
        raise SystemExit("TissueRepair no longer selects WoundFront.Reason.READY")
    if "captureBlockSnapshots" not in repair:
        raise SystemExit("TissueRepair lost snapshot capture")
    scars = read("src/flex/java/io/github/resetsai/witherstorm/flex/StormScars.java")
    if "Display only" not in scars:
        raise SystemExit("StormScars lost the display-only contract")
    if re.search(r"\bsetBlock\b", scars):
        raise SystemExit("StormScars must not write blocks")


def check_tree() -> None:
    for path in ROOT.iterdir():
        name = path.name
        if name in {".git", ".gradle", "build", "run"}:
            continue
        if path.is_dir():
            if name not in ALLOWED_TOP:
                raise SystemExit(f"unexpected top-level directory {name}")
        elif name not in ALLOWED_ROOT_FILES:
            raise SystemExit(f"unexpected top-level file {name}")
    for path in ROOT.rglob("*"):
        if any(part in {".git", ".gradle", "build", "run"} for part in path.parts):
            continue
        if path.name in FORBIDDEN_NAMES:
            raise SystemExit(f"forbidden leftover {path.relative_to(ROOT)}")
        if path.suffix == ".sh" and path.name not in {"gradlew"} and "tools" in path.parts:
            raise SystemExit(f"shell script in tools/: {path.relative_to(ROOT)}")


def main() -> int:
    check_decisions()
    check_wound_and_repair()
    check_tree()
    print("PASS takeover invariants")
    return 0


if __name__ == "__main__":
    sys.exit(main())
