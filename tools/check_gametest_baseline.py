#!/usr/bin/env python3
"""Keep the required GameTest inventory from shrinking or being renamed in silence."""

from __future__ import annotations

import argparse
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
BASELINE = ROOT / "docs/process/gametest-baseline.txt"
SOURCE_ROOTS = (
    ROOT / "src/flexTests",
    ROOT / "src/blockTests",
    ROOT / "src/sableLab",
)
METHOD = re.compile(r"@GameTest\b[^\n]*\n\s*public static void (\w+)\s*\(", re.M)
CLASS = re.compile(r"public (?:final )?class (\w+)")
COUNT_LINE = re.compile(r"^count=(\d+)\s*$")
TEST_LINE = re.compile(r"^test=(\S+)\s*$")
DOC_COUNT = re.compile(
    r"(?:全量|当前)\s*(\d+)\s*项(?:柔性)?\s*GameTest|GameTest[^\n]{0,12}(?:全量|当前)\s*(\d+)\s*项"
)


def inventory() -> list[str]:
    names: list[str] = []
    for root in SOURCE_ROOTS:
        for path in sorted(root.rglob("*.java")):
            text = path.read_text(encoding="utf-8")
            class_match = CLASS.search(text)
            cls = class_match.group(1) if class_match else path.stem
            for method in METHOD.findall(text):
                names.append(f"{cls}.{method}")
    if len(names) != len(set(names)):
        raise SystemExit("duplicate GameTest names in source")
    return names


def read_baseline(path: Path = BASELINE) -> tuple[int, list[str]]:
    if not path.is_file():
        raise SystemExit(f"missing baseline {path}")
    count = None
    tests: list[str] = []
    for raw in path.read_text(encoding="utf-8").splitlines():
        line = raw.strip()
        if not line or line.startswith("#"):
            continue
        count_match = COUNT_LINE.match(line)
        test_match = TEST_LINE.match(line)
        if count_match:
            count = int(count_match.group(1))
        elif test_match:
            tests.append(test_match.group(1))
        else:
            raise SystemExit(f"unreadable baseline line: {raw}")
    if count is None:
        raise SystemExit("baseline missing count=")
    if count != len(tests):
        raise SystemExit(f"baseline count {count} != listed tests {len(tests)}")
    if len(tests) != len(set(tests)):
        raise SystemExit("baseline lists a test twice")
    return count, tests


def write_baseline(path: Path = BASELINE) -> None:
    names = inventory()
    lines = [
        "# Required GameTest inventory for ./gradlew -Pflex -PsableLab runGameTestServer",
        "# Source roots: src/flexTests, src/blockTests, src/sableLab",
        "# Update this file in the same commit that adds, removes or renames a test.",
        f"count={len(names)}",
    ]
    lines.extend(f"test={name}" for name in names)
    path.write_text("\n".join(lines) + "\n", encoding="utf-8")


def check_docs(count: int) -> None:
    files = [ROOT / "ROADMAP.md", ROOT / "README.md", ROOT / "AGENTS.md"]
    files.extend(sorted((ROOT / "docs/process").glob("*.md")))
    for path in files:
        if not path.is_file():
            continue
        text = path.read_text(encoding="utf-8")
        for match in DOC_COUNT.finditer(text):
            claimed = int(match.group(1) or match.group(2))
            if claimed != count:
                raise SystemExit(f"{path.relative_to(ROOT)} claims {claimed} GameTests, baseline is {count}")


def check_log(log_path: Path, expected: int) -> None:
    text = log_path.read_text(encoding="utf-8", errors="replace")
    match = re.search(r"All (\d+) required tests passed", text)
    if not match:
        raise SystemExit(f"{log_path} has no 'All N required tests passed'")
    got = int(match.group(1))
    if got != expected:
        raise SystemExit(f"GameTest log passed {got}, baseline is {expected}")
    if re.search(r"[1-9]\d* required tests? failed", text):
        raise SystemExit(f"{log_path} reports failed required tests")


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--write", action="store_true")
    parser.add_argument("--gametest", type=Path)
    args = parser.parse_args()
    if args.write:
        write_baseline()
        print(f"wrote {BASELINE.relative_to(ROOT)}")
        return 0
    source = inventory()
    count, listed = read_baseline()
    if source != listed:
        missing = [name for name in listed if name not in source]
        extra = [name for name in source if name not in listed]
        raise SystemExit(
            "GameTest inventory drifted from docs/process/gametest-baseline.txt; "
            f"missing={missing[:8]} extra={extra[:8]}"
        )
    if len(source) < count:
        raise SystemExit(f"required GameTest count dropped to {len(source)}, baseline {count}")
    check_docs(count)
    if args.gametest:
        check_log(args.gametest, count)
    print(f"PASS gametest baseline {count}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
