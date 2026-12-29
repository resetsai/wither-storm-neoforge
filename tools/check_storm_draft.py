#!/usr/bin/env python3
"""Verify per-tick field contacts from the integrated flex-draft-replay.txt client."""
from pathlib import Path
from collections import defaultdict
import argparse
import math
import re


def require(ok, reason):
    if not ok:
        raise ValueError(reason)


def records(text, event):
    for line in text.splitlines():
        if event + " " not in line:
            continue
        row = dict(re.findall(r"(\w+)=([(][^)]+[)]|[^\s]+)", line))
        for key in ("pos", "speed", "mid", "known", "before", "after"):
            if key in row:
                row[key] = tuple(float(x) for x in row[key].strip("()").split(","))
                require(len(row[key]) == 3 and all(map(math.isfinite, row[key])), "invalid coordinates")
        if "t" in row:
            row["t"] = int(row["t"])
        yield row


def check(case, part):
    def test(ok, reason):
        require(ok, case + " " + reason)

    actors = defaultdict(list)
    for row in records(part, "DRAFT_ACTOR"):
        actors[row["tag"]].append(row)
    starts = re.findall(r"STORM_STAGE t=(\d+) op=draft ", part)
    ends = list(records(part, "STORM_DRAFT_END"))
    moves = list(records(part, "STORM_DRAFT_ECHO"))
    if case == "PROTECT":
        test(not moves and len(starts) == len(ends) == 1 and ends[0]["applications"] == "0", "bonded aim")
        test("光束目标与本体或配对玩家重合" in part and float(ends[0]["age"]) == 63, "target entry")
        return
    test(len(actors["pilot"]) >= 45, "server clock")
    for name, samples in actors.items():
        test(len({s["id"] for s in samples}) == 1, "identity changed " + name)
        test(len({s["HP"] for s in samples}) == 1, "health changed " + name)
    if case == "INERT":
        test(not moves and not starts and not ends and " op=pull " in part, "unauthorized force")
        test(len(actors["off"]) > 120, "no ordinary aperture")
        return
    if case == "SAVE":
        test(len(starts) == 1 and len(moves) == 3 and "op=status 整模 LIVE · PULL" in part, "no live save")
        test(len(ends) == 1 and float(ends[0]["age"]) == 74 and "Saving worlds" in part, "disconnect")
        test(part.index(" quit") < part.index("STORM_DRAFT_END"), "early revocation")
        test({i["id"] for i in moves} == {actors["saved"][-1]["id"]}, "wrong saved actor")
        return actors["saved"][-1]["id"]
    test(len(starts) == len(ends) == 1 and int(ends[0]["applications"]) == len(moves) > 0, "field permit")
    start = int(starts[0])
    unique = set()
    for r in moves:
        key = (r["id"], r["t"])
        test(key not in unique and 60 <= r["t"] - start <= 118, "stale or repeated impulse")
        test(math.dist(r["before"], r["after"]) <= .560002, "server speed step")
        test(math.dist(r["known"], r["after"]) <= .560002, "measured speed step")
        test(0 <= float(r["normalized"]) < 1 and math.dist(r["mid"], (62.5,247.5,1252.5)) <= 24, "outside grant")
        unique.add(key)

    def pushes(tag):
        test(len(actors[tag]) >= 40, "missing " + tag)
        uid = actors[tag][0]["id"]
        return [r for r in moves if r["id"] == uid]

    def delta(tag, axis=2):
        return actors[tag][-1]["pos"][axis] - actors[tag][0]["pos"][axis]

    def item(tag, kind, count):
        data = actors[tag]
        test(all(i["kind"] == kind and int(i["item"]) == count for i in data), tag + " contents")
        test(int(data[-1]["age"]) - int(data[0]["age"]) == data[-1]["t"] - data[0]["t"], tag + " age")

    if case == "CORE":
        for key in ("covered", "rim", "outside"):
            test(len(actors[key]) > 120 and not pushes(key), "off-axis or occlusion " + key)
        for key in ("core", "edge", "ore", "tool", "sand"):
            test(len(pushes(key)) >= 10 and delta(key) < -3, "no actual motion " + key)
        test("[Dev] DRAFT_WALL_INTACT" in part, "wall removed")
        test(delta("core") < 1.6 * delta("edge"), "weak core")
        item("ore", "item.minecraft.gold_ingot", 7)
        item("tool", "item.minecraft.diamond_pickaxe", 1)
    elif case.endswith("_PILOT"):
        client = list(records(part, "DRAFT_VIEW"))
        held = [r for r in client if r["walk"] == "true"]
        test(len(held) >= 15 and pushes("pilot"), "no actual movement")
        test(all(r["fly"] == "true" for r in client + actors["pilot"]), "flight disabled")
        test(client[0]["hand"] != client[-1]["hand"], "hotbar input missing")
        test(client[-1]["id"] == actors["pilot"][-1]["id"], "wrong player")
        gap = math.dist(client[-1]["pos"], actors["pilot"][-1]["pos"])
        test(gap < 1, "final divergence")
        axis = 0 if case == "SIDE_PILOT" else 2
        drift = held[-1]["pos"][axis] - held[0]["pos"][axis]
        if case == "CORE_PILOT":
            test(drift < -4 and delta("pilot") < -4, "core failed to resist flight")
        else:
            test(drift > 4 and delta("pilot", axis) > 4, "edge blocked voluntary flight")
        if case == "SIDE_PILOT":
            test(delta("pilot", axis) > 8 and max(i["t"] for i in moves) - start < 117, "did not leave the field")
        print(f"{case} W-axis client displacement={drift:.3f} final client/server gap={gap:.4f}")
    elif case in ("BOND", "DEMOTE"):
        test(not pushes("pilot") and pushes("probe" if case == "BOND" else "demote"), "positive control")
        stop = list(records(part, "STORM_WITHDRAW"))
        test(len(stop) == 1 and max(i["t"] for i in moves) <= stop[0]["t"], "retained old grant")
        test(stop[0]["t"] - start == (79 if case == "BOND" else 78) and actors["pilot"][-1]["t"] > stop[0]["t"] + 48, "no reversal coverage")
    elif case == "MOUNT":
        test(not pushes("pilot") and not pushes("seat") and pushes("guard"), "mount protection")
        test(all(i["vehicle"] == actors["seat"][0]["id"] for i in actors["pilot"]), "not mounted")
        test(float(ends[0]["age"]) == 77 and " op=release " in part, "late release")
    elif case == "OBSTRUCT":
        test("[Dev] DRAFT_INSERT_SAFE" in part and max(i["t"] for i in moves) - start <= 76, "wall insertion")
        test(pushes("atWall") and actors["atWall"][-1]["pos"][2] > 1234, "passed through wall")
    elif case == "FALL":
        test("[Dev] SOURCE_EMPTY" in part, "sand has not fallen")
        for tag in ("naturalSand", "fallen", "awake"):
            test(pushes(tag)[0]["before"][1] < 0 and any(r["after"][1] > 0 for r in pushes(tag)), tag + " not lifted")
            test(delta(tag) < -8, tag + " did not move toward eye")
        item("fallen", "item.minecraft.iron_ingot", 4)
    print(case, "applications", len(moves), "frames", ends[0]["frames"])


def audit(log, reopened):
    require(not re.search(r"FLEX_CORRECT|moved too quickly|moved wrongly|Stopping volume presentation", log + reopened),
            "movement correction or stage failure")
    require("op=stop" in log and " quit" in log, "incomplete shutdown")
    require("STORM_SUPPLY receipt=" not in log and "STORM_HUNT subject=" not in log, "unexpected action")
    cases = ["CORE", "CORE_PILOT", "EDGE_PILOT", "BOND", "MOUNT", "OBSTRUCT", "INERT",
             "FALL", "SIDE_PILOT", "DEMOTE", "PROTECT", "SAVE"]
    parts = re.split(r"\[showcase\] \d+ /say DRAFT_(?!B_END)([A-Z_]+)\s*$", log, flags=re.MULTILINE)
    require(parts[1::2] == cases, "missing or reordered cases")
    for case, part in zip(cases, parts[2::2]):
        previous = check(case, part)
    saved = [i for i in records(reopened, "DRAFT_ACTOR") if i["tag"] == "saved"]
    require(len(saved) > 130 and {s["id"] for s in saved} == {previous}, "wrong world or entity")
    require("op=status 整模 LIVE · IDLE" in reopened and "STORM_DRAFT_" not in reopened, "old permit restored")
    require("op=stop" in reopened and " quit" in reopened, "incomplete cleanup")
    print("Draft replay passed")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("log", type=Path)
    parser.add_argument("reopened", type=Path)
    args = parser.parse_args()
    audit(args.log.read_text(encoding="utf-8", errors="replace"), args.reopened.read_text(encoding="utf-8", errors="replace"))
