"""从成品一次切取内腔与四条外廊，检查壳体覆盖后能否走到核心。"""

import json
from pathlib import Path
import sys
import unittest

ROOT = Path(__file__).resolve().parents[1]
sys.path[:0] = [str(ROOT), str(ROOT / "tests")]
from reader import Volume  # noqa: E402
import test_sanctum as room  # noqa: E402


# 径向距离的半开区间，从内腔边界到各方向桥端。
PORTS = (("南", 386, 856), ("东", 456, 980), ("北", 386, 649), ("西", 456, 982))


class AccessTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.volume = Volume()

    def test_chamber_backing(self):
        # 内腔不留一圈可从桥侧踏入的矩形夹层。墙口各留 48 格半宽给洞廊。
        solid = [
            (-456, 196, -386, 456, 320, 386),
            (-456, 827, -386, 456, 842, 386),
            (-456, 803, -386, -350, 827, 386),
            (353, 803, -386, 456, 827, 386),
            (-350, 803, -386, 353, 827, -338),
            (-350, 803, 338, 353, 827, 386),
        ]
        for a, b in ((-456, -380), (380, 456)):
            for c, d in ((-386, -48), (48, 386)):
                solid.append((a, 320, c, b, 803, d))
        for a, b in ((-386, -359), (359, 386)):
            for c, d in ((-380, -48), (48, 380)):
                solid.append((c, 320, a, d, 803, b))
        # 从四面外廊走入洞室，桥面上方需连续留出净空。
        clear = [
            (-456, 320, -27, -278, 352, 27),
            (278, 320, -27, 456, 352, 27),
            (-27, 320, -386, 27, 352, -278),
            (-27, 320, 278, 27, 352, 386),
        ]
        missing = {(x, y, z, X, Y, Z): (X - x) * (Y - y) * (Z - z) for x, y, z, X, Y, Z in solid}
        missing.update(dict.fromkeys(clear, 0))
        for (x, y, z), (X, Y, Z), _, _ in self.volume.iter_boxes():
            if y >= 842:
                break
            if Y <= 196 or X <= -456 or x >= 456 or Z <= -386 or z >= 386:
                continue
            for window in missing:
                a, b, c, A, B, C = window
                if x < A and X > a and y < B and Y > b and z < C and Z > c:
                    missing[window] -= (
                        (min(X, A) - max(x, a)) * (min(Y, B) - max(y, b)) * (min(Z, C) - max(z, c))
                    )
        self.assertFalse({k: n for k, n in missing.items() if n})

    def test_final_passages(self):
        volume = self.volume
        meta = json.loads(volume.path.read_text(encoding="utf-8"))
        self.assertEqual(meta["room_offset"], [0, 320, 0])
        self.assertEqual(meta["core_bounds"], [[-9, 378, -9], [9, 396, 9]])
        # 用成品切片复用内腔的逐格通行检查，不调用源模型的装配函数。
        probe = room.SanctumTests()
        rows = probe.rows = [0] * room.row(76, -386)
        decks = dict.fromkeys((name for name, _, _ in PORTS), 0)
        core = set()
        for (x, y, z), (X, Y, Z), state, group in volume.iter_boxes():
            if y >= 396:
                break  # 读取器已验证盒按起点 Y 排序
            if Y <= 306:
                continue
            if x < 456 and X > -456 and z < 386 and Z > -386:
                bits = room.mask(max(x, -456), min(X, 456))
                for h in range(max(y, 306) - 320, min(Y, 396) - 320):
                    for i in range(room.row(h, max(z, -386)), room.row(h, min(Z, 386))):
                        rows[i] |= bits
                if Y > 378 and x < 9 and X > -9 and z < 9 and Z > -9:
                    self.assertEqual(group, "sanctum")
                    self.assertNotIn("command_block", state)
                    core.add(state)
            if y >= 352:
                continue
            # u 横跨桥面，v 向外。负向半开区间 [a,b) 镜像为 [-b,-a)。
            axes = ((x, X, z, Z), (z, Z, x, X), (x, X, -Z, -z), (z, Z, -X, -x))
            for (name, start, end), (u, U, v, V) in zip(PORTS, axes):
                if V <= start or u >= 30 or U <= -30:
                    continue
                # 桥外另留 188 格净空。沿主躯继续检查，避免桥端以外重新封口。
                if Y > 320 and u < 27 and U > -27 and (group == "shell" or v < end + 188):
                    self.fail(f"{name}口 54×32 净空被 {group} 占据 {(x, y, z)} → {(X, Y, Z)}")
                if y < 320 and v < end:
                    # 读取器已排除盒重叠，交集体积总和等于实心格数。
                    decks[name] += (
                        (min(U, 30) - max(u, -30))
                        * (min(V, end) - max(v, start))
                        * (min(Y, 320) - max(y, 306))
                    )
        for name, start, end in PORTS:
            self.assertEqual(decks[name], 60 * 14 * (end - start), f"{name}桥缺格")
        probe.test_bridge_ports()
        probe.test_four_stairways()
        probe.test_walkable_rings()

        # 四条楼梯在半径 24 格处抵达顶层，继续检查至核心外表面的最后一段。
        self.assertTrue({"minecraft:orange_concrete", "minecraft:shroomlight"} <= core)
        for z in range(-25, 25):
            self.assertEqual(rows[room.row(57, z)] & room.mask(-25, 25), room.mask(-25, 25))
            footprint = room.mask(-9, 9) if -9 <= z < 9 else 0
            for h in range(58, 76):
                line = rows[room.row(h, z)]
                if h < 60:
                    self.assertEqual(line & room.mask(-25, 25), footprint, (h, z))
                self.assertEqual(line & footprint, footprint, (h, z))


if __name__ == "__main__":
    unittest.main()
