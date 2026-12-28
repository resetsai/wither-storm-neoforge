#!/usr/bin/env python3
"""Verify the 3000-layer probe across two runs, from raw logs or a selected transcript."""
import argparse
import re
from pathlib import Path

SAVED = "ThreadedAnvilChunkStorage (height_probe): All chunks are saved"
START = re.compile(r"\[showcase\] (creating|reopening) Showcase-([0-9a-f-]{36})")
PATTERN = re.compile(r"FLEX_COLUMN_(\w+) (.*)")
FULL = ("24000", "20812", "false", "e14b2179")
OPEN = ("23999", "20811", "true", "7117fff8")


def require(ok, message):
    if not ok:
        raise ValueError(message)


def verify(lines):
    stages = ("install", "cut", "verify", "patch", "cut", "patch")
    completed = opened = saved = charts = releases = 0
    world = active = state = None
    scans, seams, motion = {k: [] for k in (FULL, OPEN)}, set(), {FULL: set(), OPEN: set()}
    windows = list(range(-1476, 1499, 128))
    for line in lines:
        if start := START.search(line):
            mode, key = start.groups()
            require(opened == saved and ((mode == "creating" and opened == 0) or
                    (mode == "reopening" and opened == 1 and key == world)), "wrong save or run order")
            opened += 1
            world, state = key, None
        elif SAVED in line:
            require(releases == opened == saved+1, "height dimension did not finish in order")
            saved += 1
        elif match := PATTERN.search(line):
            event = match[1]
            data = dict(re.findall(r"(\w+)=([^ ]+)", match[2].strip()))
            require(opened == releases+1, "event outside test world")
            if event == "BEGIN":
                require(active is None and completed < len(stages) and
                        data == dict(action=stages[completed], x="48", z="32", y="-1500..1499"), "action order")
                active = data["action"]
            elif event == "OK":
                require(active and data["action"] == active and data["tickets"] == "4", "missing action or ticket")
                state = OPEN if active in ("cut", "verify") else FULL
                require(tuple(data[k] for k in ("blocks", "plate", "hole", "hash")) == state and
                        data["vein"] == "3000" and data["node"] == "188", "material counts or checksum")
                require(0 < int(data["ticks"]) and (int(data["slices"]) >= 63 if active == "install"
                        else data["slices"] == "0"), "invalid instalment")
                completed += 1
                active = None
            elif event == "CHART":
                require(charts == opened-1 and data["length"] == "3000" and data["controls"] == "9" and
                        data["path"] == "both" and data["samples"] == "81000" and 0 <= float(data["error"]) < 1e-7
                        and float(data["detA"]) > 0 and float(data["detB"]) > 0, "invalid mapping")
                charts += 1
            elif event == "VIEW":
                y = int(data["y"])
                lo, hi = max(-1500, y-64), min(1499, y+63)
                left, right = max(-1500, lo-16), min(1499, hi+16)
                require(-1500 <= y <= 1499 and state and data["blocks"] == state[0] and
                        data["draw"] == f"{lo}..{hi}", "invalid view range or stale snapshot")
                hole = state == OPEN and y == 0
                require(data["hole"] == str(hole).lower() and data["hitDz"] == ("-1" if hole else "1"),
                        "ray missed the visible surface")
                cells = 8*(right-left+1) - (state == OPEN and left <= 0 <= right)
                faces = 16*(hi-lo+1) + 8*(lo == -1500) + 8*(hi == 1499)
                if state == OPEN:
                    faces += sum(lo <= adj <= hi for adj in (-1, 1))
                    if y in (-64, 64):
                        seams.add(y)
                require(int(data["cached"]) == cells and int(data["triangles"]) == 2*faces, "surface or halo")
                if opened == 2 and y in windows:
                    scans[state].append((y, int(data["triangles"])))
            elif event == "MOTION":
                t = int(data["t"])
                hole = state == OPEN
                travel = float(data["sweepDz"])
                require(state and t >= 0 and data["blocks"] == state[0] and data["hole"] == state[2] and
                        data["hitDz"] == ("-1" if hole else "1") and
                        (abs(travel + 2.35) < 1e-8 if hole else -1.6 < travel < -.3), "unmatched sweep")
                if opened == 2 and completed in (3, 4):
                    motion[state].add(t)
            elif event == "RELEASE":
                require(not active and completed == (2 if opened == 1 else len(stages))
                        and data == dict(reason="command", tickets="0"), "unexpected stop or leaked tickets")
                releases += 1
            else:
                raise ValueError(f"failure or unknown event {event}")
    require(charts == saved == opened == releases == 2 and seams == {-64, 64}, "incomplete run or seam check")
    for kind, expected in ((OPEN, 96036), (FULL, 96032)):
        require([y for y, _ in scans[kind]] == windows and
                sum(n for _, n in scans[kind]) == expected, "incomplete coverage")
        require(len(motion[kind]) >= 20 and max(motion[kind]) >= 120, "missing moving samples")
    return f"24 windows x 2, 96036/96032 triangles, {len(motion[OPEN])}/{len(motion[FULL])} sweep times"


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("logs", nargs="+", type=Path)
    try:
        args = parser.parse_args()
        print("PASS", verify(line for path in args.logs for line in path.read_text(
            encoding="utf-8", errors="replace").splitlines()))
    except (OSError, KeyError, ValueError) as error:
        parser.exit(1, f"FAIL {error}\n")
