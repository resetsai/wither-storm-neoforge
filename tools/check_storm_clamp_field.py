#!/usr/bin/env python3
"""Verify a fresh disposable trial with early obstacles or simultaneous supports."""
import argparse
from pathlib import Path
import re

from check_storm_clamp import fields, load, markers, require, trace


def check(text):
    pair, beam = "55, 219, 1168", "70, 219, 1168"
    require("[showcase] creating Showcase-" in text and "[showcase] reopening " not in text,
            "Use a new test save")
    require(not re.search(r"/flex storm clamp (prime|press)\b", text), "Expected rehearsal only")
    require(not re.search(r"\b(?:FLEX_TENDRIL_HELD|STORM_SUPPLY|STORM_CLAMP_READ)\s", text),
            "Unexpected material transfer or read ticket")
    start = re.split(r"\[minecraft/MinecraftServer\]: (?:\[Not Secure\] )?\[Dev\] JAW_FIELD_BEGIN\s*$", text, flags=re.M)
    require(len(start) == 2, "Start one bounded experiment after loading the test site")
    before, text = start
    previous = len(list(fields(before, "STORM_CLAMP_START")))
    require(markers(text) == ["JAW_PAIR_SAFE", "JAW_LATE_SAFE", "JAW_BEAM_SAFE", "JAW_FIELD_END"],
            "Missing server-side block witnesses")
    blocked = "邻近试件受力，松口"
    trace(text, [(1, "BRUSH", 0, 30, blocked), (1, "PINCH", 1, 19, "REVOKED"),
                 (1, "CLEAR", 0, 30, "CLEAR"), (1, "BRUSH", 0, 30, blocked)])
    primary, second = .13317412075124857, .15656891387447547
    limits = list(fields(text, "STORM_CLAMP_LIMIT"))
    require(len(limits) == 2, "Wrong number of additional supports")
    for row, (requested, stop) in zip(limits, [(primary, second), (.012, primary)]):
        require(row["head"] == "1" and row["kind"] == "BRUSH"
                and abs(float(row["requested"]) - requested) < 1e-8
                and abs(float(row["stop"]) - stop) < 1e-8, f"Wrong first contact {row}")
    expected = [(pair, 24, second), (pair, 24, primary), (beam, 1, .012), (beam, 1, primary)]
    for row, (at, height, stop) in zip(fields(text, "STORM_CLAMP_START"), expected, strict=True):
        require(row["at"] == at and int(row["height"]) == height and abs(float(row["stop"]) - stop) < 1e-8,
                f"Changed target or stop {row}")
        if row["mode"] != "PINCH":
            require(row["lower"] == "-", "Neighbour received an extraction witness")
    end = list(fields(text, "STORM_CLAMP_END"))[1]
    require(primary < float(end["gape"]) < 1, "Late slab was noticed only after closing")
    shots = re.findall(r"\[showcase\] VIEW (ValidJaw\w+) fps=\d+ (pos=.*?)$", text, re.M)
    views = dict(shots)
    require(len(views) == len(shots) == 6, "Missing or repeated camera samples")
    for angle in ("Top", "Gate"):
        require(views["ValidJawShort" + angle] == views["ValidJawLong" + angle], "Beam comparison moved")
        for item in ("Pair", "Short", "Long"):
            name = "ValidJaw" + item + angle
            require(name in views and "Saved screenshot as " + name + ".png" in text, f"Missing {name}")
    print(f"CLAMP_NEIGHBOURS_OK prior={previous} pair=0.156569 revoked=19 gap=0.012 extended=0.133174 paid=0")


def reseat(text):
    require("[showcase] creating Showcase-" in text and "[showcase] reopening " not in text,
            "Use a new test save")
    require(markers(text) == ["BRACE_ALL_SAFE", "BRACE_INTERVENTION_SAFE"], "Lost material witnesses")
    require("邻近试件先受力或同时受力，不能拆取" in text, "Prime was not refused")
    require(not re.search(r"\b(?:FLEX_TENDRIL_HELD|STORM_SUPPLY|STORM_CLAMP_READ)\s", text),
            "Unexpected material transfer or read ticket")
    limits = list(fields(text, "STORM_CLAMP_LIMIT"))
    require(len(limits) == 3 and all(int(row["bearings"]) == 2 and row["kind"] == "BRUSH"
            and abs(float(row["stop"]) - .15656891387447547) < 1e-8 for row in limits),
            "Two simultaneous non-target bearings expected")
    ends = list(fields(text, "STORM_CLAMP_END"))
    require([(row["age"], row["stop"], row["result"]) for row in ends] ==
            [("48", "BRUSH", "多处受阻，松口"), ("39", "BRUSH", "REVOKED")], "Unexpected release")
    require(abs(float(ends[0]["gape"]) - .15656891387447547) < 1e-8, "Second stop passed first")
    braces = list(fields(text, "STORM_CLAMP_BRACE"))
    require(len(braces) == 2 and all(row["at"] == "55, 219, 1168" and row["age"] == "30"
            and abs(float(row["stop"]) - .15656891387447547) < 1e-8 for row in braces),
            "Missing or mistimed second attempts")
    starts = list(fields(text, "STORM_CLAMP_START"))
    require(len(starts) == 2 and all(row["at"] == "55, 219, 1168" and row["lower"] == "-" for row in starts),
            "Moved the selected post or created a debit candidate")
    require(abs(float(ends[1]["gape"]) - .24156891387447547) < 1e-8,
            "Pushed forward again after revocation")
    measurements = re.findall(
        r"STORM_STAGE t=(\d+) op=status [^\n]*实收 0 格[^\n]*夹咬 1 号头 [^\n]*开度 ([.\d]+)", text)
    start = re.findall(r"STORM_STAGE t=(\d+) op=clamp 夹咬 1 号头 · 多处相向支撑，只试力", text)
    require(len(start) == 2 and len(measurements) == 5, "Expected two trials and five server snapshots")
    readings = [(int(t) - int(start[i // 4]), round(float(value), 4))
                for i, (t, value) in enumerate(measurements)]
    require(readings == [(24, .1566), (38, .2416), (48, .1566), (72, 1), (68, 1)],
            f"Unexpected server clock or pose {readings}")
    samples = re.findall(r"\[showcase\] VIEW (Brace\w+) fps=\d+ (pos=.*?)$", text, re.M)
    require([name for name, _ in samples] == ["BraceFirst", "BraceLift", "BraceLast", "BraceFree"]
            and len(set(camera for _, camera in samples)) == 1, "Expected four shots at a fixed camera")
    for name, _ in samples:
        require("Saved screenshot as " + name + ".png" in text, "Missing " + name)
    print("CLAMP_BRACE_OK bearings=2 hold=30 release=48 revoked=39 paid=0")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("log", type=Path)
    parser.add_argument("--reseat", action="store_true", help="check flex-clamp-reseat.txt instead")
    args = parser.parse_args()
    (reseat if args.reseat else check)(load(args.log))
