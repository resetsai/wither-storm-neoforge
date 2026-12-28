#!/usr/bin/env python3
"""Verify the bounded flame experiment and print per-setting medians and ranges."""
import collections
import statistics
import re
import sys
from pathlib import Path


def main():
    grouped = collections.defaultdict(list)
    for line in Path(sys.argv[1]).read_text(errors="replace").splitlines():
        if "FLAME_TRIAL " not in line:
            continue
        row = dict(re.findall(r"(\w+)=([\w-]+)", line.split("FLAME_TRIAL ", 1)[1]))
        key = (row.pop("fixture"), int(row.pop("power")), row.pop("grief"), row.pop("cancel"), row.pop("capped"))
        values = {k: int(v) for k, v in row.items()}
        if values["start"] != 1 or values["detonate"] != int(key[3] == "false"):
            raise ValueError(f"Unexpected event path for {key}")
        if (key[0] == "obsidian" or key[2:4] != ("true", "false")) and values["lost"]:
            raise ValueError(f"Unexpected damage to {key}")
        if (key[3] == "true" or (key[4] == "true" and key[2] == "false")) and values["fire"]:
            raise ValueError(f"Unwanted fire for {key}")
        if values["total"] != (288 if key[0] in ("wood", "stone") else 10000):
            raise ValueError(f"Unexpected fixture size for {key}")
        grouped[key].append(values)
    expected = {(fixture, power, "true", "false")
                for fixture in ("wood", "stone", "wall") for power in (4, 6, 8, 10, 12)}
    expected.update({("obsidian", 12, "true", "false"),
                     ("wood", 12, "false", "false"), ("wood", 12, "true", "true")})
    expected = {key + (capped,) for key in expected for capped in ("false", "true")
                if capped == "false" or key[1] >= 8}
    if set(grouped) != expected:
        raise ValueError(f"Unexpected matrix {set(grouped) ^ expected}")
    for key in sorted(grouped):
        rows = grouped[key]
        if sorted(r["rep"] for r in rows) != [1, 2, 3, 4, 5]:
            raise ValueError(f"Missing or duplicate sample for {key}")

        def field(name):
            values = [r[name] for r in rows]
            return f"{statistics.median(values)}[{min(values)}..{max(values)}]"

        print(*key, "n=5", f"total={rows[0]['total']}",
              *(f"{k}={field(k)}" for k in ("lost", "front", "width", "height", "depth", "channel",
                                            "roof", "rear", "fire", "drops", "us")))


if __name__ == "__main__":
    main()
