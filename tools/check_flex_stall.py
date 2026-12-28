#!/usr/bin/env python3
"""Check an actual paused renderer and the preceding failure with no speed or clipping exceptions."""
import argparse
import math
from pathlib import Path
import re


def require(condition, reason):
    if not condition:
        raise ValueError(reason)


def verify(text):
    if "# stall2\n" in text:
        before, text = text.split("# stall2\n", 1)
        require("span=24 motions=5" in before and "ver=229 previous=false grounded=true" in before,
                "missing failure baseline")
        readings = re.findall(r"FLEX_AUDIT step=[234] .+?angle=([-\d.]+)", before)
        require(len(readings) == 3 and len(set(readings)) == 1 and float(readings[0]) < 3,
                "expected the stalled baseline")
    require("BUILD SUCCESSFUL" in text and not re.search(
            r"FLEX_CORRECT|FLEX_FAIL|moved wrongly|moved too quickly|player died|BUILD FAILED", text),
            "interrupted or invalid movement")
    audit = {int(i): (uid, float(angle), on, wall) for i, uid, angle, on, wall in re.findall(
        r"FLEX_AUDIT step=(\d+) id=([^ ]+) v=\d+ angle=([^ ]+) .+? ground=(\w+) wall=(\d+)", text)}
    require(set(audit) == set(range(1, 8)) and len({row[0] for row in audit.values()}) == 1, "audit count or rig")
    for step in (1, 2, 3, 4, 6, 7):
        require(audit[step][2:] == ("true", "0"), f"lost contact at step {step}")
    require(all(abs(audit[step][1]) < 1 for step in (1, 6))
            and all(49 < audit[step][1] < 51 for step in (4, 7)), "bends not complete")
    require(audit[1][1] < audit[2][1] < audit[3][1] < audit[4][1], "motion did not resume")
    for step, end, count in ((1, 2, 21), (6, 7, 13)):
        part = text.split(f"FLEX_AUDIT step={step} ", 1)[1].split(f"FLEX_AUDIT step={end} ", 1)[0]
        require(f"STALL requested={count} elapsed={count} " in part, "no controlled render pause")
        for a, b, span, motions, rev, new, last in re.findall(
                r"FLEX_RIDE_BATCH from=(\d+) to=(\d+) span=(\d+) motions=(\d+) revision=(\d+)/(\d+) "
                r"last=(\d+) eligible=true", part):
            if int(span) < count:
                continue
            require(int(b)-int(a) == int(span) <= 32 and 0 < int(motions) <= 10
                    and rev == new and 0 < int(last)-int(a) <= 16, "unsafe replay")
            contact = re.search(rf"ver={b} previous=true grounded=true .+? slide=\(([^)]+)\) local=\(([^)]+)\)", part)
            require(contact, "missing actual grounded contact")
            slide, local = (tuple(map(float, s.split(","))) for s in contact.groups())
            require(0.01 < math.hypot(slide[0], slide[2]) <= 1.5
                    and math.dist(local, (22.5, 1, 3.5)) < .001, "missing horizontal carry or excess drift")
            break
        else:
            raise ValueError(f"no {count}-tick eligible batch")
    return "21 + 13 tick stalls, bounded carry, both bends complete and no corrections"


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("log", type=Path)
    try:
        print("PASS", verify(parser.parse_args().log.read_text(encoding="utf-8", errors="replace")))
    except (OSError, ValueError, IndexError) as error:
        parser.exit(1, f"FAIL {error}\n")
