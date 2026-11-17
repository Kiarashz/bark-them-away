# Audio, Vision & Control Contract: Maximum Volume Repellent Sound Playback Across Both Manual and Auto Modes

**Feature**: `007-max-volume-all-mode-alert`  
**Date**: 2026-11-16

## 1. `RepellentSoundPlayer` 100% Volume Contract (`audio/RepellentSoundPlayer.kt`)

```kotlin
interface RepellentSoundPlayer {
    fun availableTracks(): List<String>
    fun setVolumeToMax()
    fun playTrack(trackName: String, onTrackCompleted: () -> Unit = {}): Boolean
    fun stop()
    fun release()
}
```

### `AndroidRepellentSoundPlayer` Requirements (`audio/AndroidRepellentSoundPlayer.kt`)
- **`setVolumeToMax()`**:
  - Queries `AudioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)`.
  - Unmutes `AudioManager.STREAM_MUSIC` (`AudioManager.ADJUST_UNMUTE`) and unconditionally invokes `AudioManager.setStreamVolume(AudioManager.STREAM_MUSIC, maxVol, 0)` so the device media stream is forced to `100%`.
  - Sets `mediaPlayer?.setVolume(1.0f, 1.0f)` if a player instance is active.
- **`playTrack(trackName, onTrackCompleted)`**:
  - Calls `setVolumeToMax()` and requests transient audio focus before starting the new `MediaPlayer`.
  - Configures `MediaPlayer.setVolume(1.0f, 1.0f)` so track gain is `100%`.
  - Invokes `onTrackCompleted` when the `.mp3` finishes so the next random track chains immediately at `100%` volume.

---

## 2. Always-On Cat Detection Contract (`vision/CameraFrameAnalyzer.kt` & `ui/ControllerScreen.kt`)

- `CameraFrameAnalyzer.isCatDetectionEnabled` defaults to `true`.
- `ControllerScreen` sets `frameAnalyzer.isCatDetectionEnabled = !telemetry.isRecalibrating` so ~5 Hz overhead cat detection runs in **both** `PointBTargetingMode.MANUAL` and `PointBTargetingMode.AUTO_CAT_DETECTION` whenever the user is not actively dragging floor calibration handles (`FR-002`).

---

## 3. Mode-Specific Behavior Contract (`ui/ControllerViewModel.kt`)

- **On Cat Detection (`onCatDetectionProcessed(detectedCat != null)`)**:
  1. If `isRecalibrating` is `true`, ignore.
  2. If `systemState == SystemState.EMERGENCY_STOP`, update `detectedCat` and alert message without playing sound or moving motors.
  3. **In both `MANUAL` and `AUTO_CAT_DETECTION` modes**:
     - Call `onCatSightingForRepellentAudio()`, which enforces `100%` volume (`repellentSoundPlayer.setVolumeToMax()`), starts a randomly selected `.mp3` track if not already playing, and resets the `15,000 ms` holdover countdown (`FR-001`, `FR-003`, `FR-005`).
  4. **If `targetingMode == PointBTargetingMode.MANUAL`**:
     - Update `telemetry.detectedCat = catWithFloorPos`.
     - Do **NOT** modify `waypoints` (`Point A` / `Point B`) and do **NOT** start or update `navigationCoordinator` (`FR-004`).
     - Manual screen taps inside the calibrated floor area (`ScreenTappedForWaypoint`) continue to set `Point B` and drive the robot normally.
  5. **If `targetingMode == PointBTargetingMode.AUTO_CAT_DETECTION`**:
     - Validate floor bounds `[0..W, 0..H]`, BLE connection, robot marker visibility/bounds, and the `0.15 m` retargeting deadband, then automatically set `Point B` to the cat's floor position and start/update autonomous robot navigation (`FR-005`).
- **On Mode Switch (`TargetingModeChanged`)**:
  - Switching between `MANUAL` and `AUTO_CAT_DETECTION` MUST NOT stop active repellent sound playback or cancel the 15-second holdover timer (`FR-006`).

---

## 4. Overlay & HUD Contract (`ui/CameraOverlayCanvas.kt` & `ui/TelemetryHudPanel.kt`)

- `CameraOverlayCanvas`: Renders the orange cat bounding box, ground-contact dot, and `"CAT <confidence>% • (x, y)"` label whenever `detectedCat != null && !isRecalibrating` (in both `MANUAL` and `AUTO_CAT_DETECTION` modes).
- `TelemetryHudPanel`: Displays the active repellent audio badge (`🔊 <activeRepellentTrack>` / `(15s holdover)`) in the mode bar subtext in both `MANUAL` and `AUTO_CAT_DETECTION` modes (`FR-008`).
