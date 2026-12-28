#!/usr/bin/env python3
"""Measure full-resolution face counts without expanding the whole mesh."""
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
    args = parser.parse_args()
    gson = dependency("com.google.code.gson", "gson", "2.10.1")
    with tempfile.TemporaryDirectory(prefix="storm-faces-") as out:
        subprocess.run(["javac", "--release", "21", "-Xlint:all", "-cp", gson, "-sourcepath",
                        root / "src/flex/java", "-d", out, root / "tools/benchmarks/StormFaceCount.java"],
                       check=True)
        subprocess.run(["java", "-XX:ActiveProcessorCount=1", "-Xmx448m", "-cp",
                        os.pathsep.join([out, str(gson)]),
                        "io.github.resetsai.witherstorm.flex.volume.StormFaceCount", args.data], check=True)


if __name__ == "__main__":
    main()
