# AIScaler
Offline-first Android spatial upscaling project, Adreno-first; no MediaProjection or root requirement.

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
