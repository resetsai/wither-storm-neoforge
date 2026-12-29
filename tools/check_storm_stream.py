#!/usr/bin/env python3
"""Compare compact GPU source and original-scale surface pages without launching Minecraft."""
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
    parser.add_argument("--bounds", action="store_true", help="check the changing page bounds over eight poses and one full central bite")
    args = parser.parse_args()
    tool = "ExactBoundsAudit" if args.bounds else "ExactStreamAudit"
    libs = [dependency("com.google.code.gson", "gson", "2.10.1"), dependency("org.joml", "joml", "1.10.5")]
    cp = os.pathsep.join(map(str, libs))
    with tempfile.TemporaryDirectory(prefix="storm-exact-") as out:
        subprocess.run(["javac", "--release", "21", "-Xlint:all", "-cp", cp, "-sourcepath",
                        root / "src/flex/java", "-d", out, root / "tools/benchmarks" / f"{tool}.java"],
                       check=True)
        subprocess.run(["java", "-XX:ActiveProcessorCount=2", "-Xmx1450m", "-cp",
                        os.pathsep.join([out, str(root / "src/flex/resources"), cp]),
                        f"io.github.resetsai.witherstorm.flex.{tool}", args.data], check=True)


if __name__ == "__main__":
    main()
