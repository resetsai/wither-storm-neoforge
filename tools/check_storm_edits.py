#!/usr/bin/env python3
"""Check sparse body edits and section face reconstruction with the real SVOL and the Java motion code."""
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
    parser.add_argument("--quick", action="store_true", help="skip the million-cell storage benchmark")
    args = parser.parse_args()
    packages = [dependency("org.joml", "joml", "1.10.5"), dependency("com.google.code.gson", "gson", "2.10.1")]
    with tempfile.TemporaryDirectory(prefix="storm-edits-") as out:
        subprocess.run(["javac", "--release", "21", "-Xlint:all", "-sourcepath", root / "src/flex/java",
                        "-cp", os.pathsep.join(packages), "-d", out, root / "tools/StormEditsAudit.java",
                        root / "tools/StormEditsSurfaceAudit.java"], check=True)
        cp = os.pathsep.join([out, str(root / "src/flex/resources"), *packages])
        subprocess.run(["java", "-Xmx512m", "-cp", cp, "io.github.resetsai.witherstorm.flex.volume.StormEditsAudit",
                        args.data, *(["--quick"] if args.quick else [])], check=True)
        subprocess.run(["java", "-Xmx1g", "-cp", cp, "io.github.resetsai.witherstorm.flex.StormEditsSurfaceAudit",
                        args.data, *(["--quick"] if args.quick else [])], check=True)


if __name__ == "__main__":
    main()
