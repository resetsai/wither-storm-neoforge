"""局部有向长方体、台体 → 原版整数方块。格心采样，不保存浮点网格。"""

from math import cos, radians, sin
import numpy as np
from .palette import ID

DTYPE = np.dtype([("box", "<i2", (6,)), ("state", "u1"), ("group", "u1")])


def unit(vector):
    length = np.linalg.norm(vector)
    if not np.isfinite(length) or length < 1e-12:
        raise ValueError("无法确定方向，请检查相邻控制点是否重合")
    return vector / length


def angles(yaw, pitch, roll):
    a, b, c = map(radians, (yaw, pitch, roll))
    y = np.array([[cos(a), 0, sin(a)], [0, 1, 0], [-sin(a), 0, cos(a)]])
    x = np.array([[1, 0, 0], [0, cos(b), -sin(b)], [0, sin(b), cos(b)]])
    z = np.array([[cos(c), -sin(c), 0], [sin(c), cos(c), 0], [0, 0, 1]])
    return y @ x @ z


class Frame:
    """位置与朝向只影响烘焙。最终导出只有 XYZ 半开区间、调色板和选区。"""

    def __init__(self, origin, basis, group, grid=1):
        if type(grid) is not int or grid < 1 or not 0 <= group <= 255:
            raise ValueError("笔刷步长须为正整数，选区索引须在 0..255 内")
        self.origin = np.array(origin, dtype=float)
        self.basis = np.asarray(basis)
        if not np.allclose(self.basis.T @ self.basis, np.eye(3), atol=1e-9):
            raise ValueError("笔刷基向量须正交归一")
        self.grid = grid
        self.group = group
        self.data = []

    def world(self, pos):
        return self.origin + self.basis @ np.array(pos, dtype=float)

    def box(self, m, x, y, z, X, Y, Z):
        self.taper(m, z, Z, (x, y, X, Y), (x, y, X, Y))

    def taper(self, m, z, Z, start, end):
        """两个不同宽高的矩形间沿局部 Z 线性过渡。"""
        if z >= Z or any(x >= X or y >= Y for x, y, X, Y in (start, end)):
            raise ValueError((m, z, Z, start, end))
        corners = (
            np.array(
                [
                    [i, j, k]
                    for k, (x, y, X, Y) in ((z, start), (Z, end))
                    for i in (x, X)
                    for j in (y, Y)
                ]
            )
            @ self.basis.T
            + self.origin
        )
        q = self.grid
        if not np.isfinite(corners).all() or corners.min() < -32768 or corners.max() > 32767:
            raise ValueError("坐标超出 SVOL1LE 范围")
        lo = np.floor(corners.min(axis=0) / q).astype(int)
        hi = np.ceil(corners.max(axis=0) / q).astype(int)
        if np.min(lo) * q < -32768 or np.max(hi) * q > 32767:
            raise ValueError("取整后坐标超出 SVOL1LE 范围")
        ya = (np.arange(lo[1], hi[1]) + 0.5) * q
        za = (np.arange(lo[2], hi[2]) + 0.5) * q
        low = np.full((len(ya), len(za)), float(lo[0]))
        high = np.full_like(low, float(hi[0]))

        def plane(normal, dist, inclusive):
            # 沿世界 X 取交，局部下界含格心，上界不含。翻转法线时同时翻转开闭关系。
            a, b, c = normal
            s = dist + normal @ self.origin - b * ya[:, None] - c * za[None, :]
            if abs(a) <= 1e-12:
                low[s < -1e-9 if inclusive else s <= 1e-9] = np.inf
                return
            at = s / (a * q) - 0.5
            boundary = np.floor(at + 1e-9) + 1 if (a > 0) == inclusive else np.ceil(at - 1e-9)
            if a > 0:
                np.minimum(high, boundary, out=high)
            else:
                np.maximum(low, boundary, out=low)

        depth = self.basis[:, 2]
        plane(depth, Z, False)
        plane(-depth, -z, True)
        for i, (p, r) in enumerate(zip(start, end)):
            slope = (r - p) / (Z - z)
            sign = -1 if i < 2 else 1
            plane(sign * (self.basis[:, i % 2] - slope * depth), sign * (p - slope * z), i < 2)

        j, k = np.nonzero(low < high)
        if not len(j):
            return
        # 同一切面连续同宽的行直接合并，缩小临时笔画集。
        a, b = low[j, k], high[j, k]
        new = (np.diff(j) != 0) | (np.diff(k) != 1) | (np.diff(a) != 0) | (np.diff(b) != 0)
        first = np.r_[0, np.flatnonzero(new) + 1]
        last = np.r_[first[1:] - 1, len(j) - 1]
        Y = lo[1] + j[first]
        v = np.empty(len(first), DTYPE)
        v["box"] = (
            np.column_stack((a[first], Y, lo[2] + k[first], b[first], Y + 1, lo[2] + k[last] + 1)) * q
        )
        v["group"] = self.group
        v["state"] = ID[m]
        self.data.append(v)

    def result(self):
        return np.concatenate(self.data) if self.data else np.empty(0, DTYPE)
