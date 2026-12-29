"""Check both sides of one explicit exterior corner in a Showcase log."""
import argparse
from pathlib import Path
import re


def check(ok, why):
    if not ok:
        raise ValueError(why)


def audit(text):
    parts = re.split(r"\[showcase\] \d+ /say FOLD_(\w+)\s*$", text, flags=re.MULTILINE)
    cases = ["FLAT", "CONVEX", "HIDDEN"]
    check(parts[1::2] == cases, "incomplete replay")
    check("op=stop" in text and " quit" in text and "Stopping volume presentation" not in text, "unclean stop")
    check("accepted=false" not in text and "FLEX_TENDRIL_PAUSE" not in text, "pending receipt")
    check(" op=lift " in parts[2] and " op=corner " not in parts[2], "implicit extension")
    check(" op=corner " in parts[4] and " op=corner " not in parts[6] and "第二面" in parts[6], "blocked corner")
    front = {(x, 247, 1304) for x in range(50, 53)}
    folded = front | {(52, 247, z) for z in range(1305, 1307)}
    history = re.findall(r"op=status .*?实收 (\d+) 格", parts[0])
    check(history, "missing baseline")
    initial = int(history[-1])
    ids = set()
    for case, part, expected, marker in zip(cases, parts[2::2], [front, folded, set()], ["KEEP", "EMPTY", "WHOLE"], strict=True):
        check(re.search(r"\[CHAT\] .+ FOLD_" + marker + r"$", part, flags=re.MULTILINE), marker)
        paid = re.findall(r"FLEX_TENDRIL_HELD id=([\da-f-]+) group=12 source=([-\d, ]+) material=", part)
        rows = re.findall(r"STORM_SUPPLY receipt=([\da-f-]+) group=12 pos=([-\d, ]+) accepted=true 实收 (\d+) 格", part)
        check(len(rows) == len(expected) and paid == [(uid, xyz) for uid, xyz, _ in rows], case + " debit")
        check({tuple(map(int, xyz.split(", "))) for uid, xyz in paid} == expected, case + " beyond seam")
        for uid, xyz, count in rows:
            check(uid not in ids and int(count) == initial + len(ids) + 1, "duplicate credit")
            ids.add(uid)
        if expected:
            check(rows[-1][1] == "52, 247, 1304", "lost aim point")
        print(case, len(rows))
    print("FOLD baseline", initial, "new", len(ids))


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("log", type=Path)
    audit(parser.parse_args().log.read_text(encoding="utf-8"))
