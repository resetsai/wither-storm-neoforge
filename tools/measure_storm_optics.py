#!/usr/bin/env python3
"""Measure registered, unscaled 1280×720 optical captures described in flex-storm-light.md."""
import argparse
from math import hypot, radians, tan
from pathlib import Path

from PIL import Image, ImageStat


def capture(path):
    with Image.open(path) as frame:
        if frame.format != "PNG" or frame.size != (1280, 720):
            raise ValueError(f"{path}: expected unscaled 1280×720 PNG")
        return frame.convert("RGB")


def field(broad, spine, candidate):
    sums = [[0, 0, 0] for _ in range(3)]
    frames = [capture(path).tobytes() for path in (broad, spine, candidate)]
    a, b, c = frames
    for i in range(0, len(a), 3):
        if b[i] - b[i + 1] >= 80 or min(b[i:i+3]) > 197 or min(c[i:i+3]) > 197:
            continue
        r, g, blue = a[i] - b[i], a[i + 1] - b[i + 1], a[i + 2] - b[i + 2]
        if max(abs(r), abs(g), abs(blue)) < 12:
            continue
        x = i // 3 % 1280
        numerator = r*(c[i] - b[i]) + g*(c[i + 1] - b[i + 1]) + blue*(c[i + 2] - b[i + 2])
        denominator = r*r + g*g + blue*blue
        for slot, valid in enumerate((True, 220 <= x < 395, 840 <= x < 1050)):
            if valid:
                sums[slot][0] += 1
                sums[slot][1] += numerator
                sums[slot][2] += denominator
    for region, (n, num, den) in zip(("whole", "west", "east"), sums):
        value = f"{num/den:.4f}" if den else "undefined"
        print(f"FIELD region={region} pixels={n} relative={value}")


def wall(dark, lit):
    # Fixed world camera (96,205,1192) looking towards (76,208,1203), vertical FOV 74°.
    a, b = capture(dark), capture(lit)
    f = 360 / tan(radians(37))
    axis = hypot(20, 3, 11)
    right = hypot(11, 20)
    for distance in (8, 12, 16):
        x, y, z = 76.446 + distance - 96, 208.294 - 205, 1203 - 1192
        w = (-20*x + 3*y + 11*z)/axis
        u = round(640 + (-11*x - 20*z)/right*f/w)
        v = round(360 - (60*x + 521*y - 33*z)/(axis*right)*f/w)
        box = (u-8, v-8, u+9, v+9)
        off, on = (ImageStat.Stat(frame.crop(box)).mean for frame in (a, b))
        delta = [round(y-x, 1) for x, y in zip(off, on)]
        print(f"WALL offset={distance} pixel={u},{v} deltaRGB={delta}")


def actor(old, candidate, restored):
    # 1:1 pull, adult husk on the middle axis, frozen at age 77.
    # An exact return to the first frame is required to rule out a moving camera.
    a, b, c = (capture(path) for path in (old, candidate, restored))
    if a.tobytes() != c.tobytes():
        raise ValueError("Old-renderer control moved during the comparison")
    def fmt(rgb):
        return ",".join(f"{v:.1f}" for v in rgb)

    for area, box in (("husk", (572, 358, 582, 413)), ("clear_core", (603, 371, 623, 386)),
                      ("field", (723, 384, 743, 414))):
        before, after = (ImageStat.Stat(frame.crop(box)).mean for frame in (a, b))
        change = max(abs(j-i) for i, j in zip(before, after))
        print(f"CORE area={area} before={fmt(before)} after={fmt(after)} maxDiff={change:.3f}")
        if area == "husk":
            if min(i-j for i, j in zip(before, after)) < 80:
                raise ValueError("Opacity change did not reveal the actor at this recorded pixel")
        elif change > 2:
            raise ValueError(f"Unoccluded {area} changed in this view")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    modes = parser.add_mutually_exclusive_group(required=True)
    modes.add_argument("--field", type=Path, nargs=3, metavar=("BROAD", "SPINE", "CANDIDATE"))
    modes.add_argument("--wall", type=Path, nargs=2, metavar=("OFF", "ON"))
    modes.add_argument("--actor", type=Path, nargs=3, metavar=("OLD", "CANDIDATE", "RESTORED"))
    opt = parser.parse_args()
    if opt.field:
        field(*opt.field)
    elif opt.actor:
        actor(*opt.actor)
    else:
        wall(*opt.wall)
