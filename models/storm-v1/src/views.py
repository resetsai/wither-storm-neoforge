"""预览机位。所有视线、焦点和裁切面都使用体积的局部整数格坐标。"""

from dataclasses import dataclass
from math import radians, tan
import numpy as np
from .geometry import unit


@dataclass(frozen=True)
class Camera:
    eye: tuple
    target: tuple
    span: float = 0.0
    fov: float = 0.0
    up: tuple = (0, 1, 0)
    clip: tuple = (-8192, -8192, -8192, 8192, 8192, 8192)
    group: int = -1

    def basis(self):
        f = unit(np.subtract(self.target, self.eye))
        r = unit(np.cross(f, self.up))
        return np.array([r, np.cross(r, f), f])

    def project(self, p, w, h):
        x, y, z = self.basis() @ np.subtract(p, self.eye)
        span = self.span if not self.fov else 2 * z * tan(radians(self.fov) / 2)
        return np.array([w / 2 + x * h / span, h / 2 - y * h / span, z])

    def args(self, w, h, spp):
        return " ".join(
            map(
                str,
                (
                    w,
                    h,
                    *self.eye,
                    *self.target,
                    *self.up,
                    self.span,
                    self.fov,
                    *self.clip,
                    self.group,
                    spp,
                    23519,
                ),
            )
        )


VIEWS = {
    "storm": Camera((-1070, -1190, 5960), (322, 54, 80), fov=35.3, up=(-0.044, 1, 0)),
    "front": Camera((0, 0, 8000), (0, 0, 0), span=3300),
    "back": Camera((0, 0, -8000), (0, 0, 0), span=3300),
    "side": Camera((8000, 0, 506), (0, 0, 506), span=3300),
    "top": Camera((0, 9000, 506), (0, 0, 506), span=3340, up=(0, 0, -1)),
    "below": Camera((0, -9000, 506), (0, 0, 506), span=3340, up=(0, 0, 1)),
    "oblique": Camera((-2970, 2060, 5510), (454, 20, 25), span=3610),
    "high": Camera((3660, 3000, 5050), (-10, 195, 115), span=4250),
    "heads": Camera((206, -467, 2340), (0, -368, 772), fov=25),
    "underside": Camera((1290, -1870, 5060), (-14, -753, 255), fov=20.6, up=(0.068, 1, 0)),
    "mouth": Camera((177, -438, 1370), (23, -487, 900), fov=49),
    "inside": Camera((0, 388, 317), (1, 455, 0), fov=81),
    "vault": Camera((165, 491, 285), (18, 478, 0), fov=81),
    "core": Camera((-14, 379.68, 37), (0, 386, 0), fov=50),
    "section": Camera(
        (1424, 488, 2022), (0, 415, -86), span=825, clip=(-540, 145, -445, 510, 881, 153)
    ),
    "leg": Camera((-2095, 155, 1600), (-1480, -315, 228), fov=34),
    "cut": Camera((0, 360, 5000), (0, 360, 0), span=1100, clip=(-985, -176, -1024, 982, 1170, 151)),
}
