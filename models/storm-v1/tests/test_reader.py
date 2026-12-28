"""用独立构造的小体积、非法记录和负坐标窗口核对 SVOL1LE 读取器。"""

import gzip
import hashlib
import json
from pathlib import Path
import struct
import subprocess
import sys
import tempfile
import unittest


ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT))
sys.path.insert(0, str(ROOT.parents[1] / "tools"))
from reader import Volume  # noqa: E402
from storm_tiles import read_tile  # noqa: E402


AIR = "minecraft:air"
STONE = "minecraft:stone"
WOOD = "minecraft:oak_log[axis=z]"
A = (-4, -2, -3, -1, 1, 0, 1, 0)
B = (-1, -2, -3, 2, 1, 0, 2, 1)
C = (-4, 1, -3, -1, 2, 0, 1, 0)


class ReaderTests(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.manifest = Path(temp.name) / "volume.json"
        self.output = self.manifest.with_name("sample.nbt")

    def fixture(self, boxes=(A, B, C), *, raw=None, packed=None, **changes):
        if raw is None:
            raw = b"SVOL1LE\n" + b"".join(struct.pack("<6hBB", *b) for b in boxes)
        if packed is None:
            packed = gzip.compress(raw, mtime=0)
        self.manifest.with_name("blocks.svol.gz").write_bytes(packed)
        meta = dict(
            format="SVOL1LE",
            file="blocks.svol.gz",
            min=[-4, -2, -3],
            max_exclusive=[2, 2, 0],
            size=[6, 4, 3],
            palette=[AIR, STONE, WOOD],
            groups=[{"id": "墙"}, {"id": "梁"}],
            box_count=len(boxes),
            block_count=63,
            sha256=hashlib.sha256(packed).hexdigest(),
        )
        meta.update(changes)
        self.manifest.write_text(json.dumps(meta, ensure_ascii=False), encoding="utf-8")
        return self.manifest

    def test_clipped_boxes_and_cells(self):
        volume = Volume(self.fixture())
        self.assertEqual(volume.verify()["block_count"], 63)
        origin, size = (-2, -1, -1), (2, 3, 2)
        self.assertEqual(
            list(volume.boxes(origin, size)),
            [
                ((-2, -1, -1), (-1, 1, 0), STONE, "墙"),
                ((-1, -1, -1), (0, 1, 0), WOOD, "梁"),
                ((-2, 1, -1), (-1, 2, 0), STONE, "墙"),
            ],
        )
        cells = list(volume.blocks(origin, size))
        self.assertEqual(len(cells), 5)
        self.assertIn(((-1, 0, -1), WOOD, "梁"), cells)
        self.assertEqual(volume.state_at(-1, -2, -3), WOOD)
        self.assertEqual(volume.state_at(-1, 1, -1), AIR)
        self.assertEqual(volume.state_at(2, 0, -3), AIR)

    def test_cli_offset_and_tile(self):
        result = subprocess.run(
            [
                sys.executable,
                "-B",
                str(ROOT / "reader.py"),
                "--manifest",
                str(self.fixture()),
                "--origin",
                "-2",
                "-1",
                "-1",
                "--size",
                "2",
                "1",
                "1",
                "--out",
                str(self.output),
            ],
            check=True,
            capture_output=True,
            encoding="utf-8",
        )
        self.assertEqual(json.loads(result.stdout)["offset"], [-2, -1, -1])
        self.assertEqual(read_tile(self.output), ((2, 1, 1), {(0, 0, 0): STONE, (1, 0, 0): WOOD}))

    def test_all_boxes_use_verified_snapshot(self):
        volume = Volume(self.fixture())
        volume.verify()
        volume.file.write_bytes(b"changed")
        self.assertEqual(
            list(volume.iter_boxes()),
            [
                ((-4, -2, -3), (-1, 1, 0), STONE, "墙"),
                ((-1, -2, -3), (2, 1, 0), WOOD, "梁"),
                ((-4, 1, -3), (-1, 2, 0), STONE, "墙"),
            ],
        )
        with self.assertRaisesRegex(ValueError, "SHA-256"):
            next(Volume(self.manifest).iter_boxes())
        # 故意让最后一条记录有误，迭代器在交付第一条前必须发现。
        bad = Volume(self.fixture((A, B, (*C[:7], 2))))
        with self.assertRaisesRegex(ValueError, "索引"):
            next(bad.iter_boxes())

    def test_java_structure_version_and_state_properties(self):
        states = [
            "minecraft:polished_basalt[axis=x]",
            "minecraft:pearlescent_froglight[axis=y]",
            "minecraft:polished_basalt[axis=z]",
        ]
        boxes = [(-3 + i, -1, -2, -2 + i, 0, -1, i + 1, 0) for i in range(3)]
        volume = Volume(self.fixture(boxes, palette=[AIR, *states], block_count=3))
        volume.export_tile(self.output, (-3, -1, -2), (3, 1, 1))
        raw = gzip.decompress(self.output.read_bytes())
        # 独立核对 NBT 根复合标签、DataVersion 整型与三组 Properties 字符串。
        self.assertTrue(
            raw.startswith(b"\x0a\x00\x00\x03\x00\x0bDataVersion" + struct.pack(">i", 3955))
        )
        for axis in (b"x", b"y", b"z"):
            self.assertIn(b"\x0a\x00\x0aProperties\x08\x00\x04axis\x00\x01" + axis + b"\x00", raw)
        expected = {(i, 0, 0): state for i, state in enumerate(states)}
        self.assertEqual(read_tile(self.output), ((3, 1, 1), expected))

    def test_large_sparse_window(self):
        box = (-1000, -1500, -500, 1000, 1500, 500, 1, 0)
        volume = Volume(
            self.fixture(
                (box,),
                min=box[:3],
                max_exclusive=box[3:6],
                size=(2000, 3000, 1000),
                block_count=6_000_000_000,
            )
        )
        self.assertEqual(list(volume.iter_boxes()), [(box[:3], box[3:6], STONE, "墙")])
        self.assertEqual(len(list(volume.blocks((999, 1499, 499), (48, 48, 48)))), 1)
        for query in (volume.boxes, volume.blocks):
            with self.assertRaises(ValueError):
                next(query(volume.min, volume.size))
        for size in [(49, 1, 1), (1, 0, 2), (1, 1, -1), (True, 1, 1), (1, 2)]:
            with self.subTest(size=size), self.assertRaises(ValueError):
                volume.export_tile(self.output, (0, 0, 0), size)
        self.assertFalse(self.output.exists())

    def test_bad_manifest(self):
        for fields in [
            dict(format="other"),
            dict(file="../blocks.svol.gz"),
            dict(size=[6, 5, 3]),
            dict(min=[True, -2, -3]),
            dict(palette=[STONE]),
            dict(palette=[AIR, AIR]),
            dict(groups=[{}]),
            dict(box_count=True),
            dict(block_count=62),
            dict(sha256="0" * 64),
            dict(box_count=2),
            dict(box_count=4),
        ]:
            with self.subTest(fields=fields), self.assertRaises(ValueError):
                Volume(self.fixture(**fields)).verify()

    def test_only_canonical_vanilla_ids_even_if_unused(self):
        for state in (
            "witherstorm:night_plate",
            "other:stone",
            "stone",
            "minecraft:void_air",
            "minecraft:oak_log[axis=y,axis=z]",
            "minecraft:stone[]",
        ):
            with self.subTest(state=state), self.assertRaisesRegex(ValueError, "minecraft:"):
                Volume(self.fixture(palette=[AIR, STONE, WOOD, state]))

    def test_page_boundary_with_tall_box(self):
        boxes = [(0, 0, 0, 1, 4097, 1, 2, 1)]
        boxes += [(1, y, 0, 2, y + 1, 1, 1, 0) for y in range(4097)]
        volume = Volume(
            self.fixture(
                boxes, min=[0, 0, 0], max_exclusive=[2, 4097, 1], size=[2, 4097, 1], block_count=8194
            )
        )
        self.assertEqual(volume.state_at(0, 4096, 0), WOOD)
        self.assertEqual(volume.state_at(1, 4096, 0), STONE)
        self.assertEqual(volume.state_at(0, 4097, 0), AIR)
        self.assertEqual(sum(1 for _ in volume.iter_boxes()), 4098)

    def test_protect_model_files(self):
        volume = Volume(self.fixture())
        for target in (volume.path, volume.file):
            with self.subTest(target=target), self.assertRaises(ValueError):
                volume.export_tile(target, (0, 0, 0), (1, 1, 1))
        self.assertEqual(Volume(self.manifest).verify()["block_count"], 63)

    def test_bad_boxes(self):
        for boxes in [
            (B, A, C),
            (A, A),
            ((-5, *A[1:]),),
            ((*A[:3], -4, *A[4:]),),
            ((*A[:6], 0, 0),),
            ((*A[:6], 3, 0),),
            ((*A[:7], 2),),
        ]:
            with self.subTest(boxes=boxes), self.assertRaises(ValueError):
                Volume(self.fixture(boxes)).verify()

    def test_overlap_across_levels_even_outside_window(self):
        # 第二个盒只与第一个盒交叠一格，二者的体积之和与清单一致。
        other = (-2, 0, -1, 1, 2, 0, 2, 1)
        with self.assertRaisesRegex(ValueError, "重叠"):
            Volume(self.fixture((A, other), block_count=33)).export_tile(
                self.output, (1, 1, 0), (1, 1, 1)
            )
        self.assertFalse(self.output.exists())

    def test_corrupt_stream_with_matching_digest(self):
        valid = b"SVOL1LE\n" + struct.pack("<6hBB", *A)
        packed = gzip.compress(valid, mtime=0)
        for data in (
            gzip.compress(b"\0" + valid[1:]),
            gzip.compress(valid[:-1]),
            gzip.compress(valid + b"X"),
            packed[:-1],
            packed[:-8] + bytes(8),
            b"bad",
        ):
            with self.subTest(length=len(data)), self.assertRaises(ValueError):
                Volume(self.fixture((A,), packed=data, block_count=27)).verify()


if __name__ == "__main__":
    unittest.main()
