#!/usr/bin/env python3
"""Verify one isolated integrated-server run of docs/archive/logs/flex-hunt-replay.txt."""
import argparse
from pathlib import Path
import re


EXPECTED = [
    "-", "spider:cancel", "-", "pig:hit", "pig:miss", "pig:cancel", "-",
    "spider:hit", "spider:cancel", "-", "wolf:cancel", "-", "wolf:cancel", "-",
    "wolf:hit", "-", "wolf:hit",
]


def check(value, error):
    if not value:
        raise ValueError(error)


def audit(log):
    hunts = re.split(r"\[showcase\] \d+ /flex storm hunt 1 122 270 1340\b", log)
    check(len(hunts) == 1 + len(EXPECTED), "use one complete, unedited hunt replay")
    check("op=stop" in hunts[-1] and " quit" in hunts[-1], "test ended prematurely")
    check("/say HUNT_HIDE" in hunts[-3] and "/say HUNT_LIGHT" in hunts[-2], "missing wall control")
    check(log.count("[CHAT] Successfully filled 3034 block") == 2, "wall was not built or removed")
    check("live=true" not in log and "result=removed=" not in log, "destructive authorization")
    known = {}
    cancellations = []
    for index, (part, test) in enumerate(zip(hunts[1:], EXPECTED, strict=True), 1):
        err = f"order {index}, expected {test}"
        chosen = re.findall(r"STORM_HUNT subject=([\da-f-]+) type=entity\.minecraft\.(\w+)", part)
        launch = re.findall(r"STORM_VOLLEY .*?live=false age=(\d+) result=([^\r\n]+)", part)
        impacts = re.findall(r"STORM_SHOT_HIT .*?result=(\w+)", part)
        if test == "-":
            check(not chosen and not launch and not impacts and "当前观察区没有" in part, err)
            continue
        what, result = test.split(":")
        check(len(chosen) == 1 and chosen[0][1] == what, err)
        check(known.setdefault(what, chosen[0][0]) == chosen[0][0], err + " (identity)")
        check(len(launch) == (1 if result == "cancel" else 2), err + " (unexpected state)")
        age, note = launch[-1]
        if result == "cancel":
            check(int(age) < 72 and note.startswith("已取消，目标离场") and not impacts, err)
            cancellations.append(int(age))
        else:
            check(launch[0][0] == "72" and launch[0][1].startswith("已模拟发射"), err)
            check(int(age) > 72, err)
            if result == "hit":
                check(impacts == ["rehearsal"] and note == "接触停止，未爆破", err)
            else:
                check(not impacts and note == "已到达本轮飞行上限", err)

    health = re.findall(r"\[CHAT\] (Pig|Spider|Wolf) has the following entity data: ([\d.]+)f", log)
    check(health == [("Pig", "10.0"), ("Spider", "16.0"), ("Spider", "16.0"),
                     ("Wolf", "8.0"), ("Wolf", "8.0")], "initial or final health")
    print(f"HUNT orders={len(EXPECTED)} targets={len(known)} cancellationAges={cancellations}")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("log", type=Path)
    audit(parser.parse_args().log.read_text(encoding="utf-8", errors="replace"))
