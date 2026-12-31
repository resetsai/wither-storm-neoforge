#!/usr/bin/env python3
"""Offline visual probe for M6.4a cloud EXACT screenshots (MHI heatmap, lighting, eye ROI, beam & log assertions)."""

from __future__ import annotations

import argparse
import json
import re
import sys
from pathlib import Path

EXPECTED_STEMS = [
    "M64a_Cam1_Full_Noon_Idle",
    "M64a_Cam1_Full_Sunset_Idle",
    "M64a_Cam1_Full_Night_Idle",
    "M64a_Cam5_Idle_Eye",
    "M64a_Cam5_Pull_Charge",
    "M64a_Cam5_Pull_Lock",
    "M64a_Cam1_Full_Noon_Pull",
    "M64a_Cam5_Hurt_Dim",
    "M64a_Cam2_Whips_01",
    "M64a_Cam2_Whips_02",
    "M64a_Cam2_Whips_03",
    "M64a_Cam2_Whips_04",
    "M64a_Cam3_Arm_SweepPeak",
    "M64a_Cam3_Arm_HurtPeak",
    "M64a_Cam4_Jaw_BiteOpen",
    "M64a_Cam4_Jaw_BiteClose",
    "M64a_Cam6_AshNear",
]

WHIP_SEQ = [
    "M64a_Cam2_Whips_01",
    "M64a_Cam2_Whips_02",
    "M64a_Cam2_Whips_03",
    "M64a_Cam2_Whips_04",
]

GL_ERROR_RE = re.compile(
    r"(?:GL_ERROR|GL_INVALID_\w+|GL_OUT_OF_MEMORY|OpenGL error"
    r"|OpenGL debug message:.*type=ERROR"
    r"|Failed to load shader"
    r"|Couldn't compile (?:vertex|fragment) shader"
    r"|Could not find shader:.*storm_body"
    r"|storm_body\.(?:vsh|fsh).*error)",
    re.IGNORECASE,
)


def load_rgb(path: Path):
    import numpy as np
    from PIL import Image

    with Image.open(path) as im:
        return np.asarray(im.convert("RGB"), dtype=np.float32)


def luma(rgb):
    return 0.2126 * rgb[:, :, 0] + 0.7152 * rgb[:, :, 1] + 0.0722 * rgb[:, :, 2]


def analyze_lighting(rgb):
    import numpy as np

    y = luma(rgb)
    r, g, b = rgb[:, :, 0], rgb[:, :, 1], rgb[:, :, 2]
    p5, p50, p95 = [float(v) for v in np.percentile(y, [5, 50, 95])]
    # Daytime sky is bright (> 90); night sky is near-black low-chroma (y < 14, b - g < 8).
    if p50 > 60.0:
        fg_mask = y < max(90.0, p50 * 0.75)
    else:
        # Night frame: isolate obsidian/purple storm body above near-black sky background
        fg_mask = (y >= 15.0) & ((b - g) >= 8.0)
    fg = rgb[fg_mask] if np.any(fg_mask) else rgb.reshape(-1, 3)
    fg_y = luma(fg.reshape(-1, 1, 3)).ravel()
    fg_p5, fg_p50, fg_p95 = [float(v) for v in np.percentile(fg_y, [5, 50, 95])]
    return {
        "frame_luma_p5": round(p5, 2),
        "frame_luma_p50": round(p50, 2),
        "frame_luma_p95": round(p95, 2),
        "fg_pixels_pct": round(100.0 * float(np.mean(fg_mask)), 2),
        "fg_luma_p5": round(fg_p5, 2),
        "fg_luma_p50": round(fg_p50, 2),
        "fg_luma_p95": round(fg_p95, 2),
        "fg_mean_rgb": [round(float(fg[:, c].mean()), 2) for c in range(3)],
    }


def analyze_magenta_and_beam(rgb):
    import numpy as np

    r, g, b = rgb[:, :, 0], rgb[:, :, 1], rgb[:, :, 2]
    # Full-frame luminous magenta/purple mask (captures beam cone + bright eyes)
    magenta_mask = (r > 110.0) & (b > 110.0) & ((r + b - 2.0 * g) > 45.0)
    # Central eye-socket ROI (x in [40%, 60%], y in [30%, 65%]) to separate eye brightness from wide beam
    h, w, _ = rgb.shape
    roi = rgb[int(h * 0.30) : int(h * 0.65), int(w * 0.40) : int(w * 0.60)]
    rr, rg, rb = roi[:, :, 0], roi[:, :, 1], roi[:, :, 2]
    eye_hot_mask = (rr > 165.0) & (rb > 165.0) & ((rr + rb - 2.0 * rg) > 60.0)
    eye_mean_luma = float(luma(roi)[eye_hot_mask].mean()) if np.any(eye_hot_mask) else 0.0
    # Cyan/green eye regression detector inside central ROI
    eye_cyan_mask = (rg > 140.0) & (rb > 140.0) & ((rg - rr) > 35.0)
    return {
        "magenta_pixels": int(np.sum(magenta_mask)),
        "magenta_pct": round(100.0 * float(np.mean(magenta_mask)), 4),
        "eye_roi_hot_pixels": int(np.sum(eye_hot_mask)),
        "eye_roi_mean_luma": round(eye_mean_luma, 2),
        "eye_roi_cyan_pixels": int(np.sum(eye_cyan_mask)),
    }


def build_mhi(shots_dir: Path, out_dir: Path, tau: float = 6.0):
    import numpy as np
    from PIL import Image

    frames = [luma(load_rgb(shots_dir / f"{s}.png")) for s in WHIP_SEQ]
    h, w = frames[0].shape
    mhi = np.zeros((h, w), dtype=np.float32)
    pair_stats = []
    n_pairs = len(frames) - 1
    # Keep total decay over (n_pairs - 1) steps strictly below 1/n_pairs so earliest pair stays > 0
    decay = 0.5 / float(n_pairs * max(1, n_pairs - 1))
    for i in range(1, len(frames)):
        diff = np.abs(frames[i] - frames[i - 1])
        mask = diff > tau
        mhi = np.where(mask, float(i) / float(n_pairs), np.maximum(0.0, mhi - decay))
        ys, xs = np.nonzero(mask)
        centroid = [round(float(xs.mean()), 1), round(float(ys.mean()), 1)] if len(xs) else None
        pair_stats.append(
            {
                "pair": f"{WHIP_SEQ[i-1]}->{WHIP_SEQ[i]}",
                "motion_area_pct": round(100.0 * float(np.mean(mask)), 3),
                "mean_abs_diff": round(float(diff.mean()), 3),
                "max_diff": round(float(diff.max()), 1),
                "centroid_xy": centroid,
            }
        )

    base = load_rgb(shots_dir / f"{WHIP_SEQ[-1]}.png") * 0.45
    heat = np.zeros_like(base)
    heat[:, :, 0] = np.clip(mhi * 255.0, 0, 255)
    heat[:, :, 1] = np.clip((mhi - 0.45) * 2.0 * 255.0, 0, 255)
    heat[:, :, 2] = np.clip((1.0 - np.abs(mhi - 0.5) * 2.0) * 220.0 * (mhi > 0), 0, 255)
    overlay = np.clip(base + heat * 0.85, 0, 255).astype(np.uint8)
    out_dir.mkdir(parents=True, exist_ok=True)
    mhi_path = out_dir / "M64a_Cam2_Whips_MHI.png"
    Image.fromarray(overlay, mode="RGB").save(mhi_path)
    return {
        "mhi_image": str(mhi_path),
        "decay": round(decay, 4),
        "total_active_pct": round(100.0 * float(np.mean(mhi > 0)), 3),
        "pairs": pair_stats,
    }


def scan_log(log_path: Path) -> list[str]:
    if not log_path.is_file():
        return []
    hits = []
    for lineno, line in enumerate(log_path.read_text(encoding="utf-8", errors="replace").splitlines(), 1):
        if GL_ERROR_RE.search(line):
            hits.append(f"L{lineno}: {line.strip()[:200]}")
            if len(hits) >= 20:
                break
    return hits


def main() -> int:
    parser = argparse.ArgumentParser(description="Analyze M6.4a cloud EXACT screenshots.")
    parser.add_argument("--shots", required=True, help="Directory containing M64a_*.png")
    parser.add_argument("--log", default="", help="Optional cloud-client.log path")
    parser.add_argument("--out", default="", help="Output directory for JSON report and MHI PNG")
    parser.add_argument("--no-assert", action="store_true", help="Report metrics without failing on thresholds")
    args = parser.parse_args()

    shots_dir = Path(args.shots)
    out_dir = Path(args.out) if args.out else shots_dir / "probe"

    missing = [s for s in EXPECTED_STEMS if not (shots_dir / f"{s}.png").is_file()]
    empty = [
        s
        for s in EXPECTED_STEMS
        if (shots_dir / f"{s}.png").is_file() and (shots_dir / f"{s}.png").stat().st_size == 0
    ]

    report: dict = {
        "shots_dir": str(shots_dir),
        "expected_count": len(EXPECTED_STEMS),
        "missing": missing,
        "empty": empty,
    }

    if missing or empty:
        print(f"M64A_PROBE_FAIL missing={missing} empty={empty}")
        return 1

    if args.log:
        log_path = Path(args.log)
        if not log_path.is_file():
            print(f"M64A_PROBE_FAIL log file not found: {log_path}", file=sys.stderr)
            return 1
        log_hits = scan_log(log_path)
        report["log_gl_errors"] = log_hits
    else:
        log_hits = []

    try:
        import numpy  # noqa: F401
        from PIL import Image  # noqa: F401
    except ImportError as exc:
        print(f"M64A_PROBE_FAIL PIL/numpy required for quantitative verification: {exc}", file=sys.stderr)
        return 1

    report["lighting"] = {
        s: analyze_lighting(load_rgb(shots_dir / f"{s}.png"))
        for s in [
            "M64a_Cam1_Full_Noon_Idle",
            "M64a_Cam1_Full_Sunset_Idle",
            "M64a_Cam1_Full_Night_Idle",
            "M64a_Cam1_Full_Noon_Pull",
        ]
    }
    report["beam_and_eye"] = {
        s: analyze_magenta_and_beam(load_rgb(shots_dir / f"{s}.png"))
        for s in [
            "M64a_Cam5_Idle_Eye",
            "M64a_Cam5_Pull_Charge",
            "M64a_Cam5_Pull_Lock",
            "M64a_Cam5_Hurt_Dim",
            "M64a_Cam4_Jaw_BiteOpen",
            "M64a_Cam4_Jaw_BiteClose",
        ]
    }
    report["mhi"] = build_mhi(shots_dir, out_dir)

    failures: list[str] = []
    if log_hits:
        failures.append(f"GL/shader errors in log: {len(log_hits)}")
    be = report["beam_and_eye"]
    idle_px = be["M64a_Cam5_Idle_Eye"]["magenta_pixels"]
    lock_px = be["M64a_Cam5_Pull_Lock"]["magenta_pixels"]
    hurt_px = be["M64a_Cam5_Hurt_Dim"]["magenta_pixels"]
    bite_px = be["M64a_Cam4_Jaw_BiteClose"]["magenta_pixels"]
    if lock_px < max(20000, idle_px * 5):
        failures.append(f"Pull_Lock beam burst too weak: lock={lock_px} idle={idle_px}")
    if hurt_px > lock_px * 0.15:
        failures.append(f"Hurt_Dim beam did not cut off: hurt={hurt_px} lock={lock_px}")
    if bite_px > lock_px * 0.15:
        failures.append(f"BiteClose beam bleed detected: bite={bite_px} lock={lock_px}")
    for stem, stats in be.items():
        if stats["eye_roi_cyan_pixels"] > 0:
            failures.append(f"Cyan eye regression in {stem}: {stats['eye_roi_cyan_pixels']} px")
    if report["mhi"]["total_active_pct"] < 1.0:
        failures.append(f"MHI whip motion too low: {report['mhi']['total_active_pct']}%")

    report["assertions_passed"] = len(failures) == 0
    report["failures"] = failures

    out_dir.mkdir(parents=True, exist_ok=True)
    report_path = out_dir / "m64a_probe_report.json"
    report_path.write_text(json.dumps(report, indent=2), encoding="utf-8")
    print(json.dumps(report, indent=2))
    return 0 if (args.no_assert or not failures) else 1


if __name__ == "__main__":
    sys.exit(main())
