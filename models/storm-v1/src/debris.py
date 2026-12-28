"""主图里的碎块与尘粒。只在渲染期间投影，不向主模型添加游离方块。"""

from itertools import product
from random import Random
import numpy as np
from PIL import Image, ImageDraw
from .geometry import angles


def facets(c, axes, scale, camera, wh):
    """将三张朝向相机的方形面由远到近投到屏幕。"""
    w, h = wh
    pts = {
        r: camera.project(c + axes @ np.array(r) * scale, w, h)[:2] for r in product((-1, 1), repeat=3)
    }
    out = []
    for axis in range(3):
        normal = axes[:, axis]
        sign = 1 if normal @ (camera.eye - c) > 0 else -1
        corners = [(sign, a, b) for a, b in ((1, 1), (-1, 1), (-1, -1), (1, -1))]
        face = [tuple(pts[p[-axis:] + p[:-axis]]) for p in corners]
        out.append((normal * sign, face))
    return out


def field(scene, depth, camera, eyes, targets):
    h, w = depth.shape
    rng = Random(81255)
    items = []
    toward = np.array([-0.67, 0.71, 0.31])
    across = np.array([0.36, 0.48, -0.8])
    # 分布随距离扩开，体积很小，主体和三头始终留空。
    for eye, aim in zip(eyes, targets):
        a, b = np.array(eye), np.array(aim)
        for i in range(128):
            t = rng.uniform(0.085, 0.60)
            c = (1 - t) * a + t * b
            c[1] += rng.gauss(0, t * 191)
            c[2] += rng.gauss(0, t * 235)
            c[0] += rng.gauss(0, t * 142)
            size = (rng.random() ** 4 * 28 + 1.8) * (0.2 + t * 1.83)
            items.append((c, size, True))
    for i in range(226):
        a = rng.random() * 2 * np.pi
        y = rng.uniform(-895, -121)
        radius = 1263 + y * 0.84 + rng.gauss(0, 132)
        c = np.array([np.sin(a) * radius, y, np.cos(a) * radius])
        size = (rng.random() ** 5 * 20 + 2.4) * rng.uniform(0.54, 1.12)
        items.append((c, size, False))
    canvas = Image.new("RGBA", (w, h))
    ink = ImageDraw.Draw(canvas)
    # 各粒子先用真实深度筛掉背面的碎片。
    for c, size, lit in sorted(items, key=lambda e: -np.linalg.norm(e[0] - camera.eye)):
        x, y, d = camera.project(c, w, h)
        if not (0 < x < w and 0 < y < h):
            continue
        z = depth[int(y), int(x)]
        if z and z < d + size * 2:
            continue
        if any(np.linalg.norm(camera.project(eye, w, h)[:2] - [x, y]) < 0.055 * h for eye in eyes):
            continue
        axes = angles(*(rng.uniform(-43, 44) for j in range(3)))
        power = rng.uniform(0.64, 1.35)
        opacity = rng.randint(173, 252) if lit else rng.randint(139, 241)
        for n, points in facets(c, axes, size, camera, (w, h)):
            light = (0.27 + 0.66 * max(0, n @ toward) + 0.42 * max(0, n @ across)) * power
            base = (65, 46, 102) if lit else (48, 45, 82)
            col = tuple(min(255, round(v * light)) for v in base)
            ink.polygon(points, fill=(*col, opacity))
    overlay = np.asarray(canvas).astype(np.float32) / 255
    return scene * (1 - overlay[:, :, 3:4]) + overlay[:, :, :3] ** 2.2 * overlay[:, :, 3:4]
