#!/usr/bin/env python3
"""Mechanical verifier for R3 1:1 EXACT full-body repair headless client capture."""

from __future__ import annotations

import argparse
import math
import re
import struct
import sys
import zlib
from pathlib import Path

PNG_MAGIC = b"\x89PNG\r\n\x1a\n"
EXPECTED_SHOTS = [
    "R35_01_IntactBodyAndRing",
    "R35_02_WoundCarvedExact",
    "R35_03_RepairArcMidFlight",
    "R35_04_GlassLinedDeflect",
    "R35_05_GlassRemovedHealed",
]
SUPPLY_RE = re.compile(
    r"实收\s+(\d+)\s+格\s*·\s*环流\s+(\d+)\s+格\s*·\s*手持\s+(\d+)\s+格\s*·\s*放回\s+(\d+)\s+格\s*·\s*已吞入\s+(\d+)\s+格"
)
DISPATCH_RE = re.compile(
    r"REPAIR_DISPATCH\s+tick=(\d+)\s+dispatched=(\d+)\s+committed=(\d+)\s+deflected=(\d+)\s+activeLeases=(\d+)"
)
EXACT_HOLES_RE = re.compile(r"STORM_EXACT_EDIT\s+holes=(\d+)\s+batches=(\d+)")
EXACT_SECTIONS_RE = re.compile(r"STORM_EXACT_EDIT\s+sections=(\d+)\s+pages=(\d+)\s+batches=(\d+)")


def decode_png_rgb(path: Path) -> tuple[int, int, bytes]:
    data = path.read_bytes()
    if not data.startswith(PNG_MAGIC):
        raise ValueError(f"{path.name}: invalid PNG magic")
    pos = 8
    width = height = bit_depth = color_type = 0
    idat_chunks: list[bytes] = []
    while pos + 8 <= len(data):
        length, ctype = struct.unpack(">I4s", data[pos : pos + 8])
        chunk = data[pos + 8 : pos + 8 + length]
        pos += 12 + length
        if ctype == b"IHDR":
            width, height, bit_depth, color_type, comp, filt, interlace = struct.unpack(">IIBBBBB", chunk)
            if bit_depth != 8 or comp != 0 or filt != 0 or interlace != 0:
                raise ValueError(f"{path.name}: unsupported PNG format depth={bit_depth} interlace={interlace}")
            if color_type not in (2, 6):
                raise ValueError(f"{path.name}: unsupported PNG color_type={color_type}")
        elif ctype == b"IDAT":
            idat_chunks.append(chunk)
        elif ctype == b"IEND":
            break
    if width <= 0 or height <= 0:
        raise ValueError(f"{path.name}: missing IHDR")
    bpp = 3 if color_type == 2 else 4
    stride = width * bpp
    raw = zlib.decompress(b"".join(idat_chunks))
    expected_len = height * (stride + 1)
    if len(raw) != expected_len:
        raise ValueError(f"{path.name}: unexpected decompressed size {len(raw)} != {expected_len}")

    out = bytearray(width * height * 3)
    prev = bytearray(stride)
    cur = bytearray(stride)
    idx = 0
    for y in range(height):
        ftype = raw[idx]
        idx += 1
        row = raw[idx : idx + stride]
        idx += stride
        if ftype == 0:
            cur[:] = row
        elif ftype == 1:
            for i in range(stride):
                left = cur[i - bpp] if i >= bpp else 0
                cur[i] = (row[i] + left) & 0xFF
        elif ftype == 2:
            for i in range(stride):
                cur[i] = (row[i] + prev[i]) & 0xFF
        elif ftype == 3:
            for i in range(stride):
                left = cur[i - bpp] if i >= bpp else 0
                cur[i] = (row[i] + ((left + prev[i]) >> 1)) & 0xFF
        elif ftype == 4:
            for i in range(stride):
                a = cur[i - bpp] if i >= bpp else 0
                b = prev[i]
                c = prev[i - bpp] if i >= bpp else 0
                p = a + b - c
                pa, pb, pc = abs(p - a), abs(p - b), abs(p - c)
                pr = a if (pa <= pb and pa <= pc) else (b if pb <= pc else c)
                cur[i] = (row[i] + pr) & 0xFF
        else:
            raise ValueError(f"{path.name}: unknown PNG filter {ftype}")
        dst_off = y * width * 3
        if bpp == 3:
            out[dst_off : dst_off + stride] = cur
        else:
            for x in range(width):
                s = x * 4
                d = dst_off + x * 3
                out[d] = cur[s]
                out[d + 1] = cur[s + 1]
                out[d + 2] = cur[s + 2]
        prev[:] = cur
    return width, height, bytes(out)


def analyze_rgb(rgb: bytes) -> dict[str, float | int]:
    n = len(rgb) // 3
    magenta = 0
    lum_sum = 0.0
    lum_sq = 0.0
    samples = 0
    for i in range(0, len(rgb), 3):
        r, g, b = rgb[i], rgb[i + 1], rgb[i + 2]
        if r >= 170 and b >= 160 and g <= 120 and (r - g) >= 80 and (b - g) >= 80:
            magenta += 1
        if (i // 3) & 3 == 0:
            lum = 0.299 * r + 0.587 * g + 0.114 * b
            lum_sum += lum
            lum_sq += lum * lum
            samples += 1
    mean = lum_sum / max(1, samples)
    var = max(0.0, (lum_sq / max(1, samples)) - mean * mean)
    return {"pixels": n, "lum_mean": mean, "lum_std": math.sqrt(var), "magenta": magenta}


def frame_diff_ratio(rgb_a: bytes, rgb_b: bytes) -> float:
    changed = 0
    total = 0
    for i in range(0, len(rgb_a), 12):  # stride 4 pixels
        if abs(rgb_a[i] - rgb_b[i]) + abs(rgb_a[i + 1] - rgb_b[i + 1]) + abs(rgb_a[i + 2] - rgb_b[i + 2]) > 24:
            changed += 1
        total += 1
    return changed / max(1, total)


def has_real_shader_error(text: str) -> str | None:
    for line in text.splitlines():
        if "irisshaders" in line or "ClassNotFoundException" in line:
            continue
        if re.search(r"\b(?:GLSL|ShaderException|OpenGL error|GL_INVALID_|shader.*compile.*fail|failed to compile shader)\b", line, re.I):
            return line[:160]
    return None


def audit_log(text: str, require_tnt: bool) -> list[str]:
    errors: list[str] = []
    lower = text.lower()

    if "/ringv3" in lower:
        errors.append("Forbidden synthetic /ringv3 command detected in log")
    if "3b0f5b4a-9b90-4a8e-a12c-7e83a159f001" in lower:
        errors.append("Forbidden DEMO_STAGE UUID detected in log")
    if "invalid director input" in lower:
        errors.append("Invalid director input detected in log")
    if "Stopping volume presentation" in text:
        errors.append("Unexpected 'Stopping volume presentation' abort")
    if "accepted=false" in text:
        errors.append("Rejected packet (accepted=false) detected")
    if "FLEX_TENDRIL_PAUSE" in text:
        errors.append("Tendril pause detected during capture")
    if not re.search(r"STORM_STAGE\s+t=\d+\s+op=stop\b", text):
        errors.append("Missing clean STORM_STAGE op=stop shutdown line")
    if not re.search(r"\[showcase\]\s+\d+\s+quit\s*$", text, re.M):
        errors.append("Missing clean [showcase] quit line")

    mod_errs = re.findall(r".*/(?:ERROR|FATAL)\]\s+\[io\.gi\.re\.wi\..*", text)
    if mod_errs:
        errors.append(f"Mod ERROR/FATAL log lines found ({len(mod_errs)}): {mod_errs[0][:160]}")
    shader_err = has_real_shader_error(text)
    if shader_err:
        errors.append(f"Shader/GLSL/OpenGL error detected in log: {shader_err}")
    if "setupNoFog" in text or "GL_INVALID_" in text:
        errors.append("Forbidden setupNoFog or GL_INVALID_ warning detected")
    leak_match = re.findall(r"LEAK_COUNT=(\d+)", text)
    for cnt in leak_match:
        if int(cnt) != 0:
            errors.append(f"Non-zero GPU leak count: LEAK_COUNT={cnt}")

    if "STORM_EXACT_BACKEND compute=true capable=true" not in text:
        errors.append("Missing STORM_EXACT_BACKEND compute=true capable=true")
    if not re.search(r"STORM_RENDER\b[^\n]*\bfallback=false\b", text):
        errors.append("Missing STORM_RENDER fallback=false")
    if not re.search(r"STORM_VIEW_READY\s+mode=LIVE\s+origin=-?\d+,\s*-?\d+,\s*-?\d+\s+divisor=1\b", text):
        errors.append("Missing STORM_VIEW_READY mode=LIVE ... divisor=1")

    supply_rows = [(int(a), int(b), int(c), int(d), int(e)) for a, b, c, d, e in SUPPLY_RE.findall(text)]
    if not supply_rows:
        errors.append("No StageSupply status lines found")
    else:
        for credited, flying, hands, placed, swallowed in supply_rows:
            delta = credited - (flying + hands + placed + swallowed)
            if delta != 0:
                errors.append(
                    f"Conservation violation Δ={delta}: credited={credited} != flying={flying}+hands={hands}+placed={placed}+swallowed={swallowed}"
                )
        final_credited, final_flying, final_hands, final_placed, final_swallowed = supply_rows[-1]
        if final_credited < 18:
            errors.append(f"Insufficient real terrain supply credited: {final_credited} < 18")
        if final_placed < 1:
            errors.append(f"No repair blocks placed back into body_v1: placed={final_placed}")
        print(
            f"SUPPLY_OK samples={len(supply_rows)} final=(credited={final_credited}, flying={final_flying}, "
            f"hands={final_hands}, placed={final_placed}, swallowed={final_swallowed}, delta=0)"
        )

    dispatch_rows = [(int(t), int(d), int(c), int(df), int(l)) for t, d, c, df, l in DISPATCH_RE.findall(text)]
    if not dispatch_rows:
        errors.append("No REPAIR_DISPATCH events logged")
    else:
        tot_d = sum(r[1] for r in dispatch_rows)
        tot_c = sum(r[2] for r in dispatch_rows)
        tot_df = sum(r[3] for r in dispatch_rows)
        final_leases = dispatch_rows[-1][4]
        print(
            f"DISPATCH_STATS events={len(dispatch_rows)} dispatched={tot_d} committed={tot_c} "
            f"deflected={tot_df} finalLeases={final_leases}"
        )
        if tot_d <= 0:
            errors.append("REPAIR_DISPATCH dispatched total == 0")
        if tot_df <= 0:
            errors.append("REPAIR_DISPATCH deflected total == 0 (ADR 0003 glass deflect not observed)")
        if tot_c <= 0:
            errors.append("REPAIR_DISPATCH committed total == 0")
        if final_leases != 0:
            errors.append(f"REPAIR_DISPATCH final activeLeases={final_leases} != 0 (repair still in-flight)")

    hole_rows = [(int(h), int(b)) for h, b in EXACT_HOLES_RE.findall(text)]
    sec_rows = [(int(s), int(p), int(b)) for s, p, b in EXACT_SECTIONS_RE.findall(text)]
    if not hole_rows:
        errors.append("No STORM_EXACT_EDIT holes= snapshot logged")
    else:
        max_holes = max(h for h, _ in hole_rows)
        print(f"EXACT_EDIT_STATS holeSnapshots={len(hole_rows)} maxHoles={max_holes} sectionRepacks={len(sec_rows)}")
        if max_holes <= 0:
            errors.append("STORM_EXACT_EDIT never recorded holes > 0 after blast")
        if not sec_rows:
            errors.append("No incremental STORM_EXACT_EDIT section repacks logged during repair")

    if require_tnt:
        if "R35_TOOTH_INTACT" not in text:
            errors.append("Missing R35_TOOTH_INTACT pre-blast marker")
        if "R35_TNT_CRATER_CONFIRMED" not in text:
            errors.append("Missing R35_TNT_CRATER_CONFIRMED post-TNT crater marker")
        if "R35_TOOTH_HEALED" not in text:
            errors.append("Missing R35_TOOTH_HEALED post-repair marker")

    for stem in EXPECTED_SHOTS:
        if f"[showcase] VIEW {stem} " not in text:
            errors.append(f"Missing screenshot log marker for {stem}")

    return errors


def audit_shots(shots_dir: Path, min_magenta_delta: int) -> list[str]:
    errors: list[str] = []
    frames: dict[str, tuple[bytes, dict[str, float | int]]] = {}
    for stem in EXPECTED_SHOTS:
        p = shots_dir / f"{stem}.png"
        if not p.is_file():
            errors.append(f"Missing screenshot file: {p.name}")
            continue
        size = p.stat().st_size
        if size < 20_000:
            errors.append(f"Screenshot too small ({size}B < 20000B): {p.name}")
        try:
            w, h, rgb = decode_png_rgb(p)
        except Exception as exc:
            errors.append(f"PNG decode failed for {p.name}: {exc}")
            continue
        if (w, h) != (1280, 720):
            errors.append(f"Unexpected resolution {w}x{h} != 1280x720 for {p.name}")
        stats = analyze_rgb(rgb)
        if stats["lum_std"] < 12.0:
            errors.append(f"Flat/blank frame detected (lum_std={stats['lum_std']:.1f} < 12.0): {p.name}")
        frames[stem] = (rgb, stats)
        print(
            f"SHOT {stem}: {w}x{h} {size}B lum_mean={stats['lum_mean']:.1f} "
            f"lum_std={stats['lum_std']:.1f} magenta={stats['magenta']}"
        )

    if "R35_01_IntactBodyAndRing" in frames and "R35_02_WoundCarvedExact" in frames:
        diff_blast = frame_diff_ratio(
            frames["R35_01_IntactBodyAndRing"][0], frames["R35_02_WoundCarvedExact"][0]
        )
        print(f"DIFF R35_01->R35_02: {diff_blast:.4f}")
        if diff_blast < 0.005:
            errors.append(f"No visible change between intact and carved frames (diff={diff_blast:.4f})")

    if "R35_02_WoundCarvedExact" in frames and "R35_05_GlassRemovedHealed" in frames:
        diff_heal = frame_diff_ratio(
            frames["R35_02_WoundCarvedExact"][0], frames["R35_05_GlassRemovedHealed"][0]
        )
        print(f"DIFF R35_02->R35_05: {diff_heal:.4f}")
        if diff_heal < 0.005:
            errors.append(f"No visible change between carved and healed frames (diff={diff_heal:.4f})")

    if min_magenta_delta > 0 and "R35_01_IntactBodyAndRing" in frames:
        base_m = int(frames["R35_01_IntactBodyAndRing"][1]["magenta"])
        arc_m = int(frames.get("R35_03_RepairArcMidFlight", (b"", {"magenta": 0}))[1]["magenta"])
        def_m = int(frames.get("R35_04_GlassLinedDeflect", (b"", {"magenta": 0}))[1]["magenta"])
        if max(arc_m, def_m) - base_m < min_magenta_delta:
            print(
                f"NOTE: magenta delta below threshold (base={base_m}, arc={arc_m}, deflect={def_m}, "
                f"min_delta={min_magenta_delta})"
            )

    return errors


def main() -> int:
    ap = argparse.ArgumentParser(description="Verify R3 1:1 EXACT full-body repair client capture.")
    ap.add_argument("log", type=Path, help="Path to cloud-client.log / client.log")
    ap.add_argument("--shots", type=Path, required=True, help="Directory containing R35_*.png captures")
    ap.add_argument("--no-require-tnt", action="store_true", help="Allow captures without R35_TNT_* markers")
    ap.add_argument("--min-magenta-delta", type=int, default=20, help="Advisory combat-magenta pixel delta")
    args = ap.parse_args()

    if not args.log.is_file():
        print(f"ERROR: log file not found: {args.log}", file=sys.stderr)
        return 2
    if not args.shots.is_dir():
        print(f"ERROR: shots directory not found: {args.shots}", file=sys.stderr)
        return 2

    text = args.log.read_text(encoding="utf-8", errors="replace")
    errors = audit_log(text, require_tnt=not args.no_require_tnt)
    errors.extend(audit_shots(args.shots, min_magenta_delta=args.min_magenta_delta))

    if errors:
        print("R3_REPAIR_CHECK_FAILED:")
        for e in errors:
            print(f"  - {e}")
        return 1

    print("R3_REPAIR_CHECK_OK")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
