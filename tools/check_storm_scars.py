#!/usr/bin/env python3
"""Audit sparse native replacements and large coordinates with the live model and the real motion code."""
import argparse
import os
from pathlib import Path
import subprocess
import tempfile

from check_storm_arms import dependency


def main():
    root = Path(__file__).resolve().parents[1]
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("data", type=Path, nargs="?", default=root / "models/storm-v1/data")
    args = parser.parse_args()
    packages = [dependency("org.joml", "joml", "1.10.5"), dependency("com.google.code.gson", "gson", "2.10.1")]
    with tempfile.TemporaryDirectory(prefix="storm-scar-") as out:
        subprocess.run(["javac", "--release", "21", "-Xlint:all", "-sourcepath", root / "src/flex/java",
                        "-cp", os.pathsep.join(packages), "-d", out, root / "tools/StormScarAudit.java"], check=True)
        cp = os.pathsep.join([out, str(root / "src/flex/resources"), *packages])
        subprocess.run(["java", "-Xmx1024m", "-cp", cp, "io.github.resetsai.witherstorm.flex.StormScarAudit",
                        args.data], check=True)


if __name__ == "__main__":
    main()
