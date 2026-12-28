#!/usr/bin/env python3
"""Check an integrated Create drive, its dynamic partials and the same save after reopen."""
import argparse
import math
from pathlib import Path
import re

START = re.compile(r"\[showcase\] (creating|reopening) Showcase-([0-9a-f-]{36})")
EVENT = re.compile(r"\bFLEX_(CREATE_DEMO_\w+|SHAFT_FRAME|SHAFT_MODEL|SWITCH|CORRECT)\b (.*)")
END = "ThreadedAnvilChunkStorage (workshop): All chunks are saved"


def require(ok, message):
    if not ok:
        raise ValueError(message)


def verify(lines):
    opened = saved = 0
    world = rig = None
    phases = [[], []]
    partials = [set(), set()]
    steps, checks, switches = [], [], []
    tags = []
    for line in lines:
        if start := START.search(line):
            mode, key = start.groups()
            require(opened == saved and ((opened == 0 and mode == "creating") or
                    (opened == 1 and mode == "reopening" and key == world)), "save identity or order")
            opened += 1
            world = key
        elif END in line:
            require(opened == saved+1, "unexpected save")
            saved += 1
        elif found := EVENT.search(line):
            require(opened == saved+1, "event outside fixture")
            name, text = found.groups()
            fields = dict(re.findall(r"(\w+)=([^ ]+)", text.strip()))
            if name == "SHAFT_MODEL":
                partials[opened-1].add((fields["half"], int(fields["quads"])))
                continue
            if name == "SHAFT_FRAME":
                require(fields["full"] == "37" and fields["half"] == "3" and float(fields["speedIn"]) == 16,
                        "missing shaft or motor")
                v, rev = int(fields["v"]), int(fields["rev"])
                speed, head, output, tip = (float(fields[k]) for k in ("speedOut", "in", "out", "tip"))
                require(abs(speed) == 16 and tip == output and abs(head) <= 3.142 and abs(tip) <= 3.142,
                        "invalid drive observation")
                history = phases[opened-1]
                if history:
                    before, old_rev, rpm, a, b = history[-1]
                    require(v > before and rev >= old_rev, "stale shaft frame")
                    if old_rev == rev:
                        require(rpm == speed, "direction changed without material change")
                        for rate, delta in ((16, head-a), (speed, tip-b)):
                            error = math.remainder(delta-rate*(v-before)*math.pi/600, 2*math.pi)
                            require(abs(error) < 1e-5, "phase does not match motor")
                history.append((v, rev, speed, head, tip))
                continue
            if name == "CREATE_DEMO_INSTALL":
                rig = fields["id"]
                require(opened == 1 and fields["units"] == "39" and fields["dim"] == "witherstorm:workshop",
                        "wrong drive")
            require(fields.get("id") == rig and rig is not None, f"invalid {name} or rig mismatch")
            tags.append(name)
            if name in ("CREATE_DEMO_STOCK", "CREATE_DEMO_CHECK", "CREATE_DEMO_OK", "CREATE_DEMO_REOPEN"):
                require(fields["slots"] == "60" and fields["diamonds"] == "17", "stock changed")
            if name in ("CREATE_DEMO_CHECK", "CREATE_DEMO_REOPEN"):
                require(fields["shaft"] == "39" and fields["vault"] == "3", "missing machine")
            if name == "SWITCH":
                require("at=20, 2, 2 ok=true" in text, "wrong target")
                switches.append(int(fields["version"]))
            if name == "CREATE_DEMO_AUDIT":
                steps.append((int(fields["step"]), int(fields["uses"]), float(fields["in"]), float(fields["out"]),
                              fields["lever"], fields["gear"]))
                require("aim=20, 2, 2 " in text, "wrong crosshair")
            if name == "CREATE_DEMO_CHECK":
                checks.append(int(fields["step"]))
            if name == "CREATE_DEMO_REOPEN" or (name == "CREATE_DEMO_AUDIT" and fields["step"] == "3"):
                require(49 < float(fields["yaw"]) < 51 and fields["controls"] == "5", "bend missing")
            if name == "CREATE_DEMO_REOPEN":
                require(opened == 2 and float(fields["output"]) == 16, "bad reopen")
    require(opened == saved == 2, "missing world or save")
    require(tags == ["CREATE_DEMO_INSTALL", "CREATE_DEMO_STOCK",
                     "CREATE_DEMO_AUDIT", "CREATE_DEMO_CHECK", "SWITCH",
                     "CREATE_DEMO_AUDIT", "CREATE_DEMO_CHECK", "SWITCH",
                     "CREATE_DEMO_AUDIT", "CREATE_DEMO_CHECK", "CREATE_DEMO_OK", "CREATE_DEMO_REOPEN"],
            "unexpected server order")
    require(steps == [(1, 0, 16, 16, "false", "false"), (2, 1, 16, -16, "true", "true"),
                      (3, 2, 16, 16, "false", "false")] and checks == [1, 2, 3], "bad switch outcome")
    require(partials == [{("false", 6), ("true", 6)}]*2, "missing partials")
    require(switches[0] < switches[1], "reversed switch order")
    directions = []
    for _, _, speed, _, _ in phases[0]:
        if not directions or speed != directions[-1]:
            directions.append(speed)
    require(directions == [16, -16, 16] and len(phases[0]) >= 10 and
            len(phases[1]) >= 2 and all(row[2] == 16 for row in phases[1]), "bad displayed directions")
    return f"{rig} 39 nodes, 60 slots, 17 diamonds, 16/-16/16 RPM, {len(phases[0])}+{len(phases[1])} frames"


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("logs", nargs="+", type=Path)
    try:
        args = parser.parse_args()
        print("PASS", verify(line for path in args.logs for line in path.read_text(
            encoding="utf-8", errors="replace").splitlines()))
    except (OSError, KeyError, ValueError) as error:
        parser.exit(1, f"FAIL {error}\n")
