#!/usr/bin/env python3
"""Compare the west mandible's 1:1 silhouette, real LODs and two vertex transforms."""
import argparse
import os
from pathlib import Path
import subprocess
import tempfile

from check_storm_heads import dependency


def main():
    root = Path(__file__).resolve().parents[1]
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--sources", type=Path, default=root / "src/flex/java",
                        help="Archived src/flex/java for the same design")
    parser.add_argument("--mouth", action="store_true", help="check the complete bite on all three jaw surfaces")
    args = parser.parse_args()
    libs = [dependency("org.joml", "joml", "1.10.5"), dependency("com.google.code.gson", "gson", "2.10.1")]
    bench = root / "tools/benchmarks/StormHinge.java"
    extra = [bench.with_name("StormMouth.java")] if args.mouth else []
    main_class = "StormMouth" if args.mouth else "StormHinge"
    with tempfile.TemporaryDirectory(prefix="storm-hinge-") as out:
        subprocess.run(["javac", "--release", "21", "-Xlint:all", "-cp", os.pathsep.join(libs),
                        "-sourcepath", args.sources.resolve(), "-d", out, bench, *extra], check=True)
        cp = os.pathsep.join([out, str(root / "src/flex/resources"), *libs])
        subprocess.run(["java", "-XX:ActiveProcessorCount=2", "-Xmx1580m", "-cp", cp,
                        "io.github.resetsai.witherstorm.flex." + main_class], check=True, cwd=root)


if __name__ == "__main__":
    main()
