#!/usr/bin/env python3
"""Read the same blackstone top face in registered T12 views. See flex-tile-light.md."""
import argparse
from math import hypot, radians, tan
from pathlib import Path

from PIL import Image


def samples(lamp):
    # Camera coordinates relative to the surface centre in both shots. Start
    # with a conservative screen-space box. Inclusion uses a ray-plane test.
    cx, cy, cz = 2.3, 3.1, 3.0
    distance = hypot(cx, cy + 0.6, cz)
    h = hypot(cx, cz)
    f = 360 / tan(radians(57/2))
    dx, dy, dz = -cx/distance, -(cy + 0.6)/distance, -cz/distance
    rx, rz = cz/h, -cx/h
    ux, uy, uz = -rz*dy, rz*dx-rx*dz, rx*dy
    for y in range(180, 450):
        b = (359.5 - y) / f
        t = -cy / (dy + b*uy)
        for x in range(500, 780):
            a = (x - 639.5) / f
            px, pz = cx + (dx + a*rx + b*ux)*t, cz + (dz + a*rz + b*uz)*t
            if max(abs(px), abs(pz)) >= 0.41:
                continue
            # An opaque neighbour in front of the sample can cover only the
            # east or south side from this view. Find the first crossed edge.
            if lamp in ("east", "south"):
                east, south = (0.5-px)/(cx-px), (0.5-pz)/(cz-pz)
                if min(east, south)*cy <= 1 and (east < south) == (lamp == "east"):
                    continue
            yield x, y


def mean(path, points):
    with Image.open(path) as image:
        if image.format != "PNG" or image.size != (1280, 720):
            raise ValueError(f"{path} must be an original 1280×720 PNG")
        rgb = image.convert("RGB")
    channels = zip(*(rgb.getpixel(p) for p in points))
    return ",".join(f"{sum(c)/len(c):.1f}" for c in channels)


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("skin", type=Path)
    p.add_argument("native", type=Path)
    p.add_argument("--lamp", choices=("west", "east", "north", "south"))
    args = p.parse_args()
    points = list(samples(args.lamp))
    count = {"east": 5345, "south": 2650}.get(args.lamp, 7995)
    if len(points) != count:
        raise ValueError(f"Unregistered mask {len(points)} / {count}")
    print(f"pixels={count} skin={mean(args.skin, points)} native={mean(args.native, points)}")


if __name__ == "__main__":
    main()
