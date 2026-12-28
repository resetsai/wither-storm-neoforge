"""Audit the user's SVOL model and export only additional binding information.

Use --write after reviewing a new revision. Never change files under models/.
"""
from __future__ import annotations

import argparse
import ast
import hashlib
import json
import math
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
MODEL = ROOT / "models/storm-v1"
OUT = ROOT / "src/flex/resources/data/witherstorm/rig/storm-v1.json"
# Conservative parent contact envelopes measured on the delivered model.
# Keep the east attachment on the second station. An 8% threshold fell inside
# the split exclusion radius and fixed another 200 blocks of free shoulder.
FIXED = (.078, .075, .14, .24, .22, .20, .20, .15, .06, .06, .10, .09, .06)
NECK = (-256, -300, -236)
JAW = (-161, -160, -161)


def literal(module: str, symbol: str):
    tree = ast.parse((MODEL / "src" / f"{module}.py").read_text(encoding="utf-8"))
    return ast.literal_eval(next(n.value for n in tree.body if isinstance(n, ast.Assign)
                                 and isinstance(n.targets[0], ast.Name) and n.targets[0].id == symbol))


def require(test, detail):
    if not test:
        raise ValueError(detail)


def build():
    raw = (MODEL / "data/volume.json").read_bytes()
    meta = json.loads(raw)
    groups = meta["groups"]
    checksum = hashlib.sha256((MODEL / "data/blocks.svol.gz").read_bytes()).hexdigest()
    require(meta["sha256"] == checksum, "压缩记录与交接单不匹配")
    require(meta["front"] == [0, 0, 1] and meta["axes"] == ["east", "up", "south"], "坐标系变化")
    require(len(groups) == 21 and groups[0]["id"] == "shell" and groups[1]["id"] == "sanctum", "分组变化")
    palette = literal("palette", "TABLE")
    require(meta["palette"] == ["minecraft:" + row[1] for row in palette], "调色板次序变化")
    source = json.loads((MODEL / "src/arms.json").read_text(encoding="utf-8"))
    require(len(source) == 8, "主臂数目变化")
    for key, path in literal("sanctum", "DEFENSE_PATHS").items():
        source.append(dict(id=key, roll=0, points=[
            [x + meta["room_offset"][0], y + meta["room_offset"][1], z + meta["room_offset"][2], r]
            for x, y, z, r in path]))
    arms = []
    for i, record, fixed in zip((*range(2, 10), *range(16, 21)), source, FIXED, strict=True):
        group = groups[i]
        points = record["points"]
        require(group["id"] == record["id"] and group["path"] == [p[:3] for p in points],
                f"路径、半宽或室内偏移不匹配 {i}")
        length = sum(map(math.dist, group["path"][:-1], group["path"][1:]))
        chord = math.dist(group["path"][0], group["path"][-1])
        print(f'{group["id"]:10} arc={length:7.1f} chord={chord:7.1f} fixed={100*fixed:4.1f}%')
        arms.append(dict(index=i, id=group["id"], radii=[p[3] for p in points], root=fixed,
                         authoredRoll=record["roll"]))
    faces = []
    for j, (suffix, _, eye, rotation, opened) in enumerate(literal("heads", "POSES")):
        i = 10 + 2 * j
        head, jaw = groups[i:i+2]
        require(head["id"] == "head_" + suffix and head["eye"] == list(eye)
                and head["rotation_yxz_deg"] == list(rotation)
                and jaw["id"] == "jaw_" + suffix and jaw["parent"] == head["id"],
                f"头和下颌不配对 {i}")
        faces.append(dict(index=i, id=head["id"], open=opened, neck=NECK[j], hinge=JAW[j]))
    return dict(manifest=hashlib.sha256(raw).hexdigest(), arms=arms, heads=faces,
                palette=[dict(rgb=int(row[2], 16), emission=row[3]) for row in palette])


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--write", action="store_true")
    args = parser.parse_args()
    binding = build()
    data = json.dumps(binding, indent=2, ensure_ascii=False) + "\n"
    if args.write:
        OUT.parent.mkdir(parents=True, exist_ok=True)
        OUT.write_bytes(data.encode("utf-8"))
    require(data == OUT.read_text(encoding="utf-8"), "绑定与模型不符，请重新做接面审计")
    print("SVOL_BIND_OK", binding["manifest"], len(binding["arms"]), len(binding["heads"]))


if __name__ == "__main__":
    main()
