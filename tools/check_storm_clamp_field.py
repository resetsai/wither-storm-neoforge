#!/usr/bin/env python3
"""Verify a single flex-clamp-neighbours.txt run in a fresh disposable save."""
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


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("log", type=Path)
    check(load(parser.parse_args().log))
