#!/usr/bin/env python3
"""Hardened mechanical verifier for R3 1:1 EXACT full-body repair headless client capture."""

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
REQUIRED_SERVER_MARKERS = [
    "R35_FEED_WAVE1",
    "R35_FEED_WAVE2",
    "R35_FEED_WAVE3",
    "R35_FEED_WAVE4",
    "R35_TOOTH_INTACT",
    "R35_TNT_BLAST",
    "R35_TNT_CRATER_CONFIRMED",
    "R35_LINE_GLASS",
    "R35_REMOVE_GLASS_HEAL",
    "R35_TOOTH_HEALED",
]

SERVER_LINE_RE = re.compile(r"\[Server thread/INFO\]")
SERVER_MARKER_RE = re.compile(
    r"\[Server thread/INFO\]\s+\[minecraft/MinecraftServer\]:\s+\[Not Secure\]\s+\[Dev\]\s+(R35_[A-Z0-9_]+)\s*$"
)
SUPPLY_RE = re.compile(
    r"实收\s+(\d+)\s+格\s*·\s*环流\s+(\d+)\s+格\s*·\s*手持\s+(\d+)\s+格\s*·\s*放回\s+(\d+)\s+格\s*·\s*已吞入\s+(\d+)\s+格"
)
SUPPLY_RECEIPT_RE = re.compile(
    r"\[Server thread/INFO\].*?\bSTORM_SUPPLY\s+receipt=([0-9a-fA-F-]{36})\s+group=(\d+)\s+pos=(-?\d+,\s*-?\d+,\s*-?\d+)\s+accepted=(true|false)\b"
)
DISPATCH_RE = re.compile(
    r"\[Server thread/INFO\].*?\bREPAIR_DISPATCH\s+tick=(\d+)\s+dispatched=(\d+)\s+committed=(\d+)\s+deflected=(\d+)\s+activeLeases=(\d+)"
)
EXACT_HOLES_RE = re.compile(r"\bSTORM_EXACT_EDIT\s+holes=(\d+)\s+batches=(\d+)")
EXACT_SECTIONS_RE = re.compile(r"\bSTORM_EXACT_EDIT\s+sections=(\d+)\s+pages=(\d+)\s+batches=(\d+)")
SUPPORT_SCAN_RE = re.compile(
    r"\[Server thread/INFO\].*?\bSTORM_SUPPORT_SCAN\s+revision=(\d+)\s+holes=(-?\d+)\s+additions=(-?\d+)\s+volume=(\d+)\s+us=(\d+)"
)
SCAR_VIEW_RE = re.compile(
    r"\[Render thread/INFO\].*?\bSTORM_SCAR_VIEW\s+revision=(\d+)\s+holes=(-?\d+)\s+sections=(\d+)\s+exact=(\d+)\s+hidden=(\d+)\s+emitted=(\d+)\s+overflow=(true|false)\s+stock=(true|false)"
)
SHOT_SAVED_RE = re.compile(r"\[showcase\]\s+Saved screenshot as\s+(R35_\w+)\.png\b")

# P1 #2: zero synthetic seed
FORBIDDEN_RINGV3_RE = re.compile(
    r"\b(?:RING_SHOWCASE_SEED|ringv3\s+seeded|DEMO_STAGE)\b|3b0f5b4a-9b90-4a8e-a12c-7e83a159f001",
    re.I,
)
DIRECTOR_RINGV3_RE = re.compile(r"\[showcase\]\s+\d+\s+[^\n]*\bringv3\b", re.I)

# P1 #3: real feed/TNT/glass, no tick freeze/step, no manual setblock/fill heal
LIFT_CMD_RE = re.compile(r"\[showcase\]\s+\d+\s+/flex\s+storm\s+lift\b")
TNT_SUMMON_RE = re.compile(r"\[showcase\]\s+\d+\s+/[^\n]*\bsummon\s+(?:minecraft:)?tnt\b", re.I)
TNT_SERVER_OK_RE = re.compile(
    r"\[Server thread/INFO\]\s+\[minecraft/MinecraftServer\]:\s+\[Dev:\s+Summoned new Primed TNT\]"
)
GLASS_FILL_RE = re.compile(
    r"\[showcase\]\s+\d+\s+/[^\n]*\bfill\b[^\n]*\b(?:minecraft:)?glass\b[^\n]*\breplace\s+(?:minecraft:)?air\b",
    re.I,
)
GLASS_CLEAR_RE = re.compile(
    r"\[showcase\]\s+\d+\s+/[^\n]*\bfill\b[^\n]*\b(?:minecraft:)?air\s+replace\s+(?:minecraft:)?glass\b",
    re.I,
)
FORBIDDEN_TICK_RE = re.compile(r"\[showcase\]\s+\d+\s+/[^\n]*\btick\s+(?:freeze|step)\b", re.I)
DIRECTOR_MUTATE_RE = re.compile(r"\[showcase\]\s+\d+\s+/[^\n]*\b(setblock|fill)\s+([^\n]+)", re.I)
ALLOWED_FILL_RE = re.compile(
    r"(?:(?:minecraft:)?oak_log\s+keep|(?:minecraft:)?glass\s+replace\s+(?:minecraft:)?air|(?:minecraft:)?air\s+replace\s+(?:minecraft:)?(?:glass|oak_log))\s*$",
    re.I,
)

# P1 #4: render fallback / divisor / early EXACT close
RENDER_FALLBACK_EVENT_RE = re.compile(r"\bSTORM_RENDER_FALLBACK\b")
RENDER_FALLBACK_TRUE_RE = re.compile(r"\bSTORM_RENDER\b[^\n]*\bfallback=true\b")
VIEW_READY_RE = re.compile(
    r"\bSTORM_VIEW_READY\s+mode=(\S+)\s+origin=-?\d+,\s*-?\d+,\s*-?\d+\s+divisor=(\d+)\b"
)
EXACT_CLOSED_RE = re.compile(r"\bSTORM_EXACT_CLOSED\b")

# P2 #4: shader error filter (exempt only Veil's exact optional irisshaders mixin warning)
VEIL_IRIS_EXEMPT_RE = re.compile(
    r"\[main/WARN\]\s+\[mixin/\]:\s+(?:"
    r"Error loading class: net/irisshaders/iris/pipeline/PipelineManager \(java\.lang\.ClassNotFoundException: net\.irisshaders\.iris\.pipeline\.PipelineManager\)"
    r"|@Mixin target net\.irisshaders\.iris\.pipeline\.PipelineManager was not found veil\.neoforge\.mixins\.json:client\.perspective\.iris\.PipelineManagerMixin from mod veil"
    r")\s*$"
)
SHADER_ERR_RE = re.compile(
    r"/(?:ERROR|WARN|FATAL)\].*(?:ShaderException|OpenGL error|GL_INVALID_|failed to compile shader|shader\s+.*\s+compil\w*\s+fail|link\w*\s+program\s+fail|program\s+link\s+fail)",
    re.I,
)


def decode_png_rgb(path: Path) -> tuple[int, int, bytes, float]:
    """Decode an 8-bit RGB/RGBA PNG with CRC + IEND verification and alpha compositing onto black."""
    data = path.read_bytes()
    if not data.startswith(PNG_MAGIC):
        raise ValueError(f"{path.name}: invalid PNG magic")
    pos = 8
    width = height = bit_depth = color_type = 0
    idat_chunks: list[bytes] = []
    saw_iend = False
    while pos < len(data):
        if pos + 12 > len(data):
            raise ValueError(f"{path.name}: truncated PNG chunk header at offset {pos}")
        length, ctype = struct.unpack(">I4s", data[pos : pos + 8])
        if pos + 12 + length > len(data):
            raise ValueError(f"{path.name}: truncated PNG chunk {ctype!r} (length={length})")
        chunk = data[pos + 8 : pos + 8 + length]
        expected_crc = struct.unpack(">I", data[pos + 8 + length : pos + 12 + length])[0]
        actual_crc = zlib.crc32(ctype + chunk) & 0xFFFFFFFF
        if actual_crc != expected_crc:
            raise ValueError(
                f"{path.name}: CRC mismatch in chunk {ctype!r} (0x{actual_crc:08x} != 0x{expected_crc:08x})"
            )
        pos += 12 + length
        if ctype == b"IHDR":
            if length != 13:
                raise ValueError(f"{path.name}: invalid IHDR length {length}")
            width, height, bit_depth, color_type, comp, filt, interlace = struct.unpack(">IIBBBBB", chunk)
            if bit_depth != 8 or comp != 0 or filt != 0 or interlace != 0:
                raise ValueError(f"{path.name}: unsupported PNG format depth={bit_depth} interlace={interlace}")
            if color_type not in (2, 6):
                raise ValueError(f"{path.name}: unsupported PNG color_type={color_type}")
        elif ctype == b"IDAT":
            idat_chunks.append(chunk)
        elif ctype == b"IEND":
            if length != 0:
                raise ValueError(f"{path.name}: non-empty IEND chunk")
            saw_iend = True
            break
    if width <= 0 or height <= 0:
        raise ValueError(f"{path.name}: missing IHDR")
    if not saw_iend:
        raise ValueError(f"{path.name}: missing IEND chunk")
    if not idat_chunks:
        raise ValueError(f"{path.name}: missing IDAT chunk")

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
    opaque_pixels = 0
    total_pixels = width * height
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
        prev[:] = cur

        row_base = y * width * 3
        if bpp == 3:
            out[row_base : row_base + width * 3] = cur
            opaque_pixels += width
        else:
            # Composite RGBA onto fixed black (0, 0, 0) background & measure opaque coverage
            for x in range(width):
                s = x * 4
                a = cur[s + 3]
                if a >= 250:
                    opaque_pixels += 1
                d = row_base + x * 3
                if a == 255:
                    out[d] = cur[s]
                    out[d + 1] = cur[s + 1]
                    out[d + 2] = cur[s + 2]
                elif a == 0:
                    out[d] = 0
                    out[d + 1] = 0
                    out[d + 2] = 0
                else:
                    out[d] = (cur[s] * a + 127) // 255
                    out[d + 1] = (cur[s + 1] * a + 127) // 255
                    out[d + 2] = (cur[s + 2] * a + 127) // 255
    opaque_ratio = opaque_pixels / float(total_pixels)
    return width, height, bytes(out), opaque_ratio


def rgb_metrics(rgb: bytes) -> tuple[float, float, int]:
    """Return (mean_luminance, stddev_luminance, magenta_spark_pixels) on composited RGB."""
    n = len(rgb) // 3
    if n == 0:
        return 0.0, 0.0, 0
    total = 0.0
    total_sq = 0.0
    magenta = 0
    step = 12  # sample every 4th pixel for speed
    sampled = 0
    for i in range(0, len(rgb), step):
        r, g, b = rgb[i], rgb[i + 1], rgb[i + 2]
        lum = 0.299 * r + 0.587 * g + 0.114 * b
        total += lum
        total_sq += lum * lum
        sampled += 1
        if r >= 170 and b >= 160 and g <= 120 and (r - g) >= 80 and (b - g) >= 80:
            magenta += 1
    mean = total / sampled
    var = max(0.0, total_sq / sampled - mean * mean)
    return mean, math.sqrt(var), magenta


def frame_diff_ratio(rgb_a: bytes, rgb_b: bytes) -> float:
    if len(rgb_a) != len(rgb_b):
        raise ValueError(f"Frame buffer length mismatch: {len(rgb_a)} != {len(rgb_b)}")
    diff = 0
    sampled = 0
    for i in range(0, len(rgb_a), 12):
        if (
            abs(rgb_a[i] - rgb_b[i])
            + abs(rgb_a[i + 1] - rgb_b[i + 1])
            + abs(rgb_a[i + 2] - rgb_b[i + 2])
            > 24
        ):
            diff += 1
        sampled += 1
    return diff / max(1, sampled)


def audit_log(log_path: Path) -> tuple[list[str], list[str]]:
    errors: list[str] = []
    notes: list[str] = []
    lines = log_path.read_text(encoding="utf-8", errors="replace").splitlines()
    text = "\n".join(lines)

    # 1. P2 #4: Shader / OpenGL error check (only exempt exact Veil optional irisshaders mixin lines)
    shader_errors = [
        f"L{idx + 1}: {line}"
        for idx, line in enumerate(lines)
        if not VEIL_IRIS_EXEMPT_RE.search(line) and SHADER_ERR_RE.search(line)
    ]
    if shader_errors:
        errors.append(f"Shader/GL error detected ({len(shader_errors)}): {shader_errors[0][:180]}")

    # 2. P1 #2: Zero synthetic ringv3 seed anywhere
    for idx, line in enumerate(lines):
        if FORBIDDEN_RINGV3_RE.search(line) or DIRECTOR_RINGV3_RE.search(line):
            errors.append(f"Forbidden synthetic ringv3 seed activity at L{idx + 1}: {line[:160]}")
            break

    # 3. P1 #3: Forbid /tick freeze|step and unapproved manual setblock/fill
    for idx, line in enumerate(lines):
        if FORBIDDEN_TICK_RE.search(line):
            errors.append(f"Forbidden /tick freeze|step command at L{idx + 1}: {line[:160]}")
            break
    for idx, line in enumerate(lines):
        m = DIRECTOR_MUTATE_RE.search(line)
        if m:
            cmd_kind = m.group(1).lower()
            cmd_args = m.group(2).strip()
            if cmd_kind == "setblock" or not ALLOWED_FILL_RE.search(cmd_args):
                errors.append(f"Forbidden manual {cmd_kind} mutation at L{idx + 1}: {line[:160]}")
                break

    # 4. P0 #1: Server-executed R35_* markers in strict chronological order
    marker_lines: dict[str, list[int]] = {}
    for idx, line in enumerate(lines):
        m = SERVER_MARKER_RE.search(line)
        if m:
            marker_lines.setdefault(m.group(1), []).append(idx)

    marker_idx: dict[str, int] = {}
    for marker in REQUIRED_SERVER_MARKERS:
        hits = marker_lines.get(marker, [])
        if not hits:
            errors.append(f"Missing server-executed [Dev] {marker} marker")
        else:
            marker_idx[marker] = hits[0]

    for prev_m, next_m in zip(REQUIRED_SERVER_MARKERS, REQUIRED_SERVER_MARKERS[1:]):
        if prev_m in marker_idx and next_m in marker_idx and not (marker_idx[prev_m] < marker_idx[next_m]):
            errors.append(
                f"Out-of-order server markers: {prev_m} (L{marker_idx[prev_m] + 1}) >= {next_m} (L{marker_idx[next_m] + 1})"
            )

    # Screenshot save positions
    shot_saved_idx: dict[str, int] = {}
    for idx, line in enumerate(lines):
        m = SHOT_SAVED_RE.search(line)
        if m:
            shot_saved_idx.setdefault(m.group(1), idx)

    # 5. P1 #4: 1:1 EXACT active, zero mid-run fallback, divisor==1, no early EXACT close
    if "STORM_EXACT_BACKEND" not in text or "capable=true" not in text:
        errors.append("Missing STORM_EXACT_BACKEND capable=true")
    if "STORM_EXACT_DRAW" not in text:
        errors.append("Missing STORM_EXACT_DRAW (no actual EXACT draw calls logged)")
    for idx, line in enumerate(lines):
        if RENDER_FALLBACK_EVENT_RE.search(line) or RENDER_FALLBACK_TRUE_RE.search(line):
            errors.append(f"Render fallback triggered during capture at L{idx + 1}: {line[:160]}")
            break

    view_ready_matches = list(VIEW_READY_RE.finditer(text))
    if not any(m.group(1) == "LIVE" and int(m.group(2)) == 1 for m in view_ready_matches):
        errors.append("Missing STORM_VIEW_READY mode=LIVE divisor=1")
    for m in view_ready_matches:
        if int(m.group(2)) != 1:
            errors.append(f"Non-1:1 divisor detected in STORM_VIEW_READY: divisor={m.group(2)}")
            break

    shot5_idx = shot_saved_idx.get("R35_05_GlassRemovedHealed")
    if shot5_idx is None:
        errors.append("Missing Saved screenshot as R35_05_GlassRemovedHealed.png log line")
    else:
        for idx, line in enumerate(lines):
            if EXACT_CLOSED_RE.search(line) and idx < shot5_idx:
                errors.append(
                    f"STORM_EXACT_CLOSED occurred at L{idx + 1} before R35_05_GlassRemovedHealed saved at L{shot5_idx + 1}"
                )
                break

    # 6. P1 #3: Real feed waves, >=36 unique accepted receipts, /flex storm lift, TNT summon, glass fill/clear
    unique_receipts: set[str] = set()
    rejected_receipts = 0
    for idx, line in enumerate(lines):
        m = SUPPLY_RECEIPT_RE.search(line)
        if m:
            if m.group(4) == "true":
                unique_receipts.add(m.group(1))
            else:
                rejected_receipts += 1
    if len(unique_receipts) < 36:
        errors.append(f"Insufficient unique accepted STORM_SUPPLY receipts: {len(unique_receipts)} < 36")
    if rejected_receipts > 0:
        errors.append(f"Unexpected rejected STORM_SUPPLY receipts: {rejected_receipts}")

    lift_lines = [idx for idx, line in enumerate(lines) if LIFT_CMD_RE.search(line)]
    if not lift_lines:
        errors.append("Missing /flex storm lift command")
    elif "R35_TOOTH_INTACT" in marker_idx and lift_lines[0] >= marker_idx["R35_TOOTH_INTACT"]:
        errors.append("First /flex storm lift occurred after R35_TOOTH_INTACT")

    tnt_cmd_lines = [idx for idx, line in enumerate(lines) if TNT_SUMMON_RE.search(line)]
    tnt_ok_lines = [idx for idx, line in enumerate(lines) if TNT_SERVER_OK_RE.search(line)]
    if not tnt_cmd_lines or not tnt_ok_lines:
        errors.append("Missing real Primed TNT summon command or server summon confirmation")
    elif "R35_TNT_CRATER_CONFIRMED" in marker_idx and not (
        tnt_cmd_lines[0] < tnt_ok_lines[0] < marker_idx["R35_TNT_CRATER_CONFIRMED"]
    ):
        errors.append("TNT summon/confirmation did not precede R35_TNT_CRATER_CONFIRMED")

    glass_fill_lines = [idx for idx, line in enumerate(lines) if GLASS_FILL_RE.search(line)]
    glass_clear_lines = [idx for idx, line in enumerate(lines) if GLASS_CLEAR_RE.search(line)]
    if not glass_fill_lines:
        errors.append("Missing glass lining fill command")
    if not glass_clear_lines:
        errors.append("Missing glass lining removal command")
    if glass_fill_lines and glass_clear_lines and not (glass_fill_lines[0] < glass_clear_lines[0]):
        errors.append("Glass fill command did not precede glass removal command")

    # 7. P2 #2: Authoritative server-only supply conservation (Delta == 0 on every sample)
    supply_samples: list[tuple[int, int, int, int, int, int]] = []
    for idx, line in enumerate(lines):
        if not SERVER_LINE_RE.search(line):
            continue
        m = SUPPLY_RE.search(line)
        if m:
            credited, flying, held, placed, swallowed = map(int, m.groups())
            supply_samples.append((idx, credited, flying, held, placed, swallowed))
    if not supply_samples:
        errors.append("No authoritative server supply conservation lines found")
    else:
        for idx, credited, flying, held, placed, swallowed in supply_samples:
            delta = credited - (flying + held + placed + swallowed)
            if delta != 0:
                errors.append(
                    f"Conservation violation at L{idx + 1}: credited={credited} != flying({flying})+held({held})+placed({placed})+swallowed({swallowed})"
                )
        initial_placed = supply_samples[0][4]
        _, f_cred, f_fly, f_held, f_placed, f_swall = supply_samples[-1]
        placed_delta = f_placed - initial_placed
        if f_cred < 36:
            errors.append(f"Expected >=36 naturally lifted blocks, got credited={f_cred}")
        notes.append(
            f"CONSERVATION_OK server_samples={len(supply_samples)} receipts={len(unique_receipts)} "
            f"final=(credited={f_cred}, flying={f_fly}, held={f_held}, placed={f_placed}, placed_delta={placed_delta}, swallowed={f_swall}, Delta=0)"
        )
    placed_delta_val = (supply_samples[-1][4] - supply_samples[0][4]) if supply_samples else -1

    # 8. P1 #1 + P1 #3: REPAIR_DISPATCH full-heal + phase-ordered deflect & post-glass commits
    dispatches: list[tuple[int, int, int, int, int, int]] = []
    for idx, line in enumerate(lines):
        m = DISPATCH_RE.search(line)
        if m:
            tick, disp, comm, defl, leases = map(int, m.groups())
            dispatches.append((idx, tick, disp, comm, defl, leases))

    max_holes_exact = max((int(m.group(1)) for m in EXACT_HOLES_RE.finditer(text)), default=0)
    support_scans = [
        (idx, int(m.group(1)), int(m.group(2)))
        for idx, line in enumerate(lines)
        for m in [SUPPORT_SCAN_RE.search(line)]
        if m
    ]
    scar_views = [
        (idx, int(m.group(1)), int(m.group(2)))
        for idx, line in enumerate(lines)
        for m in [SCAR_VIEW_RE.search(line)]
        if m
    ]
    max_holes_scan = max((h for _, _, h in support_scans if h > 0), default=0)
    max_holes = max(max_holes_exact, max_holes_scan)

    if not dispatches:
        errors.append("No REPAIR_DISPATCH events in log")
    else:
        tot_d = sum(d[2] for d in dispatches)
        tot_c = sum(d[3] for d in dispatches)
        tot_def = sum(d[4] for d in dispatches)
        final_leases = dispatches[-1][5]

        if max_holes <= 0:
            errors.append("No positive TNT crater holes recorded")
        if tot_d <= 0:
            errors.append("No repair flights dispatched")
        if tot_def <= 0:
            errors.append("No glass-lining deflections (deflected=0)")
        if tot_c != max_holes:
            errors.append(f"Incomplete repair: committed={tot_c} != maxHoles={max_holes}")
        if placed_delta_val != max_holes:
            errors.append(f"Supply placed delta mismatch: placed_delta={placed_delta_val} != maxHoles={max_holes}")
        if final_leases != 0:
            errors.append(f"Active leases did not drain to 0 (final={final_leases})")

        # Phase-ordered glass deflect & commit breakdown
        glass_on_idx = marker_idx.get("R35_LINE_GLASS")
        glass_off_idx = marker_idx.get("R35_REMOVE_GLASS_HEAL")
        glass_fill_idx = glass_fill_lines[0] if glass_fill_lines else None
        glass_clear_idx = glass_clear_lines[0] if glass_clear_lines else None

        deflect_events = [d for d in dispatches if d[4] > 0]
        if deflect_events and glass_on_idx is not None and glass_off_idx is not None:
            for d in deflect_events:
                if not (glass_on_idx < d[0] < glass_off_idx):
                    errors.append(
                        f"Out-of-order deflect at L{d[0] + 1} (tick={d[1]}): must be between R35_LINE_GLASS (L{glass_on_idx + 1}) and R35_REMOVE_GLASS_HEAL (L{glass_off_idx + 1})"
                    )
                    break
        if deflect_events and glass_fill_idx is not None and deflect_events[0][0] <= glass_fill_idx:
            errors.append(
                f"Deflect at L{deflect_events[0][0] + 1} occurred before glass fill at L{glass_fill_idx + 1}"
            )

        pre_glass_c = sum(d[3] for d in dispatches if glass_fill_idx is not None and d[0] < glass_fill_idx)
        during_glass_c = sum(
            d[3]
            for d in dispatches
            if glass_fill_idx is not None and glass_clear_idx is not None and glass_fill_idx <= d[0] <= glass_clear_idx
        )
        post_glass_c = sum(d[3] for d in dispatches if glass_clear_idx is not None and d[0] > glass_clear_idx)
        if glass_clear_idx is not None and post_glass_c <= 0:
            errors.append("No post-glass repair commits occurred after glass removal")

        notes.append(
            f"REPAIR_OK events={len(dispatches)} maxHoles={max_holes} dispatched={tot_d} "
            f"committed={tot_c} (pre_glass={pre_glass_c}, during_glass={during_glass_c}, post_glass={post_glass_c}) "
            f"deflected={tot_def} finalLeases={final_leases}"
        )

    # P1 #1: Both server STORM_SUPPORT_SCAN holes=0 and client STORM_SCAR_VIEW holes=0 after glass removal & before R35_05
    if "R35_REMOVE_GLASS_HEAL" in marker_idx and shot5_idx is not None:
        rm_idx = marker_idx["R35_REMOVE_GLASS_HEAL"]
        srv_zero = [s for s in support_scans if rm_idx < s[0] < shot5_idx and s[2] == 0]
        cli_zero = [s for s in scar_views if rm_idx < s[0] < shot5_idx and s[2] == 0]
        if not srv_zero:
            errors.append("Missing server STORM_SUPPORT_SCAN holes=0 between R35_REMOVE_GLASS_HEAL and R35_05")
        if not cli_zero:
            errors.append("Missing client STORM_SCAR_VIEW holes=0 between R35_REMOVE_GLASS_HEAL and R35_05")
        if srv_zero and cli_zero:
            notes.append(
                f"ZERO_HOLES_CONFIRMED server_scan=L{srv_zero[-1][0] + 1}(rev={srv_zero[-1][1]}) "
                f"client_scar_view=L{cli_zero[-1][0] + 1}(rev={cli_zero[-1][1]})"
            )

    sec_edits = list(EXACT_SECTIONS_RE.finditer(text))
    notes.append(
        f"EXACT_SCARS_OK max_holes={max_holes} exact_edit_events={len(list(EXACT_HOLES_RE.finditer(text)))} section_updates={len(sec_edits)}"
    )
    return errors, notes


def audit_shots(shots_dir: Path, min_magenta_delta: int) -> tuple[list[str], list[str]]:
    errors: list[str] = []
    notes: list[str] = []
    decoded: dict[str, bytes] = {}
    magenta_counts: dict[str, int] = {}

    for name in EXPECTED_SHOTS:
        p = shots_dir / f"{name}.png"
        if not p.is_file():
            errors.append(f"Missing screenshot: {p.name}")
            continue
        try:
            w, h, rgb, opaque_ratio = decode_png_rgb(p)
        except Exception as exc:
            errors.append(f"{p.name}: PNG decode failed: {exc}")
            continue
        if (w, h) != (1280, 720):
            errors.append(f"{p.name}: unexpected dimensions {w}x{h} (expected 1280x720)")
            continue
        if opaque_ratio < 0.99:
            errors.append(f"{p.name}: transparent PNG rejected (opaque_ratio={opaque_ratio:.4f} < 0.99)")
            continue
        mean, std, mag = rgb_metrics(rgb)
        if mean < 4.0 or std < 4.0:
            errors.append(f"{p.name}: flat/black frame detected (lum_mean={mean:.2f}, lum_std={std:.2f})")
            continue
        decoded[name] = rgb
        magenta_counts[name] = mag
        notes.append(
            f"SHOT_OK {name}.png {w}x{h} opaque={opaque_ratio:.4f} lum_mean={mean:.1f} lum_std={std:.1f} magenta_px={mag}"
        )

    # P1 #5: Check ALL 10 pairs across R35_01..R35_05 to reject duplicate/replaced frames
    present = [name for name in EXPECTED_SHOTS if name in decoded]
    for i in range(len(present)):
        for j in range(i + 1, len(present)):
            a, b = present[i], present[j]
            diff = frame_diff_ratio(decoded[a], decoded[b])
            if diff < 0.001:
                errors.append(f"Duplicate or near-identical frames detected: {a} vs {b} (diff={diff:.4f} < 0.001)")

    if "R35_01_IntactBodyAndRing" in decoded and "R35_02_WoundCarvedExact" in decoded:
        d12 = frame_diff_ratio(decoded["R35_01_IntactBodyAndRing"], decoded["R35_02_WoundCarvedExact"])
        notes.append(f"DIFF_01_02={d12:.4f}")
        if d12 < 0.005:
            errors.append(f"R35_01 -> R35_02 frame difference too small ({d12:.4f}), crater may not be visible")
    if "R35_02_WoundCarvedExact" in decoded and "R35_05_GlassRemovedHealed" in decoded:
        d25 = frame_diff_ratio(decoded["R35_02_WoundCarvedExact"], decoded["R35_05_GlassRemovedHealed"])
        notes.append(f"DIFF_02_05={d25:.4f}")
        if d25 < 0.005:
            errors.append(f"R35_02 -> R35_05 frame difference too small ({d25:.4f}), heal may not be visible")

    base_mag = magenta_counts.get("R35_01_IntactBodyAndRing", 0)
    arc_mag = magenta_counts.get("R35_03_RepairArcMidFlight", 0)
    def_mag = magenta_counts.get("R35_04_GlassLinedDeflect", 0)
    if max(arc_mag, def_mag) - base_mag < min_magenta_delta:
        notes.append(
            f"NOTE: magenta spark pixel delta is modest/unverified by pixel heuristic alone "
            f"(base={base_mag}, arc={arc_mag}, deflect={def_mag}, min_delta={min_magenta_delta}); "
            "rely on manual visual inspection + server REPAIR_DISPATCH log"
        )
    else:
        notes.append(f"MAGENTA_SPARKS_OK base={base_mag} arc={arc_mag} deflect={def_mag}")

    return errors, notes


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("--log", required=True, type=Path, help="Path to cloud-client.log")
    ap.add_argument("--shots-dir", required=True, type=Path, help="Directory containing R35_*.png")
    ap.add_argument("--min-magenta-delta", type=int, default=20, help="Advisory combat-magenta pixel delta")
    args = ap.parse_args()

    if not args.log.is_file():
        print(f"ERROR: log not found: {args.log}", file=sys.stderr)
        return 2
    if not args.shots_dir.is_dir():
        print(f"ERROR: shots-dir not found: {args.shots_dir}", file=sys.stderr)
        return 2

    log_errs, log_notes = audit_log(args.log)
    shot_errs, shot_notes = audit_shots(args.shots_dir, args.min_magenta_delta)

    for line in log_notes + shot_notes:
        print(line)
    all_errs = log_errs + shot_errs
    if all_errs:
        print("\nFAILURES:", file=sys.stderr)
        for err in all_errs:
            print(f"  - {err}", file=sys.stderr)
        return 1

    print("\nR3_REPAIR_CHECK_OK")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
