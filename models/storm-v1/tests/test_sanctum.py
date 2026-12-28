"""内腔独立验收。只读取装配源码，用每行一个整数表示 X 方向的实心格。"""

from collections import deque
from pathlib import Path
import runpy
import unittest


SOURCE = Path(__file__).resolve().parents[1] / "src" / "sanctum.py"
# Y、Z 两轴各留一圈零，便于逐行查找相邻格。
STRIDE = 774


def row(y, z):
    return (y + 125) * STRIDE + z + 387


def mask(x, X):
    return (1 << (X + 456)) - (1 << (x + 456))


def flood(rows, origin, seed, offsets):
    """清掉与起点面连通的所有格。相邻两行必须有相同 X 的实心格。"""
    queue = deque([(origin, seed)])
    while queue:
        i, seeds = queue.popleft()
        while seeds & rows[i]:
            line = rows[i]
            hit = seeds & line
            bit = hit & -hit
            # 取出该格所在的整段连续 1。向 bit 加一时进位到右侧第一个 0。
            left = 1 << ((bit - 1) & ~line).bit_length()
            right = (line + bit) & ~line
            span = right - left
            rows[i] ^= span
            for offset in offsets:
                if rows[i + offset] & span:
                    queue.append((i + offset, span))


class SanctumTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.rows = [0] * (648 * STRIDE)

        def box(material, x, y, z, X, Y, Z):
            if not (
                all(type(v) is int for v in (x, y, z, X, Y, Z))
                and -456 <= x < X <= 456
                and -124 <= y < Y <= 522
                and -386 <= z < Z <= 386
            ):
                raise AssertionError((material, x, y, z, X, Y, Z))
            bits = mask(x, X)
            for h in range(y, Y):
                for i in range(row(h, z), row(h, Z)):
                    if material == "air":
                        cls.rows[i] &= ~bits
                    else:
                        cls.rows[i] |= bits

        source = runpy.run_path(str(SOURCE))
        cls.paths = source["DEFENSE_PATHS"]
        cls.arms = {name: {} for name in cls.paths}

        def arm_box(name, material, x, y, z, X, Y, Z):
            if material == "air":
                raise AssertionError("内臂不应切除其余部分")
            cells = cls.arms[name]
            bits = mask(x, X)
            for h in range(y, Y):
                for i in range(row(h, z), row(h, Z)):
                    if bits & cls.rows[i] & ~cells.get(i, 0):
                        raise AssertionError(f"{name} 与内腔其他组占据同一格，y={h}")
                    cells[i] = cells.get(i, 0) | bits
            box(material, x, y, z, X, Y, Z)

        source["assemble"](box, arm_box)

    def test_separate_arms(self):
        # 单臂自根至梢连通。相邻两臂即使在斜角也至少隔一格。
        occupied = {}
        for name, cells in self.arms.items():
            whole = [0] * (648 * STRIDE)
            for i, line in cells.items():
                whole[i] = line
                for off in (-STRIDE, 0, STRIDE):
                    close = 0
                    for dz in (-1, 0, 1):
                        close |= occupied.get(i + off + dz, 0)
                    if close & (line | line << 1 | line >> 1):
                        self.fail(f"{name} 触及另一条臂")
            for i, line in cells.items():
                occupied[i] = occupied.get(i, 0) | line
            root, tip = self.paths[name][0], self.paths[name][-1]
            for x, y, z, _ in (root, tip):
                self.assertTrue(whole[row(y, z)] & mask(x, x + 1), name)
            x, y, z, _ = root
            flood(whole, row(y, z), mask(x, x + 1), (-1, 1, -STRIDE, STRIDE))
            self.assertFalse(any(whole), name)

    def test_one_component(self):
        cells = self.rows.copy()
        for y in range(58, 76):
            for z in range(-9, 9):
                self.assertEqual(cells[row(y, z)] & mask(-9, 9), mask(-9, 9), "核心缺格")
        flood(cells, row(-1, 385), mask(0, 1), (-1, 1, -STRIDE, STRIDE))
        self.assertEqual(sum(r.bit_count() for r in cells), 0, "存在未接到南桥的方块")

    def test_bridge_ports(self):
        for y in range(-14, 20):
            for z in (-386, 385):
                face = mask(-30, 30)
                self.assertEqual(self.rows[row(y, z)] & face, face if y < 0 else 0, (y, z))
            for z in range(-30, 30):
                face = mask(-456, -455) | mask(455, 456)
                self.assertEqual(self.rows[row(y, z)] & face, face if y < 0 else 0, (y, z))

    def test_four_stairways(self):
        # 从上庭到四桥，检查中央两列每格的台阶高差和至少两格净空。
        for dx, dz, end in ((1, 0, 456), (-1, 0, 456), (0, 1, 386), (0, -1, 386)):
            for offset in (-1, 0):
                previous = 58
                for t in range(24, end):
                    x = t * dx - (dx < 0) if dx else offset
                    z = t * dz - (dz < 0) if dz else offset
                    bit = mask(x, x + 1)
                    y = previous if self.rows[row(previous - 1, z)] & bit else previous - 1
                    self.assertTrue(self.rows[row(y - 1, z)] & bit, (x, y, z))
                    self.assertFalse((self.rows[row(y, z)] | self.rows[row(y + 1, z)]) & bit, (x, y, z))
                    previous = y
                self.assertEqual(previous, 0)

    def test_walkable_rings(self):
        # 先逐格求落脚与净空，再限定路线中心周围有 11×11 的同层净地。
        for y, rx, rz in ((0, 443, 373), (18, 131, 131), (36, 76, 76), (58, 32, 32)):
            floor = []
            for z in range(-386, 386):
                line = self.rows[row(y - 1, z)] & ~(self.rows[row(y, z)] | self.rows[row(y + 1, z)])
                floor.append(line)
            clear = [0] * STRIDE
            for j in range(5, len(floor) - 5):
                line = floor[j]
                for d in range(1, 6):
                    line &= floor[j - d] & floor[j + d]
                strip = line
                for d in range(1, 6):
                    strip &= (line << d) & (line >> d)
                clear[j + 1] = strip

            # 分别验证四个象限，以免另三段仍可通行时漏掉一段断路。
            for x in (-rx, rx):
                for z in (-rz, rz):
                    side = mask(-456, 1) if x < 0 else mask(0, 456)
                    grid = [r & side if (i - 387) * z >= 0 else 0 for i, r in enumerate(clear)]
                    end = mask(x, x + 1)
                    self.assertTrue(grid[387] & end, (x, y))
                    flood(grid, 387 + z, mask(0, 1), (-1, 1))
                    self.assertFalse(grid[387] & end, (x, y, z))


if __name__ == "__main__":
    unittest.main()
