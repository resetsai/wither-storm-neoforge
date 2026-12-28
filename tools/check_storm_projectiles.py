#!/usr/bin/env python3
"""Run the projectile-only GameTest in a disposable copy. No shared run directory."""
import os
from pathlib import Path
import shutil
import subprocess
import tempfile


def main():
    root = Path(__file__).resolve().parents[1]
    pointer = root / "build/flex-lab/moddev/minecraft_assets.properties"
    with tempfile.TemporaryDirectory(prefix="storm-projectiles-") as directory:
        path = Path(directory)
        for folder in ("gradle", "src", "models/storm-v1/data"):
            shutil.copytree(root / folder, path / folder)
        for file in ("gradlew", "gradlew.bat", "gradle.properties", "build.gradle", "settings.gradle"):
            shutil.copy2(root / file, path / file)
        (path / "probe").mkdir()
        shutil.copy2(root / "tools/benchmarks/StormProjectileTests.java", path / "probe")
        init = path / "projectiles-only.gradle"
        init.write_text("""allprojects {
    afterEvaluate { project ->
        project.sourceSets.main.java.setSrcDirs(['src/main/java','src/flex/java','src/blockTests/java','probe'])
        project.sourceSets.main.java.exclude {
            !it.isDirectory() && it.file.name.endsWith('Tests.java') && it.file.name!='StormProjectileTests.java'
        }
    }
}
""", encoding="utf-8")
        args = [str(path / ("gradlew.bat" if os.name == "nt" else "gradlew")), "--max-workers=2",
                "--project-cache-dir", str(path / ".projectile-cache"), "--offline", "-I", str(init),
                "-Pflex", "-PsableLab", "runGameTestServer"]
        if pointer.is_file():
            out = path / pointer.relative_to(root)
            out.parent.mkdir(parents=True)
            shutil.copy2(pointer, out)
            args.extend(["-x", "downloadAssets"])
        env = dict(os.environ)
        env["JAVA_TOOL_OPTIONS"] = env.get("JAVA_TOOL_OPTIONS", "") + " -XX:ActiveProcessorCount=2"
        subprocess.run(args, cwd=path, env=env, check=True)


if __name__ == "__main__":
    main()
