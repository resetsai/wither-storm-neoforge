#!/usr/bin/env python3
"""Offline, whole-world backups of assembled Wither Storm test worlds. Never extracts or migrates."""

import argparse
from contextlib import contextmanager
import fcntl
import hashlib
from io import BytesIO
import json
import os
from pathlib import Path, PurePosixPath
import re
import stat
import struct
import sys
import tempfile
from uuid import UUID
from zipfile import BadZipFile, ZIP_STORED, ZipFile
import zlib


FLEX = "data/witherstorm_flex.dat"
LEGACY = "data/witherstorm_blockrig.dat"
SHOP = "dimensions/witherstorm/workshop/"
LOCK = "session.lock"
ROOT_FILES = {"level.dat", "level.dat_old", LOCK, "icon.png"}
ROOT_DIRS = {"data", "region", "entities", "poi", "DIM1", "DIM-1", "dimensions", "datapacks",
             "generated", "playerdata", "stats", "advancements", "sublevels", "serverconfig"}
FORBIDDEN = {"server.properties", "eula.txt", "ops.json", "whitelist.json", "usercache.json",
             "launcher_accounts.json", "accounts.json", "credentials", "credentials.json",
             "authentication.json", ".git", ".ssh", ".aws", "logs", "mods", "crash-reports",
             "id_ed25519", "id_rsa", "libraries", "screenshots", "versions"}
SENSITIVE = re.compile(r"(?:^|[_.-])(?:tokens?|credentials?|passwords?|passwd|secrets?|api[_-]?key)(?:$|[_.-])")
MAX_NBT = 16 << 20
CHUNK = 1 << 20


def require(ok, message):
    if not ok:
        raise ValueError(message)


def local_path(value):
    path = Path(value).absolute()
    for part in (*reversed(path.parents), path):
        require(part.name != ".." and not part.is_symlink(), f"unsafe path: {part}")
    return path


def check_name(name, directory):
    p = PurePosixPath(name)
    require(p.parts and not p.is_absolute() and ".." not in p.parts and str(p) == name and
            not any(c in name for c in ("\\", ":", "\0")) and name.isprintable(), f"unsafe entry: {name!r}")
    allowed = ROOT_DIRS if directory or len(p.parts) > 1 else ROOT_FILES
    require(p.parts[0] in allowed, f"not a recognized world entry: {name}")
    for part in p.parts:
        key = part.casefold()
        require(key not in FORBIDDEN and not SENSITIVE.search(key) and not key.startswith(".env") and
                not key.endswith((".key", ".pem", ".p12", ".pfx", ".keystore")) and
                (len(p.parts) == 1 or key not in ("level.dat", LOCK)),
                f"instance, nested world or sensitive entry: {name}")


def fingerprint(info):
    return (info.st_dev, info.st_ino, info.st_size, info.st_mtime_ns, info.st_ctime_ns, info.st_mode)


def inventory(root):
    def fail(error):
        raise error

    files, names = {}, set()
    device = os.fstat(root).st_dev
    for folder, dirs, leaves, fd in os.fwalk(".", dir_fd=root, onerror=fail, follow_symlinks=False):
        for part in dirs + leaves:
            name = str(PurePosixPath(folder, part))
            info = os.stat(part, dir_fd=fd, follow_symlinks=False)
            directory = stat.S_ISDIR(info.st_mode)
            require(info.st_dev == device and
                    (directory or stat.S_ISREG(info.st_mode) and info.st_nlink == 1),
                    f"link, mounted or special entry: {name}")
            check_name(name, directory)
            require(name.casefold() not in names, f"case collision: {name}")
            names.add(name.casefold())
            files[name] = fingerprint(info)
    return files


def open_at(root, name):
    """Use only the original world directory and never follow a replacement symlink."""
    parts = PurePosixPath(name).parts
    parent = os.dup(root)
    try:
        for folder in parts[:-1]:
            child = os.open(folder, os.O_DIRECTORY | os.O_NOFOLLOW, dir_fd=parent)
            os.close(parent)
            parent = child
        fd = os.open(parts[-1], os.O_RDONLY | os.O_NOFOLLOW | os.O_NONBLOCK, dir_fd=parent)
        return os.fdopen(fd, "rb")
    finally:
        os.close(parent)


@contextmanager
def world(path):
    root = os.open(path, os.O_DIRECTORY | os.O_NOFOLLOW)
    try:
        initial = inventory(root)
        require(LOCK in initial and stat.S_ISREG(initial[LOCK][-1]), "missing session.lock")
        with open_at(root, LOCK) as lock:
            require(fingerprint(os.fstat(lock.fileno())) == initial[LOCK], "session.lock changed")
            try:
                # Java FileChannel uses POSIX record locking on Linux. Also honor flock-based tools.
                fcntl.lockf(lock, fcntl.LOCK_SH | fcntl.LOCK_NB)
                fcntl.flock(lock, fcntl.LOCK_SH | fcntl.LOCK_NB)
            except OSError as error:
                raise ValueError("world is active or session.lock cannot be locked") from error
            # Closing a second descriptor for this inode would release the process's POSIX lock.
            lock_bytes = lock.read(32)
            require(0 < len(lock_bytes) < 32, "invalid session.lock")

            def read(name):
                if name == LOCK:
                    return BytesIO(lock_bytes)
                stream = open_at(root, name)
                if fingerprint(os.fstat(stream.fileno())) != initial[name]:
                    stream.close()
                    raise ValueError(f"file changed: {name}")
                return stream

            def unchanged():
                require(os.path.samestat(path.stat(follow_symlinks=False), os.fstat(root)) and
                        inventory(root) == initial, "world changed during check")

            unchanged()
            sizes = {k: -1 if stat.S_ISDIR(v[-1]) else v[2] for k, v in initial.items()}
            yield sizes, read, unchanged
    finally:
        os.close(root)


def unpack(data, mode=47):
    stream = zlib.decompressobj(mode)
    raw = stream.decompress(data, MAX_NBT + 1)
    require(len(raw) <= MAX_NBT and stream.eof and not stream.unused_data, "incomplete or oversized NBT")
    return raw


def nbt(data):
    """Bounded Java NBT reader. Skip list contents and large arrays; never print arbitrary tag values."""
    source = BytesIO(data)

    def take(n):
        require(0 <= n <= MAX_NBT, "invalid NBT length")
        raw = source.read(n)
        require(len(raw) == n, "truncated NBT")
        return raw

    def integer(n):
        return int.from_bytes(take(n), "big", signed=True)

    def string():
        return take(int.from_bytes(take(2), "big")).decode("utf-8", "replace")

    def payload(kind, depth):
        require(depth < 64, "NBT nesting too deep")
        if 1 <= kind <= 4:
            return integer(1 << (kind-1))
        if kind in (5, 6):
            take(4 if kind == 5 else 8)
        elif kind == 8:
            return string()
        elif kind in (7, 11, 12):
            count = integer(4)
            raw = take(count * {7: 1, 11: 4, 12: 8}[kind])
            if kind == 11 and count == 4:
                return UUID(bytes=raw)
        elif kind == 9:
            child, count = integer(1), integer(4)
            require(0 <= count <= 1_000_000, "invalid NBT list length")
            for _ in range(count):
                payload(child, depth + 1)
            return count
        elif kind == 10:
            tags = {}
            while child := integer(1):
                key = string()
                require(key not in tags, "duplicate NBT tag")
                tags[key] = payload(child, depth + 1)
            return tags
        else:
            raise ValueError(f"unknown NBT type: {kind}")

    require(integer(1) == 10, "NBT root is not a compound")
    string()
    tags = payload(10, 0)
    require(not source.read(1), "trailing NBT data")
    return tags


def position(packed):
    def signed(value, bits):
        half = 1 << (bits-1)
        return ((value+half) % (2*half)) - half
    return signed(packed >> 38, 26), signed(packed, 12), signed(packed >> 12, 26)


def check_chunk(sizes, read, prefix, x, z):
    """Require a real Anvil record at the registered anchor and each workshop footprint chunk."""
    name = f"{prefix}region/r.{x//32}.{z//32}.mca"
    size = sizes.get(name, 0)
    require(size >= 8192 and size % 4096 == 0, f"missing or truncated region: {name}")
    with read(name) as f:
        f.seek(4*((x & 31) + 32*(z & 31)))
        location = int.from_bytes(f.read(4), "big")
        sector, count = location >> 8, location & 255
        require(sector >= 2 and count and (sector+count)*4096 <= size,
                f"missing chunk ({x}, {z}) in {name}")
        f.seek(sector*4096)
        length, codec = struct.unpack(">IB", f.read(5))
        require(1 <= length <= count*4096-4, f"invalid chunk length in {name}")
        if codec & 128:
            extra = f"{prefix}region/c.{x}.{z}.mcc"
            require(0 < sizes.get(extra, 0) <= MAX_NBT, f"invalid external chunk {extra}")
            with read(extra) as ext:
                raw = ext.read(MAX_NBT)
            codec &= 127
        else:
            raw = f.read(length-1)
    require(codec in (1, 2, 3), f"unsupported chunk compression {codec}")
    tags = nbt(raw if codec == 3 else unpack(raw, 31 if codec == 1 else 15))
    require((tags.get("xPos"), tags.get("zPos")) == (x, z) and tags.get("Status") == "minecraft:full"
            and tags.get("sections", 0) > 0, f"wrong or incomplete chunk ({x}, {z}) in {name}")


def inspect(sizes, read):
    def saved(name, key="data"):
        require(0 < sizes.get(name, 0) <= MAX_NBT, f"missing or oversized {name}")
        with read(name) as f:
            tags = nbt(unpack(f.read(MAX_NBT)))
        require(isinstance(tags.get(key), dict), f"invalid registry in {name}")
        return tags[key]

    require(0 < sizes.get(LOCK, 0) < 32, "invalid session.lock")
    version = saved("level.dat", "Data").get("DataVersion")
    require(version == 3955, f"expected 1.21.1 DataVersion 3955, got {version}")
    regions = [n for n, size in sizes.items() if size and re.fullmatch(r"(.*/)?region/r\.-?\d+\.-?\d+\.mca", n)]
    require(any(n.startswith("region/") for n in regions), "missing overworld regions")
    for n in regions:
        require(sizes[n] >= 8192 and sizes[n] % 4096 == 0, f"truncated region {n}")
        with read(n) as file:
            locations = struct.unpack(">1024I", file.read(4096))
        end = 2
        for loc in sorted(value for value in locations if value):
            start, count = loc >> 8, loc & 255
            require(start >= end and count and start+count <= sizes[n]//4096,
                    f"overlapping or incomplete chunk in {n}")
            end = start+count
    result = {"dataVersion": version, "regions": len(regions),
              "workshopRegions": sum(n.startswith(SHOP) for n in regions)}
    legacy = sorted(n for n in sizes if n == LEGACY or n.endswith("/" + LEGACY))
    require(FLEX in sizes or legacy, "no recognized assembly registry")
    require(FLEX in sizes or SHOP.rstrip("/") not in sizes, "workshop without root registry")
    require(not any(n.endswith("/" + FLEX) for n in sizes), "unexpected second flex registry")
    if FLEX in sizes:
        rig = saved(FLEX)
        require(rig.get("Format") == 1 and isinstance(rig.get("Id"), UUID) and rig.get("Installed") == 1,
                "incomplete or unsupported flexible assembly")
        anchor, origin = position(rig["Anchor"]), position(rig["Origin"])
        check_chunk(sizes, read, "", anchor[0]//16, anchor[2]//16)
        x, _, z = origin
        arm = bool(rig.get("Arm"))
        chunks = [(i, j) for i in range((x-1)//16, (x+(47 if arm else 14))//16+1)
                  for j in range(z//16, (z+5)//16+1)]
        for i, j in chunks:
            check_chunk(sizes, read, SHOP, i, j)
        result["flex"] = {"id": str(rig["Id"]), "origin": origin, "anchor": anchor,
                          "arm": arm, "sleeping": bool(rig.get("Sleeping")),
                          "pose": rig["Version"], "workshopChunks": len(chunks)}
    for name in legacy:
        prefix = name[:-len(LEGACY)]
        rig = saved(name)
        require(isinstance(rig.get("Base"), UUID) and isinstance(rig.get("Arm"), UUID)
                and rig["Base"] != rig["Arm"], f"incomplete plot registry: {name}")
        x, _, z = position(rig["Anchor"])
        check_chunk(sizes, read, prefix, x//16, z//16)
        require(any(n.startswith(prefix+"sublevels/") and n.endswith(".slvlr") and size > 4096
                    for n, size in sizes.items()), f"missing Sable plot storage: {name}")
    result["blockrig"] = legacy
    result["profile"] = "mixed" if legacy and FLEX in sizes else "blockrig" if legacy else "flex"
    result["files"] = sum(size >= 0 for size in sizes.values())
    result["bytes"] = sum(size for size in sizes.values() if size >= 0)
    return result


def manifest(sizes, read, summary, archive=None):
    """Hash every byte actually read, preserving empty directories as distinct entries."""
    if archive:
        archive.mkdir("world/")
    entries = {}
    for name in sorted(sizes):
        size = sizes[name]
        if size == -1:
            if archive:
                archive.mkdir("world/" + name + "/")
            entries[name] = None
            continue
        digest = hashlib.sha256()
        total = 0
        target = archive.open("world/" + name, "w", force_zip64=True) if archive else None
        try:
            with read(name) as stream:
                while data := stream.read(CHUNK):
                    digest.update(data)
                    total += len(data)
                    if target:
                        target.write(data)
        finally:
            if target:
                target.close()
        require(total == size, f"length changed: {name}")
        entries[name] = [total, digest.hexdigest()]
    record = {"format": 1, "summary": summary, "entries": entries}
    return json.dumps(record, sort_keys=True, separators=(",", ":")).encode("utf-8")


def verify(path, against=None):
    """Verify in place, without extracting anything. Optionally compare to a stopped world."""
    path = local_path(path)
    require(path.is_file(), "not a regular archive")
    with ZipFile(path) as archive:
        seen, sizes = set(), {}
        for entry in archive.infolist():
            name = entry.filename
            require(name == entry.orig_filename and entry.compress_type == ZIP_STORED
                    and entry.compress_size == entry.file_size and not entry.flag_bits & 1,
                    f"unsupported ZIP entry: {name!r}")
            mode = stat.S_IFMT(entry.external_attr >> 16)
            require(mode in (0, stat.S_IFDIR if entry.is_dir() else stat.S_IFREG)
                    and (not entry.is_dir() or entry.file_size == 0), "invalid ZIP entry type")
            key = name.removesuffix("/").casefold()
            require(key not in seen, f"duplicate ZIP entry: {name!r}")
            seen.add(key)
            if name in ("manifest.json", "world/"):
                continue
            require(name.startswith("world/"), "non-world archive entry")
            name = name[6:].removesuffix("/")
            check_name(name, entry.is_dir())
            sizes[name] = -1 if entry.is_dir() else entry.file_size
        require("manifest.json" in archive.namelist() and "world/" in archive.namelist(), "incomplete ZIP")
        for name in sizes:
            parent = name.rpartition("/")[0]
            require(not parent or sizes.get(parent) == -1, f"missing directory: {parent}")

        def read(name):
            return archive.open("world/" + name)

        summary = inspect(sizes, read)
        actual = manifest(sizes, read, summary)
        require(archive.getinfo("manifest.json").file_size == len(actual)
                and archive.read("manifest.json") == actual, "archive manifest mismatch")
    if against is not None:
        with world(local_path(against)) as (original, read, unchanged):
            require(sizes == original and manifest(original, read, summary) == actual, "source differs from archive")
            unchanged()
    return summary


def backup(source, destination):
    source, destination = local_path(source), local_path(destination)
    require(destination.suffix.lower() == ".zip" and destination.parent.is_dir(), "choose a new .zip in an existing folder")
    require(destination != source and source not in destination.parents and not destination.exists(),
            "archive must be new and outside the source world")
    with world(source) as (sizes, read, unchanged):
        summary = inspect(sizes, read)
        # Publish only a fully re-read ZIP. link() creates the requested name atomically and never replaces it.
        fd, temp = tempfile.mkstemp(prefix=".flex-", suffix=".tmp", dir=destination.parent)
        try:
            with os.fdopen(fd, "wb") as stream:
                with ZipFile(stream, "w", compression=ZIP_STORED) as archive:
                    record = manifest(sizes, read, summary, archive)
                    archive.writestr("manifest.json", record)
                stream.flush()
                os.fsync(stream.fileno())
            verify(temp)
            unchanged()
            os.link(temp, destination, follow_symlinks=False)
        finally:
            os.unlink(temp)
    return summary


def scan(source):
    with world(local_path(source)) as (sizes, read, unchanged):
        result = inspect(sizes, read)
        unchanged()
        return result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest="action", required=True)
    commands.add_parser("scan").add_argument("world")
    save = commands.add_parser("backup")
    save.add_argument("world")
    save.add_argument("archive")
    validate = commands.add_parser("verify")
    validate.add_argument("archive")
    validate.add_argument("--against", metavar="WORLD")
    args = parser.parse_args()
    try:
        if args.action == "scan":
            summary = scan(args.world)
        elif args.action == "backup":
            summary = backup(args.world, args.archive)
        else:
            summary = verify(args.archive, args.against)
        print(json.dumps({"action": args.action, **summary}, sort_keys=True))
    except (OSError, ValueError, BadZipFile, KeyError, TypeError, struct.error, zlib.error, EOFError) as error:
        print("REFUSED", error, file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
