"""从整座模型截取原版结构样片，记录每片的相对偏移和选区计数。"""

from collections import Counter
import hashlib
import json
from pathlib import Path

from reader import Volume

ROOT = Path(__file__).resolve().parent
SAMPLES = (
    # 文件名、模型中的最低角、XYZ 尺寸。
    ("eye.nbt", (2, -437, 1000), (48, 48, 16)),
    ("teeth.nbt", (-70, -494, 980), (48, 43, 36)),
    ("core.nbt", (-13, 374, -13), (26, 26, 26)),
)


def main():
    volume = Volume()
    groups = {g["id"]: g for g in json.loads(volume.path.read_text(encoding="utf-8"))["groups"]}
    x, y, z = groups["shell"]["underside_tip"]
    root = groups["arm_w"]["attachment"]["member"]
    windows = SAMPLES + (
        ("underside.nbt", (x - 24, y - 6, z - 24), (48, 48, 48)),
        ("attachment.nbt", tuple(n - 24 for n in root), (48, 48, 48)),
    )
    folder = ROOT / "samples"
    folder.mkdir(exist_ok=True)
    info = {
        "minecraft_java": "1.21.1",
        "data_version": 3955,
        "source_sha256": volume.sha256,
        "samples": [],
    }
    for name, origin, size in windows:
        path = folder / name
        sample = volume.export_tile(path, origin, size)
        counts = Counter(group for _, _, group in volume.blocks(origin, size))
        sample.update(
            file=name,
            sha256=hashlib.sha256(path.read_bytes()).hexdigest(),
            group_counts=dict(sorted(counts.items())),
        )
        info["samples"].append(sample)
        print(name, origin, size, sample["block_count"])
    (folder / "offsets.json").write_text(json.dumps(info, indent=2) + "\n", encoding="utf-8")


if __name__ == "__main__":
    main()
