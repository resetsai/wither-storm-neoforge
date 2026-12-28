"""按整数格暴力覆盖作为小场景对照，用于验证跨层合并不会掩盖漏格。"""

import gzip
from pathlib import Path
import random
import struct
import subprocess
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[1]
RECORD = struct.Struct("<6hBB")


class BakeTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.tmp = tempfile.TemporaryDirectory()
        cls.directory = Path(cls.tmp.name)
        cls.bake = cls.directory / "bake"
        subprocess.run(
            ["g++", "-std=c++17", "-O2", ROOT / "src/bake.cpp", "-lz", "-o", cls.bake], check=True
        )

    @classmethod
    def tearDownClass(cls):
        cls.tmp.cleanup()

    def run_bake(self, commands):
        plan, out = self.directory / "plan", self.directory / "data.gz"
        plan.write_bytes(b"".join(RECORD.pack(*rec) for rec in commands))
        subprocess.run([self.bake, plan, out], check=True)
        raw = gzip.decompress(out.read_bytes())
        self.assertEqual(raw[:8], b"SVOL1LE\n")
        boxes = list(RECORD.iter_unpack(raw[8:]))
        self.assertEqual(boxes, sorted(boxes, key=lambda b: (b[1], b[2], b[0])))
        return boxes

    def test_merge(self):
        plan = [
            (x, y, z, x + 1, y + 1, z + 1, 8, 9)
            for x in range(-6, 4)
            for y in range(-5, 5)
            for z in range(-4, 6)
        ]
        self.assertEqual(self.run_bake(plan), [(-6, -5, -4, 4, 5, 6, 8, 9)])
        self.assertFalse(self.run_bake(plan + [(-6, -5, -4, 4, 5, 6, 0, 1)]))

    def test_random_cuts_and_replacement(self):
        def expand(commands, strict=False):
            grid = {}
            for x, y, z, X, Y, Z, m, g in commands:
                if strict:
                    self.assertTrue(m and x < X and y < Y and z < Z)
                for u in range(x, X):
                    for v in range(y, Y):
                        for w in range(z, Z):
                            p = u, v, w
                            if strict:
                                self.assertNotIn(p, grid)
                            if m:
                                grid[p] = m, g
                            else:
                                grid.pop(p, None)
            return grid

        rng = random.Random(501)
        for _ in range(25):
            plan = []
            for j in range(200):
                a = tuple(rng.randrange(-16, 14) for _ in range(3))
                b = tuple(i + rng.randrange(1, 10) for i in a)
                plan.append((*a, *b, 0 if j % 3 == 0 else rng.randrange(1, 256), rng.randrange(0, 256)))
            self.assertEqual(expand(plan), expand(self.run_bake(plan), strict=True))


if __name__ == "__main__":
    unittest.main()
