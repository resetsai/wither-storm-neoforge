#!/usr/bin/env python3
"""Offline visual probe for M6.4a cloud EXACT screenshots (MHI heatmap, obsidian contrast, beam & eye checks)."""

from __future__ import annotations

import argparse
import json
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
    # Estimate storm foreground as darker than bright sky or with strong purple/obsidian presence
    p5, p50, p95 = [float(v) for v in np.percentile(y, [5, 50, 95])]
    dark_mask = y < max(90.0, p50 * 0.75)
    fg = rgb[dark_mask] if np.any(dark_mask) else rgb.reshape(-1, 3)
    fg_y = luma(fg.reshape(-1, 1, 3)).ravel()
    fg_p5, fg_p50, fg_p95 = [float(v) for v in np.percentile(fg_y, [5, 50, 95])]
    return {
        "frame_luma_p5": round(p5, 2),
        "frame_luma_p50": round(p50, 2),
        "frame_luma_p95": round(p95, 2),
        "fg_pixels_pct": round(100.0 * float(np.mean(dark_mask)), 2),
        "fg_luma_p5": round(fg_p5, 2),
        "fg_luma_p50": round(fg_p50, 2),
        "fg_luma_p95": round(fg_p95, 2),
        "fg_mean_rgb": [round(float(fg[:, c].mean()), 2) for c in range(3)],
    }


def analyze_magenta_and_beam(rgb):
    import numpy as np

    r, g, b = rgb[:, :, 0], rgb[:, :, 1], rgb[:, :, 2]
    # Magenta/purple luminous pixels (R & B dominate G)
    magenta_mask = (r > 110.0) & (b > 110.0) & ((r + b - 2.0 * g) > 45.0)
    bright_mask = luma(rgb) > 155.0
    # Cyan/green regression detector
    cyan_mask = (g > 130.0) & (b > 130.0) & ((g - r) > 35.0)
    return {
        "magenta_pixels": int(np.sum(magenta_mask)),
        "magenta_pct": round(100.0 * float(np.mean(magenta_mask)), 4),
        "bright_pixels": int(np.sum(bright_mask)),
        "cyan_regression_pixels": int(np.sum(cyan_mask)),
    }


def build_mhi(shots_dir: Path, out_dir: Path, tau: float = 6.0):
    import numpy as np
    from PIL import Image

    frames = [luma(load_rgb(shots_dir / f"{s}.png")) for s in WHIP_SEQ]
    h, w = frames[0].shape
    mhi = np.zeros((h, w), dtype=np.float32)
    pair_stats = []
    n_pairs = len(frames) - 1
    for i in range(1, len(frames)):
        diff = np.abs(frames[i] - frames[i - 1])
        mask = diff > tau
        mhi = np.where(mask, float(i) / float(n_pairs), np.maximum(0.0, mhi - 0.25))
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

    # Render colorized MHI overlay on last frame (purple->magenta->yellow heat)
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
        "total_active_pct": round(100.0 * float(np.mean(mhi > 0)), 3),
        "pairs": pair_stats,
    }


def main() -> int:
    parser = argparse.ArgumentParser(description="Analyze M6.4a cloud EXACT screenshots.")
    parser.add_argument("--shots", required=True, help="Directory containing M64a_*.png")
    parser.add_argument("--log", default="", help="Optional cloud-client.log path")
    parser.add_argument("--out", default="", help="Output directory for JSON report and MHI PNG")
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

    try:
        import numpy  # noqa: F401
        from PIL import Image  # noqa: F401
    except ImportError as exc:
        report["note"] = f"PIL/numpy unavailable ({exc}); existence/size check only"
        print(json.dumps(report, indent=2))
        return 0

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

    out_dir.mkdir(parents=True, exist_ok=True)
    report_path = out_dir / "m64a_probe_report.json"
    report_path.write_text(json.dumps(report, indent=2), encoding="utf-8")
    print(json.dumps(report, indent=2))
    return 0


if __name__ == "__main__":
    sys.exit(main())
