#!/usr/bin/env python3
"""Replay comparison camera geometry or long resting poses against the user's SVOL sample."""
import argparse
import os
from pathlib import Path
import subprocess
import tempfile

from check_storm_heads import dependency


def main():
    root = Path(__file__).resolve().parents[1]
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("data", type=Path, nargs="?", default=root / "models/storm-v1/data")
    parser.add_argument("--sources", type=Path, default=root / "src/flex/java",
                        help="Java source root of an archived rig for the same model")
    modes = parser.add_mutually_exclusive_group()
    modes.add_argument("--roots", action="store_true", help="check the real jaw cells, hinges and rear tooth clearance")
    modes.add_argument("--idle", action="store_true", help="compare 4/8/12 second idle windows")
    args = parser.parse_args()
    tool = "StormIdlePulse" if args.idle else "StormJawRoot" if args.roots else "StormJawTrace"
    libraries = [dependency("org.joml", "joml", "1.10.5"), dependency("com.google.code.gson", "gson", "2.10.1")]
    with tempfile.TemporaryDirectory(prefix="storm-angles-") as out:
        subprocess.run(["javac", "--release", "21", "-Xlint:all", "-cp", os.pathsep.join(libraries),
                        "-sourcepath", args.sources, "-d", out, root / "tools/benchmarks" / f"{tool}.java"],
                       check=True)
        cp = os.pathsep.join([out, str(root / "src/flex/resources"), *libraries])
        subprocess.run(["java", "-XX:ActiveProcessorCount=2", "-Xmx1700m", "-cp", cp,
                        "io.github.resetsai.witherstorm.flex.motion." + tool, args.data], check=True)


if __name__ == "__main__":
    main()
