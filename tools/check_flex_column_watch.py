#!/usr/bin/env python3
"""Check the live 3,000-ring mutation, silent edit and eviction replay."""
import re
import sys
from pathlib import Path
from check_flex_column import FULL, SAVED, check_audits, require


def verify(lines):
    events = {}
    saved = False
    for line in lines:
        require("FLEX_COLUMN_FAIL" not in line and "FLEX_COLUMN_VIEW_FAIL" not in line, "probe failed")
        if SAVED in line:
            saved = True
        match = re.search(r"\b(?:FLEX_)?COLUMN_(\w+) (.*)", line)
        if match:
            events.setdefault(match[1], []).append(dict(re.findall(r"(\w+)=([^ ]+)", match[2].strip())))
    require(saved, "missing height dimension save")
    require([(r["action"], r["hash"]) for r in events["OK"]] ==
            [("install", FULL[3]), ("patch", FULL[3])], "fixture lifecycle")
    install, restored = events["BASELINE"]
    require(install["strict"] == "true" and restored["strict"] == "false" and
            all(e["hash"] == FULL[3] and e["reads"] == "27000" for e in events["BASELINE"]), "source baseline")
    evict, = events["EVICT"]
    end, = events["WATCH_END"]
    require(evict["loaded"] == evict["tickets"] == end["dirty"] == end["slices"] == "0" and
            end["fullReads"] == "81000", "unexpected full scan, unload failure or leak")
    require(events["RELEASE"] == [{"reason": "command", "tickets": "0"}], "probe release")
    check_audits(end, events["DIRTY"])

    # Real block positions, deltas in the byte palette. Four neighbouring chunks meet at (48,32).
    corners = [(47,31), (48,31), (47,32), (48,33)]
    changes = [(48,36,33,-1), (48,36,33,1)]
    changes += [(x,36,z,d) for d in (3,-3) for x,z in corners]
    changes += [(48,1499,33,-2), (48,1499,33,2), (48,0,33,-1), (48,0,33,1)]
    require(len(events["DIRTY"]) == len(changes), "missing ordinary updates")
    checksum = int(FULL[3], 16)
    for i, ((x,y,z,delta), d) in enumerate(zip(changes, events["DIRTY"])):
        offset = (y+1500)*9+(z-31)*3+x-47
        checksum = (checksum + delta * pow(31,26999-offset,2**32)) % 2**32
        require(int(d["hash"],16) == checksum and d["changed"] == "1" and
                int(d["blocks"]) == (23999 if i in (0,10,12) else 24000) and
                int(d["stone"]) == max(0,4-abs(i-5)), "source material differs")
        require(int(d["reads"]) == (0 if i==12 else 72 if y==1499 else 144) and
                int(d["repaired"]) == int(i==12), "wrong dirty or recovery scan")
    silent, = events["SILENT"]
    latency = int(events["DIRTY"][12]["clock"])-int(silent["clock"])
    require(silent["marked"] == "false" and 0 < latency <= 4*188, "silent edit not recovered in one sweep")

    tx, rx, view = events["TX"], events["RX"], events["VIEW"]
    require(len(tx)==20 and len(rx)==len(view)==18 and
            events["RX_LEAVE"]==[dict(seq="18",resident="0"),dict(seq="2",resident="0")], "window lifecycle")
    sent = [s for s in tx if s["resident"]!="0"]
    expected = [(1440,10)] + [(144,1)]*10 + [(0,0),(1224,9),(72,1),(2016,14),(144,1),(144,1),(2016,14)]
    require([(int(s["reads"]),int(s["slices"])) for s in sent] == expected, "unexpected window reads")
    require([int(s["seq"]) for s in tx]==list(range(1,19))+[1,2], "stream did not restart")
    for i, (s, r, v) in enumerate(zip(sent,rx,view)):
        require(s["bytes"] == r["bytes"] and s["y"] == r["y"] == v["y"]
                and s["resident"] == r["resident"], "receipt mismatch")
        if 1 <= i <= 10:
            require(r["rebuilt"]=="2" and r["reused"]=="0", "cross-page halo stale")
        if i==11:
            require(r["rebuilt"]=="0" and r["reused"]=="2", "invisible edit rebaked pages")
        require(v["hitDz"] == ("-1" if i in (1,12,15) else "1"), "stale ray")
        require(int(v["triangles"]) == (2096 if i in (12,13) else 4100 if i in (1,15) else 4096),
                "stale visible faces")
    return f"4 chunks, 14 edits, recovery in {latency} ticks, eviction and clean re-entry"


if __name__ == "__main__":
    try:
        print("PASS", verify(Path(sys.argv[1]).read_text(encoding="utf-8",errors="replace").splitlines()))
    except (OSError, KeyError, ValueError, IndexError) as error:
        raise SystemExit(f"FAIL {error}")
