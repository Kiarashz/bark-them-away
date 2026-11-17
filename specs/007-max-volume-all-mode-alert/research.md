# Phase 0 Research: Maximum Volume Repellent Sound Playback Across Both Manual and Auto Modes

**Feature**: `007-max-volume-all-mode-alert`  
**Date**: 2026-11-16  
**Spec**: [spec.md](spec.md)

## Research Decisions

### 1. Enforcing 100% Maximum Volume Upon Cat Detection (`AndroidRepellentSoundPlayer` & `RepellentSoundPlayer`)
- **Decision**:
  1. Add explicit 100% volume enforcement to the `RepellentSoundPlayer` contract (`setVolumeToMax()` / `currentVolumePercent: Int` or guaranteed inside `playTrack`) and execute `setVolumeToMax()` on every cat-triggered `playTrack(...)` invocation.
  2. In `AndroidRepellentSoundPlayer`:
     - Unmute `AudioManager.STREAM_MUSIC` if muted on API 23+ (`audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_UNMUTE, 0)`).
     - Unconditionally set `AudioManager.STREAM_MUSIC` to `maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)` via `audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, maxVol, 0)` (removing the conditional skip so even if the OS or another stream ducked/muted audio, it is forced to 100%).
     - Request transient audio focus (`AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK` / `AUDIOFOCUS_GAIN_TRANSIENT`) via `AudioFocusRequest` (API 26+) or `requestAudioFocus` so background apps do not duck or attenuate the repellent sound.
     - Set `MediaPlayer` audio attributes with `USAGE_MEDIA` and `CONTENT_TYPE_SONIFICATION` / `CONTENT_TYPE_MUSIC`, and explicitly call `player.setVolume(1.0f, 1.0f)` (`100%` left/right channel gain).
- **Rationale**:
  - Previously, if `STREAM_MUSIC` was muted at the stream flag level or if another audio session held focus, or if the user lowered volume while a track was already playing, sound output could be attenuated. Unmuting + unconditionally setting `STREAM_MUSIC` to `maxVol` + requesting audio focus + setting `MediaPlayer` gain to `1.0f` on every cat sighting and track start guarantees 100% volume output (`FR-001`, `SC-001`).
  - Exposing `setVolumeToMax()` / `lastVolumePercent` on `RepellentSoundPlayer` makes 100% volume enforcement directly verifiable in JVM unit tests (`Constitution Principle V`).
- **Alternatives Considered**:
  - *Using `STREAM_ALARM` instead of `STREAM_MUSIC`*: `STREAM_MUSIC` is the standard Android media stream controllable without special DND `ACCESS_NOTIFICATION_POLICY` permissions, and unmuting + setting `STREAM_MUSIC` to `getStreamMaxVolume(STREAM_MUSIC)` works out-of-the-box on all Android 7+ (`minSdk = 24`) devices.

### 2. Running Cat Detection & Repellent Alert Sound in Both Manual and Auto Modes
- **Decision**:
  1. In `CameraFrameAnalyzer.kt`: Change `var isCatDetectionEnabled: Boolean = true` by default (enabled whenever camera analysis is active and not recalibrating).
  2. In `ControllerScreen.kt`: Update the `LaunchedEffect` that configures `frameAnalyzer.isCatDetectionEnabled` from:
     ```kotlin
     frameAnalyzer.isCatDetectionEnabled =
         telemetry.targetingMode == PointBTargetingMode.AUTO_CAT_DETECTION &&
             !telemetry.isRecalibrating
     ```
     to:
     ```kotlin
     frameAnalyzer.isCatDetectionEnabled = !telemetry.isRecalibrating
     ```
  3. In `ControllerViewModel.kt`:
     - Remove the `if (_telemetry.value.targetingMode != PointBTargetingMode.AUTO_CAT_DETECTION)` early return at the top of `onCatDetectionProcessed(detectedCat)`.
     - When `detectedCat != null` (and `!isRecalibrating` and `state != EMERGENCY_STOP`):
       - **Always** project `detectedCat.groundContactPx` through `activeCal.matrixH` to compute `catWithFloorPos`.
       - **Always** trigger `onCatSightingForRepellentAudio()` (which enforces 100% volume, starts a random `.mp3` track if not already playing, and resets the 15-second holdover timer).
       - **Check `targetingMode`**:
         - If `targetingMode == PointBTargetingMode.MANUAL`: update `detectedCat = catWithFloorPos` in `TelemetrySnapshot` (preserving any manual navigation alert or showing a cat-detected alert when idle) and **return immediately before touching `_waypoints` or `navigationCoordinator`**.
         - If `targetingMode == PointBTargetingMode.AUTO_CAT_DETECTION`: proceed with floor-bounds check, BLE connection check, robot pose check, 15 cm retargeting deadband, and automatic `Point B` navigation dispatch.
     - In `onRepellentTrackCompleted()`: Remove the `snapshot.targetingMode == PointBTargetingMode.AUTO_CAT_DETECTION` restriction so track-to-track random chaining continues in **both** `MANUAL` and `AUTO_CAT_DETECTION` modes while `isRepellentSoundPlaying` is true.
- **Rationale**:
  - Directly satisfies the user's requirement: *"double check if the sound is played wheather if the robot movement is set to manual or auto (on cat detection). the app should move the robot toward cat when it is in auto mode and also play the alert mp3 files. if it is in manual mode, it still should play the alert on cat detection but movement is only by manual tap by the user inside the claibrated area."* (`FR-002`..`FR-005`).
- **Alternatives Considered**:
  - *Running a separate cat detector instance for audio*: Unnecessary overhead; the existing ~5 Hz conflated `MlCatDetector` pipeline in `CameraFrameAnalyzer` already runs on a background coroutine without blocking 30 FPS ArUco detection.

### 3. Mode Switching Behavior Between Manual and Auto While Alert Sound is Playing
- **Decision**:
  - In `ControllerViewModel.handleTargetingModeChanged(newMode)`:
    - Switching from `AUTO_CAT_DETECTION` to `MANUAL` still halts autonomous cat-pursuit motor navigation (`navigationCoordinator.stopNavigationLoop(sendZeroCommand = true)`) and clears the auto-assigned `Point B` (`_waypoints.value = NavigationWaypoints()`), so the robot stops moving toward the cat and waits for manual floor taps.
    - However, switching between `AUTO_CAT_DETECTION` and `MANUAL` **no longer calls `stopRepellentSound()`** and **no longer clears `detectedCat`**, allowing active cat alert playback and its 15-second holdover timer to continue uninterrupted across mode switches (`FR-006`, `SC-004`).
    - Similarly, `handleConnectBle()` defaults `targetingMode` to `MANUAL` without silencing an ongoing cat alert if a cat is currently in view.
- **Rationale**:
  - Since repellent sound playback is now active in both `MANUAL` and `AUTO_CAT_DETECTION` modes, toggling the movement mode switch should only govern whether the robot chases the cat automatically (`AUTO_CAT_DETECTION`) or moves via user tap (`MANUAL`), without cutting off the acoustic deterrent.

### 4. UI Overlay & HUD Visibility in Both Modes
- **Decision**:
  - In `CameraOverlayCanvas.kt`: Render the detected cat bounding box, ground contact anchor, and `"CAT"` confidence/coordinate label whenever `detectedCat != null && !isRecalibrating` (removing the `targetingMode == PointBTargetingMode.AUTO_CAT_DETECTION` gate).
  - In `TelemetryHudPanel.kt`: Display the active repellent sound indicator (`• 🔊 <activeRepellentTrack>` / `(15s holdover)`) and detected cat status in the mode bar subtext in **both** `MANUAL` and `AUTO_CAT_DETECTION` modes.
- **Rationale**:
  - Ensures the operator can always see on screen why the repellent alert sound is playing and where the cat was detected, even when operating in `MANUAL` mode (`FR-008`).
