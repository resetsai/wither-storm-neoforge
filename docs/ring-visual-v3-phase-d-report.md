# Wither Storm Ring-Flow Visual v3 — Phase D Acceptance Report

> Branch: `feat/ring-visual-v3`
> Baseline: `docs/ring-visual-baseline-v3.md` (Immutable Art Baseline v3)
> Date: 2026-12-30

## 1. Execution Summary & Environment

- **Verification Host**: Cloud Linux VM (2-core Intel Xeon 6985P-C, 7.8 GiB RAM, `xvfb-run` 1280×720 + Mesa `llvmpipe` OpenGL 4.5, Temurin OpenJDK 21.0.13.1, `ffmpeg` H.264/yuv420p).
- **Kaggle Note**: Kaggle CLI 2.2.6 authenticated cleanly via isolated `$HOME/.kaggle/access_token` (never committed to Git), but new-account notebook execution cooldown (`Your account is too new to run notebooks`) deferred GPU notebook dispatch; all headless 1280×720 client screenshots and 30-frame MP4 orbit video were captured directly on the cloud VM in ~2m17s per round.
- **Visual & Video Tuning Rounds**: Completed 4 iterative capture-and-inspect cycles (3 tuning rounds + 1 post-fix final verification round), actively inspecting both still frames and MP4 playback to tune:
  1. **5-Layer Stepped Elevation (`FlowPath.java`)**: Widened `LAYER_STEP_Y` to `{2.2, 3.0, 3.8, 4.6, 5.4}` with `tiltScale` cap `19.2 * thick` along the pure `-s` 19.6° inclination plane (`min clearance = 17.50 >= 15.9`, `|delta.y| <= 25.7 * thick <= 26.0 * thick`), giving clear 5-tier staircase separation while passing all 360/360 GameTests.
  2. **Eye-Space `StormDepth.project` & Kilometre LOD (`FlowRenderer.java`)**: Added `projectCorner()` computing exact eye-space depth compression via `event.getModelViewMatrix()`, skipped vanilla near frustum culling beyond 256 blocks for kilometre-scale visibility, and applied voxel-cluster LOD scaling at long range.
  3. **Midnight Combat-Exclusive Magenta Readability (`FlowRenderer.java`)**: Used `minecraft:block/white_concrete` sprite + block light 15 strictly and exclusively for combat-authorized phases (`isCombatMagenta`: `DEBRIS_EJECT`, `REPAIR_DIRECT`, `REPAIR_RECALL`, plus `PHASE_LINED_DEFLECT`), keeping all steady-state `PHASE_ORBIT` and `PHASE_OVERCAP_SHRED` blocks 100% under vanilla world light and fog.
  4. **Outer-Ring Natural Terrain Speckle (`FlowPath.java`)**: Tuned `LAYER_CORRUPTION_FLOOR` to `{0.82, 0.68, 0.42, 0.14, 0.05}`, yielding `47.65%` outer L4–L5 natural terrain speckle (squarely inside the `35%–50%` baseline window).

## 2. Mechanical Gates & Test Results

| Gate | Command / Check | Result |
| --- | --- | --- |
| Anti-drift Guardrails | `python3 -B tools/check_ring_visual_guardrails.py --phase D` | **PASS** (`branch=feat/ring-visual-v3, phase=D, changed=4`) |
| Python Tooling Tests | `TMPDIR=/dev/shm python3 -B -m unittest discover -s tools -p 'test_*.py'` | **PASS** (40/40 tests in 3.131s) |
| Release Build & Sable | `./gradlew -Pflex verifySableRelease build --no-daemon` | **PASS** (`BUILD SUCCESSFUL in 14s`) |
| Full GameTest Suite | `./gradlew -Pflex -PsableLab runGameTestServer --no-daemon` + `verify_flex.py --gametest` | **PASS** (**360/360 required passed** in 2.797 min) |

### Key Verified Telemetry

- **Phase A (`RING_V3_PHASE_A`)**: `layers=5 leading=60 lagCheck=ok darkWindows=ok tumble=ok`
- **Phase B (`RING_V3_PHASE_B`)**: `visOverhead=2 outerSpeckle=0.4764705882352941 magentaExclusive=ok shredScale=0.3`
- **Phase C (`RING_V3_PHASE_C_*`)**:
  - `KNOCKDOWN`: `velMatch=ok protectTicks=80 delta=0`
  - `THROAT`: `glassDebounce=ok standoff=0.5 nonNatural=orbit`
  - `EVICT`: `cap=2 shredTicks=20 storedNatural=1 dualBucket=1+2 delta=0`
- **Orbital Clearance (`AIR_PATH`)**: `units=64 min=50.81 max=68.37 step=0.628 front=6507 clearance=17.50`
- **8192-Unit Load Performance (`AIR_LOAD`)**:

| Units (`n`) | Cold Packet (B) | Steady Delta (B) | Change Delta (B) | Server P50 / P95 (ms) | Client P50 / P95 (ms) |
| ---: | ---: | ---: | ---: | ---: | ---: |
| 24 | 705 | 57 | 95 | 0.012 / 0.024 | 0.008 / 0.018 |
| 128 | 3,498 | 58 | 97 | 0.040 / 0.058 | 0.042 / 0.053 |
| 1,024 | 27,508 | 60 | 98 | 0.322 / 0.341 | 0.229 / 0.259 |
| 4,096 | 109,828 | 60 | 98 | 1.198 / 1.308 | 1.016 / 1.109 |
| 8,192 | 219,620 | 60 | 98 | **2.366 / 2.467** | **1.909 / 2.103** |

## 3. Four-Lighting Stills, Real-Pull E2E & Video Audit

All media captured via `tools/recipes/ring-v3-phase-d.txt` (`1280×720`, heroic 3/4 framing `lens 62 -4 134 0 -8 0`, `fov 55`):

1. **Mid-Scale Sunset Steady (`RingD_MidSunset_Steady.png`)**: Full Wither Storm body with 5 cleanly separated stepped rings, 19.6° diagonal sweep, distinct 25°–40° dark windows, outer L4–L5 natural terrain speckle fading inward to obsidian-purple inner layers, zero combat magenta, zero hardcoded warm-gold tint.
2. **Mid-Scale Thunder/Rain Steady (`RingD_MidStorm_Steady.png`)**: Natural vanilla rain & gray atmospheric fog desaturation, zero `setupNoFog()` bypass, zero glowing rings.
3. **Mid-Scale Midnight Steady vs Combat (`RingD_MidNight_Steady.png` / `RingD_MidNight_Combat.png`)**: Steady-state rings stay dark under real midnight sky light; combat-exclusive vibrant magenta (`RGB(235, 58, 224)`) highlights strictly `DEBRIS_EJECT` / `REPAIR_DIRECT` / `REPAIR_RECALL` units in harmony with the Wither Storm's eyes.
4. **Mid-Scale Overcap Shred (`RingD_MidNoon_Overcap.png`)**: Shredded units visibly contract to `0.3×` matte dark gray (`RGB(52, 48, 60)`) with zero emissive glow.
5. **Real Gameplay `/flex storm pull` E2E (`RingD_RealPull.png`)**: Verified live 3 oblique purple tractor beams from the 3 Wither Storm heads without synthetic seeding, no bottom tornado.
6. **30-Frame 10 FPS Orbital Video (`ring_v3_phase_d_orbit.mp4`)**: Smooth differential Keplerian rotation across all 5 stepped layers, clean dark windows, zero ribbon/wireframe/dust-sheet artifacts, zero flicker.

## 4. Modified Files in Phase D

- `src/flex/java/io/github/resetsai/witherstorm/flex/FlowPath.java`
- `src/flex/java/io/github/resetsai/witherstorm/flex/FlowRenderer.java`
- `tools/recipes/ring-v3-phase-d.txt`
- `docs/ring-visual-v3-phase-d-report.md`

## 5. GitHub Actions Cloud-First CI & M6.5a Standing Mandate (2026-12-30)

- **3-Way Parallel GitHub Actions Verification (`Run #52821800276` on `1bc27df`, ALL GREEN)**:
  - `Guardrails + Build + 360 GameTests`: PASS (`360 GAME TESTS COMPLETE IN 4.212 min`, `AIR_LOAD n=8192`: `serverNsP50=1.88ms / P95=1.91ms`, `clientNsP50=1.66ms / P95=1.69ms`).
  - `1:32 Four-Lighting Stills + 30-Frame Video`: PASS (~2 min).
  - `1:1 Kilometre-Scale (4096 Units) Showcase`: PASS (~2 min; next 1:1 re-shoot will pull camera to `radius=1800`, `lens ~4200` and enable `-Dwitherstorm.detail=EXACT`).
- **Standing Rendering Baseline (M6.5a 全身原格渲染 · 逐格表面)**:
  - All subsequent development and 1:1 visual validation target `-Dwitherstorm.detail=EXACT` per `ROADMAP.md` #4 (`docs/flex-exact-renderer.md`, `docs/flex-exact-atlas.md`, 44,712,048 exposed unit faces, per-block surface & near-field 1×1 atlas expansion). `OVERVIEW`/`STANDARD`/`FINE` remain transitional fallbacks only.
- **Cloud-First Verification Policy**:
  - Source code, tests (`src/flexTests/`), showcase code (`src/flexShowcase/`), recipes (`tools/recipes/`), offline verifiers (`tools/check_*.py`), and workflows (`.github/workflows/`) are maintained in Git and verified automatically on public-repo GitHub Actions runners upon `git push`.
