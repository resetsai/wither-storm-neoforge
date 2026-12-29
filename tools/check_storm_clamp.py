#!/usr/bin/env python3
"""Cross-check independent client runs for jaw stops, receipts and cold restart."""
import argparse
from pathlib import Path
import re
import uuid


def require(ok, reason):
    if not ok:
        raise ValueError(reason)


def load(path):
    text = path.read_text(encoding="utf-8")
    require("BUILD SUCCESSFUL" in text and "[showcase] ready" in text, f"{path} incomplete")
    for problem in ("Stopping volume presentation", "Exception in server tick", "BUILD FAILED"):
        require(problem not in text, f"{path} {problem}")
    return text


def fields(text, event):
    for line in text.splitlines():
        if "Server thread/INFO]" in line and "]: " + event + " " in line:
            yield dict(re.findall(r"(\w+)=(-?\d+, -?\d+, -?\d+|[^\s]+)", line))


def markers(text):
    return re.findall(r"\[minecraft/MinecraftServer\]: (?:\[Not Secure\] )?\[Dev\] ([A-Z_]+)\s*$", text, re.M)


def spend(text, expected):
    held = list(fields(text, "FLEX_TENDRIL_HELD"))
    supply = list(fields(text, "STORM_SUPPLY"))
    require(len(held) == len(supply) == len(expected), f"Unbalanced receipts {len(held)} / {len(supply)}")
    seen = set()
    for debit, credit, (head, pos, material) in zip(held, supply, expected):
        token = uuid.UUID(debit["id"])
        require(token not in seen and token == uuid.UUID(credit["receipt"]), "Duplicate or unpaired receipt")
        seen.add(token)
        require(credit["accepted"] == "true" and debit["group"] == credit["group"] == str(10 + head * 2)
                and debit["source"] == credit["pos"] == pos
                and debit["material"] == "Block{minecraft:" + material + "}", f"Bad receipt {debit}")
    return seen


def trace(text, expected):
    starts = list(fields(text, "STORM_CLAMP_START"))
    ends = list(fields(text, "STORM_CLAMP_END"))
    retry = list(fields(text, "STORM_CLAMP_RETRY"))
    require(len(starts) == len(expected), f"Unexpected number of starts {starts}")
    require(len(ends) == sum(row[-1] is not None for row in expected), f"Wrong stop count {ends}")
    require(len(retry) == sum(row[-2] == 48 for row in expected), "Wrong number of retries")
    for start, row in zip(starts, expected):
        head, kind, needed, age, result = row
        require((int(start["head"]), start["mode"], int(start["needed"])) == (head, kind, needed),
                f"Wrong head or contact {start}")
        if result is None:
            continue
        end = ends.pop(0)
        require(start["at"] == end["target"] and start["head"] == end["head"]
                and kind == end["stop"] and end["result"] == result and int(end["age"]) == age,
                f"Unexpected outcome {start} {end}")
        if age == 48:
            again = retry.pop(0)
            require(again["at"] == start["at"] and again["required"] == start["needed"], "Retry on another post")
        if result != "REVOKED":
            require(abs(float(start["stop"]) - float(end["gape"])) < 1e-9, "Passed the stop")
        if kind == "PINCH":
            top, bottom, gape = (("-277, -279, 929", "-281, -290, 928", .16885),
                                 ("-25, -477, 1008", "-25, -573, 989", .13317412),
                                 ("304, -344, 935", "309, -355, 935", .23472))[head]
            require(start["upper"] == top and start["lower"] == bottom
                    and abs(float(start["stop"]) - gape) < 1e-5, f"Wrong source tooth {start}")


def tickets(text, expected):
    held = 0
    pairs = []
    for line in text.splitlines():
        if "STORM_CLAMP_" not in line:
            continue
        for row in fields(line, "STORM_CLAMP_READ"):
            if row["held"] == "0":
                require(held and int(row["released"]) == held, "Released the wrong columns")
                held = 0
            else:
                require(not held, "Overlapping requests")
                held = int(row["held"])
                pairs.append([int(row["head"]), held, False])
        for row in fields(line, "STORM_CLAMP_CHECK"):
            require(held and int(row["held"]) == held and int(row["head"]) == pairs[-1][0], "Stale verification")
            pairs[-1][2] |= row["verified"] == "true"
    require(not held and pairs == [[h, n, True] for h, n in expected], f"Missing column proof {pairs}")


def check(center, interrupted, cold, sides):
    post = "55, 219, 1168"
    require(markers(center) == ["CLAMP_COLD", "COLD_INTACT", "CLAMP_PRACTICE", "PREVIEW_INTACT",
            "CLAMP_WOOD", "CUT_ONCE", "CLAMP_STONE", "STONE_HELD", "STONE_PAID",
            "CLAMP_BRUSH", "BRUSH_INTACT", "CLAMP_CLEAR", "CLEAR_INTACT"], "Missing center block proofs")
    trace(center, [(1, "PINCH", 1, 30, "PREVIEW"), (1, "PINCH", 1, 30, "CUT"),
                   (1, "PINCH", 2, 48, "CUT"), (1, "BRUSH", 0, 30, "BRUSH"), (1, "CLEAR", 0, 30, "CLEAR")])
    ids = spend(center, [(1, post, "oak_log"), (1, post, "stone")])
    tickets(center, [(1, 2), (1, 2)])
    require("上、下牙对应原格未加载或已经损坏" in center and "实收 2 格" in center, "No unloaded control")
    require(markers(interrupted) == ["CLAMP_OBSIDIAN", "OBSIDIAN_INTACT", "CLAMP_CELLS", "CELLS_INTACT",
            "CLAMP_TRANSFER", "TRANSFER_INTACT", "CLAMP_TOOTH", "TOOTH_INTACT", "CLAMP_SAVED"],
            "Missing interrupted bite proofs")
    trace(interrupted, [(1, "PINCH", 0, 48, "HARD"), (1, "PINCH", 1, 20, "REVOKED"),
                        (1, "PINCH", 1, 26, "REVOKED"), (1, "PINCH", 1, 28, "REVOKED"),
                        (1, "PINCH", 1, None, None)])
    spend(interrupted, [])
    tickets(interrupted, [(1, 2)] * 4)
    require("上、下牙对应原格未加载或已经损坏" in interrupted and "holes=1" in interrupted and "holes=0" in interrupted
            and "实咬 · 开度 0.1338" in interrupted, "No rejected tooth or interrupted closure")
    opened = re.search(r"\[showcase\] creating (Showcase-[0-9a-f-]+)", interrupted)
    require(opened and "[showcase] reopening " + opened[1] in cold, "Not the same save")
    require(markers(cold) == ["CLAMP_REOPEN", "REOPEN_FULL", "NO_REPLAY", "NO_NEW_GRANT"], "Cold proof missing")
    trace(cold, [])
    spend(cold, [])
    tickets(cold, [])
    status = [line for line in cold.splitlines() if "STORM_STAGE " in line and "op=status " in line]
    require(len(status) >= 3 and all("整模 BIND" in line and "实收 0 格" in line for line in status),
            "Restart preserved a live permit")
    require(markers(sides) == ["CLAMP_LEFT", "LEFT_PAID", "CLAMP_RIGHT", "RIGHT_PAID"], "Missing side proofs")
    trace(sides, [(0, "PINCH", 1, 30, "CUT"), (2, "PINCH", 1, 30, "CUT")])
    tickets(sides, [(0, 1), (2, 1)])
    ids |= spend(sides, [(0, "-197, 277, 1089", "oak_log"), (2, "384, 206, 1095", "oak_log")])
    require(len(ids) == 4, "Reused receipt across saves")
    print("CLAMP_OK heads=3 paid=4 retry=2 revoked=3 coldReplay=0")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ("center", "interrupted", "reopened", "sides"):
        parser.add_argument(name, type=Path)
    args = parser.parse_args()
    check(*(load(path) for path in (args.center, args.interrupted, args.reopened, args.sides)))
