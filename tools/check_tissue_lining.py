#!/usr/bin/env python3
"""核验 M6.3 / M6.3a 材料同化、玻璃衬里与有来源修复的 GameTest 日志与反例。"""
import argparse
from pathlib import Path
import re
import sys


def require(ok, reason):
    if not ok:
        raise ValueError(reason)


def parse(log):
    flight = re.findall(
        r"FLEX_LINING_FLIGHT yaw=([0-9.eE+-]+) halfLined=(\w+) sealedSkipped=(\w+) "
        r"chestSource=(\w+) ordinaryBlocked=(\w+) reload=(\w+) breach=(\w+) "
        r"redamage=(\w+) glassKept=(\w+) lampKept=(\w+) reservedKept=(\w+)", log)
    require(len(flight) == 1, f"期望 1 条 FLEX_LINING_FLIGHT，实得 {len(flight)}")
    f = flight[0]
    require(float(f[0]) > 10.0, f"弯曲角度不足：{f[0]}")
    require(f[1:] == ("repaired", "true", "blocked", "true", "ok", "repaired",
                      "repaired", "true", "true", "true"), f"玻璃衬里或修复飞行校验失败：{f}")

    mid = re.findall(
        r"FLEX_LINING_MIDFLIGHT glassFace=(\w+) midFlightGlass=(\w+) "
        r"recoverRefused=(\w+) negativeNbt=(\d+) refund=(\w+)", log)
    require(len(mid) == 1, f"期望 1 条 FLEX_LINING_MIDFLIGHT，实得 {len(mid)}")
    m = mid[0]
    require((m[0], m[1], m[2], int(m[3]), m[4]) == ("blocked", "held", "true", 2, "ok"),
            f"途中衬玻璃/回滚校验失败：{m}")

    assim = re.findall(
        r"FLEX_ASSIM_SIDE assimSurface=(\w+) playerSurface=(\w+) veto=(\w+) "
        r"normalDrop=(\w+):(\d+) contentsDestroyed=(\w+) playerChest=(\w+)", log)
    require(len(assim) == 1, f"期望 1 条 FLEX_ASSIM_SIDE，实得 {len(assim)}")
    a = assim[0]
    require((a[0], a[1], a[2], a[3], int(a[4]), a[5], a[6])
            == ("storm_block", "chest", "preserved", "storm_block", 1, "true", "intact"),
            f"同化箱与普通箱对照失败：{a}")

    require(len(re.findall(r"FLEX_TISSUE_TEST .*glass=blocked .*reserved=blocked .*legacy=unclaimed", log)) == 1,
            "缺少 FLEX_TISSUE_TEST 身份与玻璃校验")
    require(len(re.findall(r"FLEX_REPAIR_TEST .*glass=blocked .*placeVeto=rollback .*replay=0", log)) == 1,
            "缺少 FLEX_REPAIR_TEST 光束修复校验")
    require("WOUND_LINER sealed=0 layers=1,1,3,3,1 glassRemaining=55 resealed=0" in log,
            "缺少 WOUND_LINER 逐层修复校验")
    require("WOUND_BENT yaw=" in log and "glass=blocked" in log,
            "缺少 WOUND_BENT 弯曲玻璃校验")

    return {
        "yaw": float(f[0]),
        "negativeNbt": int(m[3]),
        "normalDrop": f"{a[3]}:{a[4]}",
    }


def negative_controls(log):
    cases = [
        ("密封伤口未被跳过", ("sealedSkipped=true", "sealedSkipped=false")),
        ("容器未拦截修复来源", ("chestSource=blocked", "chestSource=allowed")),
        ("普通增生误填玩家洞", ("ordinaryBlocked=true", "ordinaryBlocked=false")),
        ("重开丢失状态", ("ordinaryBlocked=true reload=ok", "ordinaryBlocked=true reload=fail")),
        ("玻璃被绕过", ("glassKept=true", "glassKept=false")),
        ("红石灯被覆盖", ("lampKept=true", "lampKept=false")),
        ("显式预留被覆盖", ("reservedKept=true", "reservedKept=false")),
        ("四面玻璃仍可生长", ("glassFace=blocked", "glassFace=ready")),
        ("途中衬玻璃丢失材料", ("midFlightGlass=held", "midFlightGlass=lost")),
        ("负控 NBT 数量不足", ("negativeNbt=2", "negativeNbt=1")),
        ("退款失败", ("recoverRefused=true negativeNbt=2 refund=ok", "recoverRefused=true negativeNbt=2 refund=fail")),
        ("同化箱外观泄露", ("assimSurface=storm_block", "assimSurface=chest")),
        ("普通箱被误同化", ("playerSurface=chest", "playerSurface=storm_block")),
        ("普通拆取多掉物品", ("normalDrop=storm_block:1", "normalDrop=storm_block:2")),
        ("取消事件丢内容", ("veto=preserved", "veto=lost")),
        ("普通箱被波及", ("playerChest=intact", "playerChest=broken")),
    ]
    for label, (old, new) in cases:
        require(old in log, f"基准日志缺少断言片段：{old}")
        mutated = log.replace(old, new, 1)
        try:
            parse(mutated)
        except ValueError:
            continue
        raise AssertionError(f"反例未被拦截：{label}")
    return len(cases)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("log", type=Path)
    parser.add_argument("--negatives", action="store_true")
    args = parser.parse_args()
    text = args.log.read_text(encoding="utf-8", errors="replace")
    result = parse(text)
    msg = f"PASS yaw={result['yaw']:.2f} negativeNbt={result['negativeNbt']} normalDrop={result['normalDrop']}"
    if args.negatives:
        msg += f" negatives={negative_controls(text)}"
    print(msg)


if __name__ == "__main__":
    try:
        main()
    except (ValueError, AssertionError, OSError) as exc:
        print(f"FAIL: {exc}", file=sys.stderr)
        sys.exit(1)
