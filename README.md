# AIScaler

Android image enhancement and experimental frame generation, offline-first, with an Adreno-first optimization strategy.

## 0.2.0 — Shizuku capture feasibility
- Shizuku 13 API and explicit user authorization. ADB shell UID 2000 only for the capture probe.
- One-shot, user-triggered display capture diagnostic using the standard shell screencap command. Only PNG header dimensions, byte count and elapsed time are reported; image bytes are discarded, not saved or sent. No background capture or MediaProjection session.
- Start UDP-RDP separately and run the test while its stream is active; confirm it remains connected. This is a feasibility check, not a real-time engine or proof of simultaneous streaming.

## 0.1.0 — control foundation
- Native Android dark interface and a draggable-position edge handle (choose left/right and vertical position in settings).
- Real system overlay, swipe/tap to open, with live persistent controls and a foreground notification with stop.
- Local GPU sharpening, saturation and contrast demonstration on Android 13+ (AGSL RuntimeShader). No game capture or generated frames in this release.
- Public fixed development signing identity; CI builds and publishes APKs with increasing versionCode. Never use this key for production or privileged apps.

## Build
JDK 17, Gradle 8.9, Android SDK 35. Run `gradle :app:assembleDebug`.
The development JKS is intentionally public, restored from signing/dev.jks.b64 at build time. Keep applicationId and signing certificate unchanged for update compatibility. GitHub Actions uses its run number as versionCode. Locally built APKs default to 1; pass -PbuildNumber=N for a higher version. Install updates using Android's package installer.

## Next milestones
1. Shizuku ADB-shell capture backend only. Investigate supported SurfaceControl / display mirror APIs and shared GPU buffers. No MediaProjection fallback: UDP-RDP must retain its projection. Validate capture recursion, protected surfaces, orientation, lifecycle and actual concurrent UDP-RDP streaming. No capture without explicit consent; respect Android protected content and touch restrictions.
2. GPU pipeline: SurfaceTexture / EGL first, then AHardwareBuffer + Vulkan where supported; spatial upscaling and sharpening, real metrics and latency budget.
3. Prove safe game touch passthrough with supported OS mechanisms; if opaque overlay cannot be used safely, offer preview/compatible integration instead. Never defeat Android touch protections.
4. Optical-flow-based frame interpolation with scene-cut rejection, bounded queues and vsync pacing, then evaluate lightweight neural models. 30→60 first; generated frames are not game simulation ticks. No proprietary NVIDIA or Lossless Scaling binaries.
5. Per-game profiles, thermal guard, FPS counter with real source/output measurements and device testing.

Reference: https://github.com/RikkaApps/Shizuku-API and https://developer.android.com/tools/adb and https://developer.android.com/reference/android/view/WindowManager.LayoutParams .
