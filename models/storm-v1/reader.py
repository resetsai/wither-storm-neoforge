"""离线核验 SVOL1LE，按 XYZ 起点和尺寸读取一个最多 48³ 格的窗口。

python3 reader.py
python3 reader.py --origin -12 -8 0 --size 24 16 8 --out sample.nbt

Volume().iter_boxes() 顺序读取全模型非空气盒，不展开为单格。坐标左闭右开。
导出为 Java 1.21.1 结构 NBT（DataVersion 3955），片内坐标加 offset 即模型坐标。
"""

import argparse
import gzip
import hashlib
import json
import math
from pathlib import Path
import re
import struct
import sys
import zlib


HERE = Path(__file__).resolve().parent
DEFAULT = HERE / "data" / "volume.json"
RECORD = struct.Struct("<6hBB")
AIR = "minecraft:air"


def _xyz(values):
    if not (
        isinstance(values, (list, tuple)) and len(values) == 3 and all(type(i) is int for i in values)
    ):
        raise ValueError("XYZ 必须是三个整数")
    return tuple(values)


def _solid(state):
    """只检查原版命名空间及规范写法，具体方块与属性值仍以原版注册表为准。"""
    if not isinstance(state, str) or len(state) > 512:
        return False
    name, bracket, props = state.partition("[")
    if not re.fullmatch(r"minecraft:[a-z][a-z0-9_]*", name):
        return False
    if name in (AIR, "minecraft:void_air", "minecraft:cave_air"):
        return False
    if bracket:
        if not props.endswith("]"):
            return False
        previous = ""
        for pair in props[:-1].split(","):
            key = pair.partition("=")[0]
            if not re.fullmatch(r"[a-z][a-z0-9_]*=[a-z0-9_]+", pair) or key <= previous:
                return False
            previous = key
    return True


class Volume:
    """首次核验或查询时验证全文件，保留每盒 14 字节的分页快照。"""

    def __init__(self, path=DEFAULT):
        self.path = Path(path)
        meta = json.loads(self.path.read_text(encoding="utf-8"))
        if not (
            isinstance(meta, dict)
            and meta.get("format") == "SVOL1LE"
            and meta.get("file") == "blocks.svol.gz"
        ):
            raise ValueError("体积格式或数据文件名无效")
        self.file = self.path.with_name(meta["file"])
        self.min = _xyz(meta.get("min"))
        self.max_exclusive = _xyz(meta.get("max_exclusive"))
        self.size = _xyz(meta.get("size"))
        if not all(
            -32768 <= a < b <= 32767 and b - a == n
            for a, b, n in zip(self.min, self.max_exclusive, self.size)
        ):
            raise ValueError("包围盒与尺寸不符")
        self.box_count = meta.get("box_count")
        self.block_count = meta.get("block_count")
        if not (
            type(self.box_count) is int
            and type(self.block_count) is int
            and 0 <= self.box_count <= self.block_count <= math.prod(self.size)
        ):
            raise ValueError("盒数或方块数无效")
        digest = meta.get("sha256")
        if not isinstance(digest, str) or not re.fullmatch("[0-9a-fA-F]{64}", digest):
            raise ValueError("sha256 格式无效")
        self.sha256 = digest.lower()
        palette = meta.get("palette")
        if not (
            isinstance(palette, list)
            and 1 <= len(palette) <= 256
            and palette[0] == AIR
            and all(_solid(s) for s in palette[1:])
            and len(set(palette)) == len(palette)
        ):
            raise ValueError("调色板无效，仅允许 minecraft: 原版方块状态")
        self.palette = tuple(palette)
        groups = meta.get("groups")
        if not (
            isinstance(groups, list)
            and len(groups) <= 256
            and all(
                isinstance(g, dict) and isinstance(g.get("id"), str) and g["id"].strip() for g in groups
            )
        ):
            raise ValueError("分组无效")
        self.groups = tuple(g["id"] for g in groups)
        if len(set(self.groups)) != len(self.groups):
            raise ValueError("分组 ID 重复")
        self._pages = None

    def _read(self, stream):
        if stream.read(8) != b"SVOL1LE\n":
            raise ValueError("文件头错误")
        xmin, ymin, zmin = self.min
        xmax, ymax, zmax = self.max_exclusive
        total = 0
        previous = (ymin, zmin, xmin)
        # 沿 Y 扫描。每行只保留当前 X 占用位，跨层的盒在上界释放。
        rows = [0] * self.size[2]
        ending = {}
        for start in range(0, self.box_count, 4096):
            length = min(4096, self.box_count - start) * RECORD.size
            page = stream.read(length)
            if len(page) != length:
                raise ValueError("记录不完整")
            low = RECORD.unpack_from(page)[1]
            high = low
            for i, (x, y, z, u, v, w, state, group) in enumerate(RECORD.iter_unpack(page), start):
                if not (xmin <= x < u <= xmax and ymin <= y < v <= ymax and zmin <= z < w <= zmax):
                    raise ValueError(f"盒 {i} 为空或越界")
                if not (0 < state < len(self.palette) and group < len(self.groups)):
                    raise ValueError(f"盒 {i} 状态或分组索引无效")
                if (y, z, x) < previous:
                    raise ValueError(f"盒 {i} 未按 YZX 排序")
                if y != previous[0]:
                    for level in range(previous[0] + 1, y + 1):
                        for a, b, mask in ending.pop(level, ()):
                            for row in range(a, b):
                                rows[row] ^= mask
                previous = (y, z, x)
                mask = ((1 << (u - x)) - 1) << (x - xmin)
                for row in range(z - zmin, w - zmin):
                    if rows[row] & mask:
                        raise ValueError(f"盒 {i} 与前面的盒重叠")
                    rows[row] |= mask
                ending.setdefault(v, []).append((z - zmin, w - zmin, mask))
                total += (u - x) * (v - y) * (w - z)
                high = max(high, v)
            yield low, high, page
        if stream.read(1) or total != self.block_count:
            raise ValueError("存在多余记录或方块总数不符")

    def verify(self):
        """核验压缩文件、记录和非重叠性，返回该快照的摘要。"""
        if self._pages is None:
            with self.file.open("rb") as source:
                digest = hashlib.sha256()
                while chunk := source.read(1 << 20):
                    digest.update(chunk)
                if digest.hexdigest() != self.sha256:
                    raise ValueError("压缩文件 SHA-256 不符")
                source.seek(0)
                try:
                    with gzip.GzipFile(fileobj=source, mode="rb") as stream:
                        self._pages = list(self._read(stream))
                except (gzip.BadGzipFile, EOFError, zlib.error) as exc:
                    raise ValueError("gzip 数据不完整或损坏") from exc
        return dict(
            min=self.min,
            max_exclusive=self.max_exclusive,
            size=self.size,
            box_count=self.box_count,
            block_count=self.block_count,
            sha256=self.sha256,
        )

    def iter_boxes(self):
        """按文件顺序返回全部未裁剪的 (模型起点, 模型上界, 状态字符串, 分组 ID)。"""
        self.verify()
        for _, _, page in self._pages:
            for x, y, z, u, v, w, state, group in RECORD.iter_unpack(page):
                yield (x, y, z), (u, v, w), self.palette[state], self.groups[group]

    def boxes(self, origin, size):
        """逐个返回裁剪后的 (模型起点, 模型上界, 状态字符串, 分组 ID)。"""
        x0, y0, z0 = _xyz(origin)
        dx, dy, dz = _xyz(size)
        if not all(1 <= n <= 48 for n in (dx, dy, dz)):
            raise ValueError("窗口每轴必须在 1 至 48 格内")
        x1, y1, z1 = x0 + dx, y0 + dy, z0 + dz
        self.verify()
        for low, high, page in self._pages:
            if low >= y1:
                break
            if high <= y0:
                continue
            for x, y, z, u, v, w, state, group in RECORD.iter_unpack(page):
                if y >= y1:
                    return
                if v <= y0 or x >= x1 or u <= x0 or z >= z1 or w <= z0:
                    continue
                yield (
                    (max(x, x0), max(y, y0), max(z, z0)),
                    (min(u, x1), min(v, y1), min(w, z1)),
                    self.palette[state],
                    self.groups[group],
                )

    def blocks(self, origin, size):
        """逐格返回 (模型坐标, 状态字符串, 分组 ID)，略过空气。"""
        for (x, y, z), (u, v, w), state, group in self.boxes(origin, size):
            for j in range(y, v):
                for k in range(z, w):
                    for i in range(x, u):
                        yield (i, j, k), state, group

    def state_at(self, x, y, z):
        """查询模型坐标的完整方块状态，空处或范围外返回 minecraft:air。"""
        return next((s for _, s, _ in self.blocks((x, y, z), (1, 1, 1))), AIR)

    def export_tile(self, path, origin, size):
        """保留状态和属性，略过空气。NBT 不存分组，原模型偏移由返回值提供。"""
        target = Path(path)
        if target.exists() and any(target.samefile(p) for p in (self.path, self.file)):
            raise ValueError("输出不得覆盖模型源文件")
        ox, oy, oz = _xyz(origin)
        size = _xyz(size)
        cells = {(x - ox, y - oy, z - oz): state for (x, y, z), state, _ in self.blocks(origin, size)}
        sys.path.insert(0, str(HERE.parents[1] / "tools"))
        try:
            from storm_tiles import write_tile
        finally:
            sys.path.pop(0)
        write_tile(target, cells, size)
        return dict(offset=(ox, oy, oz), size=size, block_count=len(cells), file=str(target))


def main():
    parser = argparse.ArgumentParser(
        description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter
    )
    parser.add_argument("--manifest", type=Path, default=DEFAULT, help="指定 volume.json")
    parser.add_argument("--origin", type=int, nargs=3, metavar=("X", "Y", "Z"))
    parser.add_argument("--size", type=int, nargs=3, metavar=("DX", "DY", "DZ"))
    parser.add_argument("--out", type=Path, help="导出一个窗口到 NBT 文件")
    args = parser.parse_args()
    selection = (args.out, args.origin, args.size)
    if any(selection) and not all(selection):
        parser.error("导出时请同时指定 --origin、--size 与 --out")
    try:
        volume = Volume(args.manifest)
        info = volume.export_tile(*selection) if args.out else volume.verify()
    except (OSError, ValueError) as exc:
        parser.error(str(exc))
    print(json.dumps(info, ensure_ascii=False))


if __name__ == "__main__":
    main()
