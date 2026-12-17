# AIScaler

Offline-first Android image enhancement project, Adreno-first. Game upscaling and frame generation are not yet implemented.

## 0.3.0
- Redesigned burgundy interface inspired by modern expressive Android UI. No claim of Android 18 APIs.
- One Start/Stop button requests Shizuku authorization and overlay permission, then opens a persistent ADB UID 2000 UserService session and edge overlay. The old screenshot diagnostic and UDP-RDP test are removed. No MediaProjection.
- Swipe inward from the edge handle; a tap is an accessibility fallback. Only the handle requests system back-gesture exclusion (Android/OEM may limit it). Outside tap closes the expanded sheet and is consumed.
- Persistent image controls; AGSL local preview on Android 13+. No game frames are processed yet.
- In-app update button checks latest GitHub release, compares numeric CI build, downloads with progress, validates size and SHA-256 when provided, package/version/signing certificate, then opens Android's installer. User approval and unknown-source permission are required. No silent installation.
- Build with JDK 17, Gradle 8.9, Android SDK 35: gradle :app:assembleDebug. CI reuses installed SDK, Gradle cache and debug APK only; public fixed debug certificate and increasing versionCode are retained. The public development key is not a security boundary; trust only official project releases.

## Next
Investigate a Shizuku-compatible graphics capture backend without MediaProjection or protected content bypass. Prove capture without recursive composition, safe game input, GPU sharing, timing and concurrent streaming before implementing spatial upscaling or optical-flow interpolation. No proprietary NVIDIA binaries.
