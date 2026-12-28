#!/usr/bin/env python3
"""Compare explicit StormSolar depth captures against the source volume and moving triangles."""
import argparse
import os
from pathlib import Path
import subprocess
import tempfile

from check_storm_arms import dependency


def main():
    root = Path(__file__).resolve().parents[1]
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("captures", type=Path)
    parser.add_argument("data", type=Path, nargs="?", default=root / "models/storm-v1/data")
    parser.add_argument("--partial", action="store_true", help="inspect only the supplied cases")
    modes = parser.add_mutually_exclusive_group()
    modes.add_argument("--slice", action="store_true", help="require the complete 1:1 trunk and hole sequence")
    modes.add_argument("--tiers", action="store_true", help="compare CPU-only BIND geometry at every detail tier against SVOL")
    args = parser.parse_args()
    if args.partial and args.slice:
        parser.error("--slice requires complete captures")
    if not args.partial:
        required = ("Angle Below Far Full Low Morning Move2 Move3 Near Open Restore "
                    "ReuseDiagA TwiceDiagA TwiceDiagB Up").split()
        if args.slice:
            required = "Afternoon Below Far Full Morning Open Repeat Restore Tilt Up".split()
        prefix = "Seven" if args.slice else "Six"
        missing = [n for n in required if not (args.captures / f"{prefix}{n}.sun").is_file()]
        if missing:
            parser.error("Incomplete StormSolar experiment: " + ", ".join(missing))
    packages = [dependency("org.joml", "joml", "1.10.5"), dependency("com.google.code.gson", "gson", "2.10.1")]
    with tempfile.TemporaryDirectory(prefix="storm-solar-") as out:
        subprocess.run(["javac", "--release", "21", "-Xlint:all", "-sourcepath", root / "src/flex/java",
                        "-cp", os.pathsep.join(packages), "-d", out, root / "tools/StormSolarAudit.java"], check=True)
        cp = os.pathsep.join([out, str(root / "src/flex/resources"), *packages])
        subprocess.run(["java", "-Xmx1536m" if args.tiers else "-Xmx1024m", "-cp", cp, "io.github.resetsai.witherstorm.flex.StormSolarAudit",
                        args.data, args.captures, *(["tiers"] if args.tiers else ["slice"] if args.slice else [])], check=True)


if __name__ == "__main__":
    main()
