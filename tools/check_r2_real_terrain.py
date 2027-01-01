#!/usr/bin/env python3
"""Verify R2 zero-/ringv3-seed 1:1 real-terrain live-flow showcase log and screenshots."""
import argparse
from pathlib import Path
import re
import struct

EXPECTED_WAVES = [
    ("WAVE1_OAK", "oak_log", 9),
    ("WAVE2_COBBLE", "cobblestone", 9),
    ("WAVE3_DIRT", "dirt", 9),
]
EXPECTED_SHOTS = [
    "R2_01_SiteReady",
    "R2_02_BeamPeel",
    "R2_03_HelixRise",
    "R2_04_SecondWavePeel",
    "R2_05_MultiWaveAscent",
    "R2_06_WideHero_EXACT",
]
PNG_MAGIC = b"\x89PNG\r\n\x1a\n"


def check(ok, msg):
    if not ok:
        raise ValueError(msg)


def audit_log(text):
    # 1. Zero /ringv3 seed & clean lifecycle guarantees
    lower = text.lower()
    check("/ringv3" not in lower, "forbidden /ringv3 command detected in R2 real-terrain capture")
    check("3b0f5b4a-9b90-4a8e-a12c-7e83a159f001" not in lower, "synthetic DEMO_STAGE UUID detected")
    check("invalid director input" not in lower, "director script syntax error detected")
    check(
        re.search(r"STORM_STAGE t=\d+ op=stop\b", text) is not None
        and re.search(r"\[showcase\] \d+ quit\s*$", text, flags=re.MULTILINE) is not None,
        "unclean shutdown (missing op=stop or anchored quit)",
    )
    check("Stopping volume presentation" not in text, "unexpected volume abort")
    check("accepted=false" not in text and "FLEX_TENDRIL_PAUSE" not in text, "unaccepted or paused transfer")
    check(
        re.search(r"/(?:ERROR|FATAL)\] \[io\.gi\.re\.wi\.", text) is None,
        "witherstorm mod ERROR/FATAL log entry detected",
    )

    # 2. Verify true 1:1 LIVE M6.5a EXACT backend without fallback
    check(
        "STORM_EXACT_BACKEND compute=true capable=true" in text,
        "missing M6.5a EXACT compute backend confirmation",
    )
    check(
        re.search(r"STORM_RENDER\b[^\n]*\bfallback=false\b", text) is not None,
        "renderer fell back or missing STORM_RENDER fallback=false",
    )
    check(
        "STORM_VIEW_READY mode=LIVE origin=80, 660, 160 divisor=1" in text,
        "missing 1:1 LIVE STORM_VIEW_READY confirmation",
    )

    # 3. Split by wave markers and verify exact 9+9+9 = 27 real-terrain receipts + full conservation
    parts = re.split(r"\[showcase\] \d+ /say R2_(WAVE\d+_\w+)\s*$", text, flags=re.MULTILINE)
    wave_names = [w[0] for w in EXPECTED_WAVES]
    check(parts[1::2] == wave_names, f"wave markers mismatch: got {parts[1::2]}, expected {wave_names}")

    for idx in (1, 2, 3):
        marker = f"R2_WAVE{idx}_CLEAR"
        check(
            re.search(
                r"\[showcase\] \d+ /execute if block 62 247 1252 air run say " + marker + r"\s*$",
                text,
                flags=re.MULTILINE,
            ),
            f"missing center-cell execute check for {marker}",
        )
        check(
            re.search(r"\[CHAT\] .+ " + marker + r"$", text, flags=re.MULTILINE),
            f"missing center-cell clear marker {marker}",
        )

    seen_receipts = set()
    last_credited = 0
    last_flying = 0
    for (wave_name, mat_hint, expected), section in zip(EXPECTED_WAVES, parts[2::2], strict=True):
        check(
            re.search(r"STORM_STAGE t=\d+ op=lift 授权 1 号头牵引半径 2 的表层", section) is not None,
            f"{wave_name}: missing STORM_STAGE op=lift authorization",
        )
        paid = re.findall(
            r"FLEX_TENDRIL_HELD id=([\da-f-]+) group=12 source=([-\d, ]+) material=([^\s]+)",
            section,
        )
        rows = re.findall(
            r"STORM_SUPPLY receipt=([\da-f-]+) group=12 pos=([-\d, ]+) accepted=true "
            r"实收 (\d+) 格 · 环流 (\d+) 格 · 手持 (\d+) 格 · 放回 (\d+) 格 · "
            r"已吞入 (\d+) 格 · 普通材料 (\d+) 格，(\d+) 种状态 · 带数据 (\d+) 格 · 封存 (\d+) 页",
            section,
        )
        check(
            len(rows) == expected and len(paid) == expected,
            f"{wave_name}: expected {expected} debits, got paid={len(paid)} supply={len(rows)}",
        )
        check(
            [(uid, xyz) for uid, xyz, _ in paid] == [(uid, xyz) for uid, xyz, *_ in rows],
            f"{wave_name}: FLEX_TENDRIL_HELD vs STORM_SUPPLY mismatch",
        )
        check(
            all(mat_hint in mat for _, _, mat in paid),
            f"{wave_name}: unexpected material (expected {mat_hint})",
        )
        check(len({xyz for _, xyz, _ in paid}) == expected, f"{wave_name}: duplicate cell within wave")
        for uid, xyz, credited_s, flying_s, hands_s, placed_s, swallowed_s, plain_s, states_s, tagged_s, sealed_s in rows:
            x, y, z = map(int, xyz.split(", "))
            check(61 <= x <= 63 and 246 <= y <= 248 and z == 1252, f"{wave_name}: cell out of bounds {xyz}")
            credited, flying, hands, placed = int(credited_s), int(flying_s), int(hands_s), int(placed_s)
            swallowed, plain, states, tagged, sealed = (
                int(swallowed_s),
                int(plain_s),
                int(states_s),
                int(tagged_s),
                int(sealed_s),
            )
            check(uid not in seen_receipts, f"{wave_name}: duplicate receipt UUID {uid}")
            seen_receipts.add(uid)
            check(credited == len(seen_receipts), f"{wave_name}: non-monotonic credited {credited} != {len(seen_receipts)}")
            check(
                hands == 0 and placed == 0 and swallowed == 0 and plain == 0 and states == 0 and tagged == 0 and sealed == 0,
                f"{wave_name}: unexpected side bucket (hands={hands} placed={placed} swallowed={swallowed} plain={plain} tagged={tagged} sealed={sealed})",
            )
            check(
                credited == flying + hands + placed + swallowed,
                f"{wave_name}: conservation delta != 0 ({credited} vs {flying + hands + placed + swallowed})",
            )
            last_credited = credited
            last_flying = flying
        check(rows[-1][1] == "62, 247, 1252", f"{wave_name}: aim center cell was not lifted last")
        print(f"R2_WAVE_OK {wave_name} material={mat_hint} lifted={expected} total_credited={last_credited}")

    check(
        text.count("STORM_SUPPLY receipt=") == text.count("FLEX_TENDRIL_HELD id=") == len(seen_receipts) == 27,
        f"global receipt count mismatch: {len(seen_receipts)}",
    )
    for stem in EXPECTED_SHOTS:
        check(f"[showcase] VIEW {stem} " in text, f"missing screenshot log entry for {stem}")
    print(f"R2_REAL_TERRAIN_LOG_OK receipts={len(seen_receipts)} flying={last_flying} delta=0 exact=true zero_seed=true")


def audit_shots(shots_dir: Path):
    check(shots_dir.is_dir(), f"shots directory missing: {shots_dir}")
    for stem in EXPECTED_SHOTS:
        png = shots_dir / f"{stem}.png"
        check(png.is_file(), f"missing screenshot file: {png}")
        size = png.stat().st_size
        check(size >= 10_000, f"screenshot too small/corrupt ({size} bytes): {png}")
        header = png.read_bytes()[:24]
        check(len(header) == 24 and header[:8] == PNG_MAGIC and header[12:16] == b"IHDR", f"invalid PNG header: {png}")
        width, height = struct.unpack(">II", header[16:24])
        check((width, height) == (1280, 720), f"unexpected PNG dimensions {width}x{height} (expected 1280x720): {png}")
        print(f"R2_SHOT_OK {png.name} {width}x{height} bytes={size}")
    print(f"R2_REAL_TERRAIN_SHOTS_OK count={len(EXPECTED_SHOTS)}")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("log", type=Path, help="Path to cloud-client.log or showcase log")
    parser.add_argument("--shots", type=Path, default=None, help="Optional directory containing R2_*.png captures")
    args = parser.parse_args()
    audit_log(args.log.read_text(encoding="utf-8", errors="replace"))
    if args.shots is not None:
        audit_shots(args.shots)
