#!/usr/bin/env python3
"""Verify sound, attribution and forgetting against the scoped patrol replay."""
from pathlib import Path
import argparse
import re


def check(ok, name):
    if not ok:
        raise ValueError(name)


def audit(text):
    parts = re.split(r"\[showcase\] \d+ /say SIGNAL_(\w+)\s*$", text, flags=re.MULTILINE)
    cases = ["QUIET", "LAND", "THREAT", "FILTER", "WALL", "DECAY"]
    check(parts[1::2] == cases, "incomplete replay")
    check(text.count("STORM_HUNT subject=") == 6 and text.count(" op=watch ") == 6, "unexpected hunts")
    check(text.count("[CHAT] Applied 1.0 damage to Cow") == 4, "missing attributed events")
    check(text.count("[CHAT] Successfully filled 2310 block") == 4, "missing wall controls")
    check(text.count("Pig has the following entity data: 10.0f") == 2, "unexpected pig damage")
    check("STORM_SHOT_HIT" not in text and "op=stop" in text and " quit" in text, "unexpected flight or shutdown")
    animals = {}
    for case, part in zip(cases, parts[2::2], strict=True):
        records = re.findall(r"STORM_HUNT subject=([\da-f-]+) type=entity.minecraft.pig eligible=2 .* "
                             r"aim=122, 270, (\d+) evidence=(\S+)", part)
        check(len(records) == 1 and part.count("STORM_WITHDRAW") == 1, case + ": selection")
        uid, z, value = records[0]
        check(animals.setdefault(z, uid) == uid, case + ": subject replaced")
        check((z, float(value) > 0) == (("1348", True) if case in ["LAND", "THREAT"] else ("1332", False)),
              case + ": wrong animal or stale evidence")
        calls = re.findall(r"STORM_SIGNALS sounds=(\d+) merged=\d+ dropped=0", part)
        check(len(calls) == 1 and (int(calls[0]) > 0) == (case == "LAND"), case + ": missing or stray event")
        if case == "DECAY":
            check(part.index("/fill 106 244 1329 138 313 1329 air") < part.index("STORM_HUNT "), "blind lock")
        print(case, z, "evidence", value)
    check(len(set(animals.values())) == 2, "same subject")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("log", type=Path)
    audit(parser.parse_args().log.read_text(encoding="utf-8"))
