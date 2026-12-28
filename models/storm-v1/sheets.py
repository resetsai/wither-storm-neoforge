"""以交付体积绘制正交图、选区索引和腹缘详图。标签不写进方块。"""

from dataclasses import replace
import argparse
import os
from functools import lru_cache
import numpy as np
from PIL import Image, ImageDraw, ImageFont

import render
from src.views import Camera, VIEWS
from src.lighting import encode

INK = "#191928"
SUB = "#515466"
PAPER = "#eff0f4"
RULE = "#c0c2ce"
PURPLE = "#6839af"
DARK = "#111421"
MUTED = "#abadc5"
WHITE = "#f2f3ff"
HALF = "#34394f"


@lru_cache(maxsize=64)
def font(size, weight="Regular"):
    if weight == "Mono":
        name = os.environ.get("STORM_MONO", "/usr/share/fonts/truetype/dejavu/DejaVuSansMono.ttf")
        return ImageFont.truetype(name, size)
    name = os.environ.get(
        "STORM_CJK_" + weight.upper(), f"/usr/share/fonts/opentype/noto/NotoSansCJK-{weight}.ttc"
    )
    return ImageFont.truetype(name, size, index=int(os.environ.get("STORM_CJK_INDEX", "2")))


def label(draw, x, y, text, size=37, fill=INK, weight="Regular", anchor="lm"):
    draw.text((x, y), text, fill=fill, font=font(size, weight), anchor=anchor)


def header(image, number, title, desc, dark=False):
    w, h = image.size
    d = ImageDraw.Draw(image)
    bright = WHITE if dark else INK
    dim = MUTED if dark else SUB
    accent = "#c9adff" if dark else PURPLE
    d.rectangle((94, 64, 111, 142), fill=accent)
    label(d, 145, 96, "凋零风暴", 69, bright, "Bold")
    label(d, 486, 105, title, 47, bright)
    label(d, w - 91, 89, f"STORM   /   VOL. 01     ·     {number:02d}", 32, accent, "Mono", "rm")
    label(d, w - 91, 142, desc, 30, dim, anchor="rm")
    d.line((94, 183, w - 94, 183), fill=HALF if dark else RULE, width=2)
    return d


def ortho(meta, draft):
    art = Image.new("RGB", (3340, 2550), PAPER)
    draw = header(art, 1, "正交四视图", "等比例投影    /    单位为原版方块")
    w, h = 1510, 1044
    for i, (key, cn, axis) in enumerate(
        (
            ("front", "正面", "从南看向北    −Z"),
            ("side", "右侧", "从东看向西    −X"),
            ("back", "背面", "从北看向南    +Z"),
            ("top", "俯视", "从上看向下    −Y"),
        )
    ):
        cam = replace(VIEWS[key], span=3480)
        ox = 100 + (i % 2) * 1627
        oy = 217 + (i // 2) * 1122
        raw = render.trace(cam, meta, w, h, 1 if draft else 6, True)
        rgb = raw[:, :, :3].copy()
        if key == "back":
            rgb *= np.array([0.67, 0.59, 0.46], dtype=np.float32)
        if key in ("side", "top"):
            rgb *= np.array([0.77, 0.72, 0.63], dtype=np.float32)
        layer = encode(rgb)
        mask = Image.fromarray(np.rint(raw[:, :, 3] * 255).astype(np.uint8))
        art.paste(layer, (ox, oy + 43), mask)
        label(draw, ox, oy + 25, f"{i + 1:02d}", 32, PURPLE, "Mono")
        label(draw, ox + 66, oy + 24, cn, 39, INK, "Bold")
        label(draw, ox + w, oy + 25, axis, 30, SUB, anchor="rm")
        length = round(500 * h / cam.span)
        by = oy + h + 18
        draw.line((ox, by, ox + length, by), fill=SUB, width=4)
        for xx in (ox, ox + length):
            draw.line((xx, by - 9, xx, by + 8), fill=SUB, width=4)
        label(draw, ox + length + 18, by, "500", 26, SUB, "Mono")
    draw.line((1670, 222, 1670, 2410), fill=RULE, width=2)
    draw.line((94, 1312, 3246, 1312), fill=RULE, width=2)
    draw.line((94, 2440, 3246, 2440), fill=RULE, width=2)
    sx, sy, sz = meta["size"]
    label(draw, 95, 2492, f"X   {sx:,}      Y   {sy:,}      Z   {sz:,}", 34, INK, "Mono")
    label(
        draw,
        3246,
        2490,
        "+X 向东    /    +Y 向上    /    +Z 朝南    ·    头部朝向 +Z",
        31,
        SUB,
        anchor="rm",
    )
    return art


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--draft", action="store_true")
    parser.add_argument("names", nargs="*")
    args = parser.parse_args()
    meta = render.load()
    folder = render.WORK / "draft" if args.draft else render.PREVIEW
    plates = {"ortho": ortho, "groups": groups, "terminus": terminus, "structure": structure}
    for name in args.names or plates:
        art = plates[name](meta, args.draft)
        render.save(art, folder / (name + ".jpg"))


TINT = (
    "858ca9",
    "c2a5ff",
    "75dadd",
    "ffa075",
    "97d77a",
    "efce70",
    "ed8ba5",
    "739cff",
    "76e6ae",
    "c693fd",
    "72d9ec",
    "ffba99",
    "a595ff",
    "fec369",
    "81e2b4",
    "ff95b5",
    "8ed6ff",
    "fad477",
    "e690d5",
    "7ee8c8",
    "ff9475",
)


def selection_panel(art, draw, meta, cam, corner, wh, markers, draft, isolate=False):
    """以命中的分组索引着色。标签从相机投影点引向该组选区中最近的可见方块。"""
    x0, y0 = corner
    w, h = wh
    sample = render.trace(cam, meta, w, h, 1 if draft else 4, True)
    idx = sample[:, :, 6].astype(int)
    if idx.max() >= len(TINT):
        raise ValueError("选区颜色表不全")
    colors = np.array([list(bytes.fromhex(s)) for s in TINT], dtype=np.float32)
    shade = np.clip(np.max(sample[:, :, :3], axis=2) * 7, 0, 1) ** 0.52
    scale = (0.35 + 0.65 * shade) * np.where(idx == 0, 0.74, 1)
    colored = Image.fromarray((colors[idx] * scale[:, :, None]).astype(np.uint8))
    coverage = sample[:, :, 3]
    if isolate:
        coverage = coverage * np.isin(idx, [item[0] for item in markers])
    art.paste(colored, (x0, y0), Image.fromarray((coverage * 255).astype(np.uint8)))
    for n, anchor, offset in markers:
        tx, ty, _ = cam.project(anchor, w, h)
        j, i = np.nonzero(idx == n)
        if not len(i):
            raise ValueError(f"选区 {n} 未入画")
        k = np.argmin((i - tx) ** 2 + (j - ty) ** 2)
        u, v = x0 + int(i[k]), y0 + int(j[k])
        X, Y = u + offset[0], v + offset[1]
        tint = "#" + TINT[n]
        draw.line((u, v, X, Y), fill="#c6ccd8", width=3)
        draw.ellipse((u - 7, v - 7, u + 7, v + 7), fill=WHITE)
        draw.ellipse((X - 33, Y - 33, X + 33, Y + 33), fill=tint)
        label(draw, X, Y - 1, f"{n:02d}", 32, DARK, "Mono", "mm")


def groups(meta, draft):
    art = Image.new("RGB", (3640, 2290), DARK)
    d = header(
        art,
        2,
        "选区与连接",
        f"{len(meta['groups'])} 组选区    /    编号对应 volume.json 中的 groups 数组",
        True,
    )
    label(d, 98, 256, "外部结构", 43, WHITE, "Bold")
    label(d, 2250, 258, "正面    ·    +Z", 30, MUTED, anchor="rm")
    d.line((2320, 235, 2320, 2118), fill=HALF, width=2)
    g = meta["groups"]
    selection_panel(
        art,
        d,
        meta,
        replace(VIEWS["front"], span=3480),
        (85, 319),
        (2175, 1498),
        [
            (0, (520, 940, 105), (165, -59)),
            (2, g[2]["path"][7], (142, -84)),
            (3, g[3]["path"][8], (-142, -81)),
            (4, g[4]["path"][-2], (-162, 17)),
            (5, g[5]["path"][-2], (-116, 67)),
            (6, g[6]["path"][-2], (-169, 23)),
            (7, g[7]["path"][-2], (142, 43)),
            (8, g[8]["path"][-1], (89, -99)),
            (9, g[9]["path"][-2], (140, 61)),
            (0, g[0]["underside_tip"], (-118, 157)),
        ],
        draft,
    )
    for i in range(9):
        x = 143 + (i % 3) * 752
        y = 1867 + (i // 3) * 88
        n = i + 2 if i < 8 else 0
        caption = g[n]["name"] if n else "腹缘末端 · 并入主躯"
        label(d, x, y, f"{n:02d}", 32, "#" + TINT[n], "Mono")
        label(d, x + 68, y, caption, 35, WHITE)

    label(d, 2401, 256, "头部与下颌", 43, WHITE, "Bold")
    label(d, 3540, 258, "每颗头与下颌各一组", 29, MUTED, anchor="rm")
    selection_panel(
        art,
        d,
        meta,
        Camera((0, -405, 3000), (0, -405, 836), span=610, clip=(-481, -712, 734, 484, -79, 1032)),
        (2376, 327),
        (1188, 682),
        [
            (10, g[10]["eye"], (-75, -115)),
            (11, g[11]["path"][-1], (-105, 93)),
            (12, g[12]["eye"], (13, -138)),
            (13, g[13]["path"][-1], (-160, 38)),
            (14, g[14]["eye"], (63, -120)),
            (15, g[15]["path"][-1], (109, 83)),
        ],
        draft,
        isolate=True,
    )
    d.line((2401, 1060, 3542, 1060), fill=HALF, width=2)
    label(d, 2401, 1128, "内腔与防御触手", 43, WHITE, "Bold")
    label(d, 3540, 1128, "局部剖切", 29, MUTED, anchor="rm")
    selection_panel(
        art,
        d,
        meta,
        Camera((405, 1175, 1465), (0, 475, -50), span=553, clip=(-261, 317, -241, 286, 709, 142)),
        (2376, 1230),
        (1188, 826),
        [
            (1, (4, 388, 5), (0, 131)),
            (16, g[16]["path"][4], (-115, -124)),
            (17, g[17]["path"][3], (128, -38)),
            (18, g[18]["path"][2], (81, 117)),
            (19, g[19]["path"][2], (-111, 98)),
            (20, g[20]["path"][7], (78, -91)),
        ],
        draft,
    )
    d.line((94, 2153, 3546, 2153), fill=HALF, width=2)
    label(d, 96, 2213, "00   主躯      /      01   内腔与核心", 34, WHITE)
    label(
        d,
        3540,
        2213,
        "颜色仅标识选区    ·    attachment 记录相邻方块    ·    path 按根到尖排列",
        31,
        MUTED,
        anchor="rm",
    )
    return art


def terminus(meta, draft):
    art = Image.new("RGB", (3340, 1572), PAPER)
    draw = header(art, 3, "主躯末梢", "00    /    主躯    ·    腹缘与臂根")
    tip = meta["groups"][0]["underside_tip"]
    x, y, z = tip
    w, h = 1548, 1008
    panels = (
        (
            "正面局部",
            "从南向北看，末梢藏在两条腹臂之间。",
            Camera((0, -581, 5500), (0, -581, 0), span=862),
        ),
        (
            "仅看主躯",
            "从右下方看，岩层前后错开，向宽钝的底面收拢。",
            Camera((420, -1102, 1150), (x, y + 79, z), span=393, group=0),
        ),
    )
    for i, (caption, note, cam) in enumerate(panels):
        ox, oy = 96 + i * 1600, 316
        label(draw, ox, 252, f"{i + 1:02d}", 32, PURPLE, "Mono")
        label(draw, ox + 66, 250, caption, 41, INK, "Bold")
        label(draw, ox + w, 255, note, 32, SUB, anchor="rm")
        data = render.trace(cam, meta, w, h, 1 if draft else 6, True)
        # 统一提亮暗部，便于追踪主躯层理。屏蔽其他组仅用于右图。
        data[:, :, :3] *= np.where(data[:, :, 6:7] == 0, 2.7, 1.25).astype(np.float32)
        art.paste(render.lighting.develop(data, cam, meta, "front"), (ox, oy))
        u, v, _ = cam.project(np.asarray(tip) + 0.5, w, h)
        u, v = ox + round(u), oy + round(v)
        # 三角标落在轮廓下方，避免覆盖实际结构。
        v += 18 if i == 0 else 38
        draw.polygon([(u, v), (u - 15, v + 22), (u + 15, v + 22)], fill=PURPLE)
        by = oy + h + 49
        length = round(100 * h / cam.span)
        draw.line((ox, by, ox + length, by), fill=SUB, width=4)
        for xx in (ox, ox + length):
            draw.line((xx, by - 10, xx, by + 9), fill=SUB, width=4)
        label(draw, ox + length + 20, by, "100 格", 28, SUB)
    draw.line((94, 1420, 3246, 1420), fill=RULE, width=2)
    label(draw, 96, 1482, "▲   腹缘定位点", 35, PURPLE, "Bold")
    label(draw, 386, 1482, f"underside_tip   ({x}, {y}, {z})", 34, INK, "Mono")
    label(
        draw,
        3246,
        1482,
        f"主躯最低层  Y = {y}       /       整体最低层  Y = {meta['min'][1]}",
        33,
        SUB,
        anchor="rm",
    )
    return art


def structure(meta, draft):
    """从真实方块盒切取两张一格厚的断面。左图上北下南，右图上方为 +Y。"""
    from build import read_boxes

    art = Image.new("RGB", (3576, 2114), DARK)
    d = header(art, 4, "内腔剖面", "一格厚切片    /    四向外廊与核心高台", True)
    rows = read_boxes(render.DATA / meta["file"])
    b = rows["box"]
    # 两个断面都以一格一像素生成。左图从桥面上方 12 格穿过，右图切过核心。
    background = "#181e31"
    shell = "#747e9c"
    cavern = "#c5aff0"
    arm = "#66ebd2"
    core = "#ffb869"
    codes = [shell, cavern] + ["#4e5977"] * 14 + [arm] * 5
    plan = Image.new("RGB", (2120, 1620), background)
    section = Image.new("RGB", (1140, 865), background)
    level = 332
    for im, axis, cut in ((plan, 1, level), (section, 2, 0)):
        draw = ImageDraw.Draw(im)
        for (x, y, z, X, Y, Z), state, group in rows[(b[:, axis] <= cut) & (cut < b[:, axis + 3])]:
            if axis == 1:
                rect = (1060 + x, 720 + z, 1059 + X, 719 + Z)
            else:
                rect = (570 + x, 965 - Y, 569 + X, 964 - y)
            draw.rectangle(rect, fill=codes[group])
    lo, hi = meta["core_bounds"]
    ImageDraw.Draw(section).rectangle((570 + lo[0], 965 - hi[1], 569 + hi[0], 964 - lo[1]), fill=core)
    label(d, 96, 250, "01", 32, "#c9adff", "Mono")
    label(d, 164, 250, "水平剖面", 41, WHITE, "Bold")
    label(
        d, 2216, 254, f"Y = {level}    ·    桥面上方 12 格    ·    北 ↑    东 →", 33, MUTED, anchor="rm"
    )
    label(d, 2340, 250, "02", 32, "#c9adff", "Mono")
    label(d, 2408, 250, "正面纵剖", 41, WHITE, "Bold")
    label(d, 3480, 254, "Z = 0     ·     上 ↑     东 →", 33, MUTED, anchor="rm")
    art.paste(plan, (96, 321))
    art.paste(section, (2340, 321))
    d.line((2278, 228, 2278, 1941), fill=HALF, width=2)
    # 中线位于 X = 0，各向端口的标注置于结构以外。
    for x, y, txt in (
        (1156, 357, "北"),
        (1156, 1904, "南"),
        (134, 1041, "西"),
        (2178, 1041, "东"),
    ):
        label(d, x, y, txt, 31, WHITE, "Bold", "mm")
    d.line((154, 1879, 354, 1879), fill=WHITE, width=3)
    for u in (154, 354):
        d.line((u, 1869, u, 1889), fill=WHITE, width=3)
    label(d, 375, 1879, "200 格", 29, WHITE)
    label(d, 2340, 1280, "高程与净空", 40, WHITE, "Bold")
    d.line((2340, 1335, 3480, 1335), fill=HALF, width=2)
    for i, (key, caption) in enumerate(
        (
            ("Y = 320", "桥面起步，四向外廊净空至少 54 × 32 格"),
            ("Y = 338", "进入第一层台面"),
            ("Y = 356", "进入第二层台面"),
            ("Y = 378", "登上中央高台，到达核心底部"),
            ("Y = 395", "核心最上一层，核心边长 18 格"),
        )
    ):
        y = 1401 + 101 * i
        label(d, 2340, y, key, 33, "#c9adff", "Mono")
        label(d, 2586, y, caption, 34, WHITE)
    label(d, 2340, 1914, "图中暗底为空气，剖面外的结构省略。", 31, MUTED)
    d.line((94, 1988, 3482, 1988), fill=HALF, width=2)
    for x, text, color in (
        (96, "主躯", shell),
        (437, "内腔与高台", cavern),
        (921, "防御触手", arm),
        (1370, "核心", core),
    ):
        d.rectangle((x, 2032, x + 37, 2069), fill=color)
        label(d, x + 63, 2049, text, 34, WHITE)
    label(d, 3480, 2049, "两图比例相同    /    原始切片 1 像素 = 1 格", 31, MUTED, anchor="rm")
    return art


if __name__ == "__main__":
    main()
