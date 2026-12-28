"""按原始整数坐标烘焙完整模型。只修改本目录 build/ 和 data/。"""

from pathlib import Path
import argparse
import gzip
import hashlib
import json
import os
import struct
import subprocess
import time
import numpy as np
from src import arms, scene, sanctum, palette, heads, geometry

ROOT = Path(__file__).resolve().parent
WORK = ROOT / "build"
DATA = ROOT / "data"
PACK = struct.Struct("<6hBB")


def tool(name):
    src = ROOT / "src" / (name + ".cpp")
    exe = WORK / name
    if not exe.exists() or exe.stat().st_mtime_ns < src.stat().st_mtime_ns:
        cmd = [os.environ.get("CXX", "g++"), "-std=c++17", "-O3", str(src), "-lz", "-o", str(exe)]
        if name == "trace":
            cmd.insert(2, "-fopenmp")
        subprocess.run(cmd, check=True)
    return exe


def sha256(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def arm_commands(design, i, cache):
    """重做长臂时可选本机构建缓存。正式输出默认从源重算。"""
    key = hashlib.sha256()
    key.update((ROOT / "src" / "arms.py").read_bytes())
    key.update((ROOT / "src" / "geometry.py").read_bytes())
    key.update((ROOT / "src" / "palette.py").read_bytes())
    key.update(json.dumps([i, design], sort_keys=True).encode("utf-8"))
    file = WORK / (design["id"] + "-" + key.hexdigest()[:16] + ".bin")
    if not cache or not file.is_file():
        arms.sculpt(design, i).tofile(file)
    return file.read_bytes()


def compose(cache):
    groups = []

    def part(key, name, parent="shell", path=None):
        groups.append(dict(id=key, name=name, parent=parent, path=path or [], attachment=None))
        return len(groups) - 1

    plan = WORK / "plan.bin"
    with plan.open("wb") as f:

        def writer(group, offset=0):
            def box(material, x, y, z, X, Y, Z):
                if not (x < X and y < Y and z < Z):
                    raise ValueError((material, x, y, z, X, Y, Z))
                f.write(PACK.pack(x, y + offset, z, X, Y + offset, Z, palette.ID[material], group))

            return box

        scene.assemble(writer(part("shell", "主躯", None)))
        groups[0]["underside_tip"] = list(scene.UNDERSIDE_TIP)
        room = writer(part("sanctum", "内腔与核心"), scene.ROOM_Y)
        for d in arms.DESIGNS:
            g = part(d["id"], d["name"], path=[k[:3] for k in d["points"]])
            f.write(arm_commands(d, g, cache))
        for pose in heads.POSES:
            name, caption, eye, rotation, _ = pose
            h = part("head_" + name, caption + "头")
            j = part("jaw_" + name, caption + "下颌", parent="head_" + name)
            head, jaw, groups[h]["path"], groups[j]["path"] = heads.commands(pose, h, j)
            groups[h].update(eye=list(eye), rotation_yxz_deg=list(rotation))
            f.write(head.tobytes())
            f.write(jaw.tobytes())

        inner = {}
        for i, (key, path) in enumerate(sanctum.DEFENSE_PATHS.items()):
            points = [[x, y + scene.ROOM_Y, z] for x, y, z, r in path]
            g = part(key, f"内腔防御触手 {i + 1}", "sanctum", points)
            inner[key] = writer(g, scene.ROOM_Y)

        def arm_box(key, *args):
            inner[key](*args)

        sanctum.assemble(room, arm_box)

    return plan, groups


def read_boxes(path):
    raw = gzip.decompress(path.read_bytes())
    if not raw.startswith(b"SVOL1LE\n"):
        raise ValueError("错误的体积文件头")
    return np.frombuffer(raw, geometry.DTYPE, offset=8)


def audit(file, *extra, roots=""):
    result = subprocess.run([tool("verify"), file, *extra], input=roots, capture_output=True, text=True)
    if result.returncode not in (0, 1):
        raise ValueError(result.stdout or result.stderr)
    return json.loads(result.stdout)


def finalize(file, groups):
    """剔除斜切面取整时只在棱角相触的边料，再从头核验成品。

    超过 4096 格的单个缺片或总计超过一万格必须改源几何。
    """
    draft = audit(file, "--fringe")
    dump(WORK / "before_cleanup.json", draft)
    stray = draft["fringe_records"]
    loss = sum(g["voxels"] - g["largest_voxels"] for g in draft["groups"])
    if loss > 10_000 or any(
        fragment["voxels"] > 4096 for g in draft["groups"] for fragment in g["islands"]
    ):
        raise ValueError("存在大块脱落，检查 build/before_cleanup.json")
    rows = read_boxes(file)
    if stray:
        print(f"切面取整的离散边角 {loss:,} 格，共 {len(stray)} 盒")
        rows = np.delete(rows, np.array(stray) - 1)
    else:
        rows = rows.copy()
    # 交付调色板只列出实际出现的状态和隐含空气。
    used = [0] + np.unique(rows["state"]).tolist()
    table = np.zeros(256, dtype=np.uint8)
    table[used] = np.arange(len(used), dtype=np.uint8)
    rows["state"] = table[rows["state"]]
    with file.open("wb") as raw:
        with gzip.GzipFile(filename="", mode="wb", fileobj=raw, compresslevel=9, mtime=0) as out:
            out.write(b"SVOL1LE\n")
            out.write(rows.tobytes())
    # 路径根部决定接面标记。没有路径的内腔用中央岩台底部作为参考。
    roots = []
    for i, g in enumerate(groups[1:], 1):
        x, y, z = g["path"][0] if g["path"] else (0, scene.ROOM_Y - 124, 0)
        roots.append(f"{i} {x} {y} {z}")
    report = audit(file, "--roots", roots="\n".join(roots))
    if report["voxels"] != draft["voxels"] - loss:
        raise ValueError("复核方块总量失败")
    return report, [palette.STATES[i] for i in used]


def manifest(file, groups, report, states):
    rows = read_boxes(file)
    if set(int(g) for g in np.unique(rows["group"])) != set(range(len(groups))):
        raise ValueError("选区丢失")
    names = [g["id"] for g in groups]
    links = {e["b"]: e for e in report["contacts"] if names[e["a"]] == groups[e["b"]]["parent"]}
    for i, g in enumerate(groups):
        selection = rows["box"][rows["group"] == i]
        g["min"] = selection[:, :3].min(axis=0).tolist()
        g["max_exclusive"] = selection[:, 3:].max(axis=0).tolist()
        g["block_count"] = report["groups"][i]["voxels"]
        g["box_count"] = len(selection)
        if i in links:
            e = links[i]
            g["attachment"] = dict(parent=e["anchor_a"], member=e["anchor_b"], faces=e["faces"])
    lo, hi = report["bounds"]
    return {
        "format": "SVOL1LE",
        "file": "blocks.svol.gz",
        "sha256": sha256(file),
        "minecraft_java": "1.21.1",
        "data_version": 3955,
        "axes": ["east", "up", "south"],
        "room_offset": [0, scene.ROOM_Y, 0],
        "core_bounds": [
            [x, y + scene.ROOM_Y, z] for x, y, z in (sanctum.CORE_BOUNDS[:3], sanctum.CORE_BOUNDS[3:])
        ],
        "origin": [0, 0, 0],
        "front": [0, 0, 1],
        "min": lo,
        "max_exclusive": hi,
        "size": [b - a for a, b in zip(lo, hi)],
        "box_count": len(rows),
        "block_count": report["voxels"],
        "allowed_y_offset": [-2032 - lo[1], 2032 - hi[1]],
        "palette": states,
        "state_counts": [report["states"].get(str(i), 0) for i in range(len(states))],
        "groups": groups,
    }


def check(meta, report, file):
    problems = []
    if not report["ok"] or any(g["components"] != 1 for g in report["groups"]):
        problems.append("存在断开的结构或选区，见 build/report.json")
    if any(g["attachment"] is None for g in meta["groups"][1:]):
        problems.append("有选区未连接到所属父组")
    if any(
        meta["groups"][e["a"]]["id"] != meta["groups"][e["b"]]["parent"] for e in report["contacts"]
    ):
        problems.append("有选区互相贴合，见 build/report.json")
    if meta["size"][1] != 3000 or meta["allowed_y_offset"] != [-532, 532]:
        problems.append("高度偏离 -1500..1499")
    rows = read_boxes(file)
    for i, g in enumerate(meta["groups"]):
        cells = rows["box"][rows["group"] == i]
        if i == 0 and g["underside_tip"][1] != g["min"][1]:
            problems.append("腹缘定位点没有落在主躯的最低层")
        for p in g["path"] + ([g["underside_tip"]] if i == 0 else []):
            point = np.asarray(p, dtype=np.int16)
            if not np.any(np.all(cells[:, :3] <= point, axis=1) & np.all(cells[:, 3:] > point, axis=1)):
                problems.append(f"{g['id']} 定位点 {p} 不在该选区内")
    if problems:
        raise ValueError("\n".join(problems))


def dump(path, data):
    path.write_text(json.dumps(data, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--cache", action="store_true", help="复用未改动的长臂笔画")
    args = parser.parse_args()
    WORK.mkdir(parents=True, exist_ok=True)
    start = time.perf_counter()
    plan, groups = compose(args.cache)
    print(f"{plan.stat().st_size // 14:,} 道笔画，{time.perf_counter() - start:.2f} 秒", flush=True)
    file = WORK / "blocks.svol.gz"
    subprocess.run([tool("bake"), plan, file], check=True)
    report, states = finalize(file, groups)
    dump(WORK / "report.json", report)
    meta = manifest(file, groups, report, states)
    dump(WORK / "volume.json", meta)
    palette.write_colors(WORK / "colors.txt", meta["palette"])
    print(
        f"{meta['size']}，{meta['block_count']:,} 格，{meta['box_count']:,} 盒，"
        f"{file.stat().st_size:,} 字节，{time.perf_counter() - start:.2f} 秒",
        flush=True,
    )
    check(meta, report, file)
    DATA.mkdir(exist_ok=True)
    for src in (file, WORK / "volume.json"):
        target = DATA / src.name
        if not target.exists() or sha256(src) != sha256(target):
            temp = WORK / (src.name + ".tmp")
            temp.write_bytes(src.read_bytes())
            temp.replace(target)
    print("校验通过", meta["sha256"])


if __name__ == "__main__":
    main()
