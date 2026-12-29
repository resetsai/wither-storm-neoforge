#!/usr/bin/env python3
"""Check each side shaft, its sector and independent cold restart in a showcase save."""
from pathlib import Path
import argparse
import math
import re

from check_storm_draft import records, require


def check(first, cold):
    world = re.search(r"\[showcase\] creating (Showcase-[0-9a-f-]+)", first)
    require(world and "[showcase] reopening " + world.group(1) in cold, "wrong save")
    require("[Dev] BOTH_COLD" in first and "[Dev] BOTH_REOPEN_COLD" in cold, "cold columns not established")
    require(first.count("该眼已失能") >= 2 and "该眼已失能" in cold, "grant on an injured eye")
    require(len(re.findall(r"STORM_STAGE t=\d+ op=draft ", first)) == 2, "wrong grant count")
    require(len(re.findall(r"STORM_STAGE t=\d+ op=draft ", cold)) == 1, "missing new permission")
    impulse = list(records(first, "STORM_DRAFT_ECHO"))
    require(len({(r["id"], r["t"]) for r in impulse}) == len(impulse), "duplicate movement")
    for row in impulse:
        require(math.dist(row["before"], row["after"]) <= .560002, "too much velocity")
    for session in (first, cold):
        center = [r for r in records(session, "STORM_EYE_VIEW") if r["head"] == "1"]
        require(center and all(r["active"] == "true" and r["area"] == "0" for r in center), "middle eye contamination")
    for head, name, near, far in (("0", "West", -261.53434, -291.66768), ("2", "East", 445.10939, 414.06192)):
        def samples(log, event="STORM_EYE"):
            return [r for r in records(log, event) if r["head"] == head]

        require("[Dev] EYE_" + name + "_REAL" in first, "no material confirmation " + name)
        require("[Dev] EYE_" + name + "_HOLE" in cold, "missing cold air " + name)
        damage = samples(first)
        repair = samples(cold)
        require(damage and repair, "missing side ledger " + name)
        require(damage[0]["absent"] == "1" and damage[0]["area"] == "1", "wrong chip " + name)
        require(any(r["absent"] == "12" for r in damage) and all(r["trip"] == "0" for r in damage[:-1]),
                "last lamp extinguished the shaft prematurely " + name)
        require(damage[-1]["absent"] == "13" and damage[-1]["trip"] == "8", "undetected bore " + name)
        require(any(r["absent"] == "2" and r["trip"] == "8" for r in repair)
                and any(r["absent"] == "1" and r["trip"] == "0" for r in repair)
                and repair[-1]["absent"] == "0" and repair[-1]["trip"] == "0", "partial repair " + name)
        initial = samples(first, "STORM_EYE_VIEW")
        restarted = samples(cold, "STORM_EYE_VIEW")
        require(initial[0]["active"] == "true" and initial[-1]["trip"] == restarted[0]["trip"] == "8",
                "flash on login " + name)
        require(restarted[-1]["area"] == "0" and restarted[-1]["active"] == "true", "failed to reactivate " + name)
        require(samples(cold.split("[Dev] BOTH_REOPEN_COLD")[0], "STORM_EYE_VIEW"), "no early trip " + name)
        a, b = damage[0]["t"], damage[-1]["t"]
        amounts = []
        for x, expected in ((near, .32), (far, 1)):
            responses = [r for r in impulse if abs(r["mid"][0] - x) < .01]
            require(len({r["id"] for r in responses}) == 1, "fixture absent " + name)
            require([r["t"] for r in responses] == list(range(b - 18, b + 1)), "missing contact or late release " + name)
            require(b - a == 11 and all(r["gain"] == "1.0" for r in responses if r["t"] <= a),
                    "baseline and timing " + name)
            measured = [float(r["gain"]) for r in responses if a < r["t"] <= b]
            require(len(measured) == 11 and all(abs(g - expected) < .025 for g in measured),
                    "wrong sector " + str(measured))
            amounts.append(min(measured))
        print(name, "pressure", amounts, "drill", b, "reconnect trip", restarted[0]["trip"])


def check_rim(rim):
    require("STORM_SURFACE tier=STANDARD" in rim, "wrong surface tier")
    for head, name in (("0", "West"), ("2", "East")):
        marker = "[Dev] BOTH_" + name + "_RIM"
        require(marker in rim, "missing original blocks " + name)
        part = rim.split(marker, 1)[1].split("shot Rim" + name + "Back", 1)[0]
        writes = list(records(part, "STORM_EYE"))
        view = list(records(part, "STORM_SCAR_VIEW"))
        require([int(r["absent"]) for r in writes] == [1, 2, 1, 0], "incorrect eye changes " + name)
        require(all(r["trip"] == "0" and r["head"] == head for r in writes), "misassigned rim " + name)
        require([int(r["holes"]) for r in view] == [1, 2, 1, 0], "missed depth change " + name)
        for r in view:
            require(r["holes"] == r["exact"] and r["overflow"] == "false", "coarse rim " + name)
            require((int(r["emitted"]) > 0) == (int(r["holes"]) > 0)
                    and (int(r["hidden"]) > 0) == (int(r["holes"]) > 0), "missing interior face " + name)
        counts = [int(r["emitted"]) for r in view]
        require(counts[0] == counts[2] < counts[1], "interior wall did not deepen " + name)
        print(name, "eye rim rebuilt faces", [r["emitted"] for r in view])


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("first", type=Path)
    parser.add_argument("reopened", type=Path)
    parser.add_argument("--rim", type=Path)
    args = parser.parse_args()
    check(args.first.read_text(encoding="utf-8"), args.reopened.read_text(encoding="utf-8"))
    if args.rim:
        check_rim(args.rim.read_text(encoding="utf-8"))
