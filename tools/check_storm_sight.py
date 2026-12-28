#!/usr/bin/env python3
"""Replay the three eye axes, light rails and the camera rays from the SWEEP regression."""
import argparse
import os
from pathlib import Path
import subprocess
import tempfile

from check_storm_heads import dependency


def main():
    root = Path(__file__).resolve().parents[1]
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--source", type=Path, default=root / "src/flex/java",
                        help="Set to an extracted src/flex/java to compare another revision")
    args = parser.parse_args()
    base = args.source.resolve()
    flex = base / "io/github/resetsai/witherstorm/flex"
    heart = (flex / "StormHeart.java").read_text(encoding="utf-8").replace(" ", "")
    if "9.8f,7.8f,6.1f,4.9f,3.9f,3.1f,2.45f,1.95f,1.55f,1.23f,1,.80f,.58f" not in heart:
        raise ValueError("Check spine widths against this revision")
    if "*(.692f+.296f*smooth" in heart:
        variant = "soft"
    elif "ratio=WIDTH[layer];" in heart:
        variant = "early"
    else:
        raise ValueError("Unknown spine profile")
    libs = [dependency("org.joml", "joml", "1.10.5"), dependency("com.google.code.gson", "gson", "2.10.1")]
    bench = root / "tools/benchmarks/StormSightCheck.java"
    with tempfile.TemporaryDirectory(prefix="storm-sight-") as out:
        subprocess.run(["javac", "--release", "21", "-Xlint:all", "-cp", os.pathsep.join(libs),
                        "-sourcepath", base, "-d", out, bench], check=True)
        cp = os.pathsep.join([out, str(root / "src/flex/resources"), *libs])
        subprocess.run(["java", "-Xmx640m", "-cp", cp, "io.github.resetsai.witherstorm.flex.StormSightCheck",
                        variant], check=True, cwd=root)


if __name__ == "__main__":
    main()
