#!/usr/bin/env python3
"""Run the real-volume arm orientation and overlap audit from the existing offline development cache."""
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
    parser.add_argument("--quick", action="store_true", help="smaller sample set for smoke checks")
    parser.add_argument("--reach", action="store_true", help="also test one open-loop ArmReach target")
    parser.add_argument("--stress", action="store_true", help="test only eight ArmReach target patterns")
    parser.add_argument("--reject-fold", action="store_true", help="fail on an inverted sample")
    parser.add_argument("--lanes", action="store_true", help="survey offset cues and resample tight crossings")
    parser.add_argument("--strict", action="store_true", help="fail on either inversion or overlap")
    args = parser.parse_args()
    pkg = "io.github.resetsai.witherstorm.flex"
    package = Path("java", *pkg.split("."))
    directory = root / "src/flex" / package
    sources = [directory / "motion" / f"{n}.java"
               for n in ("StormFrame", "StormRig", "StormDesign", "StormScore", "ArmPath", "ArmReach")]
    sources += [directory / "volume" / f"{n}.java" for n in ("StormVolume", "SvolMetadata", "SvolIndex")]
    sources.append(root / "tools/StormArmAudit.java")
    libraries = [dependency("org.joml", "joml", "1.10.5"), dependency("com.google.code.gson", "gson", "2.10.1")]
    with tempfile.TemporaryDirectory(prefix="storm-arms-") as out:
        subprocess.run(["javac", "--release", "21", "-Xlint:all", "-sourcepath", root / "src/flex/java", "-cp", os.pathsep.join(libraries),
                        "-d", out, *sources], check=True)
        cp = os.pathsep.join([out, str(root / "src/flex/resources"), *libraries])
        options = ["--" + name.replace("_", "-") for name, enabled in vars(args).items() if enabled is True]
        subprocess.run(["java", "-Xmx512m", "-cp", cp, pkg + ".motion.StormArmAudit", args.data, *options],
                       check=True)


if __name__ == "__main__":
    main()
