"""两条外臂和六条腹臂。分段使用近方形截面，在折角内用暗芯接合。"""

import json
from math import sin, cos, radians
from pathlib import Path
from random import Random
import numpy as np
from .geometry import Frame, unit

DESIGNS = json.loads(Path(__file__).with_suffix(".json").read_text(encoding="utf-8"))


def rect(r, ratio):
    return -r, -r * ratio, r, r * ratio


def sculpt(design, group):
    points = np.array(design["points"], dtype=float)
    if (
        points.ndim != 2
        or points.shape[0] < 2
        or points.shape[1] != 4
        or not np.isfinite(points).all()
        or (points[:, 3] <= 0).any()
    ):
        raise ValueError(f"{design['id']} 至少需要两个含正半宽的控制点")
    side = np.array([0.0, 0.0, 1.0])
    rng = Random(1031 + sum(map(ord, design["id"])))
    core, plates = [], []
    for n, (p, q) in enumerate(zip(points, points[1:])):
        delta = q[:3] - p[:3]
        length = np.linalg.norm(delta)
        forward = unit(delta)
        if abs(np.dot(side, forward)) > 1 - 1e-10:
            # 初段沿 Z 或下一段恰好平行于上一截面横轴时，改用最远离前向的坐标轴。
            side = np.eye(3)[np.argmin(np.abs(forward))]
        side = unit(side - np.dot(side, forward) * forward)
        top = np.cross(forward, side)
        turn = radians(design["roll"] + sin(0.61 * n) * 5.5)
        axis = cos(turn) * side + sin(turn) * top
        frame = np.column_stack((axis, np.cross(forward, axis), forward))
        grid = 3 if p[3] > 90 else (2 if p[3] > 26 else 1)
        a = Frame(p[:3], frame, group, grid)
        b = Frame(p[:3], frame, group, grid)
        r, s = p[3], q[3]
        last = n + 2 == len(points)
        ratio = rng.uniform(0.91, 1.045)
        # 转折处两段内芯交叠。最后一段保留平口的细方梢。
        a.taper(
            "void",
            -r * 0.28,
            length + (2 if last else s * 0.28),
            rect(0.82 * r, ratio),
            rect(0.82 * s, ratio),
        )
        start = 0 if n == 0 else 0.048 * r
        end = length if last else length - 0.056 * s
        b.taper("obsidian", start, end, rect(r, ratio), rect(s, ratio))
        # 材质以冷黑为主，关节间只留少量不规则块面。
        for f in range(4):
            count = 16 if r > 48 else 6
            for k in range(count):
                t = rng.uniform(0.02, 0.89)
                T = min(t + rng.uniform(0.032, 0.188), 0.985)
                u = rng.uniform(-0.94, 0.48)
                U = min(0.975, u + rng.uniform(0.11, 0.41))
                m = rng.choice(("coal", "blackstone", "obsidian", "obsidian", "coal", "obsidian"))
                inner = 0.92
                outer = 1 + rng.choice((0.0, 0.013, 0.019, 0.032))

                def patch(time):
                    h = r + (s - r) * time
                    if f == 0:
                        return u * h, inner * h * ratio, U * h, outer * h * ratio
                    if f == 1:
                        return u * h, -outer * h * ratio, U * h, -inner * h * ratio
                    if f == 2:
                        return inner * h, u * h * ratio, outer * h, U * h * ratio
                    return -outer * h, u * h * ratio, -inner * h, U * h * ratio

                b.taper(m, t * length, T * length, patch(t), patch(T))
        core.append(a.result())
        plates.append(b.result())
    return np.concatenate(core + plates)
