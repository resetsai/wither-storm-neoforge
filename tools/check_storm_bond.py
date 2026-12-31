#!/usr/bin/env python3
"""Verify the integrated-server trial in docs/archive/logs/flex-bond-replay.txt."""
from pathlib import Path
import argparse
import re


def check(ok, reason):
    if not ok:
        raise ValueError(reason)


def audit(log):
    marker = "/tp @e[tag=huntWolf,limit=1] 153 276 1349"
    check(log.count(marker) == 1, "expected one activated run")
    log = log.split(marker)[1]
    check("op=stop" in log and " quit" in log, "incomplete trial")
    check("live=true" not in log and "result=removed=" not in log, "destructive action")
    parts = re.split(r"STORM_STAGE t=(?=\d+ op=(?:rehearse|hunt) )", log)
    check(len(parts) == 6, "expected five accepted requests")
    guard = parts[0]
    check(guard.count("配对玩家重合，或无法确认安全") == 6, "point or footing requests were not rejected")
    check("[Dev] SUPPORT_HELD" in guard and "STORM_VOLLEY" not in guard
          and "op=reach " not in guard and "op=strike " not in guard, "unauthorized effect")
    check("[Dev] TRANSFER_HELD" in parts[2], "support removed")
    check(log.count("STORM_HUNT subject=") == 2 and log.count("type=entity.minecraft.wolf eligible=") == 2,
          "expected two observations of the wolf")
    ages = []
    for index, part in enumerate(parts[1:]):
        order = re.match(r"(\d+) op=(\w+)", part)
        check(order and order[2] == ("hunt" if index >= 3 else "rehearse"), "wrong order")
        launches = re.findall(r"STORM_VOLLEY .*? age=(\d+) result=([^\r\n]+)", part)
        hits = re.findall(r"STORM_SHOT_HIT .*?result=(\w+)", part)
        withdraw = re.findall(r"STORM_WITHDRAW t=(\d+) h=1 old=PULL age=(\d+)\.0", part)
        if index in (1, 3):
            check(len(launches) == 1 and launches[0][1].startswith("已取消") and not hits,
                  "cancelled attack fired")
            check(len(withdraw) == 1 and "op=status 整模 LIVE · IDLE" in part, "no visible withdrawal")
            when, age = map(int, withdraw[0])
            check(age < 72 and when == int(order[1]) + age, "withdrawal too late")
            ages.append(age)
        else:
            check(len(launches) == 2 and launches[0][0] == "72" and hits == ["rehearsal"] and not withdraw,
                  "fresh order did not contact safely")
    print(f"BOND blocked=6 withdrawals={ages} unaffected=3 noDamage=true")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("log", type=Path)
    audit(parser.parse_args().log.read_text(encoding="utf-8"))
