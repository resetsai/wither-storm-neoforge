#!/usr/bin/env python3
"""Compile the JDK-only score and optionally measure a local SVOL volume's branch paths."""
import argparse
import json
from pathlib import Path
import subprocess
import tempfile


def paths(path):
    if path is None:
        return ""
    groups = json.loads(path.read_text(encoding="utf-8"))["groups"]
    branch_ids = ["arm_w", "arm_e", *[f"whip_{i}" for i in range(1, 7)],
                  *[f"inner_{i:02}" for i in range(1, 6)]]
    rows = []
    for i, name in zip([*range(2, 10), *range(16, 21)], branch_ids, strict=True):
        if groups[i]["id"] != name:
            raise ValueError(f"Unexpected group {i}, expected {name}")
        points = groups[i]["path"]
        if len(points) < 2 or any(len(pt) != 3 for pt in points):
            raise ValueError(f"Missing path for {name}")
        rows.append(" ".join(map(str, [i, *(x for pt in points for x in pt)])))
    return "\n".join(rows) + "\n"


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("volume", type=Path, nargs="?", help="local storm-v1/data/volume.json")
    data = paths(parser.parse_args().volume)
    src = Path(__file__).resolve().parents[1] / "src"
    pkg = "io.github.resetsai.witherstorm.flex.motion"
    folder = Path("java", *pkg.split("."))
    with tempfile.TemporaryDirectory(prefix="storm-score-") as out:
        subprocess.run(["javac", "--release", "21", "-Xlint:all", "-d", out,
                        "-sourcepath", src / "flex" / "java",
                        src / "flex" / folder / "StormScore.java",
                        src / "flex" / folder / "ArmChoreography.java",
                        src / "flexTests" / folder / "StormScoreTests.java"], check=True)
        args = ["--paths"] if data else []
        subprocess.run(["java", "-Xmx192m", "-cp", out, f"{pkg}.StormScoreTests", *args],
                       input=data, text=True, check=True)


if __name__ == "__main__":
    main()
