#!/usr/bin/env python3
"""Check an isolated mark rehearsal against what the integrated server actually did."""
from pathlib import Path
import argparse
import re


def require(ok, label):
    if not ok:
        raise ValueError(label)


def audit(log):
    parts = re.split(r"\[showcase\] \d+ /say MARK_([A-Z_]+)\s*$", log, flags=re.MULTILINE)
    cases = ["ONE", "MOVED", "WALL", "CHANGE", "IN_FLIGHT", "BODYGUARD", "POST_WALL", "FRESH", "PET"]
    require(parts[1::2] == cases, "incomplete or reordered replay")
    require("单体实测请先将观察半径调至 8～24 格" in parts[0] and "STORM_PATROL_LOCK" not in parts[0],
            "oversized radius")
    require("op=stop" in log and " quit" in log and "Stopping volume presentation" not in log, "shutdown")
    require(log.count(" op=mark ") == len(cases) and "result=removed=" not in log, "unexpected permit/explosion")
    pig = None
    for case, part in zip(cases, parts[2::2]):
        permit = re.findall(r"STORM_STAGE t=(\d+) op=mark ", part)
        lock = re.findall(r"STORM_PATROL_LOCK t=(\d+) .* n=1 h=1 ", part)
        choice = re.findall(r"STORM_HUNT subject=([\da-f-]+) type=entity\.minecraft\.(\w+)", part)
        require(len(permit) == len(lock) == len(choice) == part.count("STORM_PATROL_END") == 1, case + " lock")
        require(int(lock[0]) - int(permit[0]) == 32, case + " preparation time")
        if case == "PET":
            require(choice[0][1] == "wolf", "wrong transferable subject")
            hp = re.findall(r"Wolf has the following entity data: ([\d.]+)f", part)
            require(len(hp) == 2 and hp[0] == hp[1], "reassigned pet harmed")
        else:
            pig = pig or choice[0][0]
            require(choice == [(pig, "pig")], case + " same pig")
            require(re.findall(r"Pig has the following entity data: ([\d.]+)f", part) ==
                    ["6.0" if case == "FRESH" else "8.0"], case + " pig health")

        launches = re.findall(r"STORM_VOLLEY .* live=true age=(\d+) result=已放出单体试射", part)
        hits = re.findall(r"STORM_SHOT_HIT .* result=(\w+)", part)
        require(launches == ([] if case in ["WALL", "CHANGE"] else ["72"]), case + " launch")
        expected = ["marked"] if case in ["ONE", "FRESH"] else ["blocked"] if case in ["BODYGUARD", "POST_WALL"] else []
        require(hits == expected, case + " hits " + repr(hits))
        if case in ["IN_FLIGHT", "PET", "BODYGUARD", "POST_WALL"]:
            intervention = {"IN_FLIGHT": "/stormconfig manager Dev", "PET": "/data modify entity",
                            "BODYGUARD": "/summon minecraft:cow", "POST_WALL": "/fill 119 269"}[case]
            require(part.index("已放出单体试射") < part.index(intervention) < part.index("/tick unfreeze"),
                    case + " must intervene in flight")
        if case in ["IN_FLIGHT", "PET", "WALL", "CHANGE"]:
            age = re.findall(r"STORM_WITHDRAW .* old=PULL age=([\d.]+)", part)
            require(len(age) == 1 and (float(age[0]) > 72 if case in ["IN_FLIGHT", "PET"] else float(age[0]) < 72),
                    case + " failed to release gaze")
        if case == "MOVED":
            require("已到达本轮飞行上限" in part, "evaded")
        if case == "BODYGUARD":
            require("Cow has the following entity data: 10.0f" in part, "bystander harmed")
        if case == "POST_WALL":
            require(re.search(r"\[CHAT\] .+ MARK_SOLID", part), "missing granite")
    return "MARK 9 permits / 7 releases / 2 marked / 2 blocked / 4 gestures withdrawn / 1 miss"


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("log", type=Path)
    print(audit(parser.parse_args().log.read_text(encoding="utf-8")))
