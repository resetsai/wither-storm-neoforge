"""Offline regression and false-positive checks for verify_flex.py."""

from io import BytesIO
import re
import unittest
from uuid import uuid4
from zipfile import ZipFile

if __package__:
    from . import verify_flex as v
else:
    import verify_flex as v


FIRST, SECOND, PAIR, GAME = map(v.read, (v.ROUTE, v.REOPEN, v.PAIR, v.GAME))


def replace(log, pattern, replacement):
    result, count = re.subn(pattern, replacement, log, count=1)
    if not count or result == log:
        raise AssertionError(f"fixture no longer matches {pattern}")
    return result


class EvidenceTests(unittest.TestCase):
    def test_recorded_runs(self):
        v.verify_route(FIRST, SECOND)
        v.verify_pair(PAIR)
        v.verify_game(GAME)

    def test_different_run_and_versions(self):
        logs = [FIRST, SECOND]
        for pattern in (r"Showcase-([\da-f-]+)", r"FLEX_INSTALL id=([\da-f-]+)"):
            old = re.search(pattern, FIRST)[1]
            new = str(uuid4())
            logs = [text.replace(old, new) for text in logs]
        for i, log in enumerate(logs):
            logs[i] = re.sub(r"\b(v|pose)=([1-9]\d*)", lambda m: f"{m[1]}={int(m[2])+91}", log)
        v.verify_route(*logs)

    def test_route_failures(self):
        for pattern, replacement in (
            (r"FLEX_BREAK .*", ""), (r"FLEX_BREAK .*", r"\g<0>\n\g<0>"),
            (r"FLEX_AUDIT step=4.*", ""), (r"damage=2", "damage=1"),
            (r"drops=1", "drops=0"), (r"remaining=3", "remaining=4"),
            (r"local=9, 1, 2", "local=9, 2, 2"), (r"wall=1", "wall=2"),
            (r"bricks=4", "bricks=3"), (r"cargo=3", "cargo=2"),
            (r"chest=3", "chest=4"), (r"diamonds=3", "diamonds=6"),
            (r"menu=true", "menu=false"), (r"player=\w+", "player=Other"),
            (r"feet=\([^)]*\)", "feet=(91, -20, 162)"), (r"angle=\S+", "angle=nan"),
            (r"v=\d+", "v=999999999"), (r"walkWest", "walkEast"),
            (r"dig on", "/gamemode creative"), (r"/flex sway 9", "/tp @s 91 100 162"),
            (r"handles=0", "handles=1"), (r"BUILD SUCCESSFUL", "BUILD FAILED"),
        ):
            with self.subTest(pattern=pattern, replacement=replacement):
                with self.assertRaises(ValueError):
                    v.verify_route(replace(FIRST, pattern, replacement), SECOND)

    def test_blocked_or_incomplete_runs(self):
        for error in ("[showcase] walk timeout at ...", "[showcase] invalid director input",
                      "[showcase] player died in test world", "FLEX_SUSPEND", "FLEX_BLOCKED",
                      "FLEX_AUDIT unavailable step=1", "BUILD FAILED"):
            with self.subTest(error=error), self.assertRaises(ValueError):
                v.verify_route(FIRST + "\n" + error, SECOND)
        with self.assertRaises(ValueError):
            v.verify_route("BUILD SUCCESSFUL\n", SECOND)
        with self.assertRaises(ValueError):
            v.verify_route(FIRST, re.sub(r"angle=\S+", "angle=0", SECOND))
        with self.assertRaises(ValueError):
            v.verify_route(FIRST, re.sub(r"feet=\([^)]*\)", "feet=(91.4, 100, 162.3)", SECOND))

    def test_reopening(self):
        for pattern, replacement in (
            (r"Showcase-\S+", "Showcase-" + str(uuid4())), (r"id=\S+", "id=" + str(uuid4())),
            (r"pose=\d+", "pose=1"), (r"waited=\d+", "waited=101"), (r"target=\([^)]*\)", "target=null"),
            (r"diamonds=3", "diamonds=0"), (r"wall=2", "wall=0"), (r"FLEX_RELEASE .*", ""),
            (r"FLEX_WAKE", "FLEX_INSTALL\nFLEX_WAKE"), (r"FLEX_WAKE", "[showcase] 1 /give @s diamond 3\nFLEX_WAKE"),
            (r"FLEX_WAKE", "[showcase] 1 /flex build 80 99 160\nFLEX_WAKE"),
        ):
            with self.subTest(pattern=pattern, replacement=replacement), self.assertRaises(ValueError):
                v.verify_route(FIRST, replace(SECOND, pattern, replacement))

    def test_pair_failures(self):
        for pattern, replacement in (
            (r"valid=true", "valid=false"), (r"guest=false", "guest=true"),
            (r"storage=0", "storage=3"), (r"peer leave", "peer connect"),
            (r"FLEX_GUEST action=take .*", ""), (r"shot_after menu=ChestMenu", "shot_after menu=InventoryMenu"),
            (r"shot_rejoin menu=ChestMenu diamonds=3", "shot_rejoin menu=ChestMenu diamonds=0"),
            (r"shot_far menu=InventoryMenu", "shot_far menu=ChestMenu"),
            (r"shot_other menu=InventoryMenu", "shot_other menu=ChestMenu"),
            (r"FLEX_GUEST action=shot_bent .*", "FLEX_GUEST action=shot_bent menu=ChestMenu diamonds=0 at=(0,0,0)"),
        ):
            with self.subTest(pattern=pattern), self.assertRaises(ValueError):
                v.verify_pair(replace(PAIR, pattern, replacement))

    def test_game_injected_chunk_refusal(self):
        trace = ("FLEX_GROWTH_CHUNK failed dim=minecraft:the_end\n"
                 "java.lang.IllegalStateException: 区块坐标或状态不符\n")
        for method in ("GrowthRules.require", "GrowthChunk.verify", "GrowthChunk.confirm",
                       "GrowthChunk.confirm", "GrowthLedger.repair", "GrowthLedger.healFromStock",
                       "TissueRepairReceiptTests$2.lambda$step$1"):
            trace += "\tat io.github.resetsai.witherstorm.flex." + method + "(Example.java:1)\n"
        proof = "FLEX_REPAIR_RECEIPT fault=CHUNK retry=1 stock=0 disk=verified\n"
        v.verify_game(trace + proof + GAME)
        for wrong in (trace, trace * 2 + proof, proof + trace,
                      trace.replace("TissueRepairReceiptTests", "Other") + proof,
                      trace.replace("区块坐标或状态不符", "IO") + proof,
                      trace + proof + "FLEX_OTHER failed\n"):
            with self.assertRaises(ValueError):
                v.verify_game(wrong + GAME)
        with self.assertRaises(ValueError):
            list(v.records(trace + proof + GAME))

    def test_gametest_failures(self):
        for pattern, replacement in (
            (r"All \d+ required", "All 1 required"), (r"target=false", "target=true"),
            (r"crash=HELD", "crash=DONE"), (r"range=blocked", "range=allowed"),
            (r"ninth=refused", "ninth=accepted"), (r"ARMATURE .*", ""),
            (r"BUILD SUCCESSFUL", "1 required test failed\nBUILD SUCCESSFUL"),
        ):
            with self.subTest(pattern=pattern), self.assertRaises(ValueError):
                v.verify_game(replace(GAME, pattern, replacement))


# Minimal in-memory class headers for the constant pool and class-name checks.
def header(stem):
    name = stem.encode()
    return (bytes.fromhex("cafebabe 0000 0041 0003 01") + len(name).to_bytes(2, "big") +
            name + bytes.fromhex("07 0001 0021 0002"))


def pack(entries):
    data = BytesIO()
    with ZipFile(data, "w") as archive:
        for path, content in entries.items():
            archive.writestr(path, content)
    return data


class JarTests(unittest.TestCase):
    def setUp(self):
        classes, self.entries = v.sources()
        self.entries.update({name + ".class": header(name) for name in classes})
        self.entries[v.MANIFEST] = "Manifest-Version: 1.0"
        self.entries[v.META] = """
modLoader="javafml"
loaderVersion="[1,)"
license="All Rights Reserved"
[[mods]]
modId="witherstorm"
version="0.4.0-alpha.1"
description="Use /flex build"
[[mixins]]
config="witherstorm.flex.mixins.json"
"""
        for mod, version in (("minecraft", "[1.21.1]"), ("sable", "[2.0.7]"), ("neoforge", "[21.1.269,)")):
            self.entries[v.META] += f"""
[[dependencies.witherstorm]]
modId="{mod}"
type="required"
ordering="{'AFTER' if mod == 'sable' else 'NONE'}"
versionRange="{version}"
side="BOTH"
"""

    def test_production_shape(self):
        v.verify_jar(pack(self.entries))

    def test_forbidden_entries(self):
        base = "io/github/resetsai/witherstorm/"
        for name in (base + "flex/RouteHarness", base + "flex/PerfHarness$Traffic",
                     base + "showcase/ShowcaseDirector", base + "flex/GrowthTests", base + "lab/MotionTests",
                     "dev/ryanhcode/sable/Example"):
            with self.subTest(name=name), self.assertRaises(ValueError):
                v.verify_jar(pack(self.entries | {name + ".class": header(name)}))
        for path in ("META-INF/jarjar/sable.jar", "data/witherstorm/structure/test.nbt", "director.txt"):
            with self.subTest(path=path), self.assertRaises(ValueError):
                v.verify_jar(pack(self.entries | {path: "extra"}))

    def test_missing_or_replaced(self):
        rig = "io/github/resetsai/witherstorm/flex/FlexRig.class"
        for name in (v.META, v.MIXIN, rig, "data/witherstorm/dimension/workshop.json"):
            with self.subTest(name=name), self.assertRaises(ValueError):
                v.verify_jar(pack({k: value for k, value in self.entries.items() if k != name}))
        for name, value in ((v.MIXIN, "{}"), (rig, b""), (rig, header("dev/other/Bad"))):
            with self.subTest(name=name), self.assertRaises(ValueError):
                v.verify_jar(pack(self.entries | {name: value}))

    def test_metadata(self):
        for value in ("0.4.0-alpha.1", "1.21.1", "21.1.269", "2.0.7", "required", "AFTER", "BOTH",
                      "sable", "/flex build", v.MIXIN):
            with self.subTest(value=value), self.assertRaises(ValueError):
                v.verify_jar(pack(self.entries | {v.META: self.entries[v.META].replace(value, "wrong")}))


if __name__ == "__main__":
    unittest.main()
