#!/usr/bin/env python3
"""Verify one accepted material transfer per debit against a disposable lift replay."""
import argparse
from pathlib import Path
import re


def check(ok, name):
    if not ok:
        raise ValueError(name)


def audit(text):
    parts = re.split(r"\[showcase\] \d+ /say LIFT_(\w+)\s*$", text, flags=re.MULTILINE)
    cases = ["PATCH", "BACK", "MACHINE", "FLOOR", "OCCLUDED", "EDGE"]
    check(parts[1::2] == cases, "incomplete replay")
    check("op=stop" in text and " quit" in text and "Stopping volume presentation" not in text, "unclean stop")
    check("光束仅拆取已授权" in parts[2] and " op=strike " not in text, "single-cell permission expanded")
    check("受力不足" in parts[4] and " op=lift " not in parts[4], "anchored slab")
    check("accepted=false" not in text and "FLEX_TENDRIL_PAUSE" not in text, "pending transfer")
    for marker in ["CENTRE", "BARREL", "FEET", "DIAGONAL"]:
        check(re.search(r"\[CHAT\] .+ LIFT_" + marker + r"$", text, flags=re.MULTILINE), marker)
    total = set()
    for case, part, expected in zip(cases, parts[2::2], [9, 0, 4, 3, 0, 1], strict=True):
        paid = re.findall(r"FLEX_TENDRIL_HELD id=([\da-f-]+) group=12 source=([-\d, ]+) material=", part)
        rows = re.findall(r"STORM_SUPPLY receipt=([\da-f-]+) group=12 pos=([-\d, ]+) accepted=true 实收 (\d+) 格", part)
        check(len(rows) == expected and paid == [(uid, xyz) for uid, xyz, _ in rows], case + " debit")
        check(len({xyz for uid, xyz in paid}) == expected, case + " duplicate cell")
        for uid, xyz, count in rows:
            x, y, z = map(int, xyz.split(", "))
            check(61 <= x <= 63 and 246 <= y <= 248 and z == 1252, "outside scope")
            check(uid not in total and int(count) == len(total) + 1, "duplicate credit")
            total.add(uid)
        if expected in [1, 9]:
            check(rows[-1][1] == "62, 247, 1252", "lost aim anchor")
        if case in ["FLOOR", "MACHINE", "OCCLUDED"]:
            check("STORM_STRIKE" in part and ("已取消" in part or "被拦截" in part), case + " missing refusal")
        print(case, expected)
    check(text.count("STORM_SUPPLY receipt=") == text.count("FLEX_TENDRIL_HELD id=") == len(total), "unaccounted material")
    print("LIFT distinct receipts", len(total))


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("log", type=Path)
    audit(parser.parse_args().log.read_text(encoding="utf-8"))
