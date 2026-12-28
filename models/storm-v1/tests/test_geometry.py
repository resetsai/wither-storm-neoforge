"""用逆变换逐个格心取样，复核台体扫描及两侧边界归属。"""

from pathlib import Path
import sys
import unittest
from itertools import product
import numpy as np

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from src.geometry import Frame, angles, unit  # noqa: E402
from src.palette import ID  # noqa: E402
from src.arms import sculpt  # noqa: E402


class GeometryTests(unittest.TestCase):
    def check_prism(self, basis, origin, grid, z, Z, start, end):
        frame = Frame(origin, basis, 14, grid)
        frame.taper("blackstone", z, Z, start, end)
        got = set()
        for box, m, g in frame.result():
            self.assertEqual((m, g), (ID["blackstone"], 14))
            self.assertTrue(np.all(box % grid == 0))
            for cell in product(*(range(a // grid, b // grid) for a, b in zip(box[:3], box[3:]))):
                self.assertNotIn(cell, got)
                got.add(cell)
        p = np.array(list(product(range(-12, 13), repeat=3)))
        x, y, t = ((grid * (p + 0.5) - origin) @ basis).T
        u, v, U, V = np.array(start)[:, None] + np.subtract(end, start)[:, None] * (t - z) / (Z - z)
        eps = 1e-8
        select = (
            (t >= z - eps)
            & (t < Z - eps)
            & (x >= u - eps)
            & (x < U - eps)
            & (y >= v - eps)
            & (y < V - eps)
        )
        self.assertEqual(got, set(map(tuple, p[select])))

    def test_aligned_faces_and_reversed_axes(self):
        # 使 2 格笔刷的格心恰在边界上。任意朝向都只包含局部下界。
        for pose in [(0, 0, 0), (90, 0, 0), (180, 0, 0), (0, 90, -90), (90, -90, 180)]:
            with self.subTest(pose=pose):
                self.check_prism(angles(*pose), (0, 0, 0), 2, -3, 5, (-1, -3, 5, 1), (-1, -3, 5, 1))

    def test_rotated_tapers(self):
        rng = np.random.default_rng(221)
        for q in [1, 2, 3]:
            for _ in range(7):
                self.check_prism(
                    angles(*rng.uniform(-180, 180, 3)),
                    rng.uniform(-2, 2, 3),
                    q,
                    -4,
                    3,
                    (-2, -3, 4, 3),
                    (-1, -0.75, 2, 1.5),
                )

    def test_invalid_edits(self):
        with self.assertRaises(ValueError):
            unit(np.zeros(3))
        with self.assertRaises(ValueError):
            Frame((0, 0, 0), np.eye(3), 1, 0)
        with self.assertRaises(ValueError):
            Frame((32766, 0, 0), np.eye(3), 1).box("coal", -1, -1, -1, 4, 1, 1)
        with self.assertRaises(ValueError):
            Frame((0, 0, 0), np.eye(3), 1).box("coal", 0, 1, 0, 2, 1, 3)

    def test_arm_parallel_to_initial_axis(self):
        # 后续改动若让首段沿 Z 伸展，仍应能稳定给出截面。
        design = {"id": "axial", "roll": 0, "points": [[0, 0, 0, 6], [0, 0, 37, 4], [0, 0, 60, 3]]}
        rows = sculpt(design, 14)
        self.assertGreater(len(rows), 0)
        for z in range(60):
            point = np.array([0, 0, z])
            self.assertTrue(
                np.any(
                    np.all(rows["box"][:, :3] <= point, axis=1)
                    & np.all(rows["box"][:, 3:] > point, axis=1)
                )
            )


if __name__ == "__main__":
    unittest.main()
