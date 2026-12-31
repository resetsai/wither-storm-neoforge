#!/usr/bin/env python3
"""离线检查 docs/archive/logs/flex-landing-walk.txt 的往返与单列边界对照。"""
from pathlib import Path
import argparse
import re


def check(lines):
    logs = "\n".join(lines)
    visits = re.split(r"STORM_LEASE_LAND t=\d+ y=[-\d.]+", logs)
    if len(visits) != 3:
        raise ValueError("需要恰好两次实际降落")
    _, four, single = visits
    first_trace = four.partition("STORM_LEASE_RESUME")[0]
    positions = re.findall(r"TRACE tick=\d+ .*?st=\d+ sx=([^ ]+) sy=([^ ]+) sz=([^ ]+) sg=(true|false)", first_trace)
    if len(positions) < 22:
        raise ValueError("未得到足够的服务端往返记录")
    xs = [float(p[0]) for p in positions]
    if not (xs[0] < 52 and max(xs) > 60 and xs[-1] < 53):
        raise ValueError("未跨越切片并返回")
    if any(abs(float(y)-147) > 1e-4 or g != "true" for _, y, _, g in positions):
        raise ValueError("途中失去承托")
    opens = re.findall(r"STORM_PATCH_OPEN t=\d+ group=2 site=(-?\d+), -334, 243 ", four)
    if len(set(opens)) < 2:
        raise ValueError("没有实际开启两个相邻切片")
    cow = re.findall(r"STORM_LOCAL_VISITOR t=\d+ age=(\d+) pos=.*?ground=true onPatch=true", first_trace)
    if not cow or max(map(int,cow)) < 85:
        raise ValueError("未观察到非玩家同时承托")
    after = single.partition("STORM_LEASE_RESUME")[2]
    after = re.split(r"STORM_LEASE t=\d+ cols=[1-4] ", after, maxsplit=1)[0]
    remain = re.findall(r"STORM_LOCAL_ACTOR t=\d+ at=\(([^,]+), ([^,]+), [^)]*\) ground=(true|false) flight=(true|false)", after)
    beyond = [(float(x), float(y), flight) for x,y,_,flight in remain if float(x) > 56]
    if not beyond or any(flight != "true" or y < 146.95 for _,y,flight in beyond):
        raise ValueError("单列边界未能恢复创造飞行")
    if not re.search(r"STORM_LOCAL t=\d+ all=0 holders=0 full=0 ticking=0 entity=0", after):
        raise ValueError("未证实卸载")
    print(f"walk {xs[0]:.3f}→{max(xs):.3f}→{xs[-1]:.3f} samples={len(xs)} "
          f"new={opens} visitor={max(map(int,cow))} flight_samples={len(beyond)} "
          f"min_y={min(y for _,y,_ in beyond):.3f} "
          f"corrections={four.count('FLEX_CORRECT')}/{after.count('FLEX_CORRECT')}")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("log", type=Path)
    try:
        check(parser.parse_args().log.read_text(encoding="utf-8", errors="replace").splitlines())
    except (ValueError, OSError) as exc:
        raise SystemExit(f"未通过，{exc}")
