#!/usr/bin/env python3
"""Run the real-volume jaw and eye audit from the existing offline development cache."""
import argparse
import os
from pathlib import Path
import subprocess
import tempfile


def dependency(group, name, version):
    home = Path(os.environ.get("GRADLE_USER_HOME", Path.home() / ".gradle"))
    folder = home / "caches" / "modules-2" / "files-2.1" / group / name / version
    match = next(folder.glob(f"*/{name}-{version}.jar"), None)
    if match is None:
        raise FileNotFoundError(f"Missing {name} {version} in {folder}")
    return str(match)


def main():
    root = Path(__file__).resolve().parents[1]
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("data", type=Path, nargs="?", default=root / "models/storm-v1/data")
    parser.add_argument("--baseline", action="store_true", help="measure the old binding without pass gates")
    args = parser.parse_args()
    pkg = "io.github.resetsai.witherstorm.flex"
    package = Path("java", *pkg.split("."))
    directory = root / "src/flex" / package
    sources = [directory / "motion" / f"{n}.java"
               for n in ("StormFrame", "StormRig", "StormDesign", "StormScore", "ArmPath")]
    sources += [directory / "volume" / f"{n}.java" for n in ("StormVolume", "SvolMetadata", "SvolIndex")]
    sources.append(root / "src/flexTests" / package / "motion/StormHeadTests.java")
    libraries = [dependency("org.joml", "joml", "1.10.5"), dependency("com.google.code.gson", "gson", "2.10.1")]
    with tempfile.TemporaryDirectory(prefix="storm-heads-") as out:
        subprocess.run(["javac", "--release", "21", "-Xlint:all", "-sourcepath", root / "src/flex/java", "-cp", os.pathsep.join(libraries),
                        "-d", out, *sources], check=True)
        cp = os.pathsep.join([out, str(root / "src/flex/resources"), *libraries])
        options = ["--baseline"] if args.baseline else []
        subprocess.run(["java", "-Xmx512m", "-cp", cp, pkg + ".motion.StormHeadTests", args.data, *options],
                       check=True)


if __name__ == "__main__":
    main()
