#!/usr/bin/env python3
"""Read-only checks for the flex survival route, paired run, GameTests and plain jar."""

import argparse
import math
from pathlib import Path
import re
import sys
import tomllib
from uuid import UUID
from zipfile import BadZipFile, ZipFile


ROOT = Path(__file__).resolve().parents[1]
DOCS = ROOT / "docs"
ROUTE = DOCS / "flex-route-results.txt"
REOPEN = DOCS / "flex-route-reopen-results.txt"
PAIR = DOCS / "flex-pair-results.txt"
GAME = DOCS / "flex-growth-results.txt"


def require(condition, message):
    if not condition:
        raise ValueError(message)


def sequence(actual, expected, label):
    for i, (left, right) in enumerate(zip(actual, expected), 1):
        require(left == right, f"{label} #{i}: expected {right}, got {left}")
    require(len(actual) == len(expected), f"{label}: expected {len(expected)}, got {len(actual)}")


FAILURE = re.compile(
    r"BUILD FAILED|FAILURE: Build failed|/FATAL\]|Crash Report|"
    r"\[showcase\].*(?:timeout|timed out|invalid|died|did not join|fail|error)|"
    r"\bFLEX_\w*(?:FAIL|TIMEOUT|SUSPEND|ABORT|ERROR)\w*|\bFLEX_\w+ .*\b(?:timeout|timed out)\b|"
    r"\bFLEX_\w+ (?:unavailable|invalid|failed)|"
    r"\d+ required tests? failed|GameTestAssertException|GameTestTimeoutException",
    re.I,
)


def records(text):
    """Strip logging prefixes, keeping chronological order within a process."""
    text = re.sub(r"\x1b\[[0-9;]*m", "", text)
    failure = FAILURE.search(text)
    if failure:
        raise ValueError(f"failure in log: {failure.group()}")
    require(len(re.findall(r"^BUILD SUCCESSFUL\b", text, re.M)) == 1,
            "expected one completed Gradle run")
    for line in text.splitlines():
        match = re.search(r"\[showcase\] |\bFLEX_[A-Z_]+\b|^BUILD SUCCESSFUL\b|"
                          r"\bAll \d+ required tests passed\b|\bARMATURE cells=", line)
        if match:
            yield line[match.start():].strip()


def fields(line):
    items = re.findall(r"\b(\w+)=(\([^)]*\)|-?\d+,\s*-?\d+,\s*-?\d+|\S+)", line)
    require(len(items) == len(dict(items)), f"duplicate field in {line}")
    return dict(items)


def check(row, **expected):
    for key, value in expected.items():
        require(row.get(key) == str(value), f"expected {key}={value}, got {row.get(key)} in {row}")


def number(row, key):
    value = row.get(key, "")
    require(value.isdecimal(), f"expected integer {key} in {row}")
    return int(value)


def point(value):
    require(re.fullmatch(r"\([^()]+\)", value), f"invalid position {value}")
    xyz = tuple(map(float, value[1:-1].split(",")))
    require(len(xyz) == 3 and all(map(math.isfinite, xyz)), f"invalid position {value}")
    return xyz


def on_deck(value, inside=False):
    x, y, z = point(value)
    require(abs(y - 100) <= .25 and abs(z - 162.5) <= 1.6 and
            (87 <= x <= 88.8 if inside else 90.5 <= x <= 92),
            f"off {'inner' if inside else 'outer'} deck: {value}")
    return z


def follows(samples):
    low, high = min(samples), max(samples)
    require(low[0] < -1 and high[0] > 1 and low[1] - high[1] > .5,
            f"no alternating sway and corresponding lateral motion: {samples}")


NEW_EVENTS = """
    creating ready build INSTALL WAKE wall feet survival sway load
    AUDIT on BREAK off AUDIT on BREAK off AUDIT walkWest AUDIT
    use OPEN AUDIT take AUDIT walkEast use PLACE AUDIT use PLACE AUDIT RELEASE end
""".split()
LOAD_EVENTS = """
    reopening LANDING_WAIT WAKE LANDING_END ready AUDIT AUDIT AUDIT RELEASE end
""".split()
SETUP = {
    "/flex build 80 99 160": "build",
    "/execute in witherstorm:workshop run fill 21 111 2 21 113 3 deepslate_bricks": "wall",
    "/gamemode survival": "survival",
    "/flex sway 9": "sway",
    "/execute in witherstorm:workshop run item replace block 15 111 4 container.0 with diamond 3": "load",
}
ROUTE_MARKERS = set(NEW_EVENTS + LOAD_EVENTS) | {"BLOCKED", "DISCONNECT", "RESTORE", "REWEIGH"}


def route_events(text, reopen):
    playing = reopen
    last_command = 0
    for line in records(text):
        if line.startswith("BUILD SUCCESSFUL"):
            yield "end", {}
        elif line.startswith("FLEX_"):
            name = line.split()[0][5:]
            if name in ROUTE_MARKERS:
                yield name, fields(line)
        elif line.startswith("[showcase] ready at "):
            yield "ready", {"point": line.split("ready at ")[1]}
        elif line.startswith(("[showcase] creating", "[showcase] reopening", "[showcase] /")):
            match = re.fullmatch(r"\[showcase\] (creating|reopening) Showcase-(\S+)", line)
            require(match, f"unexpected setup: {line}")
            yield match[1], {"world": UUID(match[2])}
        elif match := re.match(r"\[showcase\] (\d+) (.+)", line):
            require(int(match[1]) > last_command, f"out of order: {line}")
            last_command = int(match[1])
            command = match[2]
            op = command.split()[0]
            if command in SETUP:
                playing |= SETUP[command] == "survival"
                yield SETUP[command], {}
            elif op in ("feet", "walkEast", "walkWest", "take", "use"):
                yield op, {}
            elif op == "dig":
                require(command in ("dig on", "dig off"), f"unexpected input: {line}")
                yield command[4:], {}
            elif op in ("hud", "fov", "shot", "audit", "wait", "track", "trace", "quit"):
                continue
            elif not reopen and op in ("close", "select"):
                continue
            elif not playing and op in ("origin", "cam", "/time", "/gamerule", "/item"):
                continue
            else:
                raise ValueError(f"unexpected route input: {line}")


def release(row, rig, version):
    check(row, id=rig, ticketsRemoved=2, handles=0)
    require(number(row, "pose") >= version, "pose regressed on release")
    return int(row["pose"])


def verify_route(first, second):
    rig = player = world = None
    version = 0
    for reopen, text in enumerate((first, second)):
        events = list(route_events(text, reopen))
        # A mass change can reweigh an existing rig without installing another one.
        sequence([name for name, _ in events if name != "REWEIGH"], LOAD_EVENTS if reopen else NEW_EVENTS,
                 "reopen" if reopen else "survival")
        samples = []
        step = 0
        previous_chest = 0
        grounded = False
        for name, row in events:
            if name == "creating":
                world = row["world"]
            elif name == "reopening":
                require(row["world"] == world, "different save")
            elif name == "INSTALL":
                rig = str(UUID(row.get("id", "")))
                check(row, dim="witherstorm:workshop", origin="12, 110, 0")
            elif name == "LANDING_WAIT":
                check(row, local="11, 0, 2")
                on_deck(row.get("feet", ""))
            elif name == "WAKE":
                check(row, origin="12, 110, 0", pose=version, tickets=2)
            elif name == "LANDING_END":
                require(number(row, "waited") <= 100, "landing timeout")
                on_deck(row.get("target", ""))
            elif name == "ready" and reopen:
                on_deck(row["point"])
            elif name == "RELEASE":
                version = release(row, rig, version)

            if name in ("INSTALL", "WAKE", "LANDING_WAIT", "LANDING_END", "AUDIT", "REWEIGH"):
                check(row, id=rig)
            if name not in ("BREAK", "PLACE", "OPEN", "AUDIT"):
                continue
            require(number(row, "v") > version, f"stale pose: {row}")
            version = int(row["v"])
            if name == "BREAK":
                check(row, local=f"9, {3-step}, 2", material="Block{minecraft:deepslate_bricks}",
                      drops=1, damage=step)
            elif name == "PLACE":
                check(row, local=f"9, {step-5}, 2", item="Block{minecraft:deepslate_bricks}",
                      remaining=9-step)
            elif name == "OPEN":
                check(row, local="8, 1, 4")
                require(re.fullmatch(r"OptionalInt\[[1-9]\d*]", row.get("menu", "")), "menu did not open")
            else:
                step += 1
                if player is None:
                    player = row.get("player")
                    require(player, "missing player")
                wall = 2 if reopen else (2, 1, 0, 0, 0, 0, 1, 2)[step-1]
                cargo = 3 if not reopen and step <= 5 else 0
                check(row, step=step, player=player, wall=wall, bricks=4-wall, cargo=cargo,
                      diamonds=3-cargo, menu=str(not reopen and step in (5, 6)).lower())
                chest = number(row, "chest")
                require(chest <= cargo and (not cargo or chest >= previous_chest) and
                        (step != 5 or chest == 3), "invalid chest supply")
                previous_chest = chest
                require(row.get("ground") in ("true", "false"), "missing ground state")
                grounded |= row["ground"] == "true"
                angle = float(row.get("angle", "nan"))
                require(abs(angle) <= 10, f"unexpected bend: {angle}")
                z = on_deck(row.get("feet", ""), not reopen and 4 <= step <= 6)
                if step <= 3:
                    samples.append((angle, z))
        require(grounded, "no ground contact")
        follows(samples)
    return f"survival + reopen: {world}, rig {rig}, player {player}, 8 + 3 audits"


# Each row starts a host sample. C = live chest, I = inventory, - = peer absent.
PAIR_STAGES = [
    ("peer start", "II"), ("/tp FlexGuest 88.5", "II"), ("peer use", "CC"),
    ("/flex bend -9", "CC"), ("peer take", "CC"), ("peer close", "II"),
    ("peer leave", "I-"), ("peer connect", "II"), ("/tp FlexGuest 88.5|peer use", "CC"),
    ("setblock 20 111 4 air|setblock 20 111 4 chest", "II"), ("peer use", "CC"),
    ("/tp FlexGuest 98.5", "CI"), ("/tp FlexGuest 88.5|peer use", "CC"),
    ("minecraft:the_end run tp FlexGuest", "CI"),
    ("minecraft:overworld run tp FlexGuest|peer use", "CC"), ("/flex sleep", "II"),
]
GUEST_STAGES = [
    ("shot_start", "I"), ("use", "I"), ("shot_both", "C"), ("shot_bent", "C"),
    ("take", "C"), ("shot_after", "C"), ("close", "C"), ("leave", "I"),
    ("use", "I"), ("shot_rejoin", "C"), ("shot_closed", "I"), ("use", "I"),
    ("shot_far", "I"), ("use", "I"), ("shot_other", "I"), ("use", "I"),
]


def verify_pair(host, guest=None):
    if guest is None:
        host, end, guest = host.partition("BUILD SUCCESSFUL")
        host += end
    triggers = {word for stage, _ in PAIR_STAGES for word in stage.split("|")}
    events, expected = [], []
    for i, (stage, menus) in enumerate(PAIR_STAGES):
        expected.extend(stage.split("|"))
        if i == 0:
            expected.append("ready")
        if i == len(PAIR_STAGES) - 1:
            expected.append("release")
        expected.extend(["storage", "host"])
        if menus[1] != "-":
            expected.append("guest")
    expected.append("end")
    frame = -1
    rig = None
    positions = {}
    for line in records(host):
        if line.startswith("[showcase]"):
            events.extend(word for word in triggers if word in line)
        elif line.startswith("FLEX_INSTALL "):
            require(not rig and not events, "pair reinstallation")
            rig = str(UUID(fields(line).get("id", "")))
        elif line.startswith("FLEX_WAKE "):
            new_id = str(UUID(fields(line).get("id", "")))
            require((not rig or rig == new_id) and not events, "wrong or late wake")
            rig = new_id
            events.append("wake")
        elif line.startswith("FLEX_PAIR_READY "):
            require(line == "FLEX_PAIR_READY loopback-only", "missing loopback marker")
            events.append("ready")
        elif line.startswith("FLEX_RELEASE "):
            require(rig, "missing pair wake")
            release(fields(line), rig, 1)
            events.append("release")
        elif line.startswith("FLEX_PAIR "):
            row = fields(line)
            if "storage" in row:
                events.append("storage")
                frame += 1
                check(row, storage=3 if frame < 4 else 0)
                continue
            require(0 <= frame < len(PAIR_STAGES), "unexpected pair frame")
            peer = row.get("guest") == "true"
            events.append("guest" if peer else "host")
            menu = PAIR_STAGES[frame][1][int(peer)]
            check(row, guest=str(peer).lower(), valid="true", diamonds=3 if peer and frame >= 4 else 0,
                  menu="io.github.resetsai.witherstorm.flex.FlexMenus$1" if menu == "C"
                  else "net.minecraft.world.inventory.InventoryMenu")
            positions[frame, peer] = point(row.get("at", ""))
        elif line.startswith("BUILD SUCCESSFUL"):
            events.append("end")
    sequence(events, ["wake", *expected], "pair host")
    for peer in (False, True):
        require(positions[3, peer][2] - positions[2, peer][2] > .25, "missing paired bend motion")
    actions = []
    for line in records(guest):
        if line.startswith("FLEX_GUEST action="):
            row = fields(line)
            i = len(actions)
            require(i < len(GUEST_STAGES), "extra guest action")
            action, menu = GUEST_STAGES[i]
            check(row, action=action, diamonds=0 if i < 5 else 3,
                  menu="ChestMenu" if menu == "C" else "InventoryMenu")
            if action.startswith("shot_"):
                frame = {0: 1, 2: 2, 3: 3, 5: 4, 9: 8, 10: 9, 12: 11, 14: 13}[i]
                require(math.dist(point(row.get("at", "")), positions[frame, True]) < .2,
                        f"guest position disagrees with host at {action}")
            actions.append(action)
        elif line.startswith("BUILD SUCCESSFUL"):
            require(len(actions) == len(GUEST_STAGES), "missing guest actions")
    return "pair: host + guest, bend, transfer, reconnect, replace, distance, dimension, sleep"


def game_receipts(text):
    """Recognize only the one deliberate bad-palette receipt in the dedicated GameTest log."""
    marker = "FLEX_GROWTH_CHUNK failed"
    if marker not in text:
        return text
    require(text.count(marker) == 1, "unexpected chunk receipt failures")
    _, tail = text.split(marker)
    trace = tail.splitlines()
    require(len(trace) > 8 and trace[1] == "java.lang.IllegalStateException: 区块坐标或状态不符",
            "unexpected chunk failure")
    frames = ("GrowthRules.require", "GrowthChunk.verify", "GrowthChunk.confirm",
              "GrowthChunk.confirm", "GrowthLedger.repair", "GrowthLedger.healFromStock")
    for frame, method in zip(trace[2:8], frames):
        require(frame.lstrip().startswith("at ") and ".flex." + method + "(" in frame, "unexpected chunk caller")
    require(re.search(r"\.flex\.TissueRepairReceiptTests\$\d+\.lambda\$step\$", trace[8]),
            "chunk failure outside the injection fixture")
    proof = "FLEX_REPAIR_RECEIPT fault=CHUNK retry=1 stock=0 disk=verified"
    require(tail.count(proof) == 1 and tail.index(proof) < tail.find(" required tests passed"),
            "missing verified chunk rollback and retry")
    # Keep every other marker, stack frame and the original log on disk untouched.
    return text.replace(marker, "FLEX_GROWTH_CHUNK refused-by-fixture", 1)


def verify_game(text):
    lines = list(records(game_receipts(text)))
    markers = [line.split()[0] for line in lines]
    sequence([m for m in markers if m in ("All", "BUILD")], ["All", "BUILD"], "GameTest exit")
    summary = lines[markers.index("All")]
    count = int(summary.split()[1])
    require(count >= 28, "fewer required GameTests than the M3 baseline")
    recoveries = []
    for line in lines[:markers.index("All")]:
        marker = line.split()[0]
        if marker not in ("FLEX_GROWTH_RECOVER", "FLEX_GROWTH_GUARD", "FLEX_GROWTH_ARM", "ARMATURE"):
            continue
        row = fields(line)
        if marker == "FLEX_GROWTH_RECOVER":
            prepared = row.get("crash") == "PREPARED"
            check(row, source=str(prepared).lower(), target=str(not prepared).lower())
            require((" CANCELED " if prepared else " DONE ") in line, "incomplete recovery")
            recoveries.append(row.get("crash", ""))
        elif marker == "FLEX_GROWTH_GUARD":
            check(row, container=3, op="blocked", range="blocked", occupied="blocked", veto="blocked",
                  unloaded="blocked", support="blocked", terrain="blocked", protected="preserved")
        elif marker == "FLEX_GROWTH_ARM":
            check(row, slots=8, projected=8, ninth="refused")
        elif marker == "ARMATURE":
            check(row, connected="true", conflict="refused")
    for marker in ("FLEX_GROWTH_GUARD", "FLEX_GROWTH_ARM", "ARMATURE"):
        require(markers[:markers.index("All")].count(marker) == 1, f"expected one {marker}")
    sequence(sorted(recoveries), ["DONE", "HELD", "INSTALLING", "PREPARED"], "recovery cases")
    return f"GameTest: {count} required passed, growth guard + four recovery cases + arm"


META = "META-INF/neoforge.mods.toml"
MANIFEST = "META-INF/MANIFEST.MF"
MIXIN = "witherstorm.flex.mixins.json"


def sources():
    classes, resources = set(), {}
    for profile in ("main", "flex"):
        base = ROOT / "src" / profile
        for path in (base / "java").rglob("*.java"):
            classes.add(path.relative_to(base / "java").with_suffix("").as_posix())
        for path in (base / "resources").rglob("*"):
            if path.is_file():
                resources[path.relative_to(base / "resources").as_posix()] = path.read_bytes()
    # The playable profile carries the exact artist-supplied SVOL revision, never its previews or tools.
    for name in ("volume.json", "blocks.svol.gz"):
        resources["data/witherstorm/volumes/storm-v1/" + name] = (ROOT / "models/storm-v1/data" / name).read_bytes()
    return classes, resources


def check_metadata(metadata):
    props = dict(re.findall(r"^(\w+)=(.+)$", (ROOT / "gradle.properties").read_text("utf-8"), re.M))
    build = (ROOT / "build.gradle").read_text("utf-8")
    version = re.search(r"^version\s*=.*\bflex\s*\?\s*'([^']+)'", build, re.M)
    sable = (ROOT / "gradle/sable-lab.gradle").read_text("utf-8")
    pin = re.search(r"sableRelease 'modrinth.sable:sable-neoforge-([^:]+):([^']+)'", sable)
    require(version and pin and pin[1] == props["minecraft_version"], "review build profile/version pins")
    check(metadata, modLoader="javafml", loaderVersion=props["loader_version_range"], license=props["mod_license"])
    require(len(metadata.get("mods", [])) == 1, "expected one mod")
    mod = metadata["mods"][0]
    check(mod, modId=props["mod_id"], version=version[1])
    require("/flex build" in mod.get("description", ""), "wrong profile description")
    require(metadata.get("mixins") == [{"config": MIXIN}], "wrong mixin declaration")
    expected = {"neoforge": f"[{props['neo_version']},)", "minecraft": props["minecraft_version_range"],
                "sable": f"[{pin[2]}]"}
    deps = metadata.get("dependencies", {})
    require(set(deps) == {props["mod_id"]}, "missing or extra dependency group")
    for dep in deps[props["mod_id"]]:
        name = dep.get("modId")
        require(name in expected, f"unexpected or duplicate dependency {name}")
        check(dep, versionRange=expected.pop(name), type="required", side="BOTH",
              ordering="AFTER" if name == "sable" else "NONE")
    require(not expected, f"missing dependencies: {expected}")
    return version[1]


def class_names(data, stem):
    """Read JVM constant-pool class entries, including the class's own binary name."""
    require(data.startswith(b"\xca\xfe\xba\xbe\x00\x00\x00\x41"), f"not Java 21: {stem}")
    offsets = {3: 4, 4: 4, 5: 8, 6: 8, 7: 2, 8: 2, 9: 4, 10: 4, 11: 4, 12: 4,
               15: 3, 16: 2, 17: 4, 18: 4, 19: 2, 20: 2}

    def u2(pos):
        require(pos + 2 <= len(data), f"truncated class: {stem}")
        return int.from_bytes(data[pos:pos+2], "big")

    names, refs = {}, {}
    pos, index, size = 10, 1, u2(8)
    while index < size:
        require(pos < len(data), f"truncated constant pool: {stem}")
        tag = data[pos]
        pos += 1
        if tag == 1:
            length = u2(pos)
            pos += 2
            names[index] = data[pos:pos+length].decode("utf-8", "replace")
            pos += length
        else:
            require(tag in offsets, f"invalid constant pool: {stem}")
            if tag == 7:
                refs[index] = u2(pos)
            pos += offsets[tag]
        index += 2 if tag in (5, 6) else 1
    require(names.get(refs.get(u2(pos+2))) == stem, f"wrong class at {stem}")
    return {names[index] for index in refs.values()}


def verify_jar(path):
    classes, resources = sources()
    with ZipFile(path) as jar:
        files = [entry.filename for entry in jar.infolist() if not entry.is_dir()]
        require(len(files) == len(set(files)), "duplicate jar entry")
        missing = {name + ".class" for name in classes} | set(resources) | {META, MANIFEST}
        missing.difference_update(files)
        require(not missing, f"missing {len(missing)} jar files, including {sorted(missing)[:4]}")
        internal = set()
        for name in files:
            data = jar.read(name)
            if name.endswith(".class"):
                stem = name[:-6]
                owner = stem.partition("$")[0]
                require(owner in classes and "/" not in stem[len(owner):], f"unexpected bytecode: {name}")
                internal.update(ref + ".class" for ref in class_names(data, stem)
                                if ref.startswith("io/github/resetsai/witherstorm/"))
            elif name == MANIFEST:
                require(data.startswith(b"Manifest-Version: "), "invalid jar manifest")
            elif name != META:
                require(name in resources, f"unapproved resource: {name}")
                require(data == resources[name], f"resource differs from source: {name}")
        require(not internal.difference(files), f"unresolved local classes: {sorted(internal.difference(files))}")
        version = check_metadata(tomllib.loads(jar.read(META).decode()))
    return f"plain flex jar: {version}, {len(classes)} production classes plus nested classes"


def read(path):
    return path.read_text(encoding="utf-8")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--route", nargs=2, type=Path, default=(ROUTE, REOPEN), metavar=("NEW", "REOPEN"))
    parser.add_argument("--pair", nargs="*", type=Path, metavar="LOG",
                        help="also check paired evidence (default docs, combined file or HOST GUEST)")
    parser.add_argument("--gametest", nargs="?", type=Path, const=GAME, metavar="LOG")
    parser.add_argument("--jar", type=Path, help="ordinary -Pflex jar built from this checkout")
    args = parser.parse_args()
    if args.pair and len(args.pair) > 2:
        parser.error("--pair accepts at most HOST GUEST")
    try:
        print("PASS", verify_route(*map(read, args.route)))
        if args.pair is not None:
            print("PASS", verify_pair(*map(read, args.pair or [PAIR])))
        if args.gametest:
            print("PASS", verify_game(read(args.gametest)))
        if args.jar:
            print("PASS", verify_jar(args.jar))
    except (OSError, ValueError, BadZipFile, KeyError, TypeError, AttributeError) as error:
        print("FAIL", error, file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
