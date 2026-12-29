# Experimental UID-filtered game capture

Legacy is unchanged and remains the default. Settings → Capture mode → New mode enables a finite hardware probe rather than the Legacy virtual display. Open a game and use the normal Capture button. The app resolves the current task, package and UID dynamically; PID is reported when available. It rejects ambiguous shared UIDs and checks that the same task is still foreground after capture.

The Shizuku service calls WindowManager's captureDisplay using ScreenCapture.CaptureArgs with the game's UID, explicit secure/protected-content exclusion, and RGBA_8888. AOSP WindowManager constructs a layer capture from these arguments. The probe captures at most four frames, measures time to receive each HardwareBuffer, then transfers one buffer over Binder and verifies wrapping as a hardware Bitmap in the app process. Buffers are closed in both processes; no screenshots are stored. No periodic dumpsys, virtual display, game restart, ImageReader, or CPU pixel mapping is introduced by this probe.

This is not access to the original BLAST producer allocation and not a continuous LSFG backend. It does not reduce the game's internal rendering resolution. UID filtering, actual picture content, latency, surface recreation, output-overlay input safety and GPU/Vulkan integration require physical-device validation before replacing the stable pipeline. No silent fallback.

Test: enable New mode in the main app settings, open a game, tap Capture in the existing side panel, then return to settings and copy the report. Disable New mode for the existing full Legacy processing. The feature branch builds a CI APK without publishing a stable release.

## Renderer input diagnostic (0.9.135-test)

The existing four-frame probe is unchanged. The receiving app now tests the last buffer in a separate ES3 pbuffer context using the existing GPU importer and copies the resulting RGBA texture into a native LSFG input AHB. It waits for the copy fence, reports the import and input-copy times, and retires the resources. No CPU pixel mapping, output overlay, generation, additional capture or protected content access is introduced. This is a single-frame input compatibility test, not a streaming or Vulkan synthesis test. Timing is diagnostic only and not representative of a warmed-up renderer. Color accuracy and physical-device behavior require separate validation.
