"""离线按交付体积渲染静帧。材质为原版方块的近似取色，不读取游戏资源。"""

import argparse
import hashlib
import json
import os
import subprocess
import numpy as np

from build import tool, WORK, DATA, ROOT, sha256
from src import palette, lighting
from src.views import VIEWS

PREVIEW = ROOT / "previews"


def load():
    WORK.mkdir(exist_ok=True)
    meta = json.loads((DATA / "volume.json").read_text(encoding="utf-8"))
    if sha256(DATA / meta["file"]) != meta["sha256"]:
        raise ValueError("校验码不符，停止出图")
    palette.write_colors(WORK / "colors.txt", meta["palette"])
    return meta


def trace(camera, meta, w, h, spp, cache=False):
    args = camera.args(w, h, spp)
    exe = tool("trace")
    colors = WORK / "colors.txt"
    key = meta["sha256"] + args + sha256(colors) + sha256(ROOT / "src/trace.cpp")
    filename = "pixels-" + hashlib.sha256(key.encode("ascii")).hexdigest()[:20] + ".bin"
    path = WORK / filename
    if not cache or not path.is_file() or path.stat().st_size != 32 * w * h:
        env = os.environ.copy()
        env.setdefault("OMP_NUM_THREADS", "4")
        subprocess.run(
            [exe, DATA / meta["file"], colors, path], input=args.encode("ascii"), check=True, env=env
        )
    pixels = np.fromfile(path, "<f4").reshape(h, w, 8)
    if not cache:
        path.unlink()
    return pixels


def picture(meta, name, w, h, spp, cache=False, camera=None, mode=None):
    if camera is None:
        camera = VIEWS[name]
    raw = trace(camera, meta, w, h, spp, cache)
    return lighting.develop(raw, camera, meta, mode or name)


def save(image, path):
    path.parent.mkdir(parents=True, exist_ok=True)
    image.save(path, quality=93, subsampling=0, optimize=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("views", nargs="*", help="指定机位，省略时生成整套")
    parser.add_argument("--draft", action="store_true", help="低采样小图，只写到 build/draft")
    parser.add_argument("--cache", action="store_true", help="缓存光照通道供调色复查")
    args = parser.parse_args()
    meta = load()
    folder = WORK / "draft" if args.draft else PREVIEW
    for name in args.views or [
        "storm",
        "front",
        "oblique",
        "underside",
        "heads",
        "inside",
        "vault",
        "core",
    ]:
        if name in ("inside", "core", "vault"):
            w, h = 2400, 1350
        elif name == "storm":
            w, h = 3000, 2000
        elif name == "underside":
            w, h = 2640, 1680
        elif name == "heads":
            w, h = 2500, 1360
        elif name in ("side", "mouth"):
            w, h = 1800, 1800
        else:
            w, h = 2400, 1680
        spp = 10 if name in ("storm", "heads", "inside", "vault") else 6
        if args.draft:
            w, h, spp = w // 2, h // 2, 2
        image = picture(meta, name, w, h, spp, args.cache)
        save(image, folder / (name + ".jpg"))


if __name__ == "__main__":
    main()
