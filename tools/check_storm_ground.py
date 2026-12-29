#!/usr/bin/env python3
"""按同一位访客的四个真实事件区分临时接地标志、位置还原和历史脚点。"""
import argparse
from dataclasses import dataclass
import math
from pathlib import Path
import re


def require(condition, reason):
    if not condition:
        raise ValueError(reason)


def vector(s):
    v = tuple(map(float, s.split(", ")))
    require(len(v) == 3 and all(map(math.isfinite, v)), "无效位置")
    return v


@dataclass(frozen=True)
class Flag:
    point: tuple
    ground: bool
    blocked: bool
    dy: float
    movement: tuple
    fall: float


def parse(text):
    require(text.count("FOOT_BEGIN t=") == 1 and text.count("trace off") == 1, "只接受单次实录")
    active = text.split("FOOT_BEGIN t=")[1].split("trace off")[0]
    phases = {}
    tokens = set(re.findall(r"FOOT_SOURCE actor=server .*? token=(\d+)", active))
    require(len(tokens) == 1, "访客身份不明")
    for t, token, phase, p, g, v, dy, last, fall in re.findall(
            r"FOOT_FLAGS time=(\d+) token=(\d+) phase=(\S+) pos=\(([^)]+)\) g=(\w+) v=(\w+) "
            r"speedY=(\S+) last=\(([^)]+)\) fall=(\S+)", active):
        row = phases.setdefault(int(t), {})
        require(math.isfinite(float(dy)) and math.isfinite(float(fall)), "非有限速度或高度")
        require(token in tokens and phase not in row, "替换访客或重复相位")
        require(g in ("true", "false") and v in ("true", "false"), "无效旗标")
        row[phase] = Flag(vector(p), g == "true", v == "true", float(dy), vector(last), float(fall))
    require(phases, "缺少玩家事件")
    born = int(re.search(r"FOOT_BEGIN t=(\d+)", text)[1])
    # FOOT_PLANE.time is the last accepted source tick, not necessarily
    # the current server world clock. Join through the measured actor age.
    clock = {}
    for age, pose, pos, ground in re.findall(
            r"FOOT actor=server age=(\d+) pose=(\d+) pos=\(([^)]+)\) ground=(\w+)", active):
        t = born + int(age)
        sample = phases.get(t, {}).get("entity.post")
        require(ground in ("true", "false") and sample and sample.point == vector(pos) and sample.ground == (ground == "true"),
                "玩家事件与实测位置或旗标不符")
        require(int(pose) not in clock and 0 <= t-int(pose) <= 1, "接收姿态时刻不符")
        clock[int(pose)] = t
    contact = {}
    for t, at, token, version, ground, error, site in re.findall(
            r"FOOT_PLANE time=(\d+) at=(\d+) token=(\d+) revision=(\d+) grounded=(\w+) "
            r"error=(\S+) local=\(([^)]+)\)", active):
        t, at = int(t), int(at)
        require(token in tokens and t in clock and clock[t] not in contact, "重复、更换或缺少脚点记录")
        require(ground in ("true", "false") and math.isfinite(float(error)), "无效脚点")
        require(0 <= t-at <= 3 and int(version) <= at, "脚点过期")
        if abs(float(error)) <= 1e-5:
            t = clock[t]
            sample = phases.get(t, {}).get("entity.post")
            require(sample and sample.ground == (ground == "true"), "事件旗标不一致")
            contact[t] = at, int(version), vector(site)
    require(contact, "没有脚点")
    return phases, contact


def witness(text):
    phases, feet = parse(text)
    order = ["entity.post", "player.pre", "player.post", "server.post"]
    covered = 0
    stale = []
    observed = []
    for t in sorted(feet):
        row = phases[t]
        if list(row) != order:
            continue
        level, before, after, final = row.values()
        covered += 1
        if not level.ground:
            stale.append(t)
        if not level.ground or level != before or after.ground or after.blocked:
            continue
        if (not after.point[1] < before.point[1] or final.point != before.point or final.ground
                or final.blocked or final.dy != after.dy or not after.dy < before.dy <= 0):
            continue
        if not math.isclose(after.point[1] - before.point[1], before.dy, rel_tol=0, abs_tol=1e-9):
            continue
        if not (before.movement == after.movement == final.movement
                and before.fall == after.fall == final.fall == 0):
            continue
        # The next level sample has to be the same position, same material
        # revision, same historical pose and same foot. No claim of support on
        # the *new* pose. Require a later grounded measurement on a newer pose.
        following = phases.get(t+1, {}).get("entity.post")
        if following != final or feet.get(t+1) != feet[t]:
            continue
        for u in range(t+2, t+6):
            other = phases.get(u, {}).get("entity.post")
            if not other or u not in feet:
                continue
            if other.ground and other.point != level.point and feet[u][0] > feet[t][0]:
                observed.append((t, u, feet[t][0], before.point[1], after.point[1], final.point[1]))
                break
    require(observed, "缺少同一脚点经过临时移动、位置还原及再次接地的完整样本")
    return covered, stale, observed


def unchanged(text):
    """Older runs record source pose and position, not inner tick phases."""
    require(text.count("FOOT_BEGIN t=") == 1 and text.count("trace off") == 1, "只接受单次实录")
    active = text.partition("FOOT_BEGIN t=")[2].partition("trace off")[0]
    token = set(re.findall(r"FOOT_SOURCE actor=server .*? token=(\d+)", active))
    require(len(token) == 1, "缺少唯一访客")
    actors = {}
    for time, point, ground in re.findall(
            r"FOOT actor=server age=\d+ pose=(\d+) pos=\(([^)]+)\) ground=(\w+)", active):
        require(int(time) not in actors, "重复记录")
        actors[int(time)] = vector(point), ground
    feet = {}
    for time, at, actor, version, ground, error, local in re.findall(
            r"FOOT_PLANE time=(\d+) at=(\d+) token=(\d+) revision=(\d+) grounded=(\w+) "
            r"error=(\S+) local=\(([^)]+)\)", active):
        t = int(time)
        require(actor in token and t in actors and t not in feet and actors[t][1] == ground,
                "缺失、重复或身份错位")
        require(ground in ("true", "false") and math.isfinite(float(error)) and int(version) <= int(at),
                "无效脚点数据")
        if abs(float(error)) <= 1e-5 and 0 <= t-int(at) <= 3:
            feet[t] = int(version), int(at), vector(local), actors[t][0]
    negative = [t for t in feet if actors[t][1] == "false"]
    known = [t for t in negative if feet.get(t-1) == feet[t] and
             any(feet.get(k) == feet[t] and actors[k][1] == "true" for k in range(t-3, t))]
    require(negative, "无接地标志为假的历史脚点")
    print(f"服务端位置 {len(actors)}，精确脚点 {len(feet)}，未接地 {len(negative)}，"
          f"与刚才的已确认接地点完全相同 {len(known)}，不能确认 {sorted(set(negative)-set(known))}")


def verify_exit(text):
    """For the explicit arm 2 IDLE recipe. No reconstruction of lost movement packets."""
    import os
    import subprocess
    import tempfile
    from check_storm_arms import dependency

    origins = re.findall(r"STORM_VIEW_READY mode=BIND origin=([-\d, ]+) divisor=1", text)
    setup, _, walk = text.partition("FOOT_BEGIN t=")
    leases = re.findall(r"已申请原格 ([-\d, ]+) 的 4 列", setup.partition("/flex storm idle")[2])
    require(len(origins) == len(leases) == 1 and "group=2 " in setup, "缺少唯一 1∶1 第二臂来源")
    exits = re.findall(r"STORM_LEASE t=(\d+) cols=0 users=0", walk.partition("trace off")[0])
    require(len(exits) == 1, "没有唯一提前释放记录")
    when = int(exits[0])
    phases, _ = parse(text)
    first = phases.get(when-1, {}).get("server.post")
    last = phases.get(when, {}).get("server.post")
    after = phases.get(when+1, {}).get("entity.post")
    require(first and last and after and first.point == last.point != after.point, "缺少跨界前后实测位置")
    require(f"STORM_SUPPORT_INVALID tick={when} " in walk and
            "request=-1 latest=-1 ground=false" in walk.split(f"STORM_LEASE t={when} ")[1],
            "未记录实际切片失效")
    root = Path(__file__).resolve().parents[1]
    cp = [dependency("org.joml", "joml", "1.10.5"), dependency("com.google.code.gson", "gson", "2.10.1")]
    with tempfile.TemporaryDirectory(prefix="storm-lease-") as out:
        subprocess.run(["javac", "--release", "21", "-sourcepath", root / "src/flex/java",
                        "-cp", os.pathsep.join(cp), "-d", out, root / "tools/StormLeaseAudit.java"], check=True)
        paths = os.pathsep.join([out, str(root / "src/flex/resources"), *cp])
        subprocess.run(["java", "-Xmx512m", "-cp", paths, "io.github.resetsai.witherstorm.flex.motion.StormLeaseAudit",
                        root / "models/storm-v1/data", str(when), *origins[0].split(", "), *leases[0].split(", "),
                        *map(str, last.point), *map(str, after.point)], check=True)


def negatives(text):
    cases = (
        text + text,
        text.replace("phase=server.post", "phase=unknown"),
        text.replace("phase=player.post", "phase=unknown"),
        text.replace("phase=player.pre", "phase=unknown"),
        re.sub(r"(FOOT_FLAGS .*?token=)\d+", r"\g<1>0", text),
        re.sub(r"(phase=server.post pos=)\([^)]*\)", r"\g<1>(0, 0, 0)", text),
        re.sub(r"(phase=player.post .*?g=)false", r"\g<1>true", text),
        re.sub(r"(phase=server.post .*?speedY=)\S+", r"\g<1>0", text),
        re.sub(r"(FOOT_PLANE .*?error=)\S+", r"\g<1>0.01", text),
    )
    for index, case in enumerate(cases):
        try:
            witness(case)
        except ValueError:
            continue
        raise ValueError(f"误收反例 {index}")
    print(f"已拒绝 {len(cases)} 项对照")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("log", type=Path)
    parser.add_argument("--negatives", action="store_true")
    parser.add_argument("--prior-only", action="store_true", help="只有历史脚底记录时，仅比较位置")
    parser.add_argument("--exit", action="store_true", help="用 Java 21 和开发缓存复算第二臂 24 格退票反例")
    args = parser.parse_args()
    text = args.log.read_text(encoding="utf-8", errors="replace")
    unchanged(text)
    if args.prior_only:
        require(not (args.negatives or args.exit), "位置比较模式不能核对四相位或退票")
        return
    n, stale, examples = witness(text)
    print(f"四个相位齐全的脚点 {n}，其中实体采样未接地 {len(stale)}，"
          f"完整确认位置还原并再次接地 {len(examples)} 组")
    for t, u, pose, y, transient, restored in examples:
        print(f"t{t} 见证 {pose}，Y {y:.6f} → {transient:.6f} → {restored:.6f}，"
              f"t{t+1} 同一脚点，至 t{u} 已接地")
    if args.negatives:
        negatives(text)
    if args.exit:
        verify_exit(text)


if __name__ == "__main__":
    try:
        main()
    except (OSError, ValueError) as error:
        raise SystemExit(f"不能确认，{error}")
