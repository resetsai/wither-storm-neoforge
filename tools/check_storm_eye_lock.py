#!/usr/bin/env python3
"""Replay the old blind lock and compare the same save with the eye gate enabled."""
from pathlib import Path
import argparse
import re

from check_storm_draft import records, require


def split(log, key):
    before, marker, after = log.partition("[Dev] EYE_" + key)
    require(marker, "missing server witness " + key)
    return before, after


def mask(log, n, trip):
    return any(r["head"] == "1" and int(r["absent"]) == n and int(r["trip"]) == trip
               and r["active"] == str(trip == 0).lower() for r in records(log, "STORM_EYE"))


def exchange(log, subject):
    acquisitions = list(records(log, "STORM_HUNT"))
    require(len(acquisitions) == 1 and acquisitions[0]["subject"] == subject, "expected one lock on original subject")
    require(log.count("age=72 result=已模拟发射") == 1, "missing or repeated launch")
    contacts = list(records(log, "STORM_SHOT_HIT"))
    require(len(contacts) == 1 and contacts[0]["result"] == "rehearsal" and contacts[0]["head"] == "1",
            "missing inert contact")
    return contacts[0]


def check(old, fixed):
    require(all(log.count("BUILD SUCCESSFUL") == 1 and "BUILD FAILED" not in log for log in (old, fixed)),
            "supply one complete Gradle run for each build")
    save = re.search(r"\[showcase\] creating (Showcase-[a-f0-9-]+)", old)
    require(save and "[showcase] reopening " + save.group(1) in fixed, "wrong save")
    _, damaged = split(old, "READY")
    warm, cold = split(damaged, "COLD")
    require(mask(warm, 9, 8), "old aperture was not actually penetrated")
    old_view = [r for r in records(damaged, "STORM_EYE_VIEW") if r["head"] == "1"]
    require(old_view and all(r["trip"] == "8" and r["active"] == "false" for r in old_view),
            "old client did not show a persistent blackout")
    victims = list(records(damaged, "STORM_HUNT"))
    require(victims and all(r["subject"] == victims[0]["subject"] and r["type"] == "entity.minecraft.pig"
                            for r in victims), "old locks did not refer to the same pig")
    subject = victims[0]["subject"]
    require("STORM_PATROL_LOCK " in warm and "STORM_PATROL_LOCK " in cold
            and "age=72 result=已模拟发射" in cold, "missing warm/cold counterexample")

    login, injured = split(fixed, "RESTART_COLD")
    events = [r for r in records(login, "STORM_EYE_VIEW") if r["head"] == "1"]
    require(events and all(r["trip"] == "8" and r["active"] == "false" for r in events), "cold login re-lit eye")
    locked, repaired = split(injured, "HEAL")
    require(not any(token in locked for token in ("STORM_HUNT ", "STORM_PATROL_LOCK ", "STORM_VOLLEY ")),
            "inactive eye produced a target")
    blind, partial = split(locked, "PATCH")
    require(re.search(r"op=watching .*已观察 [1-9]\d* 次，锁定 0 次", blind), "missing patrol scans")
    require(mask(partial, 1, 8) and all("失能或无法核验" in part for part in (blind, partial)),
            "blind eye or partially repaired eye accepted")

    aiming, recovery = split(repaired, "RECOVER")
    healthy, interrupted = split(aiming, "CANCEL")
    calls = list(records(healthy, "STORM_HUNT"))
    require(mask(healthy, 0, 0) and len(calls) == 1 and calls[0]["subject"] == subject,
            "failed to re-lock after full repair")
    require(mask(interrupted, 9, 8) and "已取消，锁定目标的眼已失能" in interrupted
            and re.search(r"STORM_WITHDRAW t=\d+ h=1 old=PULL age=67\.0", interrupted),
            "eye lost before launch without withdrawal")
    require("已模拟发射" not in aiming and "STORM_SHOT_HIT" not in aiming, "stale shot on damage")

    success, flight = split(recovery, "IN_FLIGHT")
    require(mask(success, 0, 0), "missing second repair")
    first = exchange(success, subject)
    released, late = split(flight, "LATE_HIT")
    require("age=72 result=已模拟发射" in released and "STORM_SHOT_HIT" not in released, "not in flight")
    before_hit, _, _ = late.partition("STORM_SHOT_HIT ")
    require(mask(before_hit, 9, 8) and mask(late, 0, 0), "missing second injury or final restoration")
    second = exchange(flight, subject)
    require(first["id"] != second["id"] and first["impact"] == second["impact"],
            "repeated shot ID or changed impact point")
    require("STORM_WITHDRAW " not in before_hit, "withdrew a shot already in flight")
    split(late, "FINAL")
    require("op=stop " in late, "missing stop")
    require(all(re.search(r"\[CHAT\].*\b10\.0f\s*$", log, re.M) for log in (old, late)), "missing full health witness")
    print("old invalid locks", len(victims), "new blind locks 0, interrupted 1, rearmed 1, continued 1")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("old", type=Path)
    parser.add_argument("fixed", type=Path)
    args = parser.parse_args()
    check(args.old.read_text(encoding="utf-8"), args.fixed.read_text(encoding="utf-8"))
