"""独立小体积对照，运行 python3 -B tests/test_verify.py。"""

import gzip
import json
import random
import struct
import subprocess
import tempfile
import unittest
from collections import Counter
from itertools import product
from pathlib import Path

MAGIC = b"SVOL1LE\n"
RECORD = struct.Struct("<6hBB")
SOURCE = Path(__file__).resolve().parents[1] / "src" / "verify.cpp"


def encode(boxes):
    return gzip.compress(MAGIC + b"".join(RECORD.pack(*r) for r in boxes), mtime=0)


def shifted(p, axis, sign=1):
    return tuple(v + (sign if i == axis else 0) for i, v in enumerate(p))


def components(points):
    left = set(points)
    sizes = []
    while left:
        stack = [left.pop()]
        size = 0
        while stack:
            p = stack.pop()
            size += 1
            for a in range(3):
                for s in (-1, 1):
                    q = shifted(p, a, s)
                    if q in left:
                        left.remove(q)
                        stack.append(q)
        sizes.append(size)
    return sorted(sizes, reverse=True)


class TestVerify(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        tmp = tempfile.TemporaryDirectory()
        cls.addClassCleanup(tmp.cleanup)
        cls.binary = Path(tmp.name) / "verify"
        subprocess.run(
            ["g++", "-std=c++17", "-O2", "-Wall", "-Wextra", str(SOURCE), "-lz", "-o", str(cls.binary)],
            check=True,
        )

    def check(self, data, status=0, *args, roots=""):
        path = self.binary.with_suffix(".svol.gz")
        path.write_bytes(data)
        proc = subprocess.run(
            [self.binary, path, *args], input=roots, capture_output=True, text=True, timeout=10
        )
        self.assertEqual(path.read_bytes(), data)
        self.assertEqual(proc.returncode, status, proc.stdout + proc.stderr)
        result = json.loads(proc.stdout)
        self.assertEqual(result["ok"], status == 0)
        return result

    def test_nearest_contact(self):
        # 同一接口拆为多盒后仍取距路径根部最近的格。等距时按成员、父格的 XYZ 排序。
        child = (-6, 0, -5, 7, 4, 6, 2, 1)
        for floor in (
            [(-6, -1, -5, 7, 0, 6, 1, 0)],
            [(-6, -1, -5, 1, 0, 6, 1, 0), (1, -1, -5, 7, 0, 6, 1, 0)],
        ):
            ceiling = (-6, 4, -5, 7, 5, 6, 1, 0)
            boxes = encode([*floor, child, ceiling])
            for root, member, parent in (
                ("1 2 0 3", [2, 0, 3], [2, -1, 3]),
                ("1 -3 2 4", [-3, 3, 4], [-3, 4, 4]),
                ("1 11 0 -8", [6, 0, -5], [6, -1, -5]),
            ):
                contact = self.check(boxes, 0, "--roots", roots=root)["contacts"][0]
                self.assertEqual(contact["faces"], 2 * 13 * 11)
                self.assertEqual((contact["anchor_b"], contact["anchor_a"]), (member, parent))
        tied = encode([(-2, 0, 0, -1, 1, 1, 1, 0), (-1, 0, 0, 2, 1, 1, 1, 1), (2, 0, 0, 3, 1, 1, 1, 0)])
        self.assertEqual(
            self.check(tied, 0, "--roots", roots="1 0 0 0")["contacts"][0]["anchor_b"], [-1, 0, 0]
        )
        for bad in ("256 0 0 0", "1 0 0", "1 32768 0 0", "bad"):
            self.assertEqual(self.check(tied, 2, "--roots", roots=bad)["error"], "invalid_root")

    def test_negative_bridge(self):
        # 两个 255 组孤岛由 0 组相连，接触法向与组号顺序无关。
        boxes = [
            (-17, -1, -1, -16, 3, 2, 1, 255),
            (-16, -1, -1, -15, 3, 2, 2, 0),
            (-15, -1, -1, 1, 3, 2, 255, 255),
        ]
        r = self.check(encode(boxes))
        self.assertEqual(r["components"], 1)
        self.assertEqual(r["states"], {"1": 12, "2": 12, "255": 192})
        self.assertEqual(r["groups"][1]["components"], 2)
        self.assertEqual(r["groups"][1]["islands"][0]["voxels"], 12)
        self.assertEqual(r["contacts"][0]["faces"], 24)
        flagged = self.check(encode(boxes), 0, "--fringe")
        self.assertEqual(flagged.pop("fringe_records"), [1])
        self.assertEqual(flagged, r)

    def test_fringe(self):
        # 同组按总体积选主分量，体积相同保留最早输入的分量。跨组接触不改变归属。
        boxes = [
            (0, 0, 0, 1, 1, 1, 1, 0),
            (1, 0, 0, 2, 1, 1, 2, 0),
            (2, 0, 0, 3, 1, 1, 1, 7),
            (3, 0, 0, 6, 1, 1, 1, 0),
            (6, 0, 0, 7, 1, 1, 1, 7),
        ]
        self.assertEqual(self.check(encode(boxes), 0, "--fringe")["fringe_records"], [1, 2, 5])
        # 远超摘要显示的五个孤岛，且输入顺序与包围盒分割顺序不同。
        boxes = [(x, 0, z, x + 1, 1, z + 1, 1, 6) for z in range(0, 6, 2) for x in range(-14, 14, 3)]
        flagged = self.check(encode(boxes), 1, "--fringe")
        self.assertEqual(flagged.pop("fringe_records"), list(range(2, len(boxes) + 1)))
        self.assertEqual(flagged, self.check(encode(boxes), 1))
        self.assertEqual(self.check(encode(boxes[:1]), 0, "--fringe")["fringe_records"], [])
        self.check(encode(boxes[:1]), 2, "--unknown")

    def test_touch_only_at_edge_or_corner(self):
        r = self.check(
            encode([(-2, -2, -2, 0, 0, 0, 1, 1), (0, 0, 0, 1, 1, 1, 2, 1), (1, 1, 0, 2, 2, 1, 1, 2)]), 1
        )
        self.assertEqual((r["components"], r["contacts"]), (3, []))

    def test_large_faces(self):
        m, n = -32768, 32767
        r = self.check(encode([(m, m, m, n, 0, n, 1, 0), (m, 0, m, n, n, n, 2, 1)]))
        self.assertEqual(r["voxels"], 65535**3)
        self.assertEqual(r["contacts"][0]["faces"], 65535**2)

    def test_invalid(self):
        a = (-5, -5, -5, 4, 4, 4, 1, 0)
        b = (0, 0, 0, 1, 1, 1, 2, 1)
        for data in [
            encode([]),
            encode([b, a]),
            encode([a[:6] + (0, 1)]),
            encode([(0, 0, 0, 1, 0, 1, 1, 0)]),
            gzip.compress(b"BADMAGIC"),
            gzip.compress(MAGIC + b"x"),
            MAGIC + RECORD.pack(*a),
            encode([a])[:-3],
        ]:
            self.check(data, 2)
        for boxes in [[a, b], [a, a], [a, (3, 3, 3, 9, 5, 5, 1, 1)]]:
            self.assertEqual(self.check(encode(boxes), 2)["error"], "overlap")
        # 跨树节点重叠，原始行号需经重排后保留。
        boxes = [(x, 0, 0, x + 1, 1, 1, 1, 1) for x in range(-32, 32)]
        boxes[31] = (-1, 0, 0, 1, 1, 1, 1, 1)
        r = self.check(encode(boxes), 2)
        self.assertEqual((sorted(r["records"]), r["at"]), ([32, 33], [0, 0, 0]))

    def test_voxel_oracle(self):
        # 仅小样本逐格展开，对照组件、体量、跨组面积及相邻锚点。
        rng = random.Random(174)
        for _ in range(20):
            grid, boxes, faces = {}, [], Counter()
            for _ in range(220):
                low = [rng.randrange(-5, 5) for _ in range(3)]
                high = [v + rng.randrange(1, 4) for v in low]
                cells = set(product(*map(range, low, high)))
                if cells.isdisjoint(grid):
                    group = rng.randrange(4)
                    boxes.append((*low, *high, rng.randrange(1, 256), group))
                    grid.update(dict.fromkeys(cells, group))
            for p, g in grid.items():
                for a in range(3):
                    h = grid.get(shifted(p, a))
                    if h is not None and h != g:
                        faces[tuple(sorted((g, h)))] += 1
            expected = components(grid)
            boxes.sort(key=lambda b: (b[1], b[2], b[0]))
            r = self.check(encode(boxes), int(len(expected) != 1))
            self.assertEqual(
                (r["voxels"], r["components"], r["largest_voxels"]),
                (len(grid), len(expected), expected[0]),
            )
            self.assertEqual({(c["a"], c["b"]): c["faces"] for c in r["contacts"]}, faces)
            for c in r["contacts"]:
                p, q = tuple(c["anchor_a"]), tuple(c["anchor_b"])
                self.assertEqual((grid[p], grid[q]), (c["a"], c["b"]))
                self.assertEqual(sum(abs(x - y) for x, y in zip(p, q)), 1)
            self.assertEqual({g["id"] for g in r["groups"]}, set(grid.values()))
            for g in r["groups"]:
                sizes = components(p for p in grid if grid[p] == g["id"])
                self.assertEqual(
                    (g["components"], g["voxels"], g["largest_voxels"]),
                    (len(sizes), sum(sizes), sizes[0]),
                )


if __name__ == "__main__":
    unittest.main()
