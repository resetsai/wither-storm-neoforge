#!/usr/bin/env python3
"""Check all starts in the dedicated dry patrol replay against accepted server events."""
import argparse
from pathlib import Path
import re


def check(ok, reason):
    if not ok:
        raise ValueError(reason)


def audit(log):
    check("op=stop" in log and " quit" in log, "incomplete run")
    check("live=true" not in log and "result=removed=" not in log, "destructive action")
    check(log.count("[CHAT] Successfully filled 3034 block") == 2, "wall fixture")
    check(log.count("Pig has the following entity data: 10.0f") >= 1, "pig was harmed")
    rounds = re.split(r"STORM_STAGE t=\d+ op=watch ", log)[1:]
    check(len(rounds) == 6, "expected six observation permits")
    actual = []
    subjects = {}
    for i, part in enumerate(rounds):
        end = re.findall(r"STORM_PATROL_END .*?locks=(\d+) .*?reason=(.+)", part)
        check(len(end) == 1, "missing or duplicated closure")
        chosen = re.findall(r"STORM_HUNT subject=([\da-f-]+) type=entity\.minecraft\.(\w+)", part)
        locks = re.findall(r"STORM_PATROL_LOCK t=(\d+)", part)
        check(len(locks) == len(chosen) == int(end[0][0]), "mismatched locks")
        actual.append([mob for uid, mob in chosen])
        for uid, mob in chosen:
            check(subjects.setdefault(mob, uid) == uid, "wrong target instance")
        if i > 0:
            check("已模拟发射" not in part and "STORM_SHOT_HIT" not in part, "fired after revocation")
            check(part.count("STORM_WITHDRAW") == len(locks), "lost withdrawal")
    check(actual == [["spider", "pig", "pig", "pig"], ["wolf", "wolf"]] + [["wolf"]]*4, actual)
    trials = rounds[0].split("STORM_PATROL_LOCK ")[1:]
    outcomes = ["目标离场", "已被遮挡", "已到达本轮飞行上限", "接触停止"]
    for row, outcome in zip(trials, outcomes, strict=True):
        check(outcome in row, outcome)
    check(rounds[0].count("age=72 result=已模拟发射") == 2, "unauthorized/repeated release")
    check(log.count("STORM_SHOT_HIT") == 1 and "result=rehearsal" in trials[3], "contact mismatch")
    check("[CHAT] 已模拟发射" not in log and "[CHAT] 已取消，目标" not in log, "chat spam")
    check("op=bind" in rounds[3] and "op=idle" in rounds[3], "bind control missing")
    print("PATROL permits=6 locks=10 withdrawn=8 miss=1 harmless=1 close=6")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("log", type=Path)
    audit(parser.parse_args().log.read_text(encoding="utf-8"))
