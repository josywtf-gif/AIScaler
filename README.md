# Project status

0.9.128: ReShade is an independent mobile color grade inspired by [SweetFX](https://github.com/CeeJayDK/SweetFX) Vibrance, Curves and Lift Gamma Gain, not the Windows injector. It runs in the existing final GLES draw for Normal, FSR1 and zero quality, after frame generation. No depth data, extra sampling or render target. SDR tone curve preserves black/white endpoints and neutral balance, with gamut-limited chroma enhancement. Manual saturation is temporarily inactive while ReShade is on, retaining its setting. Legacy presets normalize to Off. Hardware appearance and thermals require testing.

## Quality and capture (0.9.127)

Capture: 360/480/540/600/720/1080-pixel short edge, applied at the next game session, subject to the 2560-pixel long-edge limit. 1080p increases the game, capture and presentation pixel workload; hardware FPS and thermals need testing. Quality has two mutually exclusive algorithms: Normal (existing adaptive detail, one draw) and FSR1 (AMD EASU 12-tap reconstruction when enlarging, RCAS sharpening). A common 0–100% slider stores an independent value per mode. Zero bypasses both enhancement stages. Legacy levels migrate to Normal at 20% intervals; old Mali maps to Normal, FSR1 starts at zero. FSR1 enlarges only the presentation buffer up to the physical short edge/1080p and existing 2560 long-edge limit; capture and LSFG input size remain unchanged. FSR1 is an MIT-licensed GLES adaptation, not FSR2/3. FSR1 may add GPU work; verify device frame pacing and thermals.

## LSFG 3.1 Vulkan (current)

AIScaler replaces the custom GLES generator with the pinned Android lsfg-vk core from 0.7.7. In Settings, import your own Windows x64 Lossless.dll containing the LSFG 3.1 DXBC resources. The app copies it privately, validates PE/resources, translates to SPIR-V and prewarms 26 compute pipeline layouts. A mismatched GPU, driver, DLL digest, subgroup or damaged cache triggers rebuilding. The DLL is never executed or included in the APK. During gameplay the worker reads only cached SPIR-V and the Vulkan pipeline cache. The final presentation shader directly samples completed Vulkan output AHardwareBuffers imported as EGLImage textures. One active pair and one latest-original mailbox replace the multi-slot PTS queue; three independent real-image GLES textures rotate roles without a presentation blit. Vulkan waits for an EGL fence covering all prior GLES reads before reusing its output AHBs. A missed slot drops only the expired phase; later thirds/quarters can still be displayed before the real B. No phase may appear after B. The existing capture path may use CPU upload in compatibility mode; LSFG interop itself has no CPU image readback.

Frame generation uses a single on/off switch and a fixed 60 FPS target, capped by the actual display refresh. Prefer native 60 Hz or an integer multiple; display-clock pacing does not accumulate nominal-period drift. Android receives a same-resolution display-mode and surface frame-rate request. The independent output limiter has been removed. On Android 14+, starting a session with LSFG requests 30 Hz for the isolated virtual game display (legacy creation on incompatible builds); changing the source refresh requires restarting the session. This is a display refresh request, not a guarantee of game-engine FPS or internal render-buffer dimensions. No persistent Game Mode overrides are applied. Accuracy 25/50/75/100% (50% default; stored choices preserved) sets the relative optical-flow extent, half the previous linear extent where all seven mip levels remain nonzero. Fractional source-time credit chooses up to three intermediate phases with bounded work, including exact thirds for two intermediate images. A single reusable Vulkan command buffer/fence avoids waits on dropped or unsignalled binary semaphores. There is no GL/UI-thread Vulkan wait. There is no RGB identity or inactivity bypass; source already meeting the target within physical-refresh tolerance is presented directly with hysteresis (no content-dependent bypass). Scene discontinuities and a conservative isolated-center guard select originals. The built-in LSFG UI threshold stays 0.5. Severe Android thermal status triggers direct presentation; overload does not disable generation, but may cause late phases to be discarded. This is a conservative fallback, not proof of no artifacts or lower temperatures. GLES copy uses mediump color and highp coordinates. Proprietary DXBC arithmetic is not blindly reduced to FP16; shaderFloat16 is enabled only if the physical device supports it.

Cache format `AISCLFG2`: 8-byte magic, four LE32 words (vendor, device, driver, Vulkan API), 16-byte pipelineCacheUUID, four LE32 subgroup properties (size, stages, operations, quad), 64 ASCII DLL SHA-256 characters, LE32 CRCs of the 25 numbered SPIR-V resources in ascending ID order, one LE32 CRC of the driver payload, then raw Vulkan cache bytes. Runtime verifies all checksums and actual device metadata and passes the raw payload to vkCreatePipelineCache. Android Vulkan is selected by the legacy core, not necessarily the game's Turnip driver. Real DLL/device, heat, FPS, latency and HUD testing is required across compatible Snapdragon/Adreno GPUs. LSFG 4 is not enabled: the pinned dependency contains LSFG 3.1/3.1p pipelines, not a validated LSFG 4 resource layout or runtime.

License: GNU GPL v3.0, see LICENSE. The pinned legacy lsfg-vk core/translator is MIT. The Eden/peanuts-native GPL LSFG implementation informed the bounded source-time pacing and dropped-submission ownership design; the emulator-specific queue is not used. Third-party notices are bundled. Build with `bash scripts/fetch-lsfg.sh` before Gradle.

- [Roadmap / Compatibility matrix](ROADMAP.md)
- [Changelog](CHANGELOG.md)

### Deep diagnostic log (0.9.100+)
Deep mode is opt-in and writes one TXT to Downloads/AIScaler, including sampled game-buffer previews and numerical evidence (the file can be large and contain game content). Ordinary and advanced modes contain no image payloads. There is no separate video. Each EVIDENCE line contains a kind, dimensions, stage/ID metadata and `data=` (standard Base64 of zlib-compressed raw bytes). ATLAS is RGBA8, 3×2 panels in bottom-up row order: A, B, selected / window before EGL swap, forward flow, backward flow. The available_mask bit index corresponds to panel index; absent stages are not evidence. PROBE_GRID uses four diagnostic bytes per sample (not RGB); INTEGRITY_RGB uses raw RGBA8. Decode with e.g. Python `zlib.decompress(base64.b64decode(payload))`. The output is bottom-up; flip vertically to display. Samples are budget-limited; dropped or absent samples cannot establish that an artifact did not occur. No live shader, frame-selection or quality parameter is changed by the evidence encoder.
- [APK releases](https://github.com/josywtf-gif/AIScaler/releases)

## 0.9.53 — SGSR1 and motion stability
- Fixed 1280×720 capture (720×1280 portrait), including existing installations with a previously saved resolution. Native fullscreen output remains unchanged.
- Single-pass SGSR1 edge-directed reconstruction and sharpening (Qualcomm BSD-3-Clause reference, explicit GLES/OES taps) at the existing 900p pixel budget. FSR remains the compatibility fallback. The Quality slider controls reconstruction strength; saturation and postprocessing remain independent.
- Android severe thermal status reduces the SGSR processing budget toward 720p without changing capture or the 60 FPS target; recovery uses hysteresis.
- More tolerant prepared-frame reuse for small timestamp drift, no wait for pending identity checks, while preserving the existing validated motion shader, cadence and frame history.
- SGSR shader and geometry regressions added. Actual device quality, frame pacing and temperature require comparative testing.

## 0.9.48 — Super Resolution
- Replaces the old standalone Upscale and Quality filters with a single Quality slider (0–5). Levels 1–5 use the GameNative RCAS stops (2, 1.5, 1, 0.5, 0); zero bypasses both FSR passes.
- AMD FSR 1.0 EASU (12 taps) and RCAS (5 taps, optional AMD denoise enabled) adapted from the [MIT GPUOpen reference](https://github.com/GPUOpen-Effects/FidelityFX-FSR/blob/master/ffx-fsr/ffx_fsr1.h). No GameNative engine code linked. SDR display-encoded RGB, highp coordinates/weights; color and postprocessing remain in the final draw.
- A single reusable output-sized RGBA target, lazy allocation, no CPU readback. Native-size capture bypasses EASU. Output follows window size, preserving fit/stretch and crop; virtual display and frame-generation shaders/cadence stay at 720p.
- Software GLES regressions cover EASU edge accuracy, all RCAS strengths, native bypass, crop, orientation, colors, and existing generation. Actual GPU timing, FPS and thermals require phone testing; two full-resolution passes are more expensive than the previous single-pass filter.

## 0.9.47 — directional upscale
- Optional 720p to 1080p edge-directed triangular reconstruction and bounded texture contrast, including with Quality off. Four source samples per output pixel; same pass for independent Quality and color. The 720p filter is unchanged.
- Geometry, capture, frame synthesis and cadence remain unchanged. GLES tests compare against independently supersampled edges and verify texture levels, flat fields, colors, crop and orientation.
- Compared to 0.9.46 with Quality enabled, the upscale uses one fewer texture sample per output pixel; with Quality off it uses four instead of one. Real-device GPU time, frame rate and thermals require measurement.

## 0.9.46 — 720p to 1080p presentation
- Keep the virtual display, DPI and frame generation at 720p. Upscale switches only the final 16:9 (or 9:16) output buffer between 720p and 1080p.
- Preserve one presentation draw (one bilinear sample with Quality off, five with it on); bounded adaptive texture sharpening no longer loses all detail at local extrema or saturated channels. Fullscreen and color controls remain independent.
- 1080p presentation processes more pixels than 720p; real-device FPS and heat require measurement.

## 0.9.45 — lightweight upscale
- Optional 960×540 (or portrait equivalent) virtual display, fixed 1280×720 output. Hardware bilinear scaling and adaptive detail, saturation and color grade share one presentation draw. No dedicated spatial render targets.
- Independent Quality Off/1–5, stronger bounded detail with contour protection; one source sample with Quality off, five with it on. Frame synthesis and fullscreen behavior unchanged. Existing enabled FSR setting migrates to the new upscale switch.
- Software GLES regressions cover quality levels, crop, orientation, flat fields and edge bounds. Real-device image quality, timing and thermals require measurement.

## 0.9.20 — GPU import and frame pacing
- RGBA asynchronous path attempts HardwareBuffer/EGLImage GPU blit on API 33+; no CPU pixel upload on success. Keeps Image acquired through GPU completion. CPU RGBA fallback on unsupported devices. This is GPU-copy, not a fully copy-free end-to-end pipeline.
- Preserve ready source order within a bounded age and drain at most two per render without changing the five-frame playout ring or nominal delay. Recover immediately after a capture discontinuity.
- Detect 60Hz-quantized fractional cadence and preserve aligned originals. Evenly spaced 45fps retains timestamp interpolation. Two-pair motion cache, unchanged spatial quality and synthesis shaders.
- Diagnostic-only sampled per-pass GPU timer queries and EGL display-present timestamps when supported; unavailable/pending/disjoint explicitly reported. Device validation required.

## 0.9.19 — frame pacing and Quick Settings
- One frame generation switch targets up to 60 FPS; legacy enabled modes migrate to 60. Add AIScaler to Android Quick Settings to start or stop the panel.
- Fractional cadence keeps a bounded 41 ms playout budget for 30/45 FPS, allows jittered pairs under the 55 ms safety cap, and precomputes flow independent of the last presented frame type. Quality shaders are unchanged.
- Separate ImageReader and shared GL upload threads; nonblocking early retirement of already-signaled source fences; startup allocation before producer start. Fence percentiles are observation ages, not GPU execution time or display-present timestamps. HardwareBuffer zero-copy remains unimplemented.

# AIScaler
Offline-first Android spatial upscaling project, Adreno-first; no MediaProjection or root requirement.

## 0.9.17 — refined spatial quality
- Refine subpixel directional reconstruction and selectively smooth coherent contours while preserving texture detail. Clamp reconstruction to the enclosing source cell and apply bounded common RGB luminance offsets to avoid sharpening-induced hue changes and overshoot.
- Reuse the same 12 source taps (plus the existing center sample); precompute the elliptical metric and remove the outer RGB envelope reduction. No additional GPU passes, buffers, capture changes or frame synthesis changes. Spatial quality slider remains Off/1–5. Saturation is independent.
- Policy/math tests cover sampling footprint, positive weights, local bounds and chroma differences. Actual 1080p-like appearance, GPU timing and thermal behavior need device testing.

## 0.9.11 — uniform temporal resampling
- Replace nearest-original and special 2x scheduling with a fixed output grid. At stable 30 to 60: one original plus a midpoint. At stable 45 to 60: one aligned original plus three phase-correct samples (.75, .50, .25) per four output slots. Exact timestamp alignment takes priority over displaying every original.
- Capture may occur between scheduled output slots without advancing playout. Start after a bounded lookahead, hold on missing future samples and do not synthesize across invalid gaps. Five original buffers. Full displacement for reliable correspondence; blend only mutually aligned samples with small RGB residual. Ambiguous motion still requires fallback.
- Regression tests cover 600 slots for each of 30, 45, 60 FPS with and without timestamp jitter. Tests do not certify GPU visual quality.

## 0.9.10 — single-reference frame generation
- Remove unaligned RGB cross-fade from synthetic frames. Use one temporal reference per output phase; apply displacement only when bidirectional flow, local patch agreement and improvement over zero motion support it. Uncertain motion preserves source texture detail rather than blending two different surfaces. May trade some motion smoothness for stability in ambiguous regions.
- Exact nearest-neighbor copy for uncropped RGBA frames into the ring, restore linear filtering after copy; highp sampler declarations; neutral quality bypass in FG output.
- Existing RGBA/SurfaceTexture selection, direct output, timing and UI unchanged. Test actual GPU behavior and frame pacing on device.

## 0.9.9 — alternative RGBA capture
- Settings > RGBA capture (test) uses ImageReader RGBA8888 and a 2D texture instead of SurfaceTexture/external OES. Explicit row stride, crop and vertical orientation. Latest image only, closed after synchronous client-buffer upload. Works with existing frame generation, crop and spatial enhancement. CPU upload is a diagnostic tradeoff, not a zero-copy solution. Default remains existing capture; direct output still takes priority. Restart the game session to change backend.
- Explicit RGBX8888 output holder and 8-bit RGB EGL config for both GL input paths; source resize replaces the fixed-size reader and releases the old one after the virtual display is reconfigured. GPU synthesis shaders unchanged. Hardware testing required.

## 0.9.8 — direct output diagnostic
- Settings > Direct output (test) sends the existing virtual display directly to an RGBX SurfaceView. No application SurfaceTexture, EGL, shaders, crop, quality or frame generation. Takes effect on the next game session. Keeps the same selected virtual-display resolution and touch forwarding; FPS unavailable. SurfaceFlinger and the game's own rendering still participate. Device verification required.
- Normal output at neutral quality and saturation returns the sampled source directly. Logs actual GL color bits, renderer, initial SurfaceTexture transform and virtual display refresh rate. Generator shaders unchanged.

## 0.9.7 — capture A/B isolation
- Settings > native resolution removes the 720-pixel short-edge cap within the existing virtual-display limits (2560 long edge, 1440 short edge). Default remains 720p for lower GPU load; source and touch geometry resize together. Disable stretch, quality and frame generation to compare unprocessed capture. Native-resolution capture may increase game and GPU load.
- Session log includes capture mode, saturation, stretch and crop rectangle. No changes to frame synthesis or quality shaders.

## 0.9.6 — GPU-only stability
- Return to the built-in Adreno/OpenGL ES generator on main. No IFRNet, QNN, CPU frame readback for generation, or external model; the NPU experiment remains on its own branch.
- Continuous phase blending of mutually validated warps, exact static-pixel protection and stricter motion confidence. No recursive synthetic input or motion history.
- Four original surfaces, bounded lookahead (+ up to 8 ms), hysteresis around 2x, actual pair-gap rejection, mandatory originals and per-reason cadence counters. Quality/upscaling controls are unchanged. Visual quality, GPU execution time and physical presentation must be verified on device.

## 0.7.2 — UI motion
- Animated capsule indicator shared by bottom navigation, handle-side selection and generation options; stretch while moving and settle into the selected segment.
- Fade/slide page transitions, spring-like eased button press/release, and overlay fade/scale/slide. Native animations respect system animator settings. No changes to frame generation, capture, input or quality shaders.

## 0.7.1 — independent generation modes
- One shared mode: Off, 2x, 3x, 4x, 60 FPS, or 120 FPS. The two rows are mutually exclusive. Multipliers are not capped by the previous 60/120 preference, only physical refresh rate. Fixed target modes automatically choose intermediate counts without the 4x multiplier cap; fractional ratios alternate neighboring counts. Fixed target requests the selected refresh rate; multipliers request the highest supported refresh rate at the current resolution.
- The new mode defaults to Off when upgrading; legacy separate preferences are ignored. Real output remains limited by capture timing, GPU throughput and display refresh. No capture, sharpening, input or shader changes.

## 0.7.0 — experimental frame generation
- Off / 2x / 3x / 4x and target 60/120 FPS in the overlay. Target is a cap for generation, not a guarantee or a game simulation FPS setting. Physical refresh rate also caps generated output. Request the target refresh rate from Android; the system may decline it.
- GPU-only two-frame midpoint block matching, reduced-resolution motion field, motion-compensated interpolation with confidence fallback to nearest source, no CPU readback. The existing adaptive detail enhancement and saturation apply to both source and interpolated frames. Interpolation introduces about one source-frame interval of latency; fast movement and scene cuts may produce artifacts. No neural model is included.
- FPS HUD is off by default; reports acquired unique source buffers, logical rendered outputs and intermediate shader outputs, not hardware presentation or game-engine FPS. On failure disable generation and keep direct rendering. No exit button over the game; stop via overlay or Back.
- Source/target combinations may require fewer interpolated slots. Frame generation and quality need device benchmarks; no claim of guaranteed 60/120 FPS.

## 0.6.0 — simplified UI and unified processing
- Main tab contains start/stop and status; Settings tab contains handle side/height, in-app updater and diagnostics. Tabs preserve updater state while switching. Removed preview and preset controls.
- Floating panel: processing toggle action, quality Off/1–5, saturation, fullscreen stretch, reset. Compact content height with scrolling in landscape. Burgundy soft-glass-inspired gradients, rounded controls, capsule slider thumbs and switch; no live background blur or extra rendering dependencies.
- Single GPU filter based on former Balanced: bilinear resampling with adaptive directional luminance sharpening at levels 1–5. Off bypasses the extra samples and sharpening; saturation/stretch remain independent. Old scaleMode preference is ignored. No resolution, capture, input or rotation changes.

## 0.5.6 — discrete quality levels
- Six positions: Off, 1, 2, 3, 4, 5. Off disables all additional detail boost; the selected spatial resampling preset and saturation remain active. Five levels increase gain linearly, with level 5 retaining the previous maximum. The new qualityLevel preference defaults to Off; the old percentage setting is not reused. Main screen, overlay and preview share this setting.

## 0.5.5 — image quality
- Quality 100–200% is a bounded enhancement amount, not source resolution or a measured quality score. At 100% each preset retains baseline sharpening; increasing the slider increases luminance detail gain and the permitted overshoot. Can return to 100%, never below. Saturation retained; contrast removed, old sharp/contrast preferences ignored.
- Fast: bilinear + two diagonal taps; Balanced: bilinear + four cross taps with directional edge weighting; Quality: 16-tap Catmull-Rom + five local taps with anti-ringing clamp. All use bounded luminance detail enhancement. Presets do not change game resolution or frame rate targets. Quality is not neural upscaling. Relative appearance and GPU cost require device testing.
- Main-screen AGSL preview approximates detail enhancement, not the exact OES reconstruction.

## 0.5.4 — player startup crash
- Apply immersive mode after content initialization and window attachment; use the attached DecorView's insets controller instead of the early PhoneWindow accessor. Reapply on focus, resume and rotation. Fixes the reported HyperOS startup NullPointerException; device verification required.

## 0.5.3 — session startup and release retention
- Wait for a resumed, laid-out player and valid Surface before opening the virtual display. Brief background transitions do not immediately terminate the session; a sustained background transition still returns the game. Guard GPU resize failures and preserve the last Java/session error locally for copying in the main screen. Native crashes may not be recorded.
- CI prunes automated published build-* releases after successful publication, retaining the ten highest build numbers and cleaning their tags; unrelated releases and draft releases are not affected.

## 0.5.2 — orientation
- Remove forced landscape; capture the active activity's declared orientation and original physical dimensions when enabling processing. Respect fixed portrait/landscape, sensor and user rotation policies. Unspecified uses normal Android policy.
- On physical configuration/layout changes, debounce and resize the existing virtual display; update SurfaceTexture dimensions, GPU sampling and touch mapping together, cancel an active gesture during resize. Reattach a recreated output surface without transferring the task again.
- Runtime orientation overrides inside the game and ROM-specific virtual display rotation behavior are not guaranteed to match the physical display. Device testing is required; a game may recreate its own Activity when resized.

## 0.5.1 — fullscreen geometry fix
- Derive virtual display dimensions from the physical landscape aspect ratio, with a 720-pixel short-edge cap, instead of forcing 16:9. Scale density with resolution to preserve logical layout. Allow rendering into the physical display cutout, hide system bars, and use matching source dimensions in texture sampling, viewport and touch mapping. Original game-internal letterboxing is not cropped automatically. Device verification required.

## 0.5.0 — enable from the floating panel
- Start AIScaler and open a game normally. Swipe the edge handle, then enable processing. No game picker or game relaunch. Shell reads the foreground task only on demand; checks single root, user and primary display, and rejects launcher/system/self. Uses Android's activity display move-stack command; verifies the move. On exit or stop, attempts to return the same task to display 0 before releasing its display. Firmware can refuse a task move or recreate an activity on display/configuration change; state retention is not guaranteed.
- The Shizuku UID 2000 service constructs a fresh DisplayManager using the real com.android.shell package context rather than relying on cached application attribution. No startActivity from shell. Only permitted display flags; no secure capture or permission bypass. Failure is surfaced.
- Continuous own-content virtual display (formerly fixed at 1280×720), SurfaceTexture / external OES → OpenGL ES GPU renderer. Latest available buffer, no PNG, MediaCodec or CPU bitmap readback. Input forwarding is limited to the session display; refuse processing if reflection setup fails.
- Fast bilinear, balanced cross-neighbor sharpening, quality 16-tap Catmull-Rom bicubic. Live color, contrast, sharpen, stretch/fit. HUD reports received unique buffer timestamps, not simulation FPS. No frame generation or neural super resolution.
- Android 10+; ROM support, game compatibility, input injection, lifecycle and simultaneous streaming still require device verification.

## Build and update
JDK 17, Gradle 8.9, Android SDK 35. gradle :app:assembleDebug. CI reuses installed SDK, Gradle cache and debug APK only; public fixed debug certificate and increasing versionCode retained. In-app updater checks GitHub Releases, validates version/package/signature, downloads and opens Android installer. Public development key is not a security boundary; trust official project releases.


### Historical backend: Lossless Scaling (LSFG 3.1)

Experimental Android ARM64 backend uses the MIT lsfg-vk core, with local DXBC-to-SPIR-V translation from the user's own Lossless.dll (never bundled). GPU frames are shared through AHardwareBuffer between OpenGL ES and Vulkan. Select the DLL in Settings before enabling generation. A native initialization error disables generation and leaves the original game output active. Actual performance and device compatibility need hardware tests.

Historical LSFG builds only: run `bash scripts/fetch-lsfg.sh`, install Android NDK 28.2.13676358 and CMake 3.22.1, then run Gradle. Pinned upstream: https://github.com/AlkaidLab/lsfg-vk-android-legacy/tree/d35751e42ca44e11c46c7c33243faf7f88087081 . Third-party licenses are copied into APK assets. No GPL Android application code is incorporated.

Stretch detects stable embedded black borders and maps touches to the cropped source.

0.7.5 moves Vulkan init, generation and teardown off the display thread; an EGL fence hands completed source writes to the worker. Late pairs are discarded rather than interrupting the original game output. The border detector samples a larger image, recognizes dark transition pixels, and crops at presentation so border changes no longer recreate the Vulkan context. The app defaults to stretch (one-time migration), which remains user-toggleable. The monochrome edge-to-edge main screen uses a translucent gradient header and system bar insets.

## 0.7.7 — LSFG lifecycle and efficiency
- One selector: Off / 2x / 60 FPS. Saved 3x/4x settings migrate to 2x; 120 FPS migrates to 60 FPS. 60 remains a target, not a guarantee; it may internally select more than two slots for low source FPS.
- The exclusive LSFG reservation is held until native destruction completes. Pause/exit releases generation before GL pauses, and a new session displays originals while waiting for the old one to retire.
- Render on pending source, completed work or a presentation deadline rather than every VSync. Bypass interpolation when the source already meets the output cap, with hysteresis. Copy only presented frames and synchronize via the existing input EGL fence instead of a per-batch glFinish. Actual thermal and FPS gains require hardware tests.

## 0.8.0 — built-in Lite frame generation (experimental)
- Independent OpenGL ES motion estimation, quarter-resolution luminance and sparse midpoint vectors with confidence fallback; no Lossless.dll, translated shaders, Vulkan, JNI or NDK dependency. Two full-size input textures; the output shader reprojects directly into the display surface and preserves the existing quality/saturation controls.
- Existing Off / 2x / target 60 modes and virtual display/input geometry are retained. The renderer computes one motion field per useful pair, does not queue intermediate frames, and bypasses interpolation when source meets the cap. A discontinuity resets history; unreliable motion falls back to the nearest source. Target 60 is best effort, not a guarantee.
- HUD: one measured logical output FPS with generation off, measured acquired source → logical output FPS when on. These are not game-engine or hardware scanout counters.
- Current build needs only JDK 17, Gradle and Android SDK. No DLL selection. Actual performance, artifacts, input latency, driver shader compatibility and temperature need device testing.

## 0.8.1 — Lite motion stability and quality
- A low-resolution consistency pass rejects disagreeing motion vectors; ambiguous matches, out-of-frame warps and pixel mismatches reduce interpolation confidence. Unreliable pixels use the nearest original, with the previous frame preferred at the midpoint. This is not a guarantee of artifact-free interpolation.
- Preserve the output clock across pairs, skip overdue intermediate slots, reset history after a large capture gap, stabilize near-integer cadence, and reduce stable border-probe frequency. No additional full-resolution generation targets or GPU readbacks added.
- The existing 0–5 quality control combines edge-directed spatial anti-aliasing and adaptive detail enhancement. Both original and generated output use the same filter. Strong edges suppress sharpening to reduce halos and stair-step amplification; quality zero bypasses the filter. Device validation of smoothness, AA and thermal cost is required.

## 0.8.2 — low latency and diagnostics
- Present new originals without waiting for generated slots. Causal prediction uses the latest two frames, calculates motion only for an available gap, and never replays older originals. A single predicted frame per input pair is the mobile budget; 60 FPS remains best effort. Fast acceleration/occlusion can still cause prediction artifacts.
- Motion vector fractional precision and agreement checks; rejected predictions retain latest original pixels. Directional FXAA-style spatial filter with bounded detail gain; no temporal history or extra full-resolution AA pass.
- Optional Settings > Logging writes one TXT per session to Downloads/AIScaler via MediaStore; disabled by default. Per-second FPS, source gaps, skipped predictions, redraws, crop/capture/motion/draw CPU submission maxima and Android thermal status. No video, input or network collection. CPU submission durations are not GPU execution or end-to-end latency.

## 0.8.3 — spatial super resolution and Lite pacing
- Replace the previous sharpness/AA filter with a GLES2 adaptation of Qualcomm Snapdragon GSR 1 (BSD-3-Clause), using explicit 12-tap edge-directed Lanczos reconstruction on the actual source texel grid. Single output pass, no temporal history or extra full-resolution intermediate; 0 = bilinear, 1–5 increase reconstruction strength. Works on direct OES and generated 2D paths. License in APK assets. Upstream: https://github.com/SnapdragonGameStudios/snapdragon-gsr/tree/main/sgsr/v1. This is not a pixel-identical upstream implementation or the proprietary GameHub algorithm.
- VSync-based scheduling, stable near-30 input slot counts and retain motion history through ordinary 16/50 ms source cadence variations. Source priority and single predicted frame budget remain; no synthetic duplicate FPS counts. Backward flow anchored to the latest frame and continuous confidence attenuate displacement instead of hard texture switching. Rapid motion and occlusion remain limitations.
- Log source collisions, late slots, history resets, VSync-to-render CPU delay and actual pair interval. No GPU execution measurement. Image quality, thermal cost and actual frame presentation need device validation; missing native detail cannot be guaranteed to be restored.

## Engine tuning / Настройка движков

The Android build uses two independent source modules (not Windows DLLs):

- [`LsfgInterpolator.java`](app/src/main/java/com/josywtf/aiscaler/LsfgInterpolator.java), [`LsfgPacing.java`](app/src/main/java/com/josywtf/aiscaler/LsfgPacing.java) and the pinned native LSFG core — the only active frame-generation path, interop, queueing and cadence.
- [`AIQuality.java`](app/src/main/java/com/josywtf/aiscaler/AIQuality.java) — spatial reconstruction, anti-aliasing, detail strength, halo limits and slider curve.

Edit the named parameters in the appropriate module and rebuild the APK. Generation and quality must be tuned independently. `LsfgInterpolator`, `LsfgPacing` and `GameRenderer` consume the generation parameters; `ImageQuality` delegates the spatial quality settings.
