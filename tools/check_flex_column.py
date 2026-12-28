#!/usr/bin/env python3
"""Verify the 3000-layer probe across two saves or one material stream, from raw logs or a selected transcript."""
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


def check_stream(tx, rx, views, tracked=False):
    """Reconstruct window ownership independently of the Java writer."""
    require(len(tx) == len(rx) == len(views) + 2, "missing window, receipt or release")
    require(len(views) == 60, "wrong window count")
    prior_slices, prior_pages, old_rev = set(), set(), 0
    serial = seen = releases = changes = 0
    for sent, got in zip(tx, rx):
        require(0 < sent["bytes"] <= 16384, "message size outside cap")
        serial += 1
        require(sent["seq"] == serial, "sequence gap")
        if sent["resident"] == 0:
            require(sent["base"] == sent["rev"] == sent["slices"] == sent["reads"] == 0
                    and got == {"seq": serial, "resident": 0} and serial == (60 if releases == 0 else 2),
                    "stale receiver after release")
            releases += 1
            prior_slices, prior_pages, old_rev, serial = set(), set(), 0, 0
            continue
        require(seen < len(views), "extra window")
        y, blocks, moving = views[seen]
        seen += 1
        expected_rev = 1 if seen <= 4 or seen == 60 else 2 if seen <= 33 else 3
        require(sent["rev"] == expected_rev and blocks == (23999 if expected_rev == 2 else 24000)
                and moving == (seen in (6, 35)), "old material or wrong motion")
        require(got["y"] == sent["y"] == y and sent["bytes"] == got["bytes"]
                and sent["base"] == serial-1, "receipt/header mismatch")
        if seen <= 8 or seen == 60:
            require(y == [-28, -28, 36, 0, 0, 0, -64, 64, -28][seen-1 if seen <= 8 else 8],
                    "wrong warm-up, seam or reentry")
        lo, hi = max(0, y+1500-64), min(2999, y+1500+63)
        pages = {(max(lo, p*64), min(hi, p*64+63)) for p in range(lo//64, hi//64+1)}
        slices = set(range(max(0, 4*(lo//64)-1), min(188, 4*(hi//64+1)+1)))
        require(sent["resident"] == got["resident"] == len(slices) <= 14, "page residency")
        changed = old_rev != 0 and expected_rev != old_rev
        update = slices-prior_slices
        if changed:
            changes += 1
            update.add(1500//16)
        read = slices if changed and not tracked else update
        require(sent["reads"] == sum(9*min(3000-16*i, 16) for i in read), "unexpected material reads")
        require(sent["slices"] == len(update), "unnecessary or missing slices")
        reused = sum(not update.intersection(range(4*(a//64)-1, 4*(a//64)+5))
                     for a, _ in pages & prior_pages)
        require(got["reused"] == reused and got["rebuilt"] == len(pages)-reused
                and got["pages"] == len(pages), "mesh invalidation error")
        prior_slices, prior_pages, old_rev = slices, pages, expected_rev
    require(releases == 2 and changes == 2 and serial == 0, "missing teardown or edits")


def check_audits(end, edits):
    ticks = int(end["ticks"])
    # The final slice in each cycle has 72 positions. A coincident write can absorb one audit.
    scans = ticks//4
    budget = 144*scans - 72*(scans//188)
    writes = {int(d["clock"]) for d in edits if int(d["reads"])}
    overlaps = sum(t%4==0 for t in writes)
    require(budget-144*overlaps <= int(end["auditReads"]) <= budget
            and int(end["quiet"]) == ticks-scans-len(writes)+overlaps, "audit budget or idle reads")


def verify(lines, stream=False):
    tx, rx, views = [], [], []
    tracked = []
    runs = 1 if stream else 2
    stages = ("install", "cut", "verify", "patch", "cut", "patch")
    if stream:
        stages = ("verify", "cut", "patch")
    completed = opened = saved = charts = releases = 0
    world = active = state = None
    scans, seams, motion = {k: [] for k in (FULL, OPEN)}, set(), {FULL: set(), OPEN: set()}
    windows = list(range(-1476, 1499, 128))
    for line in lines:
        if stream and (msg := re.search(r"\bCOLUMN_(BASELINE|DIRTY|WATCH_END) (.*)", line)):
            tracked.append((msg[1],dict(re.findall(r"(\w+)=([^ ]+)",msg[2].strip()))))
        elif stream and (msg := re.search(r"\bCOLUMN_(TX|RX|RX_LEAVE) (.*)", line)):
            (tx if msg[1] == "TX" else rx).append({k: int(v) for k, v in re.findall(r"(\w+)=(-?\d+)", msg[2])})
        elif start := START.search(line):
            mode, key = start.groups()
            require(opened == saved and opened < runs and (
                (opened == 0 and mode == ("reopening" if stream else "creating"))
                or (opened == 1 and mode == "reopening" and key == world)), "wrong save or run order")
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
                state = OPEN if active == "cut" or (active == "verify" and not stream) else FULL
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
                views.append((y, int(data["blocks"]), data["move"] == "true"))
                if opened == runs and y in windows:
                    scans[state].append((y, int(data["triangles"])))
            elif event == "MOTION":
                t = int(data["t"])
                hole = state == OPEN
                travel = float(data["sweepDz"])
                require(state and t >= 0 and data["blocks"] == state[0] and data["hole"] == state[2] and
                        data["hitDz"] == ("-1" if hole else "1") and
                        (abs(travel + 2.35) < 1e-8 if hole else -1.6 < travel < -.3), "unmatched sweep")
                if opened == runs and completed in ((2, 3) if stream else (3, 4)):
                    motion[state].add(t)
            elif event == "RELEASE":
                require(not active and completed == (len(stages) if opened == runs else 2)
                        and data == dict(reason="command", tickets="0"), "unexpected stop or leaked tickets")
                releases += 1
            else:
                raise ValueError(f"failure or unknown event {event}")
    require(charts == saved == opened == releases == runs and seams == {-64, 64}, "incomplete run or seam check")
    for kind, expected in ((OPEN, 96036), (FULL, 96032)):
        require([y for y, _ in scans[kind]] == windows and
                sum(n for _, n in scans[kind]) == expected, "incomplete coverage")
        require(len(motion[kind]) >= 20 and max(motion[kind]) >= 120, "missing moving samples")
    if stream:
        if tracked:
            require([k for k,_ in tracked] == ["BASELINE","DIRTY","DIRTY","WATCH_END"],
                    "missing baseline, unexpected source refresh or missing teardown")
            start, cut, patch, end = [d for _, d in tracked]
            require(start["reads"] == end["fullReads"] == "27000" and start["slices"] == "188"
                    and start["hash"] == FULL[3] and end["slices"] == end["dirty"] == "0",
                    "unexpected full scan or source residency")
            for edit, action, expected in ((cut,"cut",OPEN), (patch,"patch",FULL)):
                require(edit["action"] == action and edit["reads"] == "144" and edit["repaired"] == "0"
                        and edit["changed"] == "1" and edit["hash"] == expected[3], "bad source edit")
            check_audits(end, (cut,patch))
        check_stream(tx, rx, views, bool(tracked))
    return f"24 windows x 2, 96036/96032 triangles, {len(motion[OPEN])}/{len(motion[FULL])} sweep times"


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--stream", action="store_true", help="check the third run with material windows")
    parser.add_argument("logs", nargs="+", type=Path)
    try:
        args = parser.parse_args()
        print("PASS", verify((line for path in args.logs for line in path.read_text(
            encoding="utf-8", errors="replace").splitlines()), args.stream))
    except (OSError, KeyError, ValueError) as error:
        parser.exit(1, f"FAIL {error}\n")
