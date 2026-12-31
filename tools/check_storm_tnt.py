#!/usr/bin/env python3
"""Read one complete PerfTntProbe run; never assume a fixed random blast radius."""
from collections import defaultdict
from pathlib import Path
import math
import re
import sys


def expect(ok, context):
    if not ok:
        raise ValueError(f"TNT evidence mismatch: {context}")


def counts(s):
    if not s:
        return {}
    return {k: int(v) for k, v in (pair.split("=") for pair in s.split(", "))}


def check(lines):
    order = "bind0 bind6 lamp0 empty0 jaw6 jaw3 jaw0 eye0 rock0".split()
    trials = defaultdict(list)
    charges = set()
    markers, stages = [], []
    for line in lines:
        if "TNT_DENIED Cold test empty0 " in line and not charges and not markers:
            continue  # cold preflight only; the warmed empty control below must still pass
        if "TNT_DENIED " in line:
            raise ValueError(line)
        if "TNT_PRIMED " in line:
            m = re.search(r"TNT_PRIMED (\w+) at=([-0-9, ]+) dim=(\S+) seed=1 fuse=80 drops=true decay=false", line)
            expect(m, line)
            label, charge, dim = m.groups()
            expect(dim == ("minecraft:overworld" if label in order[:4] else "witherstorm:body_v1"), line)
            key = label, tuple(map(int, charge.split(",")))
            expect(key not in charges, line)
            charges.add(key)
        if "TNT_RESULT " in line:
            m = re.search(
                r"TNT_RESULT (\w+) original=([-0-9, ]+) at=([-0-9, ]+) blast=\([^)]+\)"
                r" distance=([^ ]+) candidates=(\d+) removed=\{([^}]*)\} other=0 drops=\{([^}]*)\}"
                r" sourceDelta=(direct|0) targetNow=Block\{minecraft:(\w+)\} ledgerSame=true"
                r" tntAge=80 localNow=Block\{minecraft:(\w+)\}", line)
            expect(m, line)
            label, orig, here, distance, candidates, lost, loot, delta, now, local = m.groups()
            orig = tuple(map(int, orig.split(",")))
            here = tuple(map(int, here.split(",")))
            x, y, z = here
            charge = label, (x, y, z + 1 + int(label[-1]))
            expect(charge in charges, line)
            charges.remove(charge)
            projected = label in order[:4]
            target = tuple(a + b for a, b in zip(orig, (80, 720, 160))) if projected else orig
            expect(delta == ("0" if projected else "direct") and here == target, line)
            expect(int(candidates) > 0 and math.isclose(float(distance), int(label[-1]) + .5, abs_tol=.4), line)
            lost, loot = counts(lost), counts(loot)
            granite = lost.pop("granite", 0)
            expect(granite > 0 and loot.pop("granite", 0) == granite, line)
            expect(now == ("sea_lantern" if projected or label == "jaw6"
                           else "obsidian" if label == "rock0" else "air"), line)
            expect(local == ("air" if projected else now), line)
            if label in ("lamp0", "jaw3", "jaw0") or label == "jaw6" and lost:
                n = lost.get("sea_lantern", 0)
                expect(n > 0 and n == sum(lost.values()), line)
                expect(label != "lamp0" or n == 1, line)
                expect(2*n <= loot.get("prismarine_crystals", 0) <= 3*n, line)
            elif label == "eye0":
                expect(any("glass" in block for block in lost) and not any("glass" in drop for drop in loot), line)
            else:
                expect(not lost and not loot, line)
            trials[label].append((orig, float(distance), sum(lost.values()), granite, sum(loot.values())))
        if "TNT_COMPLETE " in line:
            markers.append(line.split("TNT_COMPLETE ")[1].strip())
        if " op=status " in line and "STORM_STAGE " in line:
            stages.append(line)
    expect(not charges and markers == order and list(trials) == order, markers)
    expect(len(stages) >= 4 and all("BIND · IDLE · 1/1 · 原点 80, 720, 160" in s and "实收 0 格" in s for s in stages), stages)
    print("trial    distance   blocks    pad     drops")
    for label in order:
        records = trials[label]
        expect(len(records) == len({r[0] for r in records}) == 3, label)
        print(f"{label:6} ", *(f"{min(v):.2f}..{max(v):.2f}" if isinstance(v[0], float)
                       else f"{min(v):3}..{max(v):3}" for v in list(zip(*records))[1:]))
    for tag in ["JAW_GONE", "EYE_GONE", "SHELL_PRESENT", "TNT_COLD coldjaw released=true",
                "TNT_COLD coldrock released=true", "All dimensions are saved"]:
        expect(any(line.strip().endswith(tag) and " run say " not in line for line in lines), tag)
    print("PASS 27 TNT detonations, three cold-chunk checks")


if __name__ == "__main__":
    path = Path(sys.argv[1]) if len(sys.argv) > 1 else Path(__file__).resolve().parents[1] / "docs/archive/logs/flex-explosion-results.txt"
    check(path.read_text(encoding="utf-8").splitlines())
