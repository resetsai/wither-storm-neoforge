"""Audit the fixed-camera Minecraft captures. Optional Pillow, no images are written."""
from pathlib import Path
import sys


def load(path):
    from PIL import Image

    # Coordinates are from the 1280x720, 44-degree camera in docs/archive/logs/flex-lod.txt.
    with Image.open(path) as frame:
        if frame.size != (1280, 720) or frame.format != "PNG":
            raise ValueError(f"{path}: expected a 1280x720 PNG capture")
        roi = frame.convert("RGB").crop((110, 180, 1160, 500))
        return list(roi.get_flattened_data() if hasattr(roi, "get_flattened_data") else roi.getdata())


def sky(rgb):
    r, g, b = rgb
    return r > 135 and g > 172 and b > 218


def compare(folder, first, second):
    a, b = (load(folder / (name + ".png")) for name in (first, second))
    foreground = sum(not sky(p) for p in a)
    changed = mismatched = large = total = maximum = 0
    for p, q in zip(a, b, strict=True):
        mismatched += sky(p) != sky(q)
        if p == q:
            continue
        changed += 1
        diff = tuple(abs(x-y) for x, y in zip(p, q))
        total += sum(diff)
        large += max(diff) > 20
        maximum = max(maximum, *diff)
    mae = total / (3*len(a))
    print(f"{first} {second} foreground={foreground} skyMismatch={mismatched} "
          f"changed={changed} max={maximum} over20={large} mae={mae:.6f}")
    # Prevent an all-sky comparison from passing. This gate only applies to this scene.
    return 90000 <= foreground <= 120000 and not mismatched and mae <= .02


if __name__ == "__main__":
    root = Path(sys.argv[1]) if len(sys.argv) > 1 else Path(__file__).resolve().parents[1] / "docs/media/lod"
    pairs = [("sealfull", "seallight"), ("lodbrokenfull", "lodbrokenlight"), ("lodbrokenfull", "lodbrokenhold")]
    success = [compare(root, *pair) for pair in pairs]
    sys.exit(0 if all(success) else 1)
