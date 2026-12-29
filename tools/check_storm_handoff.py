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


def post_stop(log):
    """A separate stricter check. The server can miss ticks, so count real
    witnesses without claiming unseen positions or using local simulation as proof."""
    import math

    walk = log.split("FOOT_BEGIN t=", 1)[-1].partition("trace off")[0]
    _, stop, rest = walk.partition("forward off")
    require(stop and rest, "未松开前进键")
    tokens = set(re.findall(r"FOOT_SOURCE actor=server .*?token=(\d+)", walk))
    require(len(tokens) == 1, "缺少玩家的唯一记录")
    (token,) = tokens
    initial = re.search(r"FOOT_SOURCE actor=server time=\d+ site=([-\d, ]+) revision=\d+", walk)
    first_tick = re.search(r"FOOT_BEGIN .*?depth=(\d+)", log)[1]
    first = re.search(r"STORM_PATCH_OPEN t=" + first_tick + r" group=2 site=([-\d, ]+)", log)
    require(first and initial and coords(first[1]) == coords(initial[1]), "松键测试初始切片不一致")
    east = coords(first[1])[0] + 6
    released = re.findall(r"TRACE tick=\d+ forward=(\w+) .*? cg=(\w+) .*? sg=(\w+)", rest)
    require(released and all(k == "false" for k, *_ in released), "松开后仍有输入")
    ticks = re.findall(r"FOOT_CLOCK local=(\d+) request=(-?\d+) latest=(-?\d+) ground=(\w+)", rest)
    require(len(ticks) >= 8 and all(g == "true" and int(q) >= 0 for _, q, _, g in ticks),
            "松键后本地失足或样本不足")
    clocks = re.findall(r"FOOT_CLOCK local=(\d+) request=(-?\d+) latest=(-?\d+) ground=(\w+)", walk)
    landed = next((i for i, v in enumerate(clocks) if v[3] == "true"), len(clocks))
    require(re.search(r"FOOT_CLOCK .*?ground=true", walk.partition("forward on")[0]) and
            all(g == "true" and 0 <= int(q) <= int(latest) for _, q, latest, g in clocks[landed:]),
            "未先落脚、落脚后失去支撑或使用未知姿态")
    arrivals = {(int(t), int(w)): coords(cell) for t, cell, w in re.findall(
        r"FOOT actor=server .*?pose=(\d+) .*?ground=true .*? face=([-\d, ]+)@(\d+)", rest)}
    publications = [(int(t), coords(site), int(rev))
                    for t, site, rev in re.findall(
                        r"FOOT_SOURCE actor=server time=(\d+) site=([-\d, ]+) revision=(\d+)", walk)]
    require(publications and all(a[0] < b[0] for a, b in zip(publications, publications[1:])),
            "切片切换时刻不递增")
    switches = [(int(t), coords(a), coords(b)) for t, a, b in re.findall(
        r"STORM_FOOT_TRANSFER side=client tick=(\d+) from=([-\d, ]+) to=([-\d, ]+)", walk)]
    receipts = re.findall(
        r"STORM_CROSS_CHECK from=(\d+) now=(\d+) sameBox=(\w+) verified=(\w+)", walk)
    require(len(switches) == len(receipts) == len(publications)-1 and switches,
            "交接、服务端核验与收到的原格片数量不符")
    for i, ((t, a, b), check) in enumerate(zip(switches, receipts)):
        require(a == publications[i][1] and b == publications[i+1][1]
                and t == int(check[0]) and 0 <= int(check[1])-t <= 2
                and check[2:] == ("true", "true"), "没有双端确认同一次切片交接")
    world = {int(t): tuple(map(float, p.split(", "))) for t, p in re.findall(
        r"FOOT actor=server .*?pose=(\d+) pos=\(([^)]+)\)", rest)}
    exact = []
    for t, at, actor, revision, ground, d, p in re.findall(
            r"FOOT_PLANE time=(\d+) at=(\d+) token=(\d+) revision=(\d+) grounded=(\w+) "
            r"error=(\S+) local=\(([^)]+)\)", rest):
        t, at = int(t), int(at)
        require(actor == token and 0 <= t-at <= 3 and int(revision) <= at, "历史或身份失配")
        source = next((p for p in reversed(publications) if p[0] <= t), None)
        require(source and source[2] == int(revision) and source[0] <= at,
                "脚底观测没有使用同一时段的材料版本")
        if ground == "true" and abs(float(d)) <= 1e-5:
            require((t, at) in arrivals, "脚点未与服务端落脚对应")
            cell = arrivals[t, at]
            require(inside(cell, source[1]), "脚点不在当前已核实的切片内")
            xyz = tuple(map(float, p.split(", ")))
            require(len(xyz) == 3 and all(a-1e-5 <= q <= a+1.00001 for a, q in zip(cell, xyz)),
                    "脚点不在落脚格")
            require(t in world and len(world[t]) == 3 and all(map(math.isfinite, world[t])),
                    "缺少世界坐标")
            exact.append((t, at, cell, xyz))
    times = [t for t, _, _, _ in exact]
    require(len(times) <= 300 and times == sorted(set(times)), "重复、颠倒或过长的停步记录")
    poses = {at for _, at, _, _ in exact}
    require(len(poses) >= 4 and max(poses)-min(poses) >= 8, "松键后独立确证姿态不足")
    require(all(cell[0] > east for _, _, cell, _ in exact), "退回了初始窗口")
    reach = max(math.dist(a, b) for *_, a in exact for *_, b in exact)
    rise = world[exact[-1][0]][1] - world[exact[0][0]][1]
    require(rise > 1, "没有证实松开后继续上升")
    require(reach <= 1.25, "松开后的足底偏移过大")
    return (f"双端核准 {len(switches)} 次交接，客户端触地后 {len(clocks)-landed} 次接地记录，"
            f"松键后 {len(ticks)} 次，服务端 {len(poses)} 个不同姿态的界外脚点，"
            f"{min(poses)}..{max(poses)}，原格脚点直径 {reach:.5f}，世界坐标抬升 {rise:.5f} 格，"
            "未采样时刻不作推断")


def report_timing(log):
    """Read local actor ticks, including a rejected trial. Never a pass criterion."""
    from itertools import groupby

    segment = log.partition("FOOT_BEGIN t=")[2].partition("trace off")[0]
    require(segment and log.count("FOOT_BEGIN t=") == 1, "不能混用多次投放的客户端记录")
    rows = [(int(t), int(known), g == "true", int(ms)) for t, known, g, ms in re.findall(
        r"FOOT_CLOCK local=(\d+) request=-?\d+ latest=(-?\d+) ground=(\w+) ms=(\d+)", segment)]
    first = next((i for i, entry in enumerate(rows) if entry[2]), len(rows))
    rows = rows[first:]
    require(len(rows) >= 2, "缺少初次接地后的角色观测")
    gaps = [(b[3]-a[3], a[0], b[0]) for a, b in zip(rows, rows[1:])]
    require(min(gaps)[0] >= 0, "系统墙钟回退")
    elapsed, one, two = max(gaps)
    groups = [list(group) for known, group in groupby(rows, key=lambda row: row[1]) if known >= 0]
    require(groups, "没有任何已知姿态")
    same = max(groups, key=len)
    print(f"客户端观测，不判通行。接地 {sum(row[2] for row in rows)}/{len(rows)}，"
          f"墙钟最大间隔 {elapsed} ms（本地 {one}→{two}），"
          f"最长重复已知姿态 {same[0][1]} 为 {len(same)} 次，跨度 {same[-1][3]-same[0][3]} ms")


def check_stone(log):
    """Require one actual visitor on both original materials. The measured
    strip runs along authored y=-334 in group 2 and crosses x=-943/-942."""
    active = log.partition("FOOT_BEGIN t=")[2].partition("trace off")[0]
    where = {(int(t), int(at)): coords(p) for t, p, at in re.findall(
        r"FOOT actor=server .*?pose=(\d+) .*?ground=true .*? face=([-\d, ]+)@(\d+)", active)}
    actor = set(re.findall(r"FOOT_SOURCE actor=server .*?token=(\d+)", active))
    versions = [(int(t), int(v), coords(p)) for t, p, v in re.findall(
        r"FOOT_SOURCE actor=server time=(\d+) site=([-\d, ]+) revision=(\d+)", active)]
    require(len(actor) == 1 and versions, "玩家或材料来源不明")
    seen = {}
    for t, at, token, version, error, local, group, material in re.findall(
            r"FOOT_PLANE time=(\d+) at=(\d+) token=(\d+) revision=(\d+) grounded=true error=(\S+) "
            r"local=\(([^)]+)\) group=(\d+) state=Block\{minecraft:(\w+)\}", active):
        if not abs(float(error)) <= 1e-5:
            continue
        t, at = int(t), int(at)
        source = next((v for v in reversed(versions) if v[0] <= t), None)
        require(source and (t, at) in where and 0 <= t-at <= 3 and at >= source[0] and int(version) == source[1]
                and token in actor and group == "2", "材料与访客、组号或脚点姿态不符")
        spot = where[t, at]
        xyz = tuple(map(float, local.split(", ")))
        require(len(xyz) == 3 and all(a-1e-5 <= q <= a+1.00001 for a, q in zip(spot, xyz)),
                "石面脚点与原格不符")
        require(inside(spot, source[2]) and spot[1] == -334 and t not in seen and
                material in ("blackstone", "obsidian"), "未核验的第二臂石面")
        seen[t] = spot, material
    left = [(t, p) for t, (p, kind) in seen.items() if kind == "blackstone" and p[0] == -943]
    right = [(t, p) for t, (p, kind) in seen.items() if kind == "obsidian" and p[0] == -942]
    require(left and right and min(left) < min(right), "未在黑石、黑曜石交界两侧分别实测到同一位玩家")
    return f"精确石面脚点 {len(seen)}，黑石 {min(left)} → 黑曜石 {min(right)}"


def stone_negatives(log):
    for i, alternative in enumerate((
        log.replace("group=2 state=Block", "group=3 state=Block"),
        log.replace("minecraft:blackstone", "minecraft:obsidian"),
        log.replace("minecraft:obsidian", "minecraft:blackstone"),
        log.replace("grounded=true", "grounded=false"),
        re.sub(r"(FOOT_PLANE .*?local=)\(.+?\)", r"\g<1>(0, 0, 0)", log),
        re.sub(r"(FOOT_PLANE .*?revision=)\d+", r"\g<1>0", log),
    )):
        try:
            check_stone(alternative)
        except ValueError:
            continue
        raise ValueError(f"误收石面反例 {i}")
    print("已拒绝 6 个石面反例")


def check_centres(log):
    """Narrowly audit the authorised, same-four-column IDLE experiment."""
    def footprint(point):
        x, _, z = point
        return {(a, b) for a in range((x-7)//16, (x+7)//16+1)
                for b in range((z-7)//16, (z+7)//16+1)}

    active = log.split("/flex storm idle", 1)[-1].partition("trace off")[0]
    leases = re.findall(r"STORM_LEASE t=(\d+) cols=4 users=1 tickets=([^\r\n]+)", active)
    origins = re.findall(r"已申请原格 ([-\d, ]+) 的 4 列", active)
    require(len(leases) == len(origins) == 1 and active.count("STORM_LEASE t=") == 1,
            "必须是原四列申请的一次有效会话")
    actor = set(re.findall(r"FOOT_SOURCE actor=server .*?token=(\d+)", active))
    require(len(actor) == 1, "缺少稳定的服务端访客")
    centre = coords(origins[0])
    issued = int(leases[0][0])
    allowed = {tuple(map(int, p)) for p in re.findall(r"\[(-?\d+), (-?\d+)\]", leases[0][1])}
    require(len(allowed) == 4 and footprint(centre) == allowed, "原申请和实际持有列不同")
    transitions = {(int(t), coords(dest)) for t, dest in re.findall(
        r"STORM_FOOT_TRANSFER side=client tick=(\d+) from=[-\d, ]+ to=([-\d, ]+)", active)}
    moves = list(re.finditer(
        r"STORM_LEASE_MOVE t=(\d+) actor=(\d+) joint=(\d+) checked=(\d+) from=([-\d, ]+) to=([-\d, ]+) "
        r"old=(\S+) new=(\S+) cols=(\d+) end=(\d+)", active))
    require(moves and len(moves) == active.count("STORM_LEASE_MOVE"), "没有有效观察中心移交")
    last = issued
    for row in moves:
        t, token, joint, checked, first, next_, far, near, count, end = row.groups()
        joint, checked, t = map(int, (joint, checked, t))
        new = coords(next_)
        require(token in actor and last < joint <= checked == t-1 and t-joint <= 3 and
                t < int(end) == issued+1200, "会话、截止时刻、身份或到包顺序有误")
        require((joint, new) in transitions and
                f"STORM_CROSS_CHECK from={joint} now={checked} sameBox=true verified=true" in active[:row.start()],
                "没有共同端点或实际客户端交接")
        require(coords(first) == centre and new != centre and inside(new, centre) and
                count == "4" and footprint(new) <= allowed, "跨度过大、原格未核准或增加了列")
        require(0 <= float(near) < float(far) <= 24 and float(near) <= 6, "旧中心已过远或新中心不合格")
        last, centre = t, new
    return f"同一组四列，实时近距交接 {len(moves)} 次，最终中心 {centre}，截止刻仍为 {issued+1200}"


def centre_negatives(log):
    bad = (
        log.replace("STORM_LEASE_MOVE", "MISSING"),
        log.replace("STORM_CROSS_CHECK", "MISSING"),
        log.replace("STORM_FOOT_TRANSFER side=client", "MISSING"),
        re.sub(r"(STORM_LEASE_MOVE .*?actor=)\d+", r"\g<1>0", log, count=1),
        re.sub(r"(STORM_LEASE_MOVE .*?joint=)\d+", r"\g<1>1", log, count=1),
        re.sub(r"(STORM_LEASE_MOVE .*?end=)\d+", r"\g<1>9999999", log, count=1),
        re.sub(r"(STORM_LEASE_MOVE .*?from=)[-\d, ]+ to=", r"\g<1>1, 2, 3 to=", log, count=1),
        re.sub(r"(STORM_LEASE_MOVE .*?old=)\S+", r"\g<1>24.001", log, count=1),
        re.sub(r"(STORM_LEASE_MOVE .*?new=)\S+", r"\g<1>6.001", log, count=1),
        re.sub(r"(STORM_LEASE_MOVE .*?cols=)\d+", r"\g<1>5", log, count=1),
    )
    for i, alternative in enumerate(bad):
        try:
            check_centres(alternative)
        except ValueError:
            continue
        raise ValueError(f"误收移交反例 {i}")
    print(f"已拒绝 {len(bad)} 项移交反例")


def stop_negatives(log):
    before, _, rest = log.partition("forward off")
    for i, part in enumerate((
        rest.replace("FOOT_PLANE", "MISSING"),
        rest.partition("trace off")[0] + rest,
        re.sub(r"(FOOT_PLANE .*?revision=)\d+", r"\g<1>0", rest, count=1),
        re.sub(r"(FOOT_PLANE .*?at=)\d+", r"\g<1>0", rest, count=1),
        re.sub(r"(FOOT_CLOCK .*?ground=)true", r"\g<1>false", rest, count=1),
        re.sub(r"(FOOT_PLANE .*?token=)\d+", r"\g<1>999999999", rest, count=1),
        re.sub(r"(FOOT_PLANE .*?error=)\S+", r"\g<1>.1", rest),
        re.sub(r"(FOOT_PLANE .*?local=)\(.+?\)", r"\g<1>(0, 0, 0)", rest),
    )):
        try:
            post_stop(before + "forward off" + part)
        except ValueError:
            continue
        raise ValueError(f"误收停步对照 {i}")
    for i, alternative in enumerate((
        log.replace("STORM_CROSS_CHECK", "MISSING", 1),
        log.replace("sameBox=true verified=true", "sameBox=true verified=false", 1),
        re.sub(r"(STORM_CROSS_CHECK from=)\d+", r"\g<1>1", log, count=1),
        re.sub(r"(forward on[^\n]*\n.*?FOOT_CLOCK [^\n]*ground=)true", r"\g<1>false",
               log, count=1, flags=re.DOTALL),
        re.sub(r"(FOOT actor=server .*?pos=)\(.+?\)", r"\g<1>(0, 99, 0)", log),
    )):
        try:
            post_stop(alternative)
        except ValueError:
            continue
        raise ValueError(f"误收交接对照 {i}")
    print("已拒绝 8 项停步反例和 5 项交接或随动反例")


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
    parser.add_argument("--stopped", action="store_true", help="另核松键后跨至少八个姿态的界外接触")
    parser.add_argument("--centres", action="store_true", help="核实观察中心移交和授权列、半径、时限")
    parser.add_argument("--stone", action="store_true", help="核对原格黑石和黑曜石分界两边的实际接地材料")
    parser.add_argument("--timing", action="store_true", help="另报首度接地后的逻辑采样间隔，不参与判定")
    opts = parser.parse_args()
    try:
        source = opts.log.read_text(encoding="utf-8", errors="replace")
        if opts.timing:
            report_timing(source)
        print(parse(source))
        if opts.stone:
            print(check_stone(source))
            if opts.negatives:
                stone_negatives(source)
        if opts.centres:
            print(check_centres(source))
            if opts.negatives:
                centre_negatives(source)
        if opts.stopped:
            print(post_stop(source))
            if opts.negatives:
                stop_negatives(source)
        if opts.negatives:
            check_negatives(source)
    except (ValueError, OSError) as exc:
        raise SystemExit(f"核对失败，{exc}")
