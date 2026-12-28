#!/usr/bin/env python3
"""Check steady flexperf host samples, including the empty-world control."""

import argparse
import math
from pathlib import Path
import re
import sys


def require(test, message):
    if not test:
        raise ValueError(message)


def bounds(value, convert=float):
    lo, hi = map(convert, value.split(".."))
    require(math.isfinite(lo) and math.isfinite(hi) and lo <= hi, f"invalid range {value}")
    return lo, hi


def check(rows, players=None):
    main, geo = rows["sample"], rows["GEOMETRY"]
    ticks, active = int(main["ticks"]), int(main["activeTicks"])
    require(main["reason"] == "stop" and main["capped"] == "false" and main["txErrors"] == "0",
            "incomplete sample, capped frames or encoding failure")
    require(ticks > 0 and active in (0, ticks) and int(main["intervals"]) > 0, "missing ticks/frames or lost rig")
    for key in ("tickMs", "frameMs"):
        p50, p95, p99 = map(float, main[key].split("/"))
        require(0 <= p50 <= p95 <= p99 < math.inf, f"bad {key} percentiles")

    online, peak = bounds(main["players"], int)
    require(online == peak and online > 0 and (players is None or online == players), "wrong or changing cohort")
    tx = [v for k, v in rows.items() if k.startswith("TX/")]
    require("TX/host" in rows and len(tx) == online, "missing or extra host/guest traffic")
    for player in tx:
        require(int(player["packets"]) == active and int(player["hidden"]) == 0 and
                0 <= int(player["baselines"]) <= active and
                (int(player["bytes"]) > 0 if active else int(player["bytes"]) == 0),
                f"{player['role']} lacks continuous observation")

    require(all(int(geo[k]) == 0 for k in ("unknownControls", "unreadyTicks", "blockedTicks")),
            "unknown motor, unready workshop or blocked motion")
    counts = {n: int(geo[f"controls{n}"]) for n in (0, 3, 5, 9)}
    require(min(counts.values()) >= 0 and sum(counts.values()) == ticks and counts[0] == ticks-active,
            "control histogram disagrees with activeTicks")
    seen = {n for n, count in counts.items() if count}
    require(bounds(geo["controls"], int) == (min(seen), max(seen)), "inconsistent control range")
    chunks, peak_chunks = bounds(geo["chunks"], int)
    blocks, peak_blocks = bounds(main["blocks"], int)
    if not active:
        require(chunks == peak_chunks == blocks == peak_blocks == 0 and main["yaw"] == "NA" and
                all(geo[k] == "NA" for k in ("poseSamples", "waveDeg", "tipX", "tipY", "tipZ", "tipSpanZ")),
                "empty control has geometry")
        return seen, False
    require(blocks > 0 and chunks == peak_chunks and chunks in (2, 4), "missing material or workshop chunks")
    require(all(n in (3, 5, 9) for n in bounds(geo["poseSamples"], int)), "invalid pose sample count")
    bounds(main["yaw"])
    low, high = bounds(geo["waveDeg"])
    require(0 <= low <= high <= 22 and (not high or 9 in seen), "invalid travelling wave")
    require(chunks != 2 or seen == {3}, "unexpected room controls")
    length = 44 if chunks == 4 else 12
    for axis in ("tipX", "tipY", "tipZ"):
        require(max(map(abs, bounds(geo[axis]))) <= 1.2*length + .001, f"invalid {axis}")
    z0, z1 = bounds(geo["tipZ"])
    span = float(geo["tipSpanZ"])
    # Both endpoints and the independent span are rounded to four decimals.
    require(span >= 0 and abs(z1-z0-span) <= .000151, "lateral span disagrees with tipZ")
    return seen, low > 0 and seen == {9} and span > .01


def budget(group):
    """Validate measurements, then report why this cohort needs a repeat before expansion."""
    m, env = group["sample"], group["ENV"]
    require("START" in group and all(env.get(k) for k in ("cpu", "renderer", "size", "render",
            "view", "simulation", "fpsCap", "processors", "java")), "missing benchmark environment")
    ticks, seconds, tps = int(m["ticks"]), float(m["seconds"]), float(m["tps"])
    heap, limit = float(m["peakHeapMiB"]), int(env["heapLimitMiB"])
    require(ticks >= 600 and 29.99 <= seconds < math.inf and abs(ticks / seconds - tps) <= .006,
            "short or inconsistent TPS sample")
    require(0 < heap <= limit, "invalid peak heap")
    sent = []
    for role, row in sorted(group.items(), key=lambda item: (item[0] != "TX/host", item[0])):
        if not role.startswith("TX/"):
            continue
        rate, size = float(row["bytesPerSec"]), int(row["bytes"])
        # Durations and TX rates are rounded independently to milliseconds and hundredths of B/s.
        require(rate >= 0 and math.isfinite(rate) and abs(rate - size / seconds) <= .006 + rate*.00051/seconds,
                "inconsistent TX rate")
        sent.append(rate)
    _, tick95, tick99 = map(float, m["tickMs"].split("/"))
    _, frame95, _ = map(float, m["frameMs"].split("/"))
    limits = {"TPS": tps < 19, "刻 P95": tick95 >= 40, "刻 P99": tick99 > 50,
              "帧 P95": frame95 > 50, "堆": heap >= .8*limit, "下行": max(sent) > 32768}
    return [reason for reason, breached in limits.items() if breached], sent


def verify(text, players=None, controls=(), wave=False, table=False):
    runs = {}
    for line in text.splitlines():
        if "BUILD FAILED" in line or "FLEX_PERF failed" in line or "FLEX_PERF rejected" in line:
            raise ValueError(line.strip())
        match = re.search(r"\bFLEX_PERF(?:_(START|ENV|TX|GEOMETRY))? phase=(\S+)", line)
        if not match:
            continue
        kind, phase = match[1] or "sample", match[2]
        row = dict(re.findall(r'(\w+)=("[^"]*"|\S+)', line[match.start():]))
        if kind == "TX":
            kind += "/" + row.get("role", "")
        group = runs.setdefault(phase, {})
        require(kind not in group, f"{phase}: repeated {kind}")
        group[kind] = row
    require(runs, "no flexperf records")
    found, moving, reports = set(), False, []
    for phase, group in runs.items():
        try:
            seen, observed = check(group, players)
            if table:
                stops, rates = budget(group)
        except (ValueError, KeyError) as error:
            raise ValueError(f"{phase}: {error}") from error
        found.update(seen)
        moving |= observed
        row = group["GEOMETRY"]
        if table:
            m = group["sample"]
            scale = "/".join(x.split("..")[0] for x in (m["players"], m["blocks"], row["chunks"], row["controls"]))
            require(all(bounds(v, int)[0] == bounds(v, int)[1] for v in (m["blocks"], row["controls"])),
                    f"{phase}: changing scale")
            sent = "/".join(f"{r:.0f}" for r in rates)
            reports.append(f"| {phase} | {scale} | {m['seconds']} | {m['tps']} | {m['tickMs']} | "
                           f"{m['frameMs']} | {m['peakHeapMiB']} | {sent} | {', '.join(stops) or '通过'} |")
            continue
        reports.append(f"{phase} ticks={group['sample']['ticks']} controls={sorted(seen)} "
                       f"chunks={row['chunks']} waveDeg={row['waveDeg']} tipSpanZ={row['tipSpanZ']}")
    require(found.issuperset(controls), f"missing control counts {sorted(set(controls)-found)}")
    require(not wave or moving, "no sustained 9-control wave with observed lateral motion")
    return reports


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("log", type=Path)
    parser.add_argument("--players", type=int)
    parser.add_argument("--require-controls", type=int, nargs="+", choices=(0, 3, 5, 9), default=[])
    parser.add_argument("--wave", action="store_true")
    parser.add_argument("--table", action="store_true", help="print Markdown rows and flag expansion limits")
    args = parser.parse_args()
    try:
        for report in verify(args.log.read_text(encoding="utf-8"), args.players, args.require_controls, args.wave, args.table):
            print(report if args.table else "PASS " + report)
    except (OSError, ValueError) as error:
        print("FAIL", error, file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
