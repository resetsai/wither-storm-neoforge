"""三枚方眼与独立上下颌。面朝 +Z，旋转基点在眼面中心，旋转单位为度。"""

from random import Random
import numpy as np
from .geometry import Frame, angles

# 左右按从南侧看向正面的画面。横距 662，中央下移 147，侧头右低左高。
POSES = (
    ("west", "左", (-331, -239, 933), (-18, 3, 13), False),
    ("middle", "中", (26, -413, 1010), (0, 0, 0), True),
    ("east", "右", (331, -293, 948), (13, 3, -11), False),
)


def upper(h, wide):
    """埋进腹面的方块颈座、头壳、眼窗。"""
    b = h.box
    rng = Random(226 + int(h.origin[0]))
    w = 101 if wide else 89
    # 厚颈逐段放大，方脸后面还有一层外挑的方块。
    b("obsidian", -w + 33, -52, -566, w - 33, 76, -302)
    b("coal", -w - 4, -61, -437, w + 4, 85, -176)
    b("blackstone", -w + 5, -84, -385, w - 5, 109, -265)
    b("obsidian", -w - 7, -55, -296, w + 7, 82, -104)
    b("void", -w + 8, -88, -226, w - 8, 24, -168)
    b("obsidian", -w, -46, -178, w, 65, 0)
    b("coal", -w + 6, 63, -195, w - 11, 73, -43)
    b("blackstone", -w + 36, 68, -220, w - 34, 81, -112)
    b("coal", -w + 4, -47, -110, w - 4, -25, -5)
    b("void", -w + 3, -56, -177, w - 3, -46, -24)
    for side in (-1, 1):

        def flank(m, x, y, z, X, Y, Z):
            if side == 1:
                b(m, x, y, z, X, Y, Z)
            else:
                b(m, -X, y, z, -x, Y, Z)

        flank("coal", w - 17, -50, -264, w + 11, 56, -131)
        flank("blackstone", w - 11, -18, -278, w + 13, 68, -198)
        flank("obsidian", w - 12, -36, -149, w + 4, 38, -68)
        flank("void", w - 19, -45, -110, w + 1, -24, -58)
        flank("obsidian", w - 22, -59, -190, w + 6, -21, -152)
        for _ in range(23):
            a = rng.randint(-33, 42)
            d = rng.randint(-158, -26)
            u = rng.randint(9, w - 18)
            m = rng.choice(("coal", "obsidian", "blackstone", "void", "obsidian"))
            flank(m, u, 54, d, u + rng.randint(4, 16), rng.randint(65, 70), d + rng.randint(6, 23))
            flank(m, w - 4, a, d, w + rng.randint(0, 3), a + rng.randint(6, 19), d + rng.randint(6, 23))
        for _ in range(10):
            u = rng.randint(31, w - 12)
            y = rng.randint(-44, 53)
            flank(
                rng.choice(("obsidian", "coal", "blackstone", "void")),
                u,
                y,
                -5,
                min(w, u + rng.randint(6, 22)),
                min(65, y + rng.randint(5, 22)),
                rng.choice((0, 1, 2)),
            )

    # 深色眼眶前覆一至两格品红染色玻璃，玻璃背后是真实发光方块。
    eye = 18 if wide else 16
    for material, r, z, Z in (
        ("coal", eye + 6, -8, 0),
        ("crying", eye + 4, -7, 0),
        ("rose", eye + 2, -6, 1),
        ("eyelight", eye, -7, -1),
        ("glass", eye, -1, 2),
        ("iris", eye - 6, 0, 2),
    ):
        b(material, -r, -r, z, r, r, Z)

    # 上排较直，两角的大齿比中间四颗向下多伸出几格。
    for k, x in enumerate((-77, -46, -15, 15, 46, 77)):
        if not wide:
            x = round(0.905 * x)
        half = (10 if k in (0, 5) else 8) if wide else 6
        base = (-75 if k in (0, 5) else -64) if wide else -55
        b("calcite", x - half, -51, -23, x + half, -42, -1)
        b("enamel", x - half, base, -17, x + half, -45, 1)
    for side in (-1, 1):
        for k in range(4):
            x = side * (w - 11)
            z = -45 - k * 32
            b("enamel", x - 6, (-65 if wide else -55), z - 7, x + 6, -41, z + 7)


def open_jaw(j):
    """暗色下颌从后部向下展开。左右齿槽沿斜面抬起，中间是深口腔。"""
    b = j.box
    b("void", -89, -98, -196, 89, -59, -165)
    j.taper("obsidian", -178, -16, (-92, -103, 92, -68), (-73, -214, 73, -178))
    j.taper("void", -168, -25, (-72, -93, 72, -68), (-54, -197, 54, -177))
    b("coal", -61, -215, -53, 61, -182, -8)
    b("obsidian", -46, -221, -45, 46, -199, -10)
    for side in (-1, 1):

        def flank(m, x, y, z, X, Y, Z):
            if side == 1:
                b(m, x, y, z, X, Y, Z)
            else:
                b(m, -X, y, z, -x, Y, Z)

        def h(x, X):
            return (x, X) if side == 1 else (-X, -x)

        a, c = h(68, 97)
        u, w = h(50, 77)
        j.taper("blackstone", -173, -18, (a, -109, c, -63), (u, -210, w, -169))
        for z, y, x in ((-147, -87, 86), (-113, -111, 82), (-77, -137, 76), (-46, -160, 67)):
            flank("obsidian", x - 12, y - 24, z - 16, x + 11, y + 2, z + 16)
            flank("calcite", x - 9, y - 6, z - 11, x + 9, y + 8, z + 9)
            flank("enamel", x - 9, y + 1, z - 9, x + 9, y + 17, z + 11)
    for x in (-48, -24, 0, 24, 48):
        y = -183 + (abs(x) // 24) ** 2 * 2
        b("obsidian", x - 12, -198, -42, x + 12, y, -9)
        b("calcite", x - 9, y - 4, -35, x + 9, y + 14, -15)
        b("enamel", x - 7, y + 1, -30, x + 7, y + 16, -11)


def narrow_jaw(j):
    """侧头只露窄缝，方齿前后错开。"""
    b = j.box
    b("obsidian", -85, -100, -193, 85, -67, -9)
    b("void", -80, -78, -175, 80, -62, -18)
    b("blackstone", -64, -108, -157, 64, -96, -36)
    b("coal", -75, -103, -62, 75, -79, -8)
    for x in (-55, -28, 0, 28, 55):
        b("enamel", x - 6, -71, -25, x + 6, -60, -10)
    for side in (-1, 1):
        for k in range(5):
            x = side * 76
            z = -22 - k * 32
            b("enamel", x - 5, -71, z - 7, x + 5, -60, z + 7)


def commands(pose, head_id, jaw_id):
    name, caption, origin, rotation, wide = pose
    h = Frame(origin, angles(*rotation), head_id)
    j = Frame(origin, h.basis, jaw_id)
    upper(h, wide)
    (open_jaw if wide else narrow_jaw)(j)
    head_path = [(0, 11, -503), (0, 8, -355), (0, 12, -227), (0, 7, -140), (0, 0, -63), (0, 0, 0)]
    jaw_path = (
        [(0, -82, -175), (0, -106, -143), (0, -140, -99), (0, -175, -52), (0, -199, -18)]
        if wide
        else [(0, -81, -171), (0, -84, -96), (0, -86, -22)]
    )

    def path(values):
        return [np.floor(h.world(p)).astype(int).tolist() for p in values]

    return h.result(), j.result(), path(head_path), path(jaw_path)
