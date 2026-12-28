#!/usr/bin/env python3
"""Read the integrated-server log. Exit nonzero on any missing stage."""
import re
import sys
from pathlib import Path


def check(ok, message):
    if not ok:
        raise SystemExit(message)


log = Path(sys.argv[1]).read_text(encoding="utf-8", errors="replace")
check(not re.search(r'walk timeout|player died in test world|moved wrongly|moved too quickly|FLEX_FAIL|FLEX_CORRECT', log),
      "Unexpected movement failure")
check(log.count("[showcase] creating Showcase-") == 1, "Expected one new save")
check(len(re.findall(r"\[showcase\] \d+ feet ", log)) == 1, "Expected one initial placement")
for material in ("iron_door", "stone_pressure_plate"):
    check(len(re.findall(r"FLEX_PLACE .+item=Block\{minecraft:" + material + r"\}.+remaining=0", log)) == 1,
          "Expected one survival placement for " + material)
data = {}
for group, key, line in re.findall(r"FLEX_(GATE|PAD|AUDIT) step=(\d+) (.+)", log):
    data.setdefault(int(key), {})[group] = line
rows = []
for step, info in sorted(data.items()):
    if "GATE" not in info or "PAD" not in info:
        continue
    a, g, p = (info[key] for key in ("AUDIT", "GATE", "PAD"))
    check(all(x in g for x in ("pair=true", "replicated=true", "intersect=false", "doors=0",
                               "survival=true", "grid=witherstorm:workshop")), f"Gate failed at {step} {g}")
    check("ground=true" in a and "held=0" in p, f"Inventory or support failed at {step}")
    x = float(re.search(r"feet=\(([-0-9.]+),", g)[1])
    angle = float(re.search(r"angle=([^ ]+)", a)[1])
    mode = (int(re.search(r"strength=(\d+)", p)[1]), "open=true" in p, "occupied=true" in g)
    version = int(re.search(r"\bv=(\d+)", g)[1])
    rows.append((step, version, x, angle, mode))
    print(step, version, round(x, 3), round(angle, 2), mode)

check(rows and rows[0][2] < 7 and rows[0][4] == (0, False, False), "Not ready")
check(any(7 < r[2] < 8 and r[4] == (15, True, False) for r in rows), "No positive plate contact")
inside = [r for r in rows if 8 < r[2] < 9 and r[4] == (0, True, True)]
check(len(inside) >= 2 and inside[-1][1] - inside[0][1] >= 20, "Hold too short")
check(max(r[3] for r in inside) > 10, "No bend")
check(rows[-1][2] > 9.3 and rows[-1][4] == (0, False, False), "No automatic reset")
check("forward=true" in log and "BUILD SUCCESSFUL" in log and "quit" in log, "Incomplete trace")
print("GATE_CLIENT PASS")
waits = []
blocked_at = None
for line in log.splitlines():
    if "FLEX_BLOCKED id=" in line:
        check(blocked_at is None and "reason=等待乘员同步" in line, line)
        blocked_at = int(re.search(r"\bv=(\d+)", line)[1])
    elif "FLEX_CLEAR id=" in line:
        check(blocked_at is not None, "Unexpected unblock")
        waits.append(int(re.search(r"\bv=(\d+)", line)[1]) - blocked_at)
        blocked_at = None
check(blocked_at is None, "Unrecovered block")
print("GATE_NO_WAIT", "FAIL" if waits else "PASS", waits)
if "--strict" in sys.argv and waits:
    raise SystemExit(2)
