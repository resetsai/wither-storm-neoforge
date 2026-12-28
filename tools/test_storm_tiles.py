"""Independent wire fixtures for the 1.21.1 StructureTemplate tile codec."""

import gzip
from pathlib import Path
import struct
import tempfile
import unittest

if __package__:
    from . import storm_tiles as tiles
else:
    import storm_tiles as tiles


def text(s):
    data = s.encode()
    return struct.pack(">H", len(data)) + data


def tag(kind, name, data):
    return bytes([kind]) + text(name) + data


def integer(name, n):
    return tag(3, name, struct.pack(">i", n))


def string(name, value):
    return tag(8, name, text(value))


def sequence(name, kind, n, data=b""):
    return tag(9, name, struct.pack(">Bi", kind, n) + data)


def vector(name, xyz):
    return sequence(name, 3, 3, struct.pack(">iii", *xyz))


def entry(name, *props):
    attrs = tag(10, "Properties", b"".join(props) + b"\0") if props else b""
    return string("Name", name) + attrs + b"\0"


def block(pos, index, extra=b""):
    return vector("pos", pos) + integer("state", index) + extra + b"\0"


ORIGIN = (0, 0, 0)
STONE = "minecraft:stone"
SIZE = vector("size", (2, 3, 4))
VERSION = integer("DataVersion", 3955)
EMPTY = sequence("entities", 0, 0)
PALETTE = sequence("palette", 10, 1, entry(STONE))
BLOCKS = sequence("blocks", 10, 1, block(ORIGIN, 0))


def template(*fields):
    return tag(10, "", b"".join(fields) + b"\0")


GOOD = template(VERSION, SIZE, PALETTE, BLOCKS, EMPTY)


class TileTests(unittest.TestCase):
    def setUp(self):
        temporary = tempfile.TemporaryDirectory()
        self.addCleanup(temporary.cleanup)
        self.path = Path(temporary.name) / "tile.nbt"

    def decode(self, raw):
        self.path.write_bytes(gzip.compress(raw, mtime=0))
        return tiles.read_tile(self.path)

    def rejected(self, *inputs):
        for i, data in enumerate(inputs):
            with self.subTest(case=i), self.assertRaises(ValueError):
                self.decode(data)

    def test_exact_wire_format_and_reproducibility(self):
        state = "minecraft:oak_stairs[facing=north,half=bottom,shape=straight,waterlogged=false]"
        cells = {(0, 2, 1): STONE, (1, 0, 2): state, (0, 1, 0): STONE, ORIGIN: "minecraft:air"}
        tiles.write_tile(self.path, cells, (2, 3, 4))
        second = self.path.with_name("another-name.nbt")
        tiles.write_tile(str(second), dict(reversed(list(cells.items()))), (2, 3, 4))
        packed = self.path.read_bytes()
        self.assertEqual(packed, second.read_bytes())
        self.assertEqual(packed[:8], b"\x1f\x8b\x08\0\0\0\0\0")
        stairs = entry("minecraft:oak_stairs", string("facing", "north"), string("half", "bottom"),
                       string("shape", "straight"), string("waterlogged", "false"))
        palette = sequence("palette", 10, 2, stairs + entry(STONE))
        blocks = sequence("blocks", 10, 3, block((1, 0, 2), 0) + block((0, 1, 0), 1) + block((0, 2, 1), 1))
        self.assertEqual(gzip.decompress(packed), template(VERSION, SIZE, palette, blocks, EMPTY))
        self.assertEqual(cells.pop(ORIGIN), "minecraft:air")
        self.assertEqual(tiles.read_tile(str(second)), ((2, 3, 4), cells))

    def test_compound_order_and_sparse_air(self):
        # NBT compounds are unordered, even though the textual form has a unique key order.
        stairs = entry("minecraft:oak_stairs", string("half", "top"), string("facing", "west"))
        palette = sequence("palette", 10, 4, stairs + entry("minecraft:air")
                           + entry("minecraft:cave_air") + entry("minecraft:void_air"))
        blocks = sequence("blocks", 10, 4, integer("state", 0) + vector("pos", ORIGIN) + b"\0"
                          + b"".join(block((0, 0, i), i) for i in range(1, 4)))
        raw = template(blocks, sequence("entities", 10, 0), palette, VERSION, SIZE)
        self.assertEqual(self.decode(raw), ((2, 3, 4), {ORIGIN: "minecraft:oak_stairs[facing=west,half=top]"}))

    def test_empty_and_full_limits(self):
        tiles.write_tile(self.path, {}, (1, 1, 1))
        self.assertEqual(tiles.read_tile(self.path), ((1, 1, 1), {}))
        self.assertEqual(self.decode(template(VERSION, SIZE, sequence("palette", 10, 0),
                                                sequence("blocks", 10, 0), EMPTY)), ((2, 3, 4), {}))
        materials = ("witherstorm:night_plate", "witherstorm:crystal_vein", "witherstorm:pulse_node",
                     "minecraft:oak_log[axis=x]", "minecraft:redstone_wire[power=15]")
        cells = {(x, y, z): materials[(x + y + z) % len(materials)]
                 for x in range(48) for y in range(48) for z in range(48)}
        tiles.write_tile(self.path, cells, (48, 48, 48))
        self.assertEqual(tiles.read_tile(self.path), ((48, 48, 48), cells))

    def test_write_rejects_bad_vectors_and_preserves_output(self):
        self.path.write_bytes(b"keep")
        for size in ((1, 2), (1, 2, 3, 4), (0, 1, 1), (48, 49, 1), (1, 1, True), (2., 1, 1), None):
            with self.subTest(size=size), self.assertRaises(ValueError):
                tiles.write_tile(self.path, {}, size)
        for pos in ((1, 0), (0, 0, 0, 0), (False, 0, 0), (0, 1., 0), (0, 0, -1), (2, 0, 0), "000"):
            with self.subTest(pos=pos), self.assertRaises(ValueError):
                tiles.write_tile(self.path, {pos: "minecraft:air"}, (2, 3, 4))
        with self.assertRaises(ValueError):
            tiles.write_tile(self.path, [(ORIGIN, STONE)], (2, 3, 4))
        self.assertEqual(self.path.read_bytes(), b"keep")

    def test_write_requires_canonical_states(self):
        for state in (None, b"minecraft:stone", {}, "", "stone", ":stone", "other:stone", "minecraft:Stone",
                      "minecraft:stone ", "minecraft:air[a=b]", "minecraft:a/../b", "witherstorm:unknown",
                      "witherstorm:pulse_node[a=b]", "minecraft:stone{}", "minecraft:stone[]",
                      "minecraft:oak_log[axis=X]", "minecraft:oak_log[axis]", "minecraft:oak_log[axis=]",
                      "minecraft:oak_log[axis=x,]", "minecraft:oak_log[axis=x\n]", "minecraft:a[x=y][z=w]",
                      "minecraft:a[a=x,a=y]", "minecraft:a[z=x,a=y]", "minecraft:a[a=b=c]",
                      "minecraft:a[a=x, b=y]", "minecraft:" + "x" * 512):
            with self.subTest(state=state), self.assertRaises(ValueError):
                tiles.write_tile(self.path, {ORIGIN: state}, (2, 3, 4))

    def test_rejects_wrong_root_schema_tags_and_entities(self):
        self.rejected(GOOD[1:], GOOD.replace(b"\x0a\0\0", b"\x0a\0\x01x", 1),
                      GOOD.replace(VERSION, integer("DataVersion", 3954)),
                      GOOD.replace(VERSION, tag(1, "DataVersion", b"\0")),
                      GOOD.replace(VERSION, VERSION + VERSION), GOOD.replace(EMPTY, b""),
                      GOOD.replace(SIZE, tag(11, "size", struct.pack(">iiii", 3, 2, 3, 4))),
                      GOOD.replace(SIZE, sequence("size", 1, 3, b"\x02\x03\x04")),
                      GOOD.replace(SIZE, sequence("size", 3, 2, b"\0" * 8)),
                      GOOD.replace(SIZE, vector("size", (1, -3, 4))),
                      GOOD.replace(SIZE, vector("size", (1, 3, 49))),
                      GOOD.replace(PALETTE, sequence("palettes", 0, 0)),
                      GOOD.replace(PALETTE, PALETTE + sequence("palettes", 0, 0)),
                      GOOD.replace(EMPTY, sequence("entities", 1, 0)),
                      GOOD.replace(EMPTY, sequence("entities", 10, 1, b"\0")),
                      GOOD.replace(EMPTY, sequence("entities", 0, -1)), GOOD + b"\0")

    def test_rejects_bad_palette_and_properties(self):
        prop = string("axis", "x")
        bad = [entry("other:stone"), entry("minecraft:bad\n"), entry("minecraft:oak_log[axis=x]"),
               entry("minecraft:oak_log", prop, prop), entry("minecraft:oak_log", integer("axis", 1)),
               entry("minecraft:oak_log", string("axis", "x,y=z")), entry("minecraft:oak_log", string("", "x")),
               entry("minecraft:stone", b""), string("Name", STONE) + string("Name", STONE) + b"\0",
               string("Name", STONE) + tag(10, "nbt", b"\0") + b"\0", b"\0"]
        self.rejected(*(GOOD.replace(PALETTE, sequence("palette", 10, 1, value)) for value in bad))
        duplicate = entry("minecraft:a", prop, string("b", "1")) + entry("minecraft:a", string("b", "1"), prop)
        self.rejected(GOOD.replace(PALETTE, sequence("palette", 10, 2, duplicate)),
                      GOOD.replace(PALETTE, sequence("palette", 10, 48**3 + 1)))

    def test_rejects_invalid_positions_indices_payloads_and_duplicates(self):
        bad = [block((2, 0, 0), 0), block((0, 0, -1), 0), block(ORIGIN, -1), block(ORIGIN, 1),
               block(ORIGIN, 0, integer("state", 0)), block(ORIGIN, 0, tag(10, "nbt", b"\0")),
               block(ORIGIN, 0, tag(10, "nbt", string("id", "minecraft:chest") + b"\0")),
               vector("pos", ORIGIN) + tag(1, "state", b"\0") + b"\0", integer("state", 0) + b"\0"]
        self.rejected(*(GOOD.replace(BLOCKS, sequence("blocks", 10, 1, value)) for value in bad))
        both = sequence("palette", 10, 2, entry("minecraft:air") + entry(STONE))
        self.rejected(template(VERSION, SIZE, both, sequence("blocks", 10, 2,
                                                             block(ORIGIN, 0) + block(ORIGIN, 1)), EMPTY),
                      GOOD.replace(BLOCKS, sequence("blocks", 10, 2**31 - 1)),
                      GOOD.replace(BLOCKS, sequence("blocks", 10, -1)))

    def test_rejects_truncation_corruption_and_trailing_streams(self):
        for cut in (0, 1, 3, 6, 21, len(GOOD) - 1):
            self.rejected(GOOD[:cut])
        packed = gzip.compress(GOOD, mtime=0)
        for data in (b"", GOOD, packed[:-1], packed[:-8] + bytes(8), packed + b"\0", packed + packed):
            with self.subTest(size=len(data)), self.assertRaises(ValueError):
                self.path.write_bytes(data)
                tiles.read_tile(self.path)

    def test_bounded_input_and_expansion(self):
        with self.path.open("wb") as stream:
            stream.truncate(tiles._MAX_GZIP + 1)
        with self.assertRaisesRegex(ValueError, "compressed tile exceeds"):
            tiles.read_tile(self.path)
        with self.assertRaisesRegex(ValueError, "inflated tile exceeds"):
            self.decode(b"X" * (tiles._MAX_NBT + 1))


if __name__ == "__main__":
    unittest.main()
