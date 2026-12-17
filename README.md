# AIScaler
Offline-first Android spatial upscaling project, Adreno-first; no MediaProjection or root requirement.

## 0.4.0 — experimental game player
- Select an installed launchable app from AIScaler. Shizuku ADB UID 2000 creates a non-secure, own-content virtual display (1280×720) and launches the chosen activity there. The physical screen is not mirrored, so the player cannot capture its own output. Android/OEM policies can deny virtual display launch or input; no bypass or fallback to MediaProjection.
- Continuous SurfaceTexture / external OES → OpenGL ES GPU renderer. Latest available source buffer, no PNG, MediaCodec or CPU bitmap readback.
- Three spatial filters: fast bilinear with optional two-neighbor sharpening, balanced bilinear with cross-neighbor sharpening, quality 16-tap Catmull-Rom bicubic plus optional sharpening. Color and contrast apply live. This is spatial filtering, not neural super resolution or frame generation.
- Fit preserves source aspect ratio; stretch fills the player viewport non-uniformly. Both main screen and overlay use persistent live preferences. The player attempts touch/gamepad forwarding only to its own virtual display through shell InputManager; device compatibility is not verified.
- A small HUD reports received unique buffer timestamps per second (not game simulation FPS). Exit closes the session; backgrounding the player ends it.
- Android 10+; some ROMs/apps refuse secondary displays. No protected content capture. UDP-RDP compatibility must be verified; AIScaler does not request MediaProjection.

## Build and update
JDK 17, Gradle 8.9, Android SDK 35. gradle :app:assembleDebug. CI reuses installed SDK, Gradle cache and debug APK only; public fixed debug certificate and increasing versionCode retained. In-app updater checks GitHub Releases, validates version/package/signature, downloads and opens Android installer. Public development key is not a security boundary; trust official project releases.

## Next
Measure source/render latency and test real games and input across devices. Add frame pacing and optical-flow interpolation only after capture/output is validated.
