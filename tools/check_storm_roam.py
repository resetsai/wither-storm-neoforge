#!/usr/bin/env python3
"""Check all thirteen shoulders, full-space idle travel and interrupted sweeps on the original volume."""
import argparse
import os
from pathlib import Path
import subprocess
import tempfile

from check_storm_heads import dependency


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--director", action="store_true", help="include handoff, target and return tests")
    parser.add_argument("--pages", action="store_true", help="verify the shell mesh and camera-facing batches")
    args = parser.parse_args()
    root = Path(__file__).resolve().parents[1]
    pkg = "io.github.resetsai.witherstorm.flex"
    relative = Path(*pkg.split("."))
    tests = ["ArmChoreographyBench", "StormRoamBench"]
    if args.director:
        tests.extend(["ArmDirectorBench", "ArmPulseBench"])
    files = [root / "tools/benchmarks" / f"{name}.java" for name in tests]
    programs = [f"{pkg}.motion.{name}" for name in tests]
    if args.pages:
        files.append(root / "src/flexTests/java" / relative / "skin/SurfaceProbe.java")
        programs.append(pkg + ".skin.SurfaceProbe")
    libraries = [dependency("org.joml", "joml", "1.10.5"), dependency("com.google.code.gson", "gson", "2.10.1")]
    with tempfile.TemporaryDirectory(prefix="storm-roam-") as out:
        subprocess.run(["javac", "--release", "21", "-Xlint:all", "-cp", os.pathsep.join(libraries),
                        "-sourcepath", str(root / "src/flex/java"), "-d", out, *files], check=True)
        cp = os.pathsep.join([out, str(root / "src/flex/resources"), *libraries])
        for name in programs:
            subprocess.run(["java", "-Xmx768m", "-cp", cp, name], check=True, cwd=root)


if __name__ == "__main__":
    main()
