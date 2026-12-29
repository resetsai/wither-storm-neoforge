#!/usr/bin/env python3
"""离线重放第三人称臂面活跃段的材料角点，仅比较取样时钟。"""
import argparse
import os
import subprocess
import tempfile
from pathlib import Path

from check_storm_arms import dependency


def main():
    root = Path(__file__).resolve().parents[1]
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("log", type=Path)
    parser.add_argument("--data", type=Path, default=root / "models/storm-v1/data")
    args = parser.parse_args()
    libraries = [dependency("org.joml", "joml", "1.10.5"), dependency("com.google.code.gson", "gson", "2.10.1")]
    with tempfile.TemporaryDirectory(prefix="foot-clock-") as out:
        subprocess.run(["javac", "--release", "21", "-sourcepath", root / "src/flex/java",
                        "-cp", os.pathsep.join(libraries), "-d", out,
                        root / "tools/benchmarks/StormFootClockBench.java"], check=True)
        cp = os.pathsep.join([out, str(root / "src/flex/resources"), *libraries])
        subprocess.run(["java", "-Xmx384m", "-cp", cp,
                        "io.github.resetsai.witherstorm.flex.motion.StormFootClockBench",
                        args.data, args.log], check=True)


if __name__ == "__main__":
    main()
