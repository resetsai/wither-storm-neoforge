#!/usr/bin/env python3
"""Check eye-beam positions against the authored volume and the current body vertex shader."""
import json
import os
from pathlib import Path
import subprocess
import tempfile

from check_storm_heads import dependency


def main():
    root = Path(__file__).resolve().parents[1]
    core = root / "src/flex/resources/assets/witherstorm/shaders/core"
    program = json.loads((core / "storm_light.json").read_text(encoding="utf-8"))
    for kind, suffix in (("vertex", "vsh"), ("fragment", "fsh")):
        if program[kind] != "witherstorm:storm_light" or not (core / f"storm_light.{suffix}").is_file():
            raise ValueError(f"Missing storm_light {kind}")
    if {u["name"] for u in program["uniforms"]} != {"ModelViewMat", "ProjMat", "Beam", "Flow", "Optics", "Bright", "RailStops"}:
        raise ValueError("Unexpected beam uniforms")

    stops = next(u for u in program["uniforms"] if u["name"] == "RailStops")
    vert = (core / "storm_light.vsh").read_text(encoding="utf-8")
    if stops["count"] != 121 or stops["type"] != "float" or "uniform float RailStops[121]" not in vert:
        raise ValueError("Check clipping stops against the 5 × 24 field generators and cap vertex count")

    # Keep both ends of a long generator and the compute unpack path on the same log depth mapping as the body.
    def depth(name):
        text = (core / (name + ".vsh")).read_text(encoding="utf-8")
        prefixes = ("float a=1.0+ProjMat", "float split=", "float t=log2(", "float s=", "float r=", "gl_Position.z=")
        return ["".join(line.split()) for line in text.splitlines()
                if line.strip().startswith(prefixes)]

    body = depth("storm_body")
    if len(body) != 6 or body != depth("storm_light"):
        raise ValueError("本体与牵引光顶点着色器的远景对数深度映射不一致")

    unpack_lines = ["".join(line.split()) for line in (core / "storm_unpack.glsl").read_text(encoding="utf-8").splitlines()]
    expected_unpack = [
        "floatt=log2(w/depthParams.x)*0.2;",
        "floats=t<=1.?0.95*t:0.95+0.05*(1.-1./(1.+(t-1.)));",
        "floatr=(depthParams.z-depthParams.y/depthParams.x)*(1.-s);",
        "pt*=depthParams.y/(w*(depthParams.z-r));",
    ]
    if not all(line in unpack_lines for line in expected_unpack):
        raise ValueError("storm_unpack.glsl 的远景对数深度映射与本体/牵引光着色器不一致")
    libs = [dependency("org.joml", "joml", "1.10.5"), dependency("com.google.code.gson", "gson", "2.10.1")]
    bench = root / "tools/benchmarks/StormLightBench.java"
    with tempfile.TemporaryDirectory(prefix="storm-light-") as out:
        subprocess.run(["javac", "--release", "21", "-Xlint:all", "-cp", os.pathsep.join(libs),
                        "-sourcepath", root / "src/flex/java", "-d", out, bench], check=True)
        cp = os.pathsep.join([out, str(root / "src/flex/resources"), *libs])
        subprocess.run(["java", "-Xmx512m", "-cp", cp, "io.github.resetsai.witherstorm.flex.StormLightBench"],
                       check=True, cwd=root)


if __name__ == "__main__":
    main()
