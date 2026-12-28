"""单一原版状态表。RGB 与发光列只供离线光照预览，不更改游戏材质。
方块方位按模型的东 X、上 Y、南 Z 书写。第 0 行只参与雕刻。
"""

# 笔名              原版方块完整状态                         sRGB       光
TABLE = [
    ("air", "air", "000000", 0),
    ("plate", "polished_blackstone", "343046", 0),
    ("obsidian", "obsidian", "221d36", 0),
    ("blackstone", "blackstone", "292637", 0),
    ("amethyst", "amethyst_block", "a074e1", 0),
    ("crying", "crying_obsidian", "502580", 0.14),
    ("calcite", "calcite", "e2dede", 0),
    ("light", "pearlescent_froglight[axis=y]", "ffd9ff", 1.0),
    ("coal", "coal_block", "1c1a27", 0),
    ("void", "black_concrete", "10121a", 0),
    ("violet", "purple_concrete", "7025a1", 0),
    ("rose", "magenta_concrete", "b83cb2", 0),
    ("warm", "ochre_froglight[axis=y]", "ffcb8a", 1.0),
    ("tiles", "deepslate_tiles", "353645", 0),
    ("glass", "magenta_stained_glass", "fc22f1", 0.86),
    ("iris", "pink_stained_glass", "ff65ff", 0.79),
    ("eyelight", "pearlescent_froglight[axis=z]", "ff4eff", 1.0),
    ("enamel", "sea_lantern", "dcf4ff", 0.62),
    ("white", "white_concrete", "e4e7e8", 0),
    ("pink", "pink_concrete", "eb659d", 0),
    ("red", "red_concrete", "a73229", 0),
    ("orange", "orange_concrete", "e07709", 0),
    ("honey", "shroomlight", "ff9860", 1.0),
    ("magenta", "magenta_wool", "c445b9", 0),
    ("quartz", "quartz_block", "ede7df", 0),
    ("purpur", "purpur_block", "b77ab7", 0),
]
STATES = ["minecraft:" + row[1] for row in TABLE]
ID = {row[0]: i for i, row in enumerate(TABLE)}


def write_colors(path, palette):
    lines = []
    for i, state in enumerate(palette):
        _, _, rgb, power = TABLE[STATES.index(state)]
        r, g, b = bytes.fromhex(rgb)
        lines.append(f"{i} {r} {g} {b} {power}")
    path.write_text("\n".join(lines) + "\n", encoding="ascii")
