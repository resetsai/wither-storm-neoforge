"""Strict verifier for M6.5b.1 1:1 continuous client walkthrough logs."""

from __future__ import annotations

import argparse
from dataclasses import dataclass, field
from pathlib import Path
import re


# Matches key=value pairs while preserving spaced BlockPos triplets (e.g. from=-115, -601, 237).
KV_RE = re.compile(r"([A-Za-z0-9_]+)=(.*?)(?=\s+[A-Za-z0-9_]+=|$)")
TAG_RE = re.compile(
    r"\b(M65B1_(?:INIT|LAND_TENTACLE|TENTACLE|HOLE|REFILL|LADDER|TORSO|JUMPOFF|RELEASE|HOVER))\b(.*)$"
)
LEASE_RE = re.compile(r"\bSTORM_LEASE\b(.*)$")
LEASE_MOVE_RE = re.compile(r"\bSTORM_LEASE_MOVE\b(.*)$")

TORSO_TARGET_CANON = "-114,-605,236"
MAX_VERT_ERR = 0.25
MAX_HORIZ_ERR = 0.65
MIN_SUPPORT_STREAK = 5
MIN_LADDER_COUNT = 3
MIN_CLIMB_TICKS = 4
MIN_LADDER_STREAK = 4
MIN_LOCAL_CLIMB_Y = 0.50
VANILLA_MAX_LADDER_SPEED = 0.20
LOCAL_CLIMB_SLACK = 0.15


class VerificationError(ValueError):
    """Raised when a walkthrough log violates M6.5b.1 acceptance invariants."""


@dataclass
class ParsedLog:
    events: dict[str, dict[str, str]] = field(default_factory=dict)
    hover_ticks: list[int] = field(default_factory=list)
    lease_events: list[dict[str, str]] = field(default_factory=list)
    lease_moves: list[dict[str, str]] = field(default_factory=list)


def _extract_kv(rest: str) -> dict[str, str]:
    return {k: v.strip() for k, v in KV_RE.findall(rest.strip())}


def _canon_pos(raw: str) -> str:
    return raw.replace(" ", "").strip()


def _parse_int(ev: dict[str, str], key: str, default: int = -1) -> int:
    try:
        return int(ev.get(key, str(default)))
    except ValueError:
        return default


def _parse_float(ev: dict[str, str], key: str, default: float = float("nan")) -> float:
    try:
        return float(ev.get(key, str(default)))
    except ValueError:
        return default


def parse_log(text: str) -> ParsedLog:
    parsed = ParsedLog()
    for line in text.splitlines():
        m = TAG_RE.search(line)
        if m:
            tag, rest = m.group(1), m.group(2)
            kv = _extract_kv(rest)
            if tag == "M65B1_HOVER":
                parsed.hover_ticks.append(_parse_int(kv, "t", -1))
            else:
                parsed.events[tag] = kv
            continue
        lm = LEASE_MOVE_RE.search(line)
        if lm:
            parsed.lease_moves.append(_extract_kv(lm.group(1)))
            continue
        le = LEASE_RE.search(line)
        if le:
            parsed.lease_events.append(_extract_kv(le.group(1)))
    return parsed


def parse_events(text: str) -> dict[str, dict[str, str]]:
    """Backwards-compatible helper returning only the M65B1_* stage map."""
    return parse_log(text).events


def _req(cond: bool, msg: str) -> None:
    if not cond:
        raise VerificationError(msg)


def _verify_sustained_support(tag: str, ev: dict[str, str]) -> None:
    _req(ev.get("mode") == "LIVE", f"{tag} 未处于 LIVE 运动态：{ev}")
    _req(ev.get("supported") == "true", f"{tag} 未获得真实持续承托：{ev}")
    _req(ev.get("ground") == "true", f"{tag} 采样窗口末端未落地 (ground!=true)：{ev}")
    _req(ev.get("clientMatch") == "true", f"{tag} 双端原格/姿态不一致：{ev}")
    vert_err = _parse_float(ev, "vertErr", 999.0)
    horiz_err = _parse_float(ev, "horizErr", 999.0)
    streak = _parse_int(ev, "supportStreak", 0)
    _req(
        vert_err <= MAX_VERT_ERR,
        f"{tag} 末端相对目标格顶面垂直偏差超限 ({vert_err:.4f} > {MAX_VERT_ERR})：{ev}",
    )
    _req(
        horiz_err <= MAX_HORIZ_ERR,
        f"{tag} 末端相对目标格中心水平偏差超限 ({horiz_err:.4f} > {MAX_HORIZ_ERR})：{ev}",
    )
    _req(
        streak >= MIN_SUPPORT_STREAK,
        f"{tag} 连续承托刻数不足 ({streak} < {MIN_SUPPORT_STREAK})：{ev}",
    )


def verify_log(parsed: ParsedLog) -> str:
    events = parsed.events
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
    _req(_parse_int(init, "bodyChunks") == 0, f"冷启动前 body_v1 区块未归零：{init}")
    _req(_parse_int(init, "invCobble") == 5, f"初始圆石数量非 5：{init}")
    _req(_parse_int(init, "invLadder") == 8, f"初始梯子数量非 8：{init}")

    for tag in required[1:]:
        ev = events[tag]
        _req(ev.get("uuid") == uuid, f"{tag} 玩家 UUID 发生变化：{ev.get('uuid')} != {uuid}")
        _req(_parse_int(ev, "invCobble") == 5, f"{tag} 圆石库存未守恒：{ev}")

    # P0 #1: sustained end-of-window support checks on TENTACLE, REFILL, TORSO.
    tent = events["M65B1_TENTACLE"]
    _verify_sustained_support("M65B1_TENTACLE", tent)
    _req(_parse_int(tent, "group") == 4, f"触手阶段属主组非 whip_1(4)：{tent}")
    _req(_parse_int(tent, "bodyChunks", 0) > 0, f"触手阶段未按需加载 body_v1 区块：{tent}")

    hole = events["M65B1_HOLE"]
    _req(hole.get("mode") == "LIVE", f"开孔阶段未处于 LIVE 运动态：{hole}")
    drop_y = _parse_float(hole, "dropY", 0.0)
    _req(
        hole.get("dropped") == "true" and drop_y > 0.35,
        f"运动中脚下开孔后未失撑下落：{hole}",
    )

    refill = events["M65B1_REFILL"]
    _verify_sustained_support("M65B1_REFILL", refill)

    # P0 #2: >=3 contiguous ladder blocks and strictly body-local climb displacement with upper bound.
    lad = events["M65B1_LADDER"]
    _req(lad.get("mode") == "LIVE", f"梯子阶段未处于 LIVE 运动态：{lad}")
    _req(
        lad.get("ladder") == "true" and lad.get("onClimbable") == "true",
        f"1:1 本体梯子未被 FlexBodies.ladder/onClimbable 识别：{lad}",
    )
    ladder_count = _parse_int(lad, "ladderCount", 0)
    climb_ticks = _parse_int(lad, "climbTicks", 0)
    ladder_streak = _parse_int(lad, "ladderStreak", 0)
    climb_y = _parse_float(lad, "climbY", 0.0)
    _req(
        ladder_count >= MIN_LADDER_COUNT,
        f"梯子连续格数不足 ({ladder_count} < {MIN_LADDER_COUNT})：{lad}",
    )
    _req(
        climb_ticks >= MIN_CLIMB_TICKS and ladder_streak >= MIN_LADDER_STREAK,
        f"持续在梯子上的攀爬刻数不足 (climbTicks={climb_ticks}, streak={ladder_streak})：{lad}",
    )
    max_climb_y = min(float(ladder_count), VANILLA_MAX_LADDER_SPEED * climb_ticks + LOCAL_CLIMB_SLACK)
    _req(
        MIN_LOCAL_CLIMB_Y <= climb_y <= max_climb_y,
        f"梯子局部净爬升超出合理区间 [{MIN_LOCAL_CLIMB_Y:.2f}, {max_climb_y:.2f}] (实际 {climb_y:.4f})：{lad}",
    )
    expected_inv_ladder = 8 - ladder_count
    _req(
        _parse_int(lad, "invLadder") == expected_inv_ladder,
        f"挂载 {ladder_count} 格梯子后库存未正确扣减至 {expected_inv_ladder}：{lad}",
    )

    torso = events["M65B1_TORSO"]
    _verify_sustained_support("M65B1_TORSO", torso)
    _req(_parse_int(torso, "group") == 0, f"跨臂根进入躯干后属主组非 torso(0)：{torso}")
    _req(
        _parse_int(torso, "invLadder") == expected_inv_ladder,
        f"躯干阶段梯子库存未守恒：{torso}",
    )

    jump = events["M65B1_JUMPOFF"]
    _req(jump.get("supported") == "false", f"跳离回主世界空气后仍残留风暴承托：{jump}")
    _req(
        jump.get("ladder") == "false" and jump.get("onClimbable") == "false",
        f"跳离后仍残留梯子状态：{jump}",
    )

    rel = events["M65B1_RELEASE"]
    _req(_parse_int(rel, "bodyChunks") == 0, f"远离释放后 body_v1 仍有残留区块：{rel}")
    _req(_parse_int(rel, "force") == 0, f"远离释放后 body_v1 仍有残留强载区块：{rel}")

    # P1-High: forbid any M65B1_HOVER, forbid mid-route lease drop, require real STORM_LEASE_MOVE to torso.
    _req(
        len(parsed.hover_ticks) == 0,
        f"走查全程禁止出现 hover 飞行传送拼接 (M65B1_HOVER ticks={parsed.hover_ticks})",
    )

    t_jump = _parse_int(jump, "t", -1)
    active_leases = [ev for ev in parsed.lease_events if _parse_int(ev, "cols", 0) > 0]
    _req(len(active_leases) >= 1, "日志缺少有效 STORM_LEASE 租约获取记录")
    t_acquire = _parse_int(active_leases[0], "t", -1)
    for ev in parsed.lease_events:
        cols = _parse_int(ev, "cols", -1)
        _req(0 <= cols <= 4, f"STORM_LEASE 列数超限 (cols={cols} > 4)：{ev}")
        t = _parse_int(ev, "t", -1)
        if t_acquire >= 0 and t > t_acquire and (t_jump < 0 or t < t_jump):
            _req(
                cols > 0 and _parse_int(ev, "users", 0) > 0,
                f"连续走查途中租约发生归零断链 (t={t}, cols={cols})：{ev}",
            )

    _req(
        len(parsed.lease_moves) >= 1,
        "全程缺少真实跨臂根顺延事件 STORM_LEASE_MOVE",
    )
    valid_moves = 0
    crossed_to_torso = False
    for mv in parsed.lease_moves:
        t_mv = _parse_int(mv, "t", -1)
        checked = _parse_int(mv, "checked", -1)
        old_d = _parse_float(mv, "old", 999.0)
        new_d = _parse_float(mv, "new", 999.0)
        cols = _parse_int(mv, "cols", 99)
        end_t = _parse_int(mv, "end", -1)
        _req(
            t_mv > 0 and checked + 1 == t_mv,
            f"STORM_LEASE_MOVE 核验刻序异常 (checked={checked}, t={t_mv})：{mv}",
        )
        _req(
            old_d <= 24.0 and new_d <= 6.0 and new_d < old_d,
            f"STORM_LEASE_MOVE 距离约束违反 (old={old_d}, new={new_d})：{mv}",
        )
        _req(1 <= cols <= 4, f"STORM_LEASE_MOVE 触发列扩张 (cols={cols})：{mv}")
        if t_acquire >= 0 and end_t >= 0:
            _req(
                end_t <= t_acquire + 1200,
                f"STORM_LEASE_MOVE 超出原始 1200 刻时限 (end={end_t} > {t_acquire + 1200})：{mv}",
            )
        if _canon_pos(mv.get("to", "")) == TORSO_TARGET_CANON:
            crossed_to_torso = True
        valid_moves += 1

    _req(
        crossed_to_torso,
        f"STORM_LEASE_MOVE 未指向躯干目标格 {TORSO_TARGET_CANON}：{parsed.lease_moves}",
    )

    return (
        f"PASS M65B1_WALKTHROUGH uuid={uuid} chunks=0->{tent['bodyChunks']}->0 "
        f"dropY={hole['dropY']} climbY={lad['climbY']} ladders={ladder_count} "
        f"leaseMoves={valid_moves} group=4->0 invCobble=5 invLadder=8->{expected_inv_ladder}"
    )


def _clone_parsed(parsed: ParsedLog) -> ParsedLog:
    return ParsedLog(
        events={k: dict(v) for k, v in parsed.events.items()},
        hover_ticks=list(parsed.hover_ticks),
        lease_events=[dict(v) for v in parsed.lease_events],
        lease_moves=[dict(v) for v in parsed.lease_moves],
    )


def run_negative_controls(parsed: ParsedLog) -> int:
    mutations: list[tuple[str, str, str]] = [
        ("M65B1_TENTACLE", "clientMatch", "false"),
        ("M65B1_TENTACLE", "group", "0"),
        ("M65B1_HOLE", "dropY", "0.10"),
        ("M65B1_REFILL", "supported", "false"),
        ("M65B1_REFILL", "ground", "false"),
        ("M65B1_REFILL", "vertErr", "1.20"),
        ("M65B1_REFILL", "supportStreak", "1"),
        ("M65B1_LADDER", "onClimbable", "false"),
        ("M65B1_LADDER", "climbY", "0.02"),
        ("M65B1_LADDER", "climbY", "8.0095"),
        ("M65B1_LADDER", "ladderCount", "1"),
        ("M65B1_TORSO", "group", "4"),
        ("M65B1_TORSO", "ground", "false"),
        ("M65B1_TORSO", "horizErr", "2.50"),
        ("M65B1_TORSO", "uuid", "00000000-0000-0000-0000-000000000000"),
        ("M65B1_JUMPOFF", "supported", "true"),
        ("M65B1_RELEASE", "bodyChunks", "2"),
        ("M65B1_RELEASE", "invCobble", "4"),
    ]
    rejected = 0
    for tag, key, bad in mutations:
        broken = _clone_parsed(parsed)
        broken.events[tag][key] = bad
        try:
            verify_log(broken)
        except VerificationError:
            rejected += 1
        else:
            raise AssertionError(f"负例未被拒绝：{tag}.{key}={bad}")

    structural_cases: list[tuple[str, ParsedLog]] = []

    no_move = _clone_parsed(parsed)
    no_move.lease_moves.clear()
    structural_cases.append(("missing_lease_move", no_move))

    wrong_move_to = _clone_parsed(parsed)
    wrong_move_to.lease_moves[0]["to"] = "-115, -601, 238"
    structural_cases.append(("lease_move_wrong_target", wrong_move_to))

    bad_move_dist = _clone_parsed(parsed)
    bad_move_dist.lease_moves[0]["new"] = "7.5"
    structural_cases.append(("lease_move_dist_gt_6", bad_move_dist))

    mid_hover = _clone_parsed(parsed)
    t_mid = _parse_int(parsed.events["M65B1_TENTACLE"], "t", 1200) + 5
    mid_hover.hover_ticks.append(t_mid)
    structural_cases.append(("any_hover", mid_hover))

    mid_drop = _clone_parsed(parsed)
    t_drop = _parse_int(parsed.lease_events[0], "t", 984) + 50
    mid_drop.lease_events.append({"t": str(t_drop), "cols": "0", "users": "0"})
    structural_cases.append(("mid_route_lease_drop", mid_drop))

    for name, broken in structural_cases:
        try:
            verify_log(broken)
        except VerificationError:
            rejected += 1
        else:
            raise AssertionError(f"结构负例未被拒绝：{name}")

    return rejected


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Verify M6.5b.1 1:1 walkthrough log")
    parser.add_argument("log", type=Path)
    parser.add_argument("--negatives", action="store_true")
    args = parser.parse_args(argv)
    text = args.log.read_text(encoding="utf-8", errors="replace")
    parsed = parse_log(text)
    summary = verify_log(parsed)
    print(summary)
    if args.negatives:
        n = run_negative_controls(parsed)
        print(f"PASS M65B1_NEGATIVES rejected={n}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
