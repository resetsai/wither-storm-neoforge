"""Synthetic disposable worlds only. No Minecraft install or real save is needed."""

import fcntl
import gzip
import os
from pathlib import Path
import stat
import struct
import subprocess
import sys
import tempfile
import unittest
from unittest.mock import patch
from zipfile import ZipFile, ZipInfo
import zlib

if __package__:
    from . import flex_backup as backup
else:
    import flex_backup as backup


def tag(kind, key, payload):
    return struct.pack(">BH", kind, len(key)) + key.encode() + payload


def numeric(kind, key, value):
    return tag(kind, key, struct.pack({1: ">b", 3: ">i", 4: ">q"}[kind], value))


def compound(key, *tags):
    return tag(10, key, b"".join(tags) + b"\0")


def identifier(key, seed):
    return tag(11, key, struct.pack(">i4i", 4, seed, 7, 8, 9))


def packed(x, y, z):
    return x << 38 | z << 12 | y


def write(world, name, data):
    path = world / name
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_bytes(data)
    return path


def region(coords):
    data = bytearray(8192)
    for x, z in coords:
        chunk = compound("", numeric(3, "xPos", x), numeric(3, "zPos", z),
                         tag(8, "Status", b"\x00\x0eminecraft:full"),
                         tag(9, "sections", b"\x0a\x00\x00\x00\x01\x00"))
        payload = zlib.compress(chunk)
        location = (len(data)//4096 << 8) | 1
        struct.pack_into(">I", data, 4*(x+32*z), location)
        data += (struct.pack(">IB", len(payload)+1, 2) + payload).ljust(4096, b"\0")
    return bytes(data)


def fixture(world, flex=True, legacy=False):
    write(world, backup.LOCK, "☃".encode())
    level = compound("", compound("Data", numeric(3, "DataVersion", 3955)))
    write(world, "level.dat", gzip.compress(level))
    write(world, "region/r.0.0.mca", region([(5, 10)]))
    write(world, "poi/r.0.0.mca", b"")
    write(world, "serverconfig/readme.txt", b"world-local")
    write(world, "playerdata/example.dat", b"inventory")
    (world / "datapacks").mkdir()
    if flex:
        root = compound("", compound("data", numeric(3, "Format", 1), identifier("Id", 1),
                        numeric(1, "Installed", 1), numeric(1, "Arm", 1), numeric(1, "Sleeping", 1),
                        numeric(4, "Version", 202), numeric(4, "Anchor", packed(80, 118, 160)),
                        numeric(4, "Origin", packed(12, 110, 0))))
        write(world, backup.FLEX, gzip.compress(root))
        write(world, backup.SHOP + "region/r.0.0.mca", region([(i, 0) for i in range(4)]))
    if legacy:
        root = compound("", compound("data", identifier("Base", 1), identifier("Arm", 2),
                        numeric(4, "Anchor", packed(80, 118, 160))))
        write(world, backup.LEGACY, gzip.compress(root))
        write(world, "sublevels/r.0.0.slvlr", bytes(4096) + b"synthetic")


class BackupTests(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)
        self.world = self.root / "test"
        self.archive = self.root / "copy.zip"
        fixture(self.world)

    def rejected(self):
        with self.assertRaises((ValueError, OSError, zlib.error, KeyError)):
            backup.backup(self.world, self.archive)
        self.assertFalse(self.archive.exists())
        self.assertFalse(list(self.root.glob(".flex-*")))

    def test_round_trip(self):
        before = {p.relative_to(self.world).as_posix(): (p.stat().st_mtime_ns, p.read_bytes() if p.is_file() else None)
                  for p in self.world.rglob("*")}
        summary = backup.backup(self.world, self.archive)
        self.assertEqual(summary, backup.verify(self.archive, self.world))
        self.assertEqual(summary["flex"]["workshopChunks"], 4)
        self.assertEqual(summary["flex"]["anchor"], (80, 118, 160))
        self.assertTrue(summary["flex"]["sleeping"])
        self.assertEqual(stat.S_IMODE(self.archive.stat().st_mode), 0o600)
        with ZipFile(self.archive) as stored:
            for name, (mtime, content) in before.items():
                self.assertEqual((self.world/name).stat().st_mtime_ns, mtime)
                if content is None:
                    self.assertIn("world/" + name + "/", stored.namelist())
                else:
                    self.assertEqual(content, stored.read("world/" + name))
                    self.assertEqual(content, (self.world/name).read_bytes())
        write(self.world, "playerdata/example.dat", b"inventory changed")
        with self.assertRaises(ValueError):
            backup.verify(self.archive, self.world)
        backup.verify(self.archive)

    def test_legacy_and_mixed(self):
        for mode, flex in (("blockrig", False), ("mixed", True)):
            path = self.root / mode
            fixture(path, flex, True)
            archive = self.root / (mode + ".zip")
            backup.backup(path, archive)
            self.assertEqual(backup.verify(archive, path)["profile"], mode)
            (path / "sublevels/r.0.0.slvlr").unlink()
            with self.assertRaises(ValueError):
                backup.scan(path)

    def test_active_lock(self):
        for acquire in (fcntl.lockf, fcntl.flock):
            with (self.world / backup.LOCK).open("r+b") as lock:
                acquire(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
                result = subprocess.run([sys.executable, "-B", backup.__file__, "backup", self.world, self.archive],
                                        capture_output=True, timeout=10)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(b"session.lock", result.stderr)
                self.assertFalse(self.archive.exists())
        backup.scan(self.world)

    def test_missing_parts_and_fake_chunk(self):
        for name in (backup.LOCK, "level.dat", backup.FLEX, backup.SHOP+"region/r.0.0.mca", "region/r.0.0.mca"):
            file = self.world / name
            content = file.read_bytes()
            file.unlink()
            self.rejected()
            file.write_bytes(content)
        write(self.world, backup.SHOP+"region/r.0.0.mca", region([(0, 0), (1, 0), (3, 0)]))
        self.rejected()
        write(self.world, backup.SHOP+"region/r.0.0.mca", bytes(12288))
        self.rejected()

    def test_collisions_and_links(self):
        self.archive.write_bytes(b"keep")
        with self.assertRaises(ValueError):
            backup.backup(self.world, self.archive)
        self.assertEqual(self.archive.read_bytes(), b"keep")
        with self.assertRaises(ValueError):
            backup.backup(self.world, self.world/"inside.zip")
        self.assertFalse((self.world/"inside.zip").exists())
        link = self.root/"alias"
        link.symlink_to(self.world)
        with self.assertRaises(ValueError):
            backup.scan(link)
        with self.assertRaises(ValueError):
            backup.backup(self.world, link/"inside.zip")
        self.archive.unlink()
        (self.world/"data/link").symlink_to(self.root/"missing")
        self.rejected()
        (self.world/"data/link").unlink()
        os.link(self.world/"level.dat", self.world/"data/link")
        self.rejected()

    def test_refuse_instance_or_secret_before_reading_contents(self):
        for name in ("server.properties", "logs/latest.log", "data/.env", "data/secret.pem", "data/extra/level.dat",
                     "serverconfig/access-token.json", "data/credentials.toml"):
            f = write(self.world, name, b"synthetic")
            with patch.object(backup, "open_at", side_effect=AssertionError("unexpected read")):
                self.rejected()
            f.unlink()
            if f.parent.name == "logs":
                f.parent.rmdir()

    def test_world_changes_and_destination_race(self):
        verify = backup.verify

        def race(path):
            verify(path)
            write(self.world, "data/changing.dat", b"changed")

        with patch.object(backup, "verify", race):
            self.rejected()

        def occupied(path):
            verify(path)
            self.archive.write_bytes(b"other writer")

        with patch.object(backup, "verify", occupied), self.assertRaises(FileExistsError):
            backup.backup(self.world, self.archive)
        self.assertEqual(self.archive.read_bytes(), b"other writer")

    def test_tampering_with_valid_crc(self):
        backup.backup(self.world, self.archive)
        for tag in ("bytes", "missing", "extra", "link"):
            other = self.root / (tag + ".zip")
            with ZipFile(self.archive) as source, ZipFile(other, "w") as changed:
                for entry in source.infolist():
                    content = source.read(entry)
                    if entry.filename == "world/playerdata/example.dat":
                        if tag == "bytes":
                            content = b"Inventory"
                        elif tag == "missing":
                            continue
                        elif tag == "link":
                            entry = ZipInfo(entry.filename)
                            entry.external_attr = (stat.S_IFLNK | 0o777) << 16
                    changed.writestr(entry, content)
                if tag == "extra":
                    changed.writestr("world/data/../escape", b"invalid")
            with self.subTest(tag=tag), self.assertRaises(ValueError):
                backup.verify(other)


if __name__ == "__main__":
    unittest.main()
