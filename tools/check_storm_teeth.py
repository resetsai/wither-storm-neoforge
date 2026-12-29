#!/usr/bin/env python3
"""Check all original tooth components and rear molar contact cells with the real rig."""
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
    parser.add_argument("--quick", action="store_true", help="check the original plus five bite landmarks")
    parser.add_argument("--surfaces", action="store_true", help="also verify each VolumeSurface tier before GPU upload")
    args = parser.parse_args()
    package = "io.github.resetsai.witherstorm.flex"
    source = root / "src/flex/java" / Path(*package.split("."))
    files = [source / "motion" / f"{n}.java"
             for n in ("StormFrame", "StormRig", "StormDesign", "StormScore", "ArmPath")]
    files += [source / "volume" / f"{n}.java" for n in ("StormVolume", "SvolMetadata", "SvolIndex")]
    files.append(root / "tools/benchmarks/StormTeeth.java")
    files.append(root / "tools/benchmarks/StormJawSection.java")
    if args.surfaces:
        files += [source / "skin/VolumeSurface.java", root / "tools/benchmarks/StormTeethSurface.java"]
    libraries = [dependency("org.joml", "joml", "1.10.5"), dependency("com.google.code.gson", "gson", "2.10.1")]
    with tempfile.TemporaryDirectory(prefix="storm-teeth-") as out:
        subprocess.run(["javac", "--release", "21", "-Xlint:all", "-cp", os.pathsep.join(libraries),
                        "-sourcepath", str(root / "src/flex/java"), "-d", out, *files], check=True)
        cp = os.pathsep.join([out, str(root / "src/flex/resources"), *libraries])
        subprocess.run(["java", "-Xmx512m", "-cp", cp, package + ".motion.StormTeeth", args.data,
                        *(["--quick"] if args.quick else [])], check=True)
        if args.surfaces:
            subprocess.run(["java", "-Xmx768m", "-cp", cp, package + ".motion.StormTeethSurface", args.data],
                           check=True)


if __name__ == "__main__":
    main()
