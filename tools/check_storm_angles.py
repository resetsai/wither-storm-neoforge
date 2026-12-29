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
    modes.add_argument("--oral", action="store_true", help="compare mouth clearances with actual short selections")
    modes.add_argument("--dental", action="store_true", help="check every white tooth against rigid jaw rotation")
    modes.add_argument("--bite", action="store_true", help="cross-check bite stops against real-volume contacts")
    parser.add_argument("--baseline", action="store_true", help="record historical dental distortion instead of rejecting it")
    args = parser.parse_args()
    if args.baseline and not args.dental:
        parser.error("--baseline requires --dental")
    tool = next((name for selected, name in (
        (args.idle, "StormIdlePulse"), (args.roots, "StormJawRoot"),
        (args.oral, "StormOralTrace"), (args.dental, "StormDentalGrid"), (args.bite, "StormBiteAudit")
    ) if selected), "StormJawTrace")
    options = ["--baseline"] if args.baseline else []
    libraries = [dependency("org.joml", "joml", "1.10.5"), dependency("com.google.code.gson", "gson", "2.10.1")]
    with tempfile.TemporaryDirectory(prefix="storm-angles-") as out:
        subprocess.run(["javac", "--release", "21", "-Xlint:all", "-cp", os.pathsep.join(libraries),
                        "-sourcepath", args.sources, "-d", out, root / "tools/benchmarks" / f"{tool}.java"],
                       check=True)
        cp = os.pathsep.join([out, str(root / "src/flex/resources"), *libraries])
        subprocess.run(["java", "-XX:ActiveProcessorCount=2", "-Xmx1700m", "-cp", cp,
                        "io.github.resetsai.witherstorm.flex.motion." + tool, args.data, *options], check=True)


if __name__ == "__main__":
    main()
