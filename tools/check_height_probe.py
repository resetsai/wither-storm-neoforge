#!/usr/bin/env python3
"""Check the ordered server evidence across two client runs or one redacted transcript."""
import argparse
from pathlib import Path
import re
import sys

SAVED = "ThreadedAnvilChunkStorage (height_probe): All chunks are saved"
BOUNDS = "BOUNDS min=-2032 max=2031 height=4064 sections=254 packed=4064 rejected=-2033/2032"
BLOCKS = "BLOCKS markers=13 span=-1500..1500 delta=3000 extremes=-2032/2031 blocks=25 forced=2 totalSections=508"
LINES = (r"LINES token=(height-[0-9a-f]{16}) seams=-1504/1504 lamps=on/off/on lowerDiamonds=3 upperEmeralds=5 "
         r"x=15/16 inputs=0 hoppers=0 transferTicks=([0-9]+)")


def evidence(path):
    with path.open(encoding="utf-8", errors="replace") as raw:
        rows = []
        for line in raw:
            if "FLEX_HEIGHT_" in line:
                rows.append(line.partition("FLEX_HEIGHT_")[2].strip())
            elif SAVED in line:
                rows.append(SAVED)
        return rows


def check(rows, mode, token=None):
    if token is not None:
        restored = f"REOPEN token={token} restored=25 diamonds=3 emeralds=5 lamps=on/on recycled=1/1"
        if rows[:2] != [BLOCKS, restored]:
            raise ValueError("the persisted inventory and token were not verified before restart of the lines")
        rows = rows[2:]
    if len(rows) != 5 or rows[:2] != [BOUNDS, BLOCKS] or rows[-1] != SAVED:
        raise ValueError(f"{mode} has missing, extra, failed or unordered height checks")
    line = re.fullmatch(LINES, rows[2])
    if not line or (token is not None and token != line[1]):
        raise ValueError(f"{mode} lacks matching transport and power evidence")
    token = line[1]
    result = re.fullmatch(rf"OK mode={mode} token={token} tickets=0 ticks=([0-9]+)", rows[3])
    if not result or not 10 <= int(line[2]) < int(result[1]) < 300:
        raise ValueError(f"{mode} lacks timely completion or ticket release")
    return token


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("first", type=Path, help="install log or combined transcript")
    parser.add_argument("second", type=Path, nargs="?", help="verify log when given raw logs")
    args = parser.parse_args()
    first = evidence(args.first)
    if args.second:
        second = evidence(args.second)
    else:
        first, second = first[:5], first[5:]
    check(second, "verify", check(first, "install"))
    print("Height probe passed both phases, matching inventory token and 0 tickets left.")


if __name__ == "__main__":
    try:
        main()
    except (OSError, ValueError) as error:
        sys.exit(f"Height probe failed: {error}")
