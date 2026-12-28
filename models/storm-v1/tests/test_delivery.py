"""从交付的 volume.json、blocks.svol.gz 独立验收，不使用构建缓存或统计报告。

在仓库根目录执行 python3 -B models/storm-v1/tests/test_delivery.py -v
"""

from collections import Counter
from itertools import product
import json
import hashlib
from pathlib import Path
import sys
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT))
sys.path.insert(0, str(ROOT.parents[1] / "tools"))
from reader import Volume  # noqa: E402
from storm_tiles import read_tile  # noqa: E402


# 含负坐标、不同材质、带轴向属性的方块及空气的核心窗口。
ORIGIN = (-13, 374, -13)
SIZE = (26, 26, 26)


class DeliveryTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.volume = Volume()
        cls.volume.verify()
        cls.meta = json.loads(cls.volume.path.read_text(encoding="utf-8"))
        cls.groups = {g["id"]: g for g in cls.meta["groups"]}

    def test_frame_and_height(self):
        m = self.meta
        self.assertEqual((m["minecraft_java"], m["data_version"]), ("1.21.1", 3955))
        self.assertEqual(m["axes"], ["east", "up", "south"])
        self.assertEqual(m["origin"], [0, 0, 0])
        self.assertEqual(m["front"], [0, 0, 1])
        self.assertEqual((m["min"][1], m["max_exclusive"][1]), (-1500, 1500))
        self.assertEqual(m["size"][1], 3000)
        self.assertEqual(m["allowed_y_offset"], [-532, 532])
        self.assertEqual(len(self.groups), 21)

    def test_totals_and_extents(self):
        # 体积用整数累计。每组单独统计，防止一个选区的错格被另一组抵消。
        states, blocks, boxes = Counter(), Counter(), Counter()
        lows, highs = {}, {}
        for lo, hi, state, group in self.volume.iter_boxes():
            n = (hi[0] - lo[0]) * (hi[1] - lo[1]) * (hi[2] - lo[2])
            states[state] += n
            blocks[group] += n
            boxes[group] += 1
            if group not in lows:
                lows[group], highs[group] = list(lo), list(hi)
            else:
                a, b = lows[group], highs[group]
                for i in range(3):
                    if lo[i] < a[i]:
                        a[i] = lo[i]
                    if hi[i] > b[i]:
                        b[i] = hi[i]

        m = self.meta
        self.assertEqual(set(boxes), set(self.groups))
        self.assertNotIn("minecraft:air", states)
        self.assertEqual([states[s] for s in m["palette"]], m["state_counts"])
        self.assertEqual(sum(boxes.values()), m["box_count"])
        self.assertEqual(sum(blocks.values()), m["block_count"])
        self.assertEqual(sum(states.values()), m["block_count"])
        self.assertEqual(list(map(min, zip(*lows.values()))), m["min"])
        self.assertEqual(list(map(max, zip(*highs.values()))), m["max_exclusive"])
        for key, g in self.groups.items():
            with self.subTest(group=key):
                self.assertEqual((lows[key], highs[key]), (g["min"], g["max_exclusive"]))
                self.assertEqual((boxes[key], blocks[key]), (g["box_count"], g["block_count"]))

    def assert_member(self, pos, expected):
        occupied = list(self.volume.blocks(pos, (1, 1, 1)))
        self.assertEqual([(p, group) for p, _, group in occupied], [(tuple(pos), expected)])

    def test_anchors_and_paths(self):
        self.assertIsNone(self.groups["shell"]["parent"])
        self.assertIsNone(self.groups["shell"]["attachment"])
        for key, g in self.groups.items():
            with self.subTest(group=key):
                for p in g["path"] + g.get("fork", []):
                    self.assert_member(p, key)
                if key == "shell":
                    continue
                # 允许多级父子关系，但每条链必须最终到达主躯。
                current, visited = key, set()
                while current != "shell":
                    self.assertNotIn(current, visited, "选区父链成环")
                    visited.add(current)
                    current = self.groups[current]["parent"]
                    self.assertIn(current, self.groups)
                link = g["attachment"]
                a, b = link["parent"], link["member"]
                self.assertGreater(link["faces"], 0)
                self.assert_member(a, g["parent"])
                self.assert_member(b, key)
                self.assertEqual(sum(abs(x - y) for x, y in zip(a, b)), 1, (a, b))

    def test_bundled_samples(self):
        folder = ROOT / "samples"
        spec = json.loads((folder / "offsets.json").read_text(encoding="utf-8"))
        self.assertEqual(spec["source_sha256"], self.volume.sha256)
        self.assertEqual(spec["data_version"], 3955)
        required = {
            "eye.nbt": "magenta_stained_glass",
            "teeth.nbt": "sea_lantern",
            "core.nbt": "shroomlight",
            "underside.nbt": "blackstone",
            "attachment.nbt": None,
        }
        self.assertEqual({s["file"] for s in spec["samples"]}, set(required))
        for rec in spec["samples"]:
            name = rec["file"]
            with self.subTest(file=name):
                file = folder / name
                self.assertEqual(hashlib.sha256(file.read_bytes()).hexdigest(), rec["sha256"])
                size, cells = read_tile(file)
                self.assertEqual(tuple(rec["size"]), size)
                self.assertTrue(all(0 < n <= 48 for n in size))
                offset = rec["offset"]
                self.assertEqual(rec["block_count"], len(cells))
                if required[name]:
                    self.assertIn("minecraft:" + required[name], cells.values())
                restored = {
                    tuple(a + b for a, b in zip(p, offset)): state for p, state in cells.items()
                }
                expected, counts = {}, Counter()
                for p, state, group in self.volume.blocks(offset, size):
                    expected[p] = state
                    counts[group] += 1
                self.assertEqual(restored, expected)
                self.assertEqual(rec["group_counts"], counts)
                if name == "attachment.nbt":
                    link = self.groups["arm_w"]["attachment"]
                    self.assertEqual(set(counts), {"arm_w", "shell"})
                    for key in ("parent", "member"):
                        self.assertIn(tuple(link[key]), restored)
                elif name == "underside.nbt":
                    self.assertEqual(set(counts), {"shell"})
                    self.assertIn(tuple(self.groups["shell"]["underside_tip"]), restored)

    def test_art_landmarks(self):
        left, mid, right = [self.groups["head_" + s]["eye"] for s in ("west", "middle", "east")]
        drop = ((left[1] + right[1]) / 2 - mid[1]) / (right[0] - left[0])
        self.assertAlmostEqual(drop, 147 / 662)
        for point in (left, mid, right):
            self.assertIn(
                self.volume.state_at(*point),
                ("minecraft:magenta_stained_glass", "minecraft:pink_stained_glass"),
            )
        self.assertEqual(self.groups["whip_4"]["min"][1], -1500)
        self.assertGreater(
            self.groups["arm_w"]["max_exclusive"][1], self.groups["arm_e"]["max_exclusive"][1]
        )
        self.assertEqual(
            {g for g in self.groups if g.startswith("whip_")}, {f"whip_{i}" for i in range(1, 7)}
        )

    def test_body_terminus(self):
        shell = self.groups["shell"]
        tip = shell["underside_tip"]
        self.assert_member(tip, "shell")
        self.assertEqual(tip[1], shell["min"][1])
        self.assertGreater(tip[1], -900)
        # 最低处是一片宽钝、归主躯的底面，向上与主体直接相连。
        x, y, z = tip
        for dx in (-16, 0, 16):
            for dz in (-14, 0, 14):
                self.assert_member((x + dx, y, z + dz), "shell")
        for j in range(y, -570, 14):
            self.assert_member((x, j, z), "shell")
        self.assertEqual(self.volume.state_at(x, y - 1, z), "minecraft:air")

    def test_negative_window_round_trip(self):
        # 从未裁剪的盒子独立求交，避免仅用导出器本身的裁剪算法作对照。
        expected = {}
        end = tuple(a + n for a, n in zip(ORIGIN, SIZE))
        for lo, hi, state, _ in self.volume.iter_boxes():
            if lo[1] >= end[1]:
                break
            if hi[1] <= ORIGIN[1] or hi[0] <= ORIGIN[0] or lo[0] >= end[0]:
                continue
            ranges = [range(max(a, x), min(b, y)) for a, b, x, y in zip(lo, hi, ORIGIN, end)]
            for pos in product(*ranges):
                expected[pos] = state
        self.assertGreater(len(set(expected.values())), 1)
        self.assertTrue(any("[axis=" in state for state in expected.values()))
        self.assertTrue(any(x < 0 and z < 0 for x, _, z in expected))
        self.assertLess(len(expected), SIZE[0] * SIZE[1] * SIZE[2])
        self.assertEqual({p: s for p, s, _ in self.volume.blocks(ORIGIN, SIZE)}, expected)
        with tempfile.TemporaryDirectory() as temp:
            out = Path(temp) / "core.nbt"
            info = self.volume.export_tile(out, ORIGIN, SIZE)
            size, cells = read_tile(out)
        self.assertEqual(info["offset"], ORIGIN)
        self.assertEqual((size, info["block_count"]), (SIZE, len(expected)))
        restored = {tuple(a + b for a, b in zip(p, info["offset"])): s for p, s in cells.items()}
        self.assertEqual(restored, expected)


if __name__ == "__main__":
    unittest.main()
