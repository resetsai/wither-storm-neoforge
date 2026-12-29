#!/usr/bin/env python3
"""核对同一场的原稿挪移、活动前臂接触与还原。"""
import argparse
import re
from pathlib import Path


def require(ok, message):
    if not ok:
        raise ValueError(message)


def before_all_visits(log):
    before, _, active = log.partition("FOOT_BEGIN ")
    return before.count("FOOT_VISIT t=") == 6 and "FOOT_VISIT" not in active


def static_window(opened):
    # 13³ around (−949,−334,245). Its first Z is 239, so this instrument
    # observes 25 out of the 30 holes. The arrival probe checks all 30.
    occupied, digest = 0, 1
    for z in range(239, 252):
        for y in range(-340, -327):
            for x in range(-955, -942):
                cut = opened and -951 <= x <= -947 and y == -334 and z <= 243
                value = 3 if y <= -334 and not cut else 0
                occupied += value != 0
                digest = (31 * digest + value) & 0xffffffff
    return str(occupied), str(digest if digest < (1 << 31) else digest - (1 << 32))


def parse(log):
    begin = re.findall(r"FOOT_BEGIN t=(\d+) pose=(\d+) mark=-949, -334, 245", log)
    require(len(begin) == 1, "需要且只允许一次活动落脚，姿态不足应拒绝")
    start = int(begin[0][0])
    require(begin[0][0] == begin[0][1] and log.count("FOOT_BEGIN ") == 1, "多次定位或投放姿态不一致")
    require(log.count("[showcase] creating Showcase-") == 1 and "[showcase] reopening" not in log,
            "只接受新测试档")
    require("STORM_VIEW_READY mode=BIND origin=1000, 480, 160 divisor=1" in log
            and before_all_visits(log), "缺少预访或比例错误")
    before, _, remaining = log.partition("FOOT_BEGIN t=")
    active, _, final = remaining.partition("/flex storm bind")
    require("BUILD SUCCESSFUL" in final and re.search(r"STORM_LEASE t=\d+ cols=0 users=0", final),
            "未退出或未释放原稿票")
    require(len(re.findall(r"Server thread/INFO.*Successfully cloned 30 block", log)) == 2, "错误的挪移次数")
    require("/flex storm idle" in before and re.search(r"STORM_PATCH_OPEN t=\d+ group=2 .* loaded=4", before),
            "没有活动姿态或四列来源")
    require(not re.search(r"showcase\] \d+ (?:feet|cam|lens|/)", active.partition("trace off")[0]),
            "观察段有二次定位或其他指令")
    require("trace off" in active and "turn -144 42" in active, "缺少实际按键记录和入洞方位")
    cuts = ("STORM_SENSE sample=(\\d+) side=(server|client) stage=([^ ]+) t=(\\d+) "
            "revision=(\\d+) solid=(\\d+) hash=(-?\\d+)")
    ids = set()
    for section, (total, digest) in ((before, static_window(True)), (final, static_window(False))):
        batch = [p for p in re.findall(cuts, section) if p[5:] == (total, digest)]
        ids.update(p[2] for p in batch)
        require(len(batch) == 2 and {p[1] for p in batch} == {"server", "client"}
                and batch[0][4] == batch[1][4], f"缺少同版本双端实物格计数 {total}")
        holes = 30 if section == before else 0
        require(f"STORM_SUPPORT_SCAN revision={batch[0][4]} holes={holes} additions=0 volume=3375" in section,
                "外围一圈的 15³ 实格与静止版本不符")
        require("Successfully cloned 30 block(s)" in section, "未证实仅临时挪移三十格")
    require(len(ids) == 1, "场景身份不一致")
    require(re.search(r"STORM_LOCAL t=\d+ all=0 holders=0 full=0 ticking=0 entity=0", final),
            "未核实还原后原稿区块的释放")
    revision = re.search(r"^\d+ pose=\d+ mark=.*? depth=(\d+) item=", active)
    require(revision is not None and f"STORM_SUPPORT_SCAN revision={revision[1]} holes=30 additions=0 volume=3375" in before
            and "/stormfoot wide" in before, "缺少完整活动切片内三十格挪移证据")
    require("/stormfoot " not in remaining and "/stormfoot trench" not in before, "多次投放")
    for region, height in ((before, 1870), (final, -334)):
        other = -334 if height == 1870 else 1870
        prefix = "/execute in witherstorm:body_v1"
        for x in range(-951, -946):
            for z in range(238, 244):
                prefix += f" if block {x} {height} {z} minecraft:air"
        expected = prefix + f" run clone -951 {other} 238 -947 {other} 243 -951 {height} 238 replace move"
        require(region.count(expected) == 1, "非预期来源、目标或挪移方式")
    rows = re.findall(r"FOOT actor=(server|item|client) age=(\d+) pose=(-?\d+) "
                      r"pos=\(.*?\) ground=(true|false) speedY=([^ ]+) mark=.*? "
                      r"count=(\d+) face=([^\r\n]+)", active)
    require(len(rows) == active.count("FOOT actor="), "接触报告缺损")
    floors, items, carried = [], [], []
    # Client level time can repeat when the game clock is realigned.
    # Use authoritative actor ages for uniqueness and the clock check.
    service = [(a, int(age), int(tick)) for a, age, tick, *_ in rows if a != "client"]
    require(len({(a, age) for a, age, _ in service}) == len(service), "重复服务端实体或重复采样")
    require(all(tick < 0 or 0 <= start + age - tick <= 1 for _, age, tick in service),
            "位姿不属于本次起跳时钟")
    for actor, age, tick, ground, vy, count, source in rows:
        if actor == "item":
            require(count == "5", "物料不是唯一的一组五件")
            items.append((int(age), int(tick), ground))
            if ground == "true" and source != "-":
                matched = int(source.split("@")[-1])
                require(0 <= int(tick) - matched <= 3, "物料接触位姿已过期")
                carried.append(matched)
        if actor == "server" and source != "-" and ground == "true":
            x, y, z, matched = map(int, re.split(", |@", source))
            require(0 <= int(tick)-matched <= 3, "落脚与姿态时钟不符")
            floors.append((int(age), x, y, z, matched))
    inside = [f for f in floors if -951 <= f[1] <= -947 and f[2] == -335 and 238 <= f[3] <= 243]
    require(len(inside) >= 3 and len({f[-1] for f in inside}) >= 3, "未证实脚底触到挪走三十格后暴露的下一层")
    require(any(y == -334 and age < inside[0][0] for age, _, y, _, _ in floors), "未从边上实格进入")
    for actor in ("client", "server"):
        segment = [(int(age), int(pose)) for a, age, pose, land, *_ in rows if a == actor and land == "true"
                   and inside[0][0]-2 <= int(age) <= inside[-1][0]+2]
        require(len(segment) >= 3 and len({pose for _, pose in segment}) >= 3 and all(pose > 0 for _,pose in segment),
                f"缺少 {actor} 脚下对应位姿")
    require(len(items) >= 70 and len({t for _, t, _ in items if t > 0}) >= 65, "缺少活动位姿连续物料采样")
    require(len([1 for _, t, g in items if t > 0 and g == "true"]) >= 20, "物料没有在臂面上停留")
    require(len(set(carried)) >= 20, "无物料接触实格的连续证据")
    controls = re.findall(r"showcase\] \d+ (forward on|forward off|jump on|jump off)", active)
    require(controls == ["forward on", "forward off"], "按键顺序")
    require(re.search(r"TRACE tick=\d+ forward=true .*? cg=true .*? sg=true", active), "缺少双端地面步行帧")
    visits = re.findall(r"STORM_LOCAL_VISITOR t=(\d+) age=(\d+) .*?ground=true onPatch=true", active)
    require(len(visits) >= 5 and len(set(visits)) == len(visits), "缺少同场普通生物实测")
    require(all(int(t) - int(age) == start for t, age in visits), "生物不属于同一次投放")
    for a, b in zip(items, items[1:]):
        require(b[0] == a[0] + 1, "物料报告不连续")
    require("FLEX_CORRECT" not in log and "moved too " not in log, "本场有玩家位置纠正，不能作稳定承托证明")
    print("ordinary visitor", len(visits), "witnesses", visits[0][0], visits[-1][0])
    corrections = active.count("FLEX_CORRECT")
    print(f"start={start} static=1158→1183 ground={len(floors)} "
          f"lower={len(inside)} ages={inside[0][0]}..{inside[-1][0]} "
          f"stack={len(items)}×5 carried={len(set(carried))} corrections={corrections}")


def rejected_variants(log):
    # Corrupt only a copy of a real, already validated run.
    def miss(pattern, replacement, count=1):
        changed, n = re.subn(pattern, replacement, log, count=count)
        require(n > 0, f"没有可变异样本 {pattern}")
        return changed

    cases = {
        "halo_incomplete": log.replace("holes=0 additions=0 volume=3375", "holes=5 additions=0 volume=3375"),
        "two_runs": log + log,
        "correction": log + "\nFLEX_CORRECT\n",
        "changed_identity": miss(r"STORM_SENSE (.+?) stage=[^ ]+", r"STORM_SENSE \1 stage=other"),
        "unloaded_floor": miss(r"face=(-?\d+), -335,", r"face=\1, -334,", 0),
        "second_drop": log.replace("trace on", "/stormfoot wide\ntrace on"),
        "not_moved": miss(r"replace move", "replace force"),
        "stack_split": miss(r"count=5 face", "count=4 face"),
        "missing_visitor": miss(r"STORM_LOCAL_VISITOR", "NO_VISITOR", 0),
    }
    for name, altered in cases.items():
        try:
            parse(altered)
        except ValueError:
            continue
        raise ValueError(f"误收受损日志 {name}")
    print(f"已拒绝 {len(cases)} 个对照")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("log", type=Path)
    parser.add_argument("--negatives", action="store_true", help="同时验证受损日志会被拒绝")
    args = parser.parse_args()
    try:
        log = args.log.read_text(encoding="utf-8", errors="replace")
        parse(log)
        if args.negatives:
            rejected_variants(log)
    except (ValueError, OSError) as exc:
        raise SystemExit(f"未通过，{exc}")
