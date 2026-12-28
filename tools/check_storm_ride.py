#!/usr/bin/env python3
"""Check one continuous, local, no-correction 1:1 lower-jaw run."""

import argparse
from dataclasses import dataclass
from math import dist, isfinite
from pathlib import Path
import re


def require(cond, msg):
    if not cond:
        raise ValueError(msg)


def vector(text):
    xyz = tuple(map(float, text.strip("()").split(",")))
    require(len(xyz) == 3 and all(map(isfinite, xyz)), "bad vector")
    return xyz


@dataclass
class Sample:
    age: int
    tick: int
    pos: tuple
    ground: bool
    vy: float
    mark: tuple | None
    count: int | None


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("log", type=Path)
    options = parser.parse_args()
    log = options.log.read_text(encoding="utf-8", errors="replace")
    require(log.count("FOOT_BEGIN ") == 1, "expected one drop")
    require("STORM_VIEW_READY mode=BIND origin=80, 720, 160 divisor=1" in log, "wrong origin/scale")
    require(re.search(r"STORM_SUPPORT_SCAN revision=\d+ holes=54 additions=0 ", log), "wrong material")
    _, run = log.split("FOOT_BEGIN ")
    require(len(re.findall(r"showcase\] \d+ /stormfoot\b", log)) == 1, "extra command")
    require(not re.search(r"FLEX_CORRECT|moved too (?:quickly|wrongly)", log), "movement correction")
    require("quit" in run and "BUILD SUCCESSFUL" in run, "incomplete run")
    samples = {"client": [], "server": [], "item": []}
    pattern = (r"FOOT actor=(\w+) age=(\d+) pose=(-?\d+) pos=(\([^)]+\)) ground=(\w+) "
               r"speedY=(\S+) mark=(null|\([^)]+\))(?: count=(\d+))?")
    for actor, age, tick, pos, ground, vy, mark, count in re.findall(pattern, run):
        require(actor in samples and ground in ("true", "false"), "invalid sample")
        samples[actor].append(Sample(int(age), int(tick), vector(pos), ground == "true",
                                     float(vy), vector(mark) if mark != "null" else None,
                                     int(count) if count else None))
    require(sum(map(len, samples.values())) == run.count("FOOT actor="), "corrupted sample")
    client = samples["client"]
    item = samples["item"]
    server = samples["server"]
    require(len(client) > 105 and len(server) > 105 and len(item) > 105, "missing samples")
    print("counts", {actor: len(rows) for actor, rows in samples.items()})

    def ride(rows, name):
        at = next((i for i, s in enumerate(rows) if s.ground), None)
        require(at is not None and 0 < at < 20, f"{name}: not a short real fall")
        off = next((i for i in range(at, len(rows)) if not rows[i].ground), None)
        require(off is not None, f"{name}: didn't leave")
        active = rows[at:off]
        gaps = [b.tick-a.tick for a, b in zip(active, active[1:])]
        require(len(active) > 100 and max(gaps) <= 10 and min(gaps) >= 0, f"{name}: discontinuity")
        require(all(s.mark and dist(s.pos, s.mark) < 10 for s in active), f"{name}: wrong deck")
        require(active[0].pos[1] - min(s.pos[1] for s in active) > 75, f"{name}: no descent")
        print(name, "ground", active[0].tick, active[-1].tick, "samples", len(active),
              "pose-gap", min(gaps), max(gaps), "end", rows[off].tick)
        return active, off

    deck, jump = ride(client, "client")
    cargo, release = ride(item, "item")
    require(client[jump].vy > .3 and client[jump-1].vy < 0, "jump not registered")
    require(len(client) > jump+12 and all(not row.ground and dist(row.pos[::2], client[jump].pos[::2]) < .02
                                        for row in client[jump:jump+12]), "continued carry in air")
    require(item[release].tick < 0 and item[release].pos[1] < item[release-1].pos[1], "held after invalidation")
    require(all(b.tick-a.tick == 1 for a, b in zip(cargo, cargo[1:])), "incomplete server sequence")
    peak, where = max((dist(a.mark, b.mark), b.tick) for a, b in zip(cargo, cargo[1:]))
    require(peak > 1.95 and deck[0].tick < where < deck[-1].tick, "didn't span peak")
    print("peak mark", where, round(peak, 6))

    controls = list(re.finditer(r"showcase\] \d+ (forward on|forward off|jump on|jump off)", run))
    require([m[1] for m in controls] == ["forward on", "forward off", "jump on", "jump off"], "input sequence")
    require(not re.search(r"showcase\] \d+ (?:feet|cam|lens|/)", run[:controls[-1].end()]), "second placement")
    pat = r"TRACE tick=\d+ forward=true ct=(\d+) cx=(\S+) cy=(\S+) cz=(\S+) cg=true .*? sx=(\S+) sy=(\S+) sz=(\S+)"
    linked = 0
    for hit in re.finditer(pat, run[controls[0].end():controls[1].start()]):
        linked += dist(tuple(map(float, hit.groups()[1:4])), tuple(map(float, hit.groups()[4:7]))) < 1e-4
    require(linked >= 1, "no matching server stride")
    print("stride samples matched server", linked)
    if any(s.count is not None for s in item):
        require(all(s.count == 5 for s in item), "wrong item count")
    print("RIDE_OK")


if __name__ == "__main__":
    main()
