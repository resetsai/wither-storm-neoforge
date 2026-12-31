# Wither Storm Ring-Flow Visual v3 — Phase D Acceptance Report

> Branch: `feat/ring-visual-v3` (synced with `origin/main @ 6094089` via merge commit `7501272`)
> Verified Commit: `7480157` — GitHub Actions Run [`#52837760675`](https://github.com/resetsai/wither-storm-neoforge/actions/runs/52837760675) (**4/4 parallel jobs GREEN**)
> Art Baseline: `docs/rendering/ring-visual-baseline-v3.md` (Immutable Art Baseline v3)
> Rendering Mandate: **M6.5a 全身原格渲染 · 逐格表面** (`-Dwitherstorm.detail=EXACT`, `44,712,048` exposed unit faces)
> Date: 2026-12-30

## 1. Execution Summary & Cloud-First CI Environment

- **Cloud-First Verification (`GitHub Actions`)**: All builds, full GameTest suites, and headless `1280×720` client captures execute automatically on `ubuntu-latest` GitHub Actions runners (`xvfb-run` + Mesa `llvmpipe` OpenGL 4.5, Temurin OpenJDK 21, `ffmpeg` H.264/yuv420p) via the temporary Phase D branch CI workflow (retired before merge to `main`, now unified under `.github/workflows/build.yml`) in **4 parallel jobs**:
  1. `Guardrails + Build + 372+ GameTests` (5m46s) — **PASS**
  2. `Main Baseline Before/After Reference (1:32)` (2m07s) — **PASS**
  3. `1:32 LIVE Four-Lighting Stills + 30-Frame Video` (2m36s) — **PASS**
  4. `1:1 LIVE Kilometre-Scale (EXACT, 4096 Units) Showcase` (2m39s) — **PASS**
- **Live Storm & 4 Art-Baseline Visual Refinements (`e024762` + `7480157`)**:
  1. **Live Wither Storm (`ring-v3-fullscale.txt`, `ring-v3-phase-d.txt`)**: Replaced static `/flex storm bind` with live `/flex storm idle` + `/flex storm pull` so all three heads rotate independently, all 13 tentacles sweep organically (including outer arms piercing the ring layers), and three diagonal purple tractor beams fire in real time (zero frozen T-pose).
  2. **1:1 Vertical Mass & Chunk Spacing (`FlowPath.java`, `FlowRenderer.java`)**: Scaled `chunkSpacing = min(max(1.05, 0.42 * thick), 24.0)` to match the 1:1 distance LOD cube cap (`22.0` via `dist / 220.0`), and introduced `scaleBoost = clamp((thick - 2.0) / 12.0, 0, 1)` to deepen 1:1 3D vertical mass (`±0.55` leading slab / `0.42 + 0.46 * tailU` sheared tail) while preserving `1:32` front clearance (`16.1915 >= 15.9`).
  3. **Tighter 1:1 Torso Hug (`ring-v3-fullscale.txt`)**: Tightened 1:1 ring radius from `2200` to `1820` (`y=2020`, camera `lens -2450 320 5900 0 220 0`), eliminating the hollow eye gap around the 1100–1400 upper torso.
  4. **Obsidian-Purple Inner Layers, Midnight Darkness & Resonant Dark Windows (`FlowPath.java`, `FlowRenderer.java`)**: Lifted corrupted storm blocks with `STORM_OBSIDIAN_TINT_RGB = 0x7050A4` and `OBSIDIAN_PURPLE_RGB = 0x24163D` so L1–L2 read as rich obsidian-purple instead of ink-black; lowered midnight ambient floors (`sky >= 0.09f`, `lightScale >= 0.08f`) so steady outer rings stay genuinely dark while combat-exclusive magenta (`RGB(235, 58, 224)`) highlights only `DEBRIS_EJECT` / `REPAIR_DIRECT` / `REPAIR_RECALL`; tightened `LAYER_PHASE_OFFSET = {0.0, 0.22, -0.18, 0.31, -0.24}` and `DARK_WINDOW_DEG = {40, 38, 35, 39, 40}` for clear front 25°–40° dark windows.

## 2. Mechanical Merge Gates (`docs/agent-engineering-guide.md`)

All mandatory gates verified on Run [`#52837760675`](https://github.com/resetsai/wither-storm-neoforge/actions/runs/52837760675) (`7480157`):

| Gate | Command / Check | Verified Result |
| --- | --- | --- |
| Anti-Drift Guardrails | `python3 -B tools/check_ring_visual_guardrails.py --phase D` | **PASS** (`GUARDRAIL OK`, no `setupNoFog`, no guide ribbons, `LIMIT == 8192`, allowlist clean) |
| Model Bind Check | `python3 -B tools/bind_storm.py` | **PASS** (`SVOL_BIND_OK db8a4fdcaac5a79eaa72ffd497c8e7c229ea21724130cc35911f8cce43146555 13 3`) |
| Whitespace & Diff Hygiene | `git diff --check` | **PASS** (exit 0, zero whitespace/conflict errors) |
| Python Tooling Unit Tests | `python3 -B -m unittest discover -s tools -p 'test_*.py'` | **PASS** (**40/40** tests in `4.275s`) |
| Release Build & Sable | `./gradlew -Pflex verifySableRelease build --no-daemon --no-configuration-cache` | **PASS** (`witherstorm-0.4.0-alpha.1.jar`) |
| Zero Showcase Leak Check | `jar tf build/flex/libs/witherstorm-0.4.0-alpha.1.jar \| grep -Ec "NoGrabMixin\|WindowNoFocusMixin\|showcase"` | **PASS** (`LEAK_COUNT=0`) |
| Full GameTest Suite | `./gradlew -Pflex -PsableLab runGameTestServer --no-daemon --no-configuration-cache` | **PASS** (**377/377 required passed** in `4.334 min`, including upstream PR #35's 372 baseline + 5 Ring-Flow tests) |
| Flex Release & Log Verifier | `python3 -B tools/verify_flex.py --jar build/flex/libs/witherstorm-0.4.0-alpha.1.jar --gametest <log>` | **PASS** (`377 required passed`, `257 production classes plus nested classes`) |

### Key Verified Telemetry (Run `#52837760675`)

- **Phase A (`RING_V3_PHASE_A`)**: `layers=5 leading=96 lagCheck=ok darkWindows=ok tumble=ok`
- **Phase B (`RING_V3_PHASE_B`)**: `visOverhead=2 outerSpeckle=0.4764705882352941 magentaExclusive=ok shredScale=0.3`
- **Phase C (`RING_V3_PHASE_C_*`)**:
  - `KNOCKDOWN`: `velMatch=ok protectTicks=80 delta=0`
  - `THROAT`: `glassDebounce=ok standoff=0.5 nonNatural=orbit`
  - `EVICT`: `cap=2 shredTicks=20 storedNatural=1 dualBucket=1+2 delta=0`
- **Orbital Clearance (`AIR_PATH`)**: `units=64 min=50.475 max=68.215 step=0.6739 front=5726 clearance=16.1915` (`>= 15.9`)
- **Kilometre-Scale Bounds (`FLOW_FULL_SIZE`)**: `flights=32 peak=0.7693 maxRadius=4096`
- **8192-Unit Full-Load Performance (`AIR_LOAD`, `clock=cpu`)**:

| Units (`n`) | Cold Packet (B) | Steady Delta (B) | Change Delta (B) | Server P50 / P95 (ms) | Client P50 / P95 (ms) |
| ---: | ---: | ---: | ---: | ---: | ---: |
| 24 | 705 | 57 | 95 | 0.016 / 0.033 | 0.010 / 0.027 |
| 128 | 3,498 | 58 | 97 | 0.068 / 0.096 | 0.040 / 0.090 |
| 1,024 | 27,508 | 60 | 98 | 0.577 / 0.721 | 0.387 / 0.549 |
| 4,096 | 109,828 | 60 | 98 | 1.408 / 1.840 | 1.260 / 1.340 |
| 8,192 | 219,620 | 60 | 98 | **2.094 / 2.650** | **1.890 / 2.439** |

## 3. Verified Live Stills, Before/After Baselines & Orbital Videos

All final media from Run `#52837760675` are archived in Google Drive:
- **Archive Folder (`PhaseD-Final-LIVE-EXACT-20261230`)**: [Google Drive Folder](https://drive.google.com/drive/folders/1xzdteJyLdGBhjv3osihJ2hSHBLTKaI4N)

### 3.1 1:1 Kilometre-Scale LIVE (`-Dwitherstorm.detail=EXACT`, `radius=1820`, `4096` units)
- **Noon Steady**: [`RingFull_Noon_Steady.png`](https://drive.google.com/file/d/1EzjIuIJwm7iNqwQ0WTlfxjikEp47Wl3y/view?usp=drivesdk) — Live storm with 5 cleanly separated stepped bands hugging the upper torso, readable obsidian-purple inner layers, crisp front dark windows.
- **Sunset Steady**: [`RingFull_Sunset_Steady.png`](https://drive.google.com/file/d/1eK7xzrXnOqfYrLYohfR_vtYHR--chX0F/view?usp=drivesdk) — Natural vanilla warm sunset sky light, sweeping outer tentacles, zero hardcoded gold tint.
- **Thunder/Rain Steady**: [`RingFull_Storm_Steady.png`](https://drive.google.com/file/d/1IdNXCJNkV5FoVCMfg9Xn6QVIfmrKIIKh/view?usp=drivesdk) — Authentic storm desaturation & atmospheric fog, zero `setupNoFog()` bypass.
- **Midnight Steady vs. Midnight Combat**: [`RingFull_Night_Steady.png`](https://drive.google.com/file/d/1rb-xPEztXqGFLR3XA46j1I0pzCbn11oh/view?usp=drivesdk) vs. [`RingFull_Night_Combat.png`](https://drive.google.com/file/d/14oyPZcEM7h7dPA4FZrD2WvDrv3eGZXdF/view?usp=drivesdk) — Outer steady rings stay deeply subdued at night; vibrant magenta (`RGB(235, 58, 224)`) fires strictly on combat debris & active repair streams.
- **Live `/flex storm pull` Tractor-Beam Showcase**: [`RingFull_RealPull.png`](https://drive.google.com/file/d/1P5V54KVnWYsOIX9DDYstWiOeRcLBoArn/view?usp=drivesdk) — Live 3 oblique purple tractor beams visual demo, no bottom tornado (authorized `TendrilCut -> StageSupply` terrain intake is verified by Dedicated GameTests; live gameplay intake wiring follows in M6.3).
- **1:1 Orbital Video (MP4)**: [`ring_v3_fullscale_orbit.mp4`](https://drive.google.com/file/d/1X9j_UxaE3tZI3arv3eL_0VXaGbYYD1my/view?usp=drivesdk) — Live tentacle sweep through the 5-layer differential Keplerian ring.

### 3.2 1:32 Mid-Scale LIVE Four-Lighting, Real Pull & `main` Before/After
- **Before (`main @ 6094089`, same camera)**: [`MainBaseline_MidNoon.png`](https://drive.google.com/file/d/1igMowlx267JXGbauLnuUBYEkcckzgpYh/view?usp=drivesdk) | [`MainBaseline_MidSunset.png`](https://drive.google.com/file/d/1jMBNmuQxoqctyNvvzeSFipakMqR2njl4/view?usp=drivesdk)
- **After (`feat/ring-visual-v3 @ 7480157`, same camera)**:
  - Noon Steady: [`RingD_MidNoon_Steady.png`](https://drive.google.com/file/d/1e_mLQPf796rjjHmUjWxo9Hv7jZDBjqTa/view?usp=drivesdk) | Overcap Shred (`0.3×` matte): [`RingD_MidNoon_Overcap.png`](https://drive.google.com/file/d/1nShOwaBVKhTJSI7t5gOWjlqYp5dSh6j_/view?usp=drivesdk)
  - Sunset Steady: [`RingD_MidSunset_Steady.png`](https://drive.google.com/file/d/1RO32VQ26MPoo4u1e9aFnkDlsHxjkHmTV/view?usp=drivesdk) | Thunder/Rain Steady: [`RingD_MidStorm_Steady.png`](https://drive.google.com/file/d/1Q2ZE250wSGwYSLDgY1vmaeRf9Nkq6FXQ/view?usp=drivesdk)
  - Midnight Steady: [`RingD_MidNight_Steady.png`](https://drive.google.com/file/d/1Xhusv8z4e1aCYsA7Q33Xgw47meKpA6T1/view?usp=drivesdk) | Midnight Combat: [`RingD_MidNight_Combat.png`](https://drive.google.com/file/d/1IqFZD3zWhMLJoQjOqbqtyV-TE-_9BDWj/view?usp=drivesdk)
  - Live `/flex storm pull` Tractor-Beam Showcase: [`RingD_RealPull.png`](https://drive.google.com/file/d/1sULsjhG1y_ou7oQt8lLyBHG7a-ydhX1J/view?usp=drivesdk) (visual beam demo; authorized `TendrilCut -> StageSupply` intake verified in Dedicated GameTests)
  - 30-Frame 10 FPS Orbital Video (MP4): [`ring_v3_phase_d_orbit.mp4`](https://drive.google.com/file/d/1A8x-0s_PX1oIZGSRHkGgc6Y3MHAAwj83/view?usp=drivesdk)

> **Iris + Sodium + MakeUp 9.6b Hardware Shader Note**: GitHub Actions Linux runners use Mesa `llvmpipe` software OpenGL without Iris/MakeUp shader packs installed; `FlowRenderer` strictly obeys vanilla `RenderType` / fog / lightmap rules (`docs/decisions/0010-pack-lighting.md`) with zero `setupNoFog()` bypass, and hardware dusk `StormShadow` + MakeUp 9.6b visual sign-off can be run directly on a local RTX 4070 client if desired.

## 4. Modified Files in `feat/ring-visual-v3` (Phase D Finalized)

- `src/flex/java/io/github/resetsai/witherstorm/flex/FlowPath.java`
- `src/flex/java/io/github/resetsai/witherstorm/flex/FlowRenderer.java`
- `tools/recipes/ring-v3-fullscale.txt`
- `tools/recipes/ring-v3-phase-d.txt`
- `docs/archive/reports/ring-visual-v3-phase-d-report.md`
