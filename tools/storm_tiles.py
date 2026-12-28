"""Deterministic, sparse Minecraft 1.21.1 StructureTemplate tiles. Python standard library only.

The game registry remains authoritative for vanilla block names, properties and values.
Both functions raise ValueError on invalid data. Filesystem errors propagate as OSError.
"""

import gzip
from io import BytesIO
from operator import itemgetter
from pathlib import Path
import re
import struct
import zlib


DATA_VERSION = 3955
MAX_EDGE = 48
_MAX_CELLS = MAX_EDGE ** 3
_MAX_NBT = 16 << 20
_MAX_GZIP = _MAX_NBT + (64 << 10)
_MAX_STATE = 512
_AIR = {"minecraft:air", "minecraft:cave_air", "minecraft:void_air"}
_SHELL = {"witherstorm:night_plate", "witherstorm:crystal_vein", "witherstorm:pulse_node", "witherstorm:storm_block"}
_NAME = re.compile(r"(?:minecraft|witherstorm):[a-z][a-z0-9_]*")
_KEY = re.compile(r"[a-z][a-z0-9_]*")
_VALUE = re.compile(r"[a-z0-9_]+")
_END, _INT, _STRING, _LIST, _COMPOUND = 0, 3, 8, 9, 10
_XYZ = struct.Struct(">iii")


def _require(condition, error):
    if not condition:
        raise ValueError(error)


def _size(size):
    _require(isinstance(size, tuple) and len(size) == 3
             and all(type(n) is int and 1 <= n <= MAX_EDGE for n in size),
             "size must be a tuple of three integers in 1..48")


def _position(pos, size):
    _require(isinstance(pos, tuple) and len(pos) == 3
             and all(type(n) is int and 0 <= n < limit for n, limit in zip(pos, size)),
             f"invalid local block position {pos!r} for {size}")


def _name(name):
    _require(_NAME.fullmatch(name) and (name.startswith("minecraft:") or name in _SHELL),
             f"unsupported block ID {name!r}")


def _property(key, value):
    _require(_KEY.fullmatch(key) and _VALUE.fullmatch(value), f"invalid property {key!r}={value!r}")


def _split_state(state):
    _require(isinstance(state, str) and len(state) <= _MAX_STATE, "invalid state string or too long")
    name, bracket, suffix = state.partition("[")
    _name(name)
    properties = {}
    if bracket:
        _require(suffix.endswith("]") and name not in _AIR | _SHELL, f"invalid state {state!r}")
        previous = ""
        for pair in suffix[:-1].split(","):
            key, _, value = pair.partition("=")
            _property(key, value)
            _require(key > previous, f"duplicate or unsorted properties in {state!r}")
            properties[key] = value
            previous = key
    return name, properties


def _text(value):
    return struct.pack(">H", len(value)) + value.encode("ascii")


def _tag(kind, name):
    return bytes([kind]) + _text(name)


def _list(name, kind, count):
    return _tag(_LIST, name) + struct.pack(">Bi", kind if count else _END, count)


def write_tile(path, blocks, size):
    """Write a dict of local (x, y, z) -> canonical state. Explicit air is omitted."""
    _size(size)
    _require(isinstance(blocks, dict) and len(blocks) <= _MAX_CELLS, "invalid block dictionary")
    palette = {}
    positions = []
    for pos, state in blocks.items():
        _position(pos, size)
        _require(isinstance(state, str), f"expected state string at {pos}")
        if state not in _AIR:
            if state not in palette:
                palette[state] = _split_state(state)
            positions.append(pos)

    raw = bytearray(_tag(_COMPOUND, ""))
    raw += _tag(_INT, "DataVersion") + struct.pack(">i", DATA_VERSION)
    raw += _list("size", _INT, 3) + _XYZ.pack(*size)
    raw += _list("palette", _COMPOUND, len(palette))
    indices = {}
    for state in sorted(palette):
        indices[state] = len(indices)
        name, properties = palette[state]
        raw += _tag(_STRING, "Name") + _text(name)
        if properties:
            raw += _tag(_COMPOUND, "Properties")
            for key, value in properties.items():
                raw += _tag(_STRING, key) + _text(value)
            raw.append(_END)
        raw.append(_END)
        _require(len(raw) <= _MAX_NBT, "palette exceeds NBT byte limit")
    raw += _list("blocks", _COMPOUND, len(positions))
    pos_tag = _list("pos", _INT, 3)
    state_tag = _tag(_INT, "state")
    for pos in sorted(positions, key=itemgetter(1, 0, 2)):
        raw += pos_tag + _XYZ.pack(*pos)
        raw += state_tag + struct.pack(">i", indices[blocks[pos]])
        raw.append(_END)
    raw += _list("entities", _COMPOUND, 0)
    raw.append(_END)
    _require(len(raw) <= _MAX_NBT, "tile exceeds NBT byte limit")
    with Path(path).open("wb") as stream:
        with gzip.GzipFile(filename="", mode="wb", fileobj=stream, mtime=0, compresslevel=9) as output:
            output.write(raw)


def _inflate(path):
    with Path(path).open("rb") as stream:
        packed = stream.read(_MAX_GZIP + 1)
    _require(len(packed) <= _MAX_GZIP, "compressed tile exceeds byte limit")
    decoder = zlib.decompressobj(wbits=31)
    try:
        raw = decoder.decompress(packed, _MAX_NBT + 1)
    except zlib.error as exc:
        raise ValueError("invalid gzip stream") from exc
    _require(len(raw) <= _MAX_NBT and not decoder.unconsumed_tail, "inflated tile exceeds byte limit")
    _require(decoder.eof and not decoder.unused_data, "incomplete gzip stream or trailing data")
    return raw


class _Reader:
    """Parse only the fixed template schema, without recursing through unknown NBT payloads."""

    def __init__(self, raw):
        self.stream = BytesIO(raw)

    def take(self, n):
        value = self.stream.read(n)
        _require(len(value) == n, "truncated NBT")
        return value

    def integer(self):
        return struct.unpack(">i", self.take(4))[0]

    def text(self):
        length = struct.unpack(">H", self.take(2))[0]
        _require(length <= _MAX_STATE, "oversized NBT string")
        return self.take(length).decode("ascii")

    def compound(self, schema, optional=()):
        fields = {}
        while (kind := self.take(1)[0]) != _END:
            key = self.text()
            _require(key in schema and key not in fields, f"unknown or duplicate NBT field {key!r}")
            expected, read = schema[key]
            _require(kind == expected, f"wrong tag type for {key!r}")
            fields[key] = read()
        missing = schema.keys() - fields.keys() - set(optional)
        _require(not missing, f"missing NBT fields {sorted(missing)}")
        return fields

    def count(self, kind, limit):
        actual, n = struct.unpack(">Bi", self.take(5))
        _require(0 <= n <= limit and (actual == kind or n == 0 and actual == _END),
                 "invalid NBT list type or count")
        return n

    def vector(self):
        _require(self.count(_INT, 3) == 3, "expected XYZ list of three ints")
        return _XYZ.unpack(self.take(_XYZ.size))

    def properties(self):
        props = {}
        length = 0
        while (kind := self.take(1)[0]) != _END:
            _require(kind == _STRING, "expected string property")
            key, value = self.text(), self.text()
            _property(key, value)
            _require(key not in props, f"duplicate property {key!r}")
            length += len(key) + len(value) + 2
            _require(length <= _MAX_STATE, "oversized properties")
            props[key] = value
        _require(props, "empty Properties compound")
        # Compound tags have no ordering contract. Always emit canonical text.
        return "[" + ",".join(f"{key}={props[key]}" for key in sorted(props)) + "]"

    def palette(self):
        entries = []
        schema = {"Name": (_STRING, self.text), "Properties": (_COMPOUND, self.properties)}
        for _ in range(self.count(_COMPOUND, _MAX_CELLS)):
            entry = self.compound(schema, ("Properties",))
            _name(entry["Name"])
            state = entry["Name"] + entry.get("Properties", "")
            _split_state(state)
            entries.append(state)
        _require(len(set(entries)) == len(entries), "duplicate palette entry")
        return entries

    def blocks(self):
        entries = {}
        schema = {"pos": (_LIST, self.vector), "state": (_INT, self.integer)}
        for _ in range(self.count(_COMPOUND, _MAX_CELLS)):
            block = self.compound(schema)
            pos = block["pos"]
            _require(pos not in entries, f"duplicate position {pos}")
            entries[pos] = block["state"]
        return entries


def read_tile(path):
    """Return ((X, Y, Z), {(x, y, z): state}) with only non-air blocks."""
    reader = _Reader(_inflate(path))
    _require(reader.take(1)[0] == _COMPOUND and reader.text() == "", "expected unnamed root compound")
    root = reader.compound({
        "DataVersion": (_INT, reader.integer),
        "size": (_LIST, reader.vector),
        "palette": (_LIST, reader.palette),
        "blocks": (_LIST, reader.blocks),
        "entities": (_LIST, lambda: reader.count(_COMPOUND, 0)),
    })
    _require(not reader.stream.read(1), "trailing bytes after NBT root")
    _require(root["DataVersion"] == DATA_VERSION, "expected Minecraft 1.21.1 DataVersion 3955")
    size, palette = root["size"], root["palette"]
    _size(size)
    blocks = {}
    for pos, index in root["blocks"].items():
        _position(pos, size)
        _require(0 <= index < len(palette), f"invalid palette index {index} at {pos}")
        state = palette[index]
        if state not in _AIR:
            blocks[pos] = state
    return size, blocks
