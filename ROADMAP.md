# Roadmap / План развития

Goal: simple, stable, low-overhead frame generation across Snapdragon/Adreno devices and compatible Qualcomm proprietary and Mesa Turnip game drivers. This is a compatibility target, not a claim that every device/driver has been tested. Turnip is a Vulkan driver; AIScaler currently presents through Android GLES/EGL. Test the game driver separately from the AIScaler GLES renderer.

## P0 — 0.9.127 selectors, independent quality and 1080p capture
- [ ] Device: check both selectors in portrait and landscape, alignment, text at larger font scales, opening, selecting and persisted values; verify quality slider and LSFG unchanged.
- [ ] Hardware: verify 1080p capture/presentation, rotation, touch mapping, LSFG 60 FPS and thermal/power overhead vs 720p; check both GPU filters and long-edge cap.

- [ ] Hardware: switch Normal/FSR1 during gameplay, verify independent 0–100% values, zero bypass, FSR output size/rotation/touch, EASU/RCAS, both game drivers, FPS, heat and latency; inspect fsr1_error in logs.

## P0 — 0.9.126 quality slider
- [ ] Device: verify 0 disables quality, levels 1–5 work in both modes, persistence and legacy migration, unchanged saturation and LSFG cadence.

## P0 — 0.9.125 quality modes and capture dropdown
- [ ] Hardware: verify 360/480p capture, rotation, touch mapping, all five resolutions and LSFG 60 FPS; compare useful FPS, frame intervals, heat and latency against 0.9.124.
- [ ] Verify both quality algorithms and all five levels, toggle, dropdown and persisted settings; test Mali/other GPUs independently, including Vulkan/AHB/EGL requirements for LSFG. No device compatibility claim until measured.

## P0 — 0.9.124 compact UI and fullscreen
- [ ] Verify on device: central 16:9 horizontal stretch on/off, touch alignment, portrait/rotation, 540/600/720p and unchanged 60 FPS/heat.

## P0 — 0.9.123 exact staging source copy
- [ ] Compare source blit/fallback counters, useful FPS, input gaps, Vulkan wall time and battery power/CPU temperature against 0.9.122 with diagnostics off/on, same game and accuracy. Verify system/Turnip drivers, 540/600/720p, rotation, cropped/CPU/shared capture and native-rate transitions.
- [ ] Confirm orientation, RGBA channels and no regression of AHB/staging ownership on Adreno devices; retain shader path when source transform is not identity or blit unsupported.

## P0 — 0.9.122 recovery and GL overhead
- [ ] Compare 0.9.121/0.9.122 with the same game, 540p/600p/720p and 25–45→60 on Snapdragon/Adreno; measure useful FPS, repeats after source gaps, actual present gaps, battery power/temperature with diagnostics off and separately on.
- [ ] Verify native and Turnip game drivers, pause/resume, rotation, direct/native-rate and CPU compatibility capture; compare scene-cut counts/HUD artifacts and confirm exact RGBA native-input blit on Adreno (fallback counter), preserve AHB ownership.

## P0 — 0.9.121 fixed 60 FPS
- [ ] Compare 0.9.120/0.9.121 in the same scene on Adreno 830 and other supported Snapdragon GPUs, system/Turnip, 540p/600p/720p at 25–45→60 and native 59.94/60. Check periodic 33 ms present gaps, useful FPS, source gaps, Vulkan history jobs, scene guards, temperature and power with diagnostics off/on.
- [ ] Verify 60/120 Hz cadence and fallback on unsupported displays; preserve explicit accuracy and on/off state across upgrades.

## P0 — 0.9.113 direct AHB LSFG
- [ ] Hardware: test 540p/600p/720p at 60/90/120 on Adreno 830 and other Vulkan/AHB-compatible Snapdragon GPUs (system and Turnip game drivers). Verify actual EGL useful FPS, phase deadlines, no reversed phases or color glitches, input FPS, thermals and latency; compare all accuracy presets and diagnostics off/on.
- [ ] Verify display-mode requests and unsupported-refresh fallback; 120 FPS cannot be guaranteed on 60/90 Hz panels or below the native core's phase/workload capacity.
- [ ] LSFG 4 requires a separately validated resource mapping, descriptors, phase uniforms and compatible Vulkan pipeline; do not substitute its shaders into 3.1.

## P0 — 0.9.112 ordered LSFG
- [ ] Hardware: require sustained useful FPS near selected target, actual presented phases, monotonic PTS, reduced repeats and no ghosting in motion; measure capture-to-present latency and thermal load on system/Turnip. Compare ready phases versus presented phases and queue depth; investigate genuine Vulkan throughput limits separately.

## P0 — 0.9.111 buffered LSFG
- [ ] Hardware: compare diagnostics off/deep on 540p/600p/720p at selected rates, verify PTS monotonicity, EGL present and useful FPS, input/output queue drops, latency and thermals. Test scene cuts, pause/resume and Turnip artifacts; static native rate must not force unnecessary phases.
- [ ] Further capture isolation and seamless native scale adaptation require separate Vulkan/capture design; current scale is fixed for the session.

## P0 — 0.9.110 continuous LSFG
- [ ] Hardware: static → moving → static, 25–45 input to selected 60/90/120 where supported; no identity bypass, no reversed phase, stable actual presents and reduced repeated slots. Validate heat, scene cuts and Adreno/Turnip separately.

## P0 — 0.9.109 LSFG probe deadlines
- [ ] Hardware A/B 540p / 600p / 720p on Adreno with system/Turnip, moving 25–45 input to 60: check probe p99/max, discarded probe_late, actual useful/present cadence, thermals and artifacts, both diagnostics off/on. Source PTS gaps are tracked separately; static duplicates are not fake synthesized motion. CI does not prove hardware smoothness.

## P0 — 0.9.108 LSFG actual cadence
- [ ] Hardware A/B 540p / 600p / 720p, system/Turnip game driver, 25–45 input to 60: require nonzero actual presented_synth during motion, useful_fps close to target, stable EGL present intervals, no temporal reversal, no return of colored/shadow artifacts.
- [ ] Compare lsfg_jobs/completed/phases/discarded, lsfg_bypass/state, fence wait, Vulkan wall-time, effective accuracy and battery/CPU/GPU temperature with diagnostics off/on. Verify overload does not repeatedly recreate context at a fixed scale; verify thermal bypass, pause/resume and explicit scale changes. CI is not hardware validation.

## LSFG transition — 0.9.107

- [x] Remove custom GLES generator; retain SGSR1, capture and limiter. Import DLL, prewarm GPU cache, connect cached Vulkan pipelines and AHB output.
- [ ] Hardware validation: LSFG 3.1 DLL compatibility and pipeline cache reuse after restart/driver change; 540/600/720 capture, 25/50/75/100% flow, source 25–45 → 60 and 45–120 targets; Adreno and Mali system Vulkan, Turnip game driver, scene cuts, HUD, rotation and pause/resume. Compare actual displayed unique frames, temperature, latency and energy with FG off/on.
- [ ] Native FP16 resource-set compatibility (performance set from newer DLLs) requires a verified matching descriptor/layout contract; do not silently substitute incompatible shader sets.

## P0 — Correctness before features

- [ ] 0.9.105: compare same-scene gameplay on Adreno/Turnip, validate gradient/Census direct synthesis, one-sided occlusion, nearest-original fallback and residual shadow flicker, actual EGL cadence, motion cache misses, GPU time and thermals at 25–45 → 60. Compare thermal accuracy changes and diagnostics off/on. Nearest fallback may increase repeated images; do not infer smoothness from frame counters.

- [ ] 0.9.104: validate trajectory-owned motion evidence on the same gameplay scene with both drivers and diagnostic load disabled/enabled. Verify valid camera pans and thin edges, shadow stability, actual EGL cadence, heat and latency. Logs 0.9.103: 121 matching sampled capture/ring checks, 62 suspected synthesis events, no acquire fence timeouts; the game driver is not identified by the AIScaler GLES header. Do not equate candidate counts with confirmed artifacts. Verify 540p capture rotation, touch mapping, quality levels 3–5, image stability and thermals on both game drivers.

- [ ] 0.9.103: compare same-scene deep logs and real Adreno/Turnip output. Validate shared photometry on moving and stationary shadows, sky and thin edges; separately investigate inverse anchor ownership without regressing camera pans (CI 257 MAE 4.192, required <3). Check cadence and heat without diagnostic load. 0.9.102 log: 87 matching capture/ring checks, 73 suspected synthesis events, 2908 generated outputs and 11 actual present gaps above 25 ms (including startup). These are not proof of artifact elimination.

- [ ] 0.9.102: verify source-coordinate inverse projection on recorded scenes and Adreno/Turnip, compare valid moving edges/shadows, stationary sky and hair, prep fence readiness and post-swap deadline, identical urgent/prepared motion fields, actual EGL frame gaps, GPU workload and temperature. Separate true producer PTS gaps from missed presentation; do not infer eliminated artifacts from sampled candidates alone.

- [ ] 0.9.101: validate source-anchored motion evidence on the same game scene with deep diagnostics. Compare 0.9.100 and 0.9.101 for dark/bright candidates, valid shadow motion, actual presentation rate, temperature, and touch latency. Synthetic regression targets false reciprocal motion on stationary lighting changes; hardware confirmation is required.

- [ ] 0.9.100: decode EVIDENCE payloads offline, align atlas with AUTO_PROBE and frame IDs; compare ring A/B, selected, window and valid forward/backward motion fields. Measure evidence coverage, drops, size, timing and temperature on Adreno/Turnip. Missing samples cannot certify absence of defects.

- [ ] 0.9.99: validate automatic candidate coverage, false positives and probe overhead with Turnip and system game drivers; align AUTO_PROBE/AUTO_ARTIFACT/AUTO_CADENCE with screen recording; distinguish natural motion and scene changes from corruption. No manual marker needed.

- [ ] 0.9.98: compare off/basic/advanced/deep overhead on stock and Turnip, align ARTIFACT_MARK and video with submission_id, capture PTS, GPU timer, EGL present and tile maps. Verify deep RGBA trace throughout session, stage coverage and queue drops. Use evidence to identify first defective stage; visual anomalies are not yet fixed.

- [ ] 0.9.97: validate gain/bias matching, urgent MID cache consistency, moving shadows, dark tiles, RGB integrity, p95 GPU fences, actual 25–45 → 60 presentation, temperature and touch latency. Compare with 0.9.96 on stock and Turnip game drivers; retain 48 ms target and capture ownership.

- [ ] 0.9.96: verify bounded on-demand work, useful-pair preparation, exact-repeat accounting, source-gap recovery and sparse-tile confidence on Adreno with stock/Turnip game drivers; measure 25–45 → 60 FPS, capture/import blocked ticks, actual EGL presentation, temperature and touch latency. No new queue depth or shared GPU import context.

- [ ] 0.9.67: validate passive diagnostics, explicit RGBA8 and highp Blend on device. Compare FG on/off, log on/off, both resolutions and proprietary/Turnip game drivers; verify no stripes, stable cadence and no extra capture stalls.

- [x] 0.9.59: fix false crop/zoom and isolate FG textures.
- [x] 0.9.60: remove exact-frame identity GPU queries from Blend and avoid allocating its scratch target.
- [ ] Reproduce horizontal stripes/blocks with identical game scene, settings and driver; compare FG off/on, RGBA synchronous/async, quality off/on, logging off/on.
- [x] 0.9.60 device log: recurrent scale change, intermittent holds and rare stripes remain; two 10-second pixel-probe cycles found in the live renderer.
- [ ] Verify 0.9.61 with logging on/off: fixed producer geometry, no live pixel readback, preserved clock anchor after forward stalls. Confirm whether stripes disappear; capture gaps themselves may originate upstream.
- [ ] If corruption persists, isolate the first corrupt stage (producer, shared upload, ring, Blend, final output) in a controlled diagnostic build; do not mask it with additional detectors or frame-replacement heuristics.
- [ ] Verify startup, pause/resume, rotation and display replacement without unexpected zoom, stale frames or incorrect geometry; 0.9.62 fixes the aspect ratio at session launch (2510×1156 → 1563×720) and swaps axes only on orientation events; 0.9.63 adds a 600p alternative applied only on the next capture.
- [ ] Verify 0.9.65 compact overlay on both sides, handle positions, portrait/landscape, cutouts and short-window scrolling. Panel target height is rotation-independent (half long edge, capped by short edge); safe insets may reduce it.
- [ ] Keep existing supported capture fallbacks and capability-based GLES/EGL checks; avoid assumptions about a particular GPU or driver version.

## P1 — Compatibility matrix

All entries are planned until recorded as verified with device, Android version, driver version, AIScaler build and reproducible test results.

| Representative Snapdragon family | GPU family | Qualcomm stock game driver | Compatible Turnip game driver |
|---|---|---|---|
| Snapdragon 845 / 855 / 865 / 870 | Adreno 6xx | Pending | Pending, where supported |
| Snapdragon 888 / 8 Gen 1 | Adreno 660 / 730 | Pending | Pending, where supported |
| Snapdragon 8 Gen 2 / 8 Gen 3 | Adreno 740 / 750 | Pending | Pending, where supported |
| Snapdragon 8 Elite and newer | Adreno 8xx and newer | Pending | Pending, where supported |
| Other supported Snapdragon models | Device-specific Adreno | Pending | Pending, where supported |

Scope: Android versions and hardware meeting app requirements (currently API 29+). Unsupported driver/device combinations are not certified. Extend the matrix for mid-range/older compatible hardware as devices become available.

### Acceptance criteria

- No horizontal stripes, block corruption, crashes or unexpected zoom in controlled tests with FG on/off.
- Preserve selectable 600/720-pixel short-edge capture and matched presentation at the initial display aspect ratio, stable session geometry/DPI, stretch/fit and quality/color controls; no content-dependent zoom.
- Stable 30-to-60 cadence when source, display and GPU can sustain it; safe behavior at variable FPS and during capture gaps.
- No new GPU passes, waits or memory allocation without measured justification; compare sustained FPS, frame intervals, power and thermal behavior against previous build.
- Test fast camera turns, static scenes, UI/text, loading screens, pause/resume and both orientations.

## P2 — Efficiency and maintenance

- [ ] Remove redundant work only after profiling; prefer minimal corrections to extra buffering and workaround layers.
- [ ] Keep software GLES shader, cadence, capture and geometry regression tests passing.
- [ ] Record real-device results in the roadmap or linked issues; update [CHANGELOG.md](CHANGELOG.md) for every version and publish only after CI passes.
- [ ] Prioritize compatibility and visual correctness over new features.
