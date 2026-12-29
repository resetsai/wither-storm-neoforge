#!/usr/bin/env python3
"""Audit every original-scale surface page without launching Minecraft."""
import argparse
import os
from pathlib import Path
import subprocess
import tempfile

from check_storm_heads import dependency


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    root = Path(__file__).resolve().parents[1]
    parser.add_argument("data", nargs="?", type=Path, default=root / "models/storm-v1/data")
    parser.add_argument("--reference-first", action="store_true", help="build the full reference first for cold-start comparisons")
    args = parser.parse_args()
    libs = [dependency("com.google.code.gson", "gson", "2.10.1"), dependency("org.joml", "joml", "1.10.5")]
    cp = os.pathsep.join(map(str, libs))
    with tempfile.TemporaryDirectory(prefix="storm-exact-") as out:
        subprocess.run(["javac", "--release", "21", "-Xlint:all", "-cp", cp, "-sourcepath",
                        root / "src/flex/java", "-d", out, root / "tools/benchmarks/ExactAudit.java"],
                       check=True)
        subprocess.run(["java", "-XX:ActiveProcessorCount=2", "-Xmx800m", "-cp",
                        os.pathsep.join([out, str(root / "src/flex/resources"), cp]),
                        "io.github.resetsai.witherstorm.flex.skin.ExactAudit", args.data,
                        *(["--reference-first"] if args.reference_first else [])], check=True)


if __name__ == "__main__":
    main()
