#!/usr/bin/env python3
"""仅接受同一全新 Showcase 档的启动和冷重开两份完整日志。"""
import argparse
import re
from pathlib import Path


def expect(ok, why):
    if not ok:
        raise ValueError(why)


def read(path, mode):
    data = path.read_text(encoding="utf-8", errors="replace")
    names = re.findall(r"\[showcase\] (creating|reopening) Showcase-([a-f0-9-]+)", data)
    expect(len(names) == 1 and names[0][0] == mode, "测试世界进程不唯一")
    expect("BUILD SUCCESSFUL" in data and "All dimensions are saved" in data,
           "缺少干净关档")
    expect(data.count("STORM_NATIVE_OPEN ") == 1 and data.count("menu=OptionalInt[") == 1,
           "打开菜单次数不符")
    expect("STORM_LEASE_CHECK " in data and "verified=true" in data,
           "未证实原格就绪")
    return names[0][1], data


def states(log):
    return re.findall(r"STORM_STORE t=(\d+) held=.*? loaded=(true|false) air=(true|false) "
                      r"menu=(true|false) stored=(-?\d+) inventory=(\d+) cursor=(\d+) "
                      r"revision=(-?\d+) veto=false state=([^\r\n]+)", log)


def verify(save, reopen):
    name, first = read(save, "creating")
    resume, last = read(reopen, "reopening")
    expect(name == resume, "冷重开不是同一存档")
    expect(first.count("STORM_STORE_VETO") == 1 and first.count("STORM_NATIVE_PLACE") == 1
           and "STORM_NATIVE_PLACE" not in last and "STORM_STORE_VETO" not in last,
           "放置、撤销或重新生成有误")
    cancelled = first.partition("STORM_STORE_VETO")[2].partition("STORM_NATIVE_PLACE")[0]
    expect(any(x[1:7] == ("true", "true", "false", "-1", "0", "0") for x in states(cancelled)),
           "放置取消后目标不再是空气")
    expect("loaded=false air=false menu=false stored=-1" in first, "未证实卸载")
    obstructed = first.partition("setblock -949 -332 245 minecraft:stone")[2]
    obstructed = obstructed.partition("setblock -949 -332 245 minecraft:air")[0]
    expect("STORM_NATIVE_OPEN" not in obstructed and re.search(r"\[showcase\] \d+ use", obstructed)
           and "menu=false stored=0" in obstructed, "被阻挡的箱子提前打开或缺少阻挡对照")
    first = first.partition("STORM_NATIVE_OPEN")[2]
    all_states = set()
    for data, want in ((first, [("true", "0", "17"), ("true", "17", "0"), ("false", "17", "0")]),
                       (last, [("false", "17", "0"), ("true", "17", "0"),
                               ("true", "0", "17"), ("false", "0", "17")])):
        sequence = []
        prev = -1
        for tick, loaded, air, menu, stored, inventory, cursor, revision, state in states(data):
            if loaded == "false":
                continue
            expect("minecraft:chest" in state and "type=single" in state and air == "false"
                   and int(revision) > 0 and int(tick) > prev, "实际箱子身份或顺序错误")
            expect(int(stored) + int(inventory) == 17 and cursor == "0", "圆石数量不守恒")
            prev = int(tick)
            sequence.append((menu, stored, inventory))
            all_states.add(state)
        expect(sequence == want, f"交互或物料时序错误 {sequence}")
    expect(len(all_states) == 1, "原方块状态不一致")
    print("single → 17 → unload → cold reopen → 0, player 17, cursor 0")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("save", type=Path)
    parser.add_argument("reopen", type=Path)
    args = parser.parse_args()
    try:
        verify(args.save, args.reopen)
    except (ValueError, OSError) as exc:
        raise SystemExit(f"未通过，{exc}")
