"""Strict verifier for M6.5b.1 1:1 continuous client walkthrough logs."""

from __future__ import annotations

import argparse
from pathlib import Path
import re
import sys


KV_RE = re.compile(r"([A-Za-z0-9_]+)=([^\s]+)")
TAG_RE = re.compile(r"\b(M65B1_(?:INIT|TENTACLE|HOLE|REFILL|LADDER|TORSO|JUMPOFF|RELEASE))\b(.*)$")


class VerificationError(ValueError):
    """Raised when a walkthrough log violates M6.5b.1 acceptance invariants."""


def parse_events(text: str) -> dict[str, dict[str, str]]:
    events: dict[str, dict[str, str]] = {}
    for line in text.splitlines():
        m = TAG_RE.search(line)
        if not m:
            continue
        tag, rest = m.group(1), m.group(2)
        events[tag] = dict(KV_RE.findall(rest))
    return events


def _req(cond: bool, msg: str) -> None:
    if not cond:
        raise VerificationError(msg)


def verify_events(events: dict[str, dict[str, str]]) -> str:
    required = [
        "M65B1_INIT",
        "M65B1_TENTACLE",
        "M65B1_HOLE",
        "M65B1_REFILL",
        "M65B1_LADDER",
        "M65B1_TORSO",
        "M65B1_JUMPOFF",
        "M65B1_RELEASE",
    ]
    for tag in required:
        _req(tag in events, f"缺少必要阶段日志：{tag}")

    init = events["M65B1_INIT"]
    uuid = init.get("uuid", "")
    _req(bool(uuid), "缺少玩家 UUID")
    _req(int(init.get("bodyChunks", "-1")) == 0, f"冷启动前 body_v1 区块未归零：{init}")
    _req(int(init.get("invCobble", "-1")) == 5, f"初始圆石数量非 5：{init}")
    _req(int(init.get("invLadder", "-1")) == 8, f"初始梯子数量非 8：{init}")

    for tag in required[1:]:
        ev = events[tag]
        _req(ev.get("uuid") == uuid, f"{tag} 玩家 UUID 发生变化：{ev.get('uuid')} != {uuid}")
        _req(int(ev.get("invCobble", "-1")) == 5, f"{tag} 圆石库存未守恒：{ev}")

    tent = events["M65B1_TENTACLE"]
    _req(tent.get("mode") == "LIVE", f"触手阶段未处于 LIVE 运动态：{tent}")
    _req(int(tent.get("group", "-1")) == 4, f"触手阶段属主组非 whip_1(4)：{tent}")
    _req(tent.get("supported") == "true", f"触手阶段未获得真实承托：{tent}")
    _req(tent.get("clientMatch") == "true", f"触手阶段双端原格/姿态不一致：{tent}")
    _req(int(tent.get("bodyChunks", "0")) > 0, f"触手阶段未按需加载 body_v1 区块：{tent}")

    hole = events["M65B1_HOLE"]
    _req(hole.get("mode") == "LIVE", f"开孔阶段未处于 LIVE 运动态：{hole}")
    _req(hole.get("dropped") == "true" and float(hole.get("dropY", "0")) > 0.35, f"运动中脚下开孔后未失撑下落：{hole}")

    refill = events["M65B1_REFILL"]
    _req(refill.get("mode") == "LIVE", f"补回阶段未处于 LIVE 运动态：{refill}")
    _req(refill.get("supported") == "true", f"补回脚下方块后未重新挡路承托：{refill}")
    _req(refill.get("clientMatch") == "true", f"补回阶段双端原格不一致：{refill}")

    lad = events["M65B1_LADDER"]
    _req(lad.get("mode") == "LIVE", f"梯子阶段未处于 LIVE 运动态：{lad}")
    _req(lad.get("ladder") == "true" and lad.get("onClimbable") == "true", f"1:1 本体梯子未被 FlexBodies.ladder/onClimbable 识别：{lad}")
    _req(float(lad.get("climbY", "0")) > 0.15, f"梯子攀爬未产生真实上升位移：{lad}")
    _req(int(lad.get("invLadder", "-1")) == 7, f"挂载 1 格梯子后库存未正确扣减至 7：{lad}")

    torso = events["M65B1_TORSO"]
    _req(torso.get("mode") == "LIVE", f"躯干阶段未处于 LIVE 运动态：{torso}")
    _req(int(torso.get("group", "-1")) == 0, f"跨臂根进入躯干后属主组非 torso(0)：{torso}")
    _req(torso.get("supported") == "true", f"躯干阶段未获得真实承托：{torso}")
    _req(torso.get("clientMatch") == "true", f"躯干阶段双端原格不一致：{torso}")

    jump = events["M65B1_JUMPOFF"]
    _req(jump.get("supported") == "false", f"跳离回主世界空气后仍残留风暴承托：{jump}")
    _req(jump.get("ladder") == "false" and jump.get("onClimbable") == "false", f"跳离后仍残留梯子状态：{jump}")

    rel = events["M65B1_RELEASE"]
    _req(int(rel.get("bodyChunks", "-1")) == 0, f"远离释放后 body_v1 仍有残留区块：{rel}")
    _req(int(rel.get("force", "-1")) == 0, f"远离释放后 body_v1 仍有残留强载区块：{rel}")

    return (
        f"PASS M65B1_WALKTHROUGH uuid={uuid} chunks=0->{tent['bodyChunks']}->0 "
        f"dropY={hole['dropY']} climbY={lad['climbY']} group=4->0 invCobble=5 invLadder=8->7"
    )


def run_negative_controls(events: dict[str, dict[str, str]]) -> int:
    mutations: list[tuple[str, str, str]] = [
        ("M65B1_TENTACLE", "clientMatch", "false"),
        ("M65B1_TENTACLE", "group", "0"),
        ("M65B1_HOLE", "dropY", "0.10"),
        ("M65B1_REFILL", "supported", "false"),
        ("M65B1_LADDER", "onClimbable", "false"),
        ("M65B1_LADDER", "climbY", "0.02"),
        ("M65B1_TORSO", "group", "4"),
        ("M65B1_TORSO", "uuid", "00000000-0000-0000-0000-000000000000"),
        ("M65B1_JUMPOFF", "supported", "true"),
        ("M65B1_RELEASE", "bodyChunks", "2"),
        ("M65B1_RELEASE", "invCobble", "4"),
    ]
    rejected = 0
    for tag, key, bad in mutations:
        broken = {k: dict(v) for k, v in events.items()}
        broken[tag][key] = bad
        try:
            verify_events(broken)
        except VerificationError:
            rejected += 1
        else:
            raise AssertionError(f"负例未被拒绝：{tag}.{key}={bad}")
    return rejected


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Verify M6.5b.1 1:1 walkthrough log")
    parser.add_argument("log", type=Path)
    parser.add_argument("--negatives", action="store_true")
    args = parser.parse_args(argv)
    text = args.log.read_text(encoding="utf-8", errors="replace")
    events = parse_events(text)
    summary = verify_events(events)
    print(summary)
    if args.negatives:
        n = run_negative_controls(events)
        print(f"PASS M65B1_NEGATIVES rejected={n}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
