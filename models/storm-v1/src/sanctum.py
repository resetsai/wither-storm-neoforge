"""内腔。+Z 为入口，Y=0 过桥，立方核心与五束护臂使用局部坐标。

按 e-11 的闭合拱、回卷动作和 12_Core 的体内暗部重新搭建。
路径只代表本稿选取的姿态，遮挡处的纵深和两侧出口为补绘。
"""

from math import cos, sin, sqrt, dist
from random import Random


CORE_BOUNDS = (-9, 58, -9, 9, 76, 9)
# 各条路径均为 (X, Y, Z, 半径)，从根到梢。两组拱在正面投影交叠，
# 在深度方向留空，便于单独选中。较高的一支从后方向右上方伸卷。
DEFENSE_PATHS = {
    "inner_01": (
        (-193, 0, 92, 33),
        (-187, 57, 95, 34),
        (-184, 122, 98, 29),
        (-164, 172, 92, 25),
        (-99, 217, 92, 23),
        (-48, 236, 101, 19),
        (5, 231, 104, 15),
        (48, 207, 103, 9),
    ),
    "inner_02": (
        (192, 0, 70, 32),
        (192, 48, 64, 29),
        (202, 106, 41, 25),
        (206, 152, 45, 24),
        (178, 189, 57, 22),
        (117, 193, 52, 20),
        (73, 211, 58, 18),
        (25, 224, 60, 10),
    ),
    "inner_03": (
        (-187, 0, -81, 25),
        (-171, 50, -68, 26),
        (-135, 102, -60, 23),
        (-101, 152, -54, 19),
        (-42, 178, -52, 17),
        (18, 187, -53, 9),
    ),
    "inner_04": (
        (179, 0, -126, 26),
        (179, 49, -107, 24),
        (144, 104, -95, 22),
        (94, 148, -102, 21),
        (54, 171, -111, 16),
        (4, 187, -99, 10),
    ),
    "inner_05": (
        (82, 0, -201, 30),
        (75, 51, -210, 30),
        (62, 119, -198, 27),
        (74, 177, -181, 28),
        (105, 232, -139, 24),
        (198, 268, -96, 22),
        (258, 303, -83, 18),
        (249, 346, -82, 15),
        (212, 362, -92, 12),
        (170, 369, -86, 7),
    ),
}
ROCK = ("blackstone", "coal", "obsidian", "tiles", "plate", "blackstone")
DARK = ("void", "coal", "obsidian", "blackstone")
FISSURE = ("crying", "crying", "crying", "violet", "amethyst")


def assemble(box, arm_box=None):
    """arm_box(id, material, x, y, z, X, Y, Z) 可选，默认合入内腔。"""
    _strata(box, Random(489))
    _walls(box, Random(720))
    _vault(box, Random(321))
    _heart(box, Random(640))
    for j, (name, path) in enumerate(DEFENSE_PATHS.items()):

        def emit(m, x, y, z, X, Y, Z, key=name):
            # 根部直接贴着地表起砌，移开一组时不从地板带走一块。
            if arm_box is None:
                box(m, x, max(0, y), z, X, Y, Z)
            else:
                arm_box(key, m, x, max(0, y), z, X, Y, Z)

        _cord(emit, Random(528 + j), path)


def _local(box, side):
    """u 沿切向，v 指向洞口。"""

    def put(m, u, y, v, U, Y, V):
        if side == 0:
            box(m, u, y, v, U, Y, V)
        elif side == 1:
            box(m, v, y, -U, V, Y, -u)
        elif side == 2:
            box(m, -U, y, -V, -u, Y, -v)
        else:
            box(m, -V, y, u, -v, Y, U)

    return put


def _strata(box, rng):
    """破裂的暗岩地面。通路两侧露出来自下层的紫色晶脉。"""
    ri = rng.randint
    for j in range(10):
        r = 44 + 29 * j
        y = -124 + 11 * j
        shift = round(21 * sin(j * 0.69))
        for z in range(-r, r, 16):
            w = round(sqrt(r * r - min(z + 5, r - 1) ** 2)) + ri(-6, 7)
            box(rng.choice(DARK), -w + shift, y, z, w + shift, y + 11, min(z + 16, r))
    box("coal", -400, -17, -365, 400, -4, 365)
    for z in range(-365, 365, 13):
        for x in range(-400, 400, 31):
            X, Z = min(x + 31, 400), min(z + 13, 365)
            stone = rng.choice(ROCK)
            if sin(x * 0.017 - z * 0.045) + 0.74 * cos(x * 0.08 + z * 0.12) > 1.19:
                stone = "crying"
            box(stone, x, -4, z, X, 0, Z)
    for side, end in enumerate((386, 456, 386, 456)):
        p = _local(box, side)
        p("obsidian", -30, -14, 273, 30, 0, end)
        for v in range(285, end, 11):
            p(rng.choice(ROCK), -29, -2, v, 29, 0, min(v + 11, end))
        # 碎裂的地层形成朝向中心的暗纹，零星亮点开在石缝中。
        for _ in range(16):
            u = ri(-200, 200)
            center = ri(115, 252)
            d = ri(13, 67)
            for v in range(center, center + d, 8):
                x = u * v // 215 + ri(-4, 5)
                p("obsidian", x - 8, -2, v, x + 7, 0, v + 8)
                if ri(0, 5) == 0:
                    w = ri(1, 5)
                    p(rng.choice(FISSURE), x - w, -1, v, x + w, 0, v + 8)
                if ri(0, 25) == 0:
                    p("eyelight", x - 1, -1, v, x + 1, 0, v + 2)
        for _ in range(22):
            x = ri(-245, 245)
            if abs(x) < 48:
                continue
            z = ri(252, 326)
            w, d = ri(4, 23), ri(4, 18)
            p(rng.choice(ROCK), x - w, -4, z - d, x + w, ri(4, 24), z + d)
            p(rng.choice(DARK), x - w // 2, 0, z - d // 2, x + w // 2, ri(5, 33), z + d // 2)

    # 两级连通台面与四向踏步。台面和踏步使用同一种受侵蚀的深岩。
    for base, r in ((0, 138), (18, 88)):
        for x in range(-r, r, 12):
            s = 4 * ((max(abs(x + 6) - r + 24, 0) + 5) // 6)
            box("obsidian", x, base, -r + s, min(x + 12, r), base + 18, r - s)
        for side in range(4):
            p = _local(box, side)
            for x in range(-r + 21, r - 24, 8):
                v = r + ri(-1, 3)
                p(rng.choice(ROCK), x, base, r - 4, x + 8, base + 18, v)
                if ri(0, 2):
                    y = base + ri(1, 13)
                    p("crying", x + 1, y, v - 1, x + ri(3, 7), y + ri(1, 4), v)
                if ri(0, 4) == 0:
                    p("amethyst", x + 4, base + 15, v - 1, x + 6, base + 16, v)
            for j in range(18):
                v = r + 34 - 2 * j
                h = base + j + 1
                a, b = ri(21, 26), ri(21, 26)
                p(rng.choice(ROCK), -a, base, v, b, h, v + 2)
                p(rng.choice(("plate", "tiles", "blackstone")), -13, h - 1, v, ri(8, 17), h, v + 2)
                for sign in (-1, 1):
                    u = sign * (17 + round(2 * sin(0.72 * j + side)))
                    if ri(0, 3) == 0:
                        p("crying", u - 1, h - 1, v, u + 1, h, v + 2)
    # 损坏的边缘低矮，不挡住两侧绕行和沿中线登高。
    for side in range(4):
        p = _local(box, side)
        for _ in range(12):
            x = rng.choice((-1, 1)) * ri(31, 73)
            z = ri(136, 138)
            w = ri(2, 4)
            p(rng.choice(ROCK), x - w, 0, z - w, x + w, ri(1, 9), z + w)


def _walls(box, rng):
    """交错的方块凹壁。北壁最亮，侧向嵌入晶簇，四方出口保持真实贯通。"""
    ri = rng.randint
    tones = ("coal", "blackstone", "plate", "crying", "violet", "rose", "magenta", "pink")
    for side in range(4):
        p = _local(box, side)
        # 局部 v 的正向为远离室心，各面由洞壁向内突起。
        far = 380 if side % 2 else 359
        for u in range(-348, 348, 18):
            for j in range(27):
                y = j * 18
                if abs(u + 9) < 43 and y < (145 if side == 0 else 36):
                    continue
                t = y / 486
                bend = 64 * (abs(u + 9) / 350) ** 2.8 + 46 * t**3
                shelf = 39 * max(0, 1 - y / 76)
                wave = 12 * sin(u * 0.029 + y * 0.036 + side) + 7 * cos(
                    0.048 * u - 0.027 * y + 2 * side
                )
                v = round(far - 37 - bend - shelf + wave) + ri(-11, 10)
                # 整片构造面相互咬合，颜色在破口深处和顶端分段渐变。
                mag = 3.84 + 0.70 * sin(0.034 * u + 0.018 * y) + 0.5 * cos(0.04 * y)
                if side == 2:
                    mag += 4.7 * max(0, 1 - abs(u + 18) / 318 - abs(y - 153) / 398)
                    mag += 3.6 * max(0, 1 - abs(u + 195) / 165 - abs(y - 340) / 177)
                else:
                    mag += 1.6 * max(0, 1 - abs(u - 67) / 155 - abs(y - 207) / 280)
                n = max(0, min(len(tones) - 1, round(mag + rng.uniform(-0.8, 0.8))))
                p(tones[n], u, y - 3, v, u + 18, y + 15, far)
                if side == 2 and abs(u - 5) + abs(y - 110) * 0.62 < 67 + 8 * sin(y * 0.11):
                    # 洞口以品红玻璃覆在光源前，远处仍看得到方块边界。
                    p("eyelight", u, y - 3, v, u + 18, y + 15, v + 2)
                    p("glass", u, y - 3, v - 2, u + 18, y + 15, v)
                elif ri(0, 31) == 0:
                    d = ri(3, 9)
                    p("crying", u + 1, y - 1, v - d, u + 17, y + 13, v + 2)
                    p("violet", u + 2, y + 1, v - d - 1, u + 15, y + 10, v - d)
                    p("eyelight", u + 4, y + 3, v - d - 2, u + ri(6, 12), y + ri(5, 10), v - d - 1)
                elif ri(0, 4) == 0:
                    p(tones[max(0, n - 1)], u + 5, y + 6, v - ri(3, 15), u + 16, y + 15, v + 3)


def _vault(box, rng):
    """向南开口的破碎穹顶。避开运动中的长臂，近处压暗画缘。"""
    ri = rng.randint
    for x in range(-350, 350, 19):
        for z in range(-338, 338, 26):
            y = round(463 + 17 * sin(0.017 * x) + 8 * cos(0.029 * z) + ri(-12, 11))
            m = rng.choice(("plate", "crying", "blackstone", "obsidian", "coal"))
            if x > 70 and z < 28 and ri(0, 5):
                m = rng.choice(("magenta", "violet", "rose", "crying"))
            box(m, x, y, z, x + 19, 507 + ri(0, 14), z + 26)
            if z > 131 and ri(0, 2) == 0:
                box("obsidian", x, y - ri(37, 102), z, x + 16, y + 1, z + 24)


def _curve(knots):
    """Catmull-Rom 路径，末项为该截面半径。"""
    nodes = [knots[0], *knots, knots[-1]]
    for i in range(1, len(nodes) - 2):
        p, a, b, q = nodes[i - 1 : i + 3]
        n = 2 + int(dist(a, b) / 6)
        for j in range(n):
            t = j / n
            yield tuple(
                v + 0.5 * t * ((w - u) + t * ((2 * u - 5 * v + 4 * w - z) + t * (3 * (v - w) + z - u)))
                for u, v, w, z in zip(p, a, b, q)
            )
    yield knots[-1]


def _cord(emit, rng, knots):
    """截面以宽大的暗色方棱为主，小片翻起的外层产生台阶状剪影。"""
    for j, (x, y, z, r) in enumerate(_curve(knots)):
        x, y, z = round(x), round(y), round(z)
        w = round(r + 1.4 * sin(j * 0.65))
        h = round(0.79 * w)
        d = round(0.93 * w)
        emit("void", x - w, y - h, z - d, x + w, y + h, z + d)
        emit("void", x - h, y - w, z - d, x + h, y + w, z + d)
        # 与厚实的暗芯交叠，离梢部越近，外翻鳞片的大小越小。
        m = rng.choice(("obsidian", "void", "void", "coal", "void", "void"))
        if j % 3 == 2:
            # 折角上竖起的小方块来自同一束，不与邻臂搭桥。
            k = max(3, w // 3)
            u = round(0.73 * w * sin(j * 0.61))
            v = round(0.65 * w * cos(j * 0.83))
            emit(
                rng.choice(("coal", "obsidian", "void")),
                x + u - k,
                y + v - k,
                z + d - 2,
                x + u + k,
                y + v + k,
                z + d + k,
            )
        if j % 3 != 1:
            u = rng.choice((-1, 1)) * (w - 1)
            k = max(3, round(0.46 * w))
            emit(m, x + u - k, y - k, z - h, x + u + k, y + k, z + h)
        if j % 3 == 1:
            emit(m, x - h, y - h, z - d - 2, x + h, y + h, z + d + 2)


# 一面 16×16，外沿另加一格包边。六面均为普通原版方块，内部实心。
_PANEL = (
    "ooRhhOoOOOhhoRoo",
    "ohhRoorrroorRhhO",
    "RhwOoRrrrROoOwhR",
    "oRoooBBBBBBoooRo",
    "hoorBQQQQQQBrooh",
    "OoRBQSSSSSSQBRoO",
    "orBBQSrrSASQBBro",
    "OoBBQSrrSSSQBBoO",
    "ooBBQSSSSASQBBoo",
    "orBBQSVSSVSQBBro",
    "OoRBQSSSSSSQBRoO",
    "hoorBQQQQQQBrooh",
    "oRoooBBBBBBoooRo",
    "RhwOoRrrrROoOwhR",
    "OhhRoorrroorRhhO",
    "ooRhhOoOOOhhoRoo",
)
_INK = {
    "o": "orange",
    "O": "honey",
    "R": "red",
    "r": "red",
    "h": "warm",
    "w": "white",
    "B": "blackstone",
    "Q": "quartz",
    "S": "purpur",
    "A": "amethyst",
    "V": "violet",
}


def _heart(box, rng):
    """方形黑曜石高台，最后一段从四面以一格进深的岩阶登上去。"""
    box("obsidian", -47, 36, -47, 47, 58, 47)
    for side in range(4):
        p = _local(box, side)
        for x in range(-45, 44, 5):
            for y in range(37, 56, 5):
                if rng.randrange(3) == 0:
                    p("crying", x, y, 46, x + 4, y + 3, 47)
                    if rng.randrange(5) == 0:
                        p("amethyst", x + 1, y + 1, 46, x + 2, y + 2, 47)
        for j in range(22):
            p("blackstone" if j % 4 == 0 else "obsidian", -7, 36, 68 - j, 7, 37 + j, 69 - j)
        for _ in range(24):
            u, v = rng.randint(-44, 42), rng.randint(10, 43)
            p(rng.choice(("coal", "crying", "blackstone")), u, 57, v, u + 3, 58, v + 3)
    # 远离核心的台阶保持暗色，台顶近景可见斑驳的黑曜石纹块。
    for _ in range(180):
        u, v = rng.randint(-46, 43), rng.randint(-46, 43)
        box(
            rng.choice(("coal", "blackstone", "crying", "obsidian")),
            u,
            57,
            v,
            u + rng.randint(1, 4),
            58,
            v + rng.randint(1, 4),
        )
    for side in range(4):
        p = _local(box, side)
        for _ in range(146):
            u, v = rng.randint(-70, 68), rng.randint(48, 82)
            p(rng.choice(("crying", "coal", "plate", "obsidian")), u, 35, v, u + 3, 36, v + 3)
        for _ in range(205):
            u, v = rng.randint(-115, 114), rng.randint(92, 133)
            p(rng.choice(("crying", "coal", "plate", "obsidian")), u, 17, v, u + 4, 18, v + 4)
    box("orange", *CORE_BOUNDS)
    for j, row in enumerate(_PANEL):
        for i, code in enumerate(row):
            m = _INK[code]
            x, y, z = i - 8, 74 - j, j - 8
            for side in range(4):
                _local(box, side)(m, x, y, 8, x + 1, y + 1, 9)
            top = {"o": "honey", "O": "warm", "h": "quartz", "S": "light"}.get(code, m)
            box(top, x, 75, z, x + 1, 76, z + 1)
            box(m, x, 58, z, x + 1, 59, z + 1)
