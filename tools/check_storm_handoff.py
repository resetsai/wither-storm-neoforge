#!/usr/bin/env python3
"""核对第二臂向东步行时，脚底跨过最初活动切片且石料仍为同一组。"""
import argparse
from pathlib import Path
import re


def require(condition, why):
    if not condition:
        raise ValueError(why)


def coords(s):
    return tuple(map(int, s.split(", ")))


def inside(pos, center):
    return all(abs(a-b) <= 6 for a, b in zip(pos, center))


def parse(log):
    require(log.count("[showcase] creating Showcase-") == 1 and "reopening Showcase-" not in log,
            "单独测试新档")
    require(log.count("FOOT_BEGIN ") == 1 and log.count("/stormfoot arm") == 1,
            "须一次投放")
    require("FLEX_CORRECT" not in log and "moved too " not in log, "存在位置校正")
    require(log.count("STORM_VIEW_READY mode=BIND origin=1000, 480, 160 divisor=1") == 1,
            "初始原点、场次或比例")
    before, _, route = log.partition("/flex storm idle")
    require(before and route and "/flex storm bind" in before, "没有从初始姿势进入活动姿态")
    active, _, end = route.partition("trace off")
    setup, _, walk = active.partition("FOOT_BEGIN t=")
    require("BUILD SUCCESSFUL" in end and "/flex storm window leave" in end and "/flex storm stop" in end,
            "未收尾")
    require("STORM_LEASE t=" in end and "cols=0 users=0" in end and
            re.search(r"STORM_LOCAL t=\d+ all=0 holders=0 full=0 ticking=0 entity=0", end),
            "未证实在观察段结束后撤票及完全释放来源")
    start = re.match(r"(\d+) pose=(\d+) mark=-949, -334, 245 .*?depth=(\d+)", walk)
    require(start and start[1] == start[2], "起跳姿态不一致")
    created, original = int(start[1]), int(start[3])
    require("turn -87 42" in walk and "trace on" in walk, "缺少转身或实机采样")
    controls = re.findall(r"showcase\] \d+ (forward on|forward off|jump on|jump off)", walk)
    require(controls == ["forward on", "forward off"] and not
            re.search(r"showcase\] \d+ (?:/|feet|cam|attach|lens)", walk), "按键或二次定位")
    require("STORM_LEASE t=" in setup and "cols=4 users=1" in setup and "cols=0 users=0" not in active,
            "脚底缺少同一批真实材料")
    require(not re.search(r"STORM_LOCAL t=\d+ .*?full=(?:[5-9]|\d\d+)|(?:ticking|entity|force)=[1-9]", active),
            "超过四个真实来源列或开启额外游戏刻")
    sources = {}
    for tick, site, columns, total in re.findall(
            r"STORM_PATCH_OPEN t=(\d+) group=2 site=([-\d, ]+) loaded=(\d+) active=(\d+)", active):
        require(1 <= int(columns) <= 4 and 1 <= int(total) <= 4, "切片或来源上限")
        require(f"STORM_SUPPORT_SCAN revision={tick} holes=0 additions=0 volume=3375" in active,
                "来源扫描不完整")
        require(coords(site) not in sources.values(), "有重复或重建的中心")
        sources[int(tick)] = coords(site)
    require(len(sources) >= 2 and original in sources and original <= created, "没有两个已核验切片")
    first = sources[original]
    transfers = []
    for side, tick, a, b in re.findall(
            r"STORM_FOOT_TRANSFER side=(\w+) tick=(\d+) from=([-\d, ]+) to=([-\d, ]+)", walk):
        left, right = coords(a), coords(b)
        accepted = {pos for t, pos in sources.items() if t <= int(tick)}
        require(left in accepted and right in accepted and left != right and inside(left, right),
                "跨窗时未确认同姿态重合")
        if side == "client" and right[0] > first[0]:
            transfers.append((int(tick), right))
    require(transfers, "没有向东交接")
    independent = re.findall(r"FOOT_SOURCE actor=(server|item) time=(\d+) site=([-\d, ]+) revision=(\d+) token=(\d+)", walk)
    if independent:
        ids = {}
        for actor, tick, site, revision, token in independent:
            require(int(revision) <= int(tick) and sources.get(int(revision)) == coords(site),
                    "观测切片不对应已接受的材料版本")
            require(ids.setdefault(actor, token) == token, "同一观测对象被替换")
        require(set(ids) == {"server", "item"} and ids["server"] != ids["item"], "混用访客与石料")
        for line in walk.splitlines():
            if "STORM_FOOT_TRANSFER" not in line:
                continue
            transfer = re.search(r"side=(client|server) .*?token=(\d+)", line)
            require(transfer and transfer[2] == ids["server" if transfer[1] == "client" else "item"],
                    "跨窗日志不属于本轮两名观测对象")
    feet, stone, carried = [], [], []
    for a, age, tick, land, count, cell in re.findall(
            r"FOOT actor=(server|item) age=(\d+) pose=(-?\d+) .*?ground=(\w+).*? count=(\d+) face=([^\r\n]+)", walk):
        age, tick = int(age), int(tick)
        require(tick < 0 or 0 <= created + age - tick <= 1, "位姿和投放时间不符")
        if a == "item":
            require(count == "5", "材料数量变化")
            stone.append(age)
        if land == "true" and cell != "-":
            p, _, sample = cell.partition("@")
            require(sample and 0 <= tick-int(sample) <= 3, "脚底姿态过期")
            p = coords(p)
            require(any(t <= int(sample) and inside(p, box) for t, box in sources.items()), "超出所有真实切片")
            (feet if a == "server" else carried).append((tick, int(sample), p))
    require(len(stone) >= 50 and stone == list(range(1, len(stone)+1))
            and len({v for _, v, _ in carried}) >= 20, "石料连续承托不足")
    outside = [(tick, sample, p) for tick, sample, p in feet if p[0] > first[0] + 6
               and any(t <= sample and inside(p, box) for t, box in transfers)]
    require(outside and any(t < transfers[-1][0] and inside(p, first) for t, _, p in feet),
            "未证实从旧片边界走出")
    require(len({tick for tick, _, _ in feet}) == len(feet), "重复脚底见证")
    require(re.search(r"TRACE tick=\d+ forward=true .*? cg=true .*? sg=true", walk), "缺少双端实际行走")
    return (f"窗口 {len(sources)}，旧片东界 {first[0]+6}，向东交接 {transfers}，"
            f"首个界外脚底 {outside[0]}，界外 {len(outside)}/{len(feet)}，"
            f"石料连续 {len(stone)}×5，石料承托 {len(carried)}，无纠正")


def check_negatives(log):
    bad = [
        log + log,
        log.replace("STORM_FOOT_TRANSFER side=client", "missing"),
        log.replace("active=2", "active=8"),
        log.replace("count=5 face", "count=4 face", 1),
        re.sub(r"FOOT actor=server .*", "", log),
        log.replace("trace on", "trace on\n[showcase] 33 feet 0 100 0"),
        log + "\nFLEX_CORRECT",
        log.replace("holes=0 additions=0 volume=3375", "holes=1 additions=0 volume=3375"),
        log.replace("all=0 holders=0 full=0", "all=1 holders=1 full=0"),
    ]
    for i, alternative in enumerate(bad):
        try:
            parse(alternative)
        except ValueError:
            continue
        raise ValueError(f"误收负例 {i}")
    print("已拒绝", len(bad), "项负例")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("log", type=Path)
    parser.add_argument("--negatives", action="store_true")
    opts = parser.parse_args()
    try:
        source = opts.log.read_text(encoding="utf-8", errors="replace")
        print(parse(source))
        if opts.negatives:
            check_negatives(source)
    except (ValueError, OSError) as exc:
        raise SystemExit(f"核对失败，{exc}")
