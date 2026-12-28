"""离线核对本模型允许的 Java 1.21.1 原版完整状态。

依据 PrismarineJS/minecraft-data 的 data/pc/1.21.1/version.json 与 blocks.json
https://github.com/PrismarineJS/minecraft-data/tree/0472b895985a7be903a86dfd8ce814c1edb8d8d2/data/pc/1.21.1
其中磨制玄武岩和三种蛙明灯仅有 axis 属性。本模型对蛙明灯允许 Y 轴，赭黄和珠光另允许 Z 轴。
"""

import json
from pathlib import Path
import unittest


MANIFEST = Path(__file__).resolve().parents[1] / "data" / "volume.json"
ALLOWED = frozenset(
    "minecraft:" + state
    for state in """
    air polished_blackstone obsidian amethyst_block blackstone polished_blackstone_bricks
    smooth_basalt crying_obsidian tinted_glass calcite tuff waxed_oxidized_copper gold_block
    black_concrete coal_block purple_concrete magenta_concrete blue_ice waxed_weathered_copper
    deepslate_tiles purple_stained_glass sea_lantern gilded_blackstone white_concrete
    dark_prismarine red_nether_bricks
    magenta_stained_glass magenta_wool purpur_block pink_concrete pink_stained_glass
    orange_concrete yellow_concrete red_concrete purple_wool quartz_block shroomlight lodestone
    polished_basalt[axis=x] polished_basalt[axis=y] polished_basalt[axis=z]
    pearlescent_froglight[axis=y] verdant_froglight[axis=y] ochre_froglight[axis=y]
    ochre_froglight[axis=z] pearlescent_froglight[axis=z]
""".split()
)


def check_palette(palette):
    if not isinstance(palette, list) or not palette or palette[0] != "minecraft:air":
        raise ValueError("调色板第 0 项必须为 minecraft:air")
    for i, state in enumerate(palette):
        if not isinstance(state, str) or state not in ALLOWED:
            raise ValueError(f"调色板第 {i} 项不在模型允许的原版状态内：{state!r}")
    if len(palette) != len(set(palette)):
        raise ValueError("调色板状态重复")


class VanillaTests(unittest.TestCase):
    def test_model_palette(self):
        meta = json.loads(MANIFEST.read_text(encoding="utf-8"))
        check_palette(meta["palette"])

    def test_allowed_subset_and_invalid_states(self):
        self.assertEqual(len(ALLOWED), 46)
        check_palette(["minecraft:air", "minecraft:polished_basalt[axis=z]"])
        for state in (
            "minecraft:air",
            "witherstorm:night_plate",
            "minecraft:unknown",
            "minecraft:polished_basalt",
            "minecraft:polished_basalt[axis=w]",
            "minecraft:smooth_basalt[axis=x]",
            "minecraft:ochre_froglight[axis=x]",
        ):
            with self.subTest(state=state), self.assertRaises(ValueError):
                check_palette(["minecraft:air", state])


if __name__ == "__main__":
    unittest.main()
