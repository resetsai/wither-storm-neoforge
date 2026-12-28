"""引爆前的完整躯壳。上缘是一道向后掠的长台，向腹面分级收束。

以 Y 控制横跨，以 XZ 不等宽砌柱决定断层。用局部坐标施工，南为 +Z。
"""

from math import sin, cos
from random import Random
import numpy as np

# 高度、半宽、脊线 X、前缘 Z、背缘 Z。以肩下和中腹两次内收打破直锥面。
SECTIONS = (
    (-665, 108, 26, 241, -47),
    (-604, 236, 22, 353, -196),
    (-496, 385, 16, 412, -269),
    (-414, 438, 0, 564, -287),
    (-327, 543, 6, 623, -319),
    (-205, 602, 11, 655, -370),
    (-154, 705, -7, 650, -435),
    (47, 875, 13, 644, -513),
    (178, 985, 17, 590, -580),
    (217, 945, 6, 587, -588),
    (343, 983, 5, 613, -641),
    (459, 1101, -15, 625, -702),
    (655, 1295, -16, 543, -752),
    (795, 1382, 0, 440, -810),
    (919, 1415, -5, 374, -843),
    (991, 1518, -21, 269, -878),
    (1123, 1535, -34, 194, -883),
    (1183, 1502, -26, 147, -906),
    (1236, 1496, -18, 95, -928),
    (1254, 1542, 6, 54, -918),
    (1326, 1492, 10, -48, -898),
    (1433, 1438, 19, -164, -843),
    (1500, 1375, 7, -232, -795),
)
ROOM_Y = 320
UNDERSIDE_TIP = (-43, -819, -35)


def lattice(rng, a, b):
    edges = [a]
    while edges[-1] < b:
        edges.append(edges[-1] + rng.choice([32, 40, 48, 56, 64, 64, 72, 80, 88, 104]))
    return np.array(edges, dtype=int)


def field(x, z):
    """每根柱的占用高度。顶脊厚度与背面在输入资料中无标尺，可在这里调整。"""
    table = np.array(SECTIONS)
    levels = np.arange(-660, 1501, 20)
    y = levels[None, None, :]
    rx, xc, front, back = (np.interp(y, table[:, 0], col) for col in table.T[1:])
    u = x[:, None, None]
    v = z[None, :, None]
    # 切线不完全对称，两角有不同的平顶长度，右上角有内折。
    width = (
        rx
        + 21 * np.sin(y * 0.015 + v * 0.007)
        + 20 * np.cos(v * 0.013 - y * 0.004)
        - (u > 0) * (y > 1010) * (y < 1220) * 68
    )
    fraction = np.abs((u - xc) / width)
    ridge = (front + back) * 0.5
    lean = np.clip((y + 390) / 870, 0, 1) * np.minimum(1.0, fraction) ** 1.65
    ridge = ridge - lean * 179 + 42 * np.sin(u * 0.0036 + y * 0.0022)
    # 正、背两面的层叠沟槽。厚实中央脊沿阶梯前伸，两端薄。
    bulge = (
        52 * np.cos(u * 0.008 + y * 0.004)
        + 14 * np.sin(u * 0.022 - y * 0.002)
        + 16 * np.sin(u * 0.031 + y * 0.006)
    )
    depth = (front - back) * 0.5 + bulge
    depth = depth - 74 * lean
    # 中央脊、两条次脊与斜沟沿岩体上推。几次水平退台错开竖向断层。
    rib = np.abs(u - 128 * np.sin(y * 0.0032) - 0.16 * y)
    reach = 133 * np.clip((684 - rib) / 470, 0, 1)
    reach += 72 * np.exp(-(((rib - 777) / 164) ** 2))
    reach -= 60 * np.exp(-(((rib - 459) / 93) ** 2))
    reach *= np.clip((y + 265) / 438, 0, 1)
    rise = np.round((y + 100 * np.sin(u * 0.0045) - 0.13 * u) / 208)
    ledge = 0.34 * (rise * 208 - y - 100 * np.sin(u * 0.0045) + 0.13 * u)
    ridge = ridge + 0.52 * reach + 0.38 * ledge
    depth += 0.48 * reach + 0.55 * ledge
    depth *= 1 - 0.14 * np.clip((y - 440) / 635, 0, 1)
    occ = fraction**3.7 + np.abs((v - ridge) / depth) ** 3.2 <= 1
    # 脊线保持宽而钝，避免尖刺。斜向起伏把大平面分成几段。
    crest = (
        1375
        - 0.046 * u
        + 37 * np.sin(u * 0.0053)
        + 24 * np.sin(v * 0.009 + u * 0.002)
        - 0.24 * np.abs(v + 588 + 57 * np.sin(u * 0.003))
    )
    occ &= y < crest
    return levels, occ


def mantle(box):
    rng = Random(3605)
    xe = lattice(rng, -1696, 1696)
    ze = lattice(rng, -1120, 820)
    levels, occ = field((xe[1:] + xe[:-1]) / 2, (ze[1:] + ze[:-1]) / 2)
    base = ("obsidian", "obsidian", "blackstone", "obsidian", "obsidian", "coal", "blackstone")
    for ix, iz in zip(*np.nonzero(occ.any(axis=2))):
        first, last = np.flatnonzero(occ[ix, iz])[[0, -1]]
        if last - first < 2:
            continue
        x, X = map(int, xe[ix : ix + 2])
        z, Z = map(int, ze[iz : iz + 2])
        # 高度按一簇一簇的巨石升降。保留很少的零碎小片。
        terrace = round(16 * sin(x * 0.019 + z * 0.029) + 11 * cos(x * 0.052 - z * 0.017))
        bottom = int(levels[first]) - rng.randrange(6, 49, 6) + terrace
        top = int(levels[last]) + rng.randrange(4, 34, 6) + terrace
        if top > 752:
            band = round(24 * sin(x * 0.003) + 17 * cos(x * 0.008))
            top = 82 * round((top - band) / 82) + band + round(terrace * 0.28)
        top = min(1485, max(top, bottom + 42))
        mat = rng.choice(base)
        box(mat, x, bottom, z, X, top, Z)
        # 横裂缝处稍许外探，断口上方或下方的垂面出现局部冷色窄边。
        n = rng.randint(1, 3)
        for j in range(n):
            h = rng.randint(42, 172)
            if j == 0:
                y = bottom + rng.randint(10, 66)
            elif j == 1:
                y = max(bottom, top - h - rng.randint(2, 95))
            else:
                y = rng.randint(bottom, top - 1)
            if y >= top:
                continue
            a, b = rng.randint(3, 19), rng.randint(4, 19)
            m = rng.choice(base + ("plate",))
            box(m, x - a, y, z - b, X + b, min(y + h, top), Z + a)
            if rng.random() < 0.17:
                box("coal", x - a - 6, y + 1, z - b - 6, X + b + 4, min(y + 11, top + 2), Z + a + 5)
        weathering(box, x, bottom, z, X, top, Z, ix, iz)
        # 比整柱小一档的断层纹，所有碎片都伸入本柱。
        for cap in (-1, 1):
            if rng.random() < 0.61:
                continue
            w, d = rng.randint(12, X - x), rng.randint(12, Z - z)
            u, v = rng.randint(x, X - w), rng.randint(z, Z - d)
            lo, hi = (
                (bottom - rng.randint(8, 49), bottom + 4)
                if cap < 0
                else (top - 4, min(1494, top + rng.randint(6, 29)))
            )
            box(rng.choice(base), u, lo, v, u + w, hi, v + d)

    upper_shelves(box)
    # 右侧高台前缘先后退、再外挑。错开三道短切口，保留其后的暗面。
    box("air", 1465, 1068, -900, 1620, 1168, 8)
    box("air", 1418, 1084, -810, 1510, 1150, -33)
    box("air", 1368, 1096, -471, 1430, 1138, -11)
    box("blackstone", 1301, 1140, -530, 1448, 1167, -361)
    box("obsidian", 1332, 1063, -608, 1480, 1089, -462)
    box("coal", 1361, 1083, -584, 1428, 1098, -511)
    # 上台地，实心而宽的顶面达到 Y=1499。
    for x, y, z, X, Y, Z in (
        (-983, 1204, -763, -550, 1420, -445),
        (-905, 1392, -746, -606, 1451, -477),
        (-881, 1432, -686, -664, 1472, -520),
        (-843, 1460, -655, -729, 1500, -552),
        (-787, 1460, -720, -683, 1482, -602),
        (-953, 1368, -624, -819, 1469, -486),
    ):
        box("obsidian", x, y, z, X, Y, Z)
    # 两处外臂上方的悬挑，根部从盖板下接出。
    box("obsidian", 440, -306, 142, 653, -127, 442)
    box("coal", 575, -284, 216, 670, -182, 425)
    box("blackstone", -652, -286, 74, -469, -139, 307)
    box("obsidian", -687, -243, 103, -603, -163, 290)
    # 腹下结节把细臂的根部收在一起。
    for x, z, w, b in (
        (-223, 131, 104, -585),
        (-107, -95, 123, -609),
        (89, 93, 111, -670),
        (225, 234, 105, -584),
        (-320, 17, 112, -491),
        (246, -107, 112, -534),
    ):
        box("blackstone", x - w, b, z - w, x + w, -295, z + w)
        box("obsidian", x - w + 18, b - 31, z - w + 9, x + w - 4, b + 35, z + w - 24)


def underside(box):
    """腹缘延续主躯的层状断口，向两侧展开成与臂根相接的宽面。"""
    cx, origin, cz = UNDERSIDE_TIP
    rng = Random(32199)
    # 各列的底面随横向距离退让。近中央的厚台错开，避免出现独立悬垂的细肢。
    edges = (-215, -184, -131, -106, -73, -47, 4, 43, 78, 119, 160, 198)
    depths = (-215, -176, -148, -109, -75, -54, -12, 38, 83, 119, 162, 212)
    for x, X in zip(edges, edges[1:]):
        for z, Z in zip(depths, depths[1:]):
            u = (x + X) / 2
            v = (z + Z) / 2
            rho = (((u - cx - 4) / 211) ** 2 + ((v - cz) / 217) ** 2) ** 0.5
            if rho > 1.10:
                continue
            n = rng.choice((-15, -8, -6, 0, 4, 12, 14))
            bottom = origin + round(235 * rho**1.06) + n
            bottom = max(origin + 5, min(bottom, -585))
            m = rng.choice(("obsidian", "obsidian", "blackstone", "coal", "blackstone"))
            box(m, x, bottom, z, X, -530, Z)
            # 间歇的冷色薄边，仅占一部分柱面。
            if rng.random() < 0.27:
                box("plate", x + 3, bottom - 3, z + 2, X - 4, bottom + 5, Z - 5)
            elif rng.random() < 0.3:
                box("obsidian", x - 4, bottom + 9, z - 4, X + 5, bottom + 25, Z + 3)
    # 最后一级沿腹面略向西偏。前后两片在不同高度止住，保留宽钝的黑石底面。
    box("blackstone", cx - 20, origin, cz - 20, cx + 19, origin + 87, cz + 16)
    box("obsidian", cx - 28, origin + 7, cz - 15, cx + 3, origin + 35, cz + 24)
    box("obsidian", cx - 10, origin + 11, cz - 28, cx + 26, origin + 91, cz - 2)
    box("coal", cx + 11, origin + 16, cz + 2, cx + 32, origin + 65, cz + 19)


def weathering(box, x, low, z, X, high, Z, ix, iz):
    """在柱面嵌入断续的小片黑石。细纹与原版方块一并导出。"""
    rng = Random(1971 + int(ix) * 7001 + int(iz) * 3103)
    tint = ("obsidian", "obsidian", "blackstone", "coal", "plate")
    for sign in (-1, 1):
        # 正反两面片理。斜缝逐层错两至四格，局部折回。
        v = Z if sign > 0 else z
        for _ in range(3 if high - low > 198 else 1):
            y0 = rng.randint(low + 2, high - 19)
            u0 = rng.randint(x + 4, X - 9)
            length = rng.randint(2, 5)
            m = rng.choice(tint)
            d = rng.randint(1, 5)
            step = rng.choice((-4, -3, -2, 2, 3, 4))
            for j in range(length):
                y = y0 + j * 8
                u = u0 + j * step
                if y >= high - 2 or u < x + 1 or u > X - 4:
                    break
                a, b = sorted((v - sign * 4, v + sign * d))
                box(m, u, y, a, min(X, u + rng.randint(5, 19)), min(y + 9, high), b)
                d = max(1, d + rng.randint(-2, 2))
        # 台面以及腹面保留一小片剥落色差，厚度不到一层大砌柱。
        for _ in range(3):
            u = rng.randint(x, X - 14)
            k = rng.randint(z, Z - 14)
            a, b = (
                (low - rng.randint(1, 4), low + 3) if sign < 0 else (high - 3, high + rng.randint(1, 5))
            )
            box(
                rng.choice(tint),
                u,
                a,
                k,
                min(X, u + rng.randint(8, 25)),
                b,
                min(Z, k + rng.randint(7, 32)),
            )


def upper_shelves(box):
    """几道连续外挑的长台地，沿 X 方向错层生长。"""
    rng = Random(9075)
    # 中央与左右台肩分开，不把整条隆起拉成贯穿躯体的直线。
    for x0, x1, height, z0, fall, retreat in (
        (-1445, -556, 1270, -302, 50, 13),
        (-1083, 346, 1326, -244, 16, 52),
        (123, 1355, 1247, -230, -41, 69),
        (-1197, -73, 1061, 22, 51, 84),
        (-762, 716, 984, 309, -38, 190),
        (713, 1286, 974, 91, -35, 179),
        (-633, 317, 766, 510, 72, 116),
        (-361, 469, 545, 633, 14, 89),
        (-441, 216, 173, 689, -90, 103),
    ):
        x = x0
        while x < x1:
            X = min(x + rng.randint(58, 137), x1)
            t = (x - x0) / (x1 - x0)
            z = round(z0 - retreat * abs(x / 1024) ** 1.32 + 46 * sin(t * 6.1))
            y = height + round((fall * t + 19 * cos(t * 6.7)) / 22) * 22
            d = rng.randint(80, 151)
            a = rng.randint(7, 39)
            m = rng.choice(("obsidian", "blackstone", "obsidian", "coal"))
            box(m, x, y - d, z - 331, X, y, z + a)
            box("coal", x - 5, y - d + 5, z - 126, X + 2, y - d + 16, z + a + 7)
            if X - x > 33 and rng.random() < 0.42:
                box("blackstone", x + 14, y - 33, z - 94, X - 6, y + 19, z + a - 12)
            x = X


def tunnel(box, turn):
    """从四个口向外穿过壳层。侧壁有碎裂台阶，中央留实底与玩家净空。"""

    def p(m, u, y, v, U, Y, V):
        y += ROOM_Y
        Y += ROOM_Y
        if turn == 0:
            box(m, u, y, v, U, Y, V)
        elif turn == 1:
            box(m, v, y, -U, V, Y, -u)
        elif turn == 2:
            box(m, -U, y, -V, -u, Y, -v)
        else:
            box(m, -V, y, u, -v, Y, U)

    rng = Random(143 + turn)
    start = 456 if turn % 2 else 386
    end = (856, 980, 649, 982)[turn]
    # 由内壁接到外廊，近洞口略为展开。南侧保留较高的裂口。
    neck = 380 if turn % 2 else 359
    edge = Random(941 + turn)
    for v in range(neck, start, 9):
        V = min(v + 9, start)
        reach = (start - v) / (start - neck)
        w = 31 + round(8 * reach) + edge.randint(-1, 2)
        h = 36 + round((86 if turn == 0 else 11) * reach) + edge.randint(-2, 2)
        p("air", -w, 0, v, w, h, V)
        p("air", -w + 7, h, v, w - 9, h + 6, V)
        for sign in (-1, 1):
            a, b = sorted((sign * w, sign * (w + 6)))
            for y in range(0, h, 13):
                p(
                    edge.choice(("blackstone", "obsidian", "plate", "crying")),
                    a,
                    y,
                    v,
                    b,
                    min(h, y + 13),
                    V,
                )
    for v in range(start, end + 188, 16):
        w = rng.randint(27, 42)
        h = rng.randint(32, 55)
        p("air", -w, 0, v, w, h, v + 16)
        p("air", -w + 11, h, v, w - 11, h + 7, v + 16)
    p("obsidian", -30, -14, start, 30, 0, end)
    for v in range(start, end - 16, 12):
        p(rng.choice(("coal", "blackstone", "obsidian")), -24, -3, v, 24, 0, v + 12)
        for sign in (-1, 1):
            x = sign * rng.randint(18, 23)
            p("crying", x - 2, -2, v, x + 2, 0, v + 11)
            if rng.random() < 0.21:
                p("light", x - 1, -2, v, x + 1, 0, v + 3)


def assemble(box):
    mantle(box)
    underside(box)
    # 实心暗岩托住整个地台。凿到内壁背面，四角留实，两道切口交叠。
    # 地层、洞壁和穹顶由 sanctum 在此基础上覆盖，桥的四个出口由 tunnel 接出。
    box("coal", -483, 177, -411, 483, 858, 409)
    box("air", -348, ROOM_Y, -359, 348, ROOM_Y + 483, 359)
    box("air", -380, ROOM_Y, -348, 380, ROOM_Y + 483, 348)
    # 穹顶板从各自的起伏底面连续生长至局部 Y=507 以上。
    # 内侧留到它们的共同实心层，避免低处被一层不相连的主躯岩片盖住。
    box("air", -350, ROOM_Y + 483, -338, 353, ROOM_Y + 507, 338)
    for turn in range(4):
        tunnel(box, turn)
