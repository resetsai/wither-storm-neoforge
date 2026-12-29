#!/usr/bin/env python3
"""Check the two integrated-client logs from the live V1 middle-eye trial."""
from pathlib import Path
from collections import defaultdict
import argparse
import re

from check_storm_draft import records, require


def verify(first, reopened, stock=None):
    world = re.search(r"\[showcase\] creating (Showcase-[0-9a-f-]+)", first)
    require(world and "[showcase] reopening " + world.group(1) in reopened, "wrong save")
    for event in ("EYE_REAL", "EYE_TARGET_SAFE", "EYE_COLD"):
        require("[Dev] " + event in first, event)
    for event in ("EYE_STILL_COLD", "EYE_WOUND_FOUND"):
        require("[Dev] " + event in reopened, event)

    def optics(log):
        states = [s for s in records(log, "STORM_EYE") if s.get("head", "1") == "1"]
        sequence = [(int(s["absent"]), int(s["area"]), int(s["trip"])) for s in states]
        seen = [s for s in records(log, "STORM_EYE_VIEW") if s.get("head", "1") == "1"]
        views = [(int(s["area"]), int(s["trip"])) for s in seen]
        for s in states + seen:
            require((s["active"] == "true") == (int(s["trip"]) == 0), "wrong latch state")
        return sequence, views

    damage, before = optics(first)
    restored, after = optics(reopened)
    require(damage == [(36, 24, 0), (37, 25, 0), (44, 25, 0), (45, 25, 8)], "core " + str(damage))
    require(before[0] == (0, 0) and (24, 0) in before and (25, 0) in before and before[-1] == (25, 8), "client injury")
    require(after[0] == (25, 8), "cold client briefly relit")
    require(reopened.index("STORM_EYE_VIEW") < reopened.index("EYE_STILL_COLD"), "no cold state")
    require(len(re.findall("STORM_STAGE t=\\d+ op=draft ", first)) == 1, "unexpected second grant")
    actors = defaultdict(list)
    for row in records(first, "DRAFT_ACTOR"):
        actors[row["tag"]].append(row)
    moves = list(records(first, "STORM_DRAFT_ECHO"))
    start, stop = (s["t"] for s in list(records(first, "STORM_EYE"))[::3])
    require(moves and max(m["t"] for m in moves) <= stop, "force after bore")
    require(len(set((m["id"], m["t"]) for m in moves)) == len(moves), "repeated impulse")
    ends = list(records(first, "STORM_DRAFT_END"))
    require(len(ends)==1 and int(ends[0]["applications"])==len(moves), "wrong cancellation count")
    first_clear = re.search(r"STORM_EYE_VIEW revision=\d+ area=24 trip=0 active=true", reopened)
    require(first_clear and "op=draft " not in reopened[:first_clear.start()], "unauthorized restart")

    def pulls(tag):
        samples = actors[tag]
        ids = {s["id"] for s in samples}
        require(len(ids) == 1 and samples[-1]["t"] >= stop + 20, tag + " identity")
        return [m for m in moves if m["id"] in ids]

    gains = {}
    for tag in ("edge", "opposite", "axis"):
        values = pulls(tag)
        require(any(m["t"] < start and float(m["gain"]) == 1 for m in values), "no baseline " + tag)
        gains[tag] = [float(m["gain"]) for m in values if start < m["t"] < start + 5]
        require(gains[tag], "no edge sample " + tag)
    require(min(gains["edge"]) < .45 and min(gains["opposite"]) == min(gains["axis"]) == 1, "wrong sector")
    require(pulls("iron"), "missing item impulse")
    iron = actors["iron"]
    require(all(i["item"] == "4" and i["kind"] == "item.minecraft.iron_ingot" for i in iron), "stack changed")
    require(max(i["speed"][1] for i in iron) > 0 > iron[-1]["speed"][1], "no fall after release")
    require(int(iron[-1]["age"]) - int(iron[0]["age"]) == iron[-1]["t"] - iron[0]["t"], "age reset")
    stop_wall = {x["t"] - start for x in moves if start - 4 <= x["t"] <= start}
    require(stop_wall == {-4, -1, 0}, "wall does not stop the beam or removal did not release it")
    require(first.count("该眼已失能") >= 2, "unauthorized shot or draft")
    require(reopened.count("该眼已失能") >= 3 and reopened.count("当前动作还在过渡") + reopened.count("该眼已失能") >= 5, "unauthorized restart")
    def includes(sequence, expected):
        iterator = iter(sequence)
        for sample in expected:
            require(sample in iterator, "missing " + str(sample) + " in " + str(sequence))
    includes(restored, [(44,25,8), (37,25,8), (36,24,0), (0,0,0), (1296,1296,16),
                        (396,396,16), (360,360,0), (0,0,0), (9,1,8), (0,0,0)])
    require(all(m[2]==8 for m in restored[:restored.index((36,24,0))]), "false restore")
    require("[Dev] EYE_STRIKE_ABORTED" in reopened and "STORM_STRIKE head=1" in reopened
            and "result=已取消" in reopened, "strike was not interrupted")
    require((1296, 16) in after and (396, 16) in after and (360, 0) in after and after[-1] == (0, 0), "client repair")
    if stock is not None:
        require("[showcase] reopening " + world.group(1) in stock and "path=position_color" in stock,
                "wrong fallback world or pipeline")
        observed, view = optics(stock)
        includes(observed, [(9,1,8), (0,0,0), (1296,1296,16), (0,0,0)])
        includes(view, [(1,8), (0,0), (1296,16), (0,0)])
        require(stock.count("该眼已失能") >= 2, "blocked by something other than the eye")
        require(len(re.findall(r"STORM_STAGE t=\d+ op=draft ", stock)) == 2, "stock restart")
        require("STORM_LIGHT_COMPAT shader=position_color" in stock, "missing conventional beam")
    print("Eye masks", damage, restored)
    print("Pressure", gains, "last item vy", round(iron[-1]["speed"][1], 4))


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("first", type=Path)
    parser.add_argument("reopened", type=Path)
    parser.add_argument("stock", nargs="?", type=Path)
    args = parser.parse_args()
    verify(args.first.read_text(), args.reopened.read_text(), args.stock.read_text() if args.stock else None)
