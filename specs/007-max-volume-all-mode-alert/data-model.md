# Phase 1 Data Model: Maximum Volume Repellent Sound Playback Across Both Manual and Auto Modes

**Feature**: `007-max-volume-all-mode-alert`  
**Date**: 2026-11-16  
**Spec**: [spec.md](spec.md)

## 1. Audio Subsystem Model & Volume Enforcement (`audio/`)

### `RepellentSoundPlayer` (`audio/RepellentSoundPlayer.kt`)
Hardware-decoupled contract for discovering bundled `.mp3` tracks, enforcing `100%` maximum volume, and playing/chaining tracks:

| Member | Signature | Behavior |
|--------|-----------|----------|
| `availableTracks` | `fun availableTracks(): List<String>` | Returns all `.mp3` filenames discovered in `assets/repellent_sounds/` (sorted deterministically, e.g., `["fireworks-close-1.mp3", "vacuum-cleaner-1.mp3", "vacuum-cleaner-2.mp3"]`). |
| `setVolumeToMax` | `fun setVolumeToMax()` | Unmutes and sets the device media stream (`STREAM_MUSIC`) to `100%` maximum volume and sets any active `MediaPlayer` gain to `(1.0f, 1.0f)`. |
| `playTrack` | `fun playTrack(trackName: String, onTrackCompleted: () -> Unit = {}): Boolean` | Calls `setVolumeToMax()`, configures `MediaPlayer` at `100%` volume (`1.0f, 1.0f`), starts playing `trackName`, and invokes `onTrackCompleted` when the track finishes so the next random track chains immediately. |
| `stop` | `fun stop()` | Immediately stops and releases any active `MediaPlayer` instance and abandons transient audio focus. |
| `release` | `fun release()` | Releases underlying native audio player resources on Activity/ViewModel cleanup. |

---

## 2. Mode-Decoupled Cat Detection & Movement Decision Matrix (`ControllerViewModel`)

### `PointBTargetingMode` (`domain/model/PointBTargetingMode.kt`)
Controls **only** how the robot's navigation destination (`Point B`) is assigned, while cat detection and `100%`-volume repellent sound playback operate in both modes:

| Aspect | `PointBTargetingMode.MANUAL` (Default) | `PointBTargetingMode.AUTO_CAT_DETECTION` |
|--------|----------------------------------------|------------------------------------------|
| **Camera Cat Detection (`CameraFrameAnalyzer`)** | **ENABLED** (`!isRecalibrating`) | **ENABLED** (`!isRecalibrating`) |
| **On Cat Sighting: Volume Set to 100%** | **YES** (`setVolumeToMax()` + `1.0f` player gain) | **YES** (`setVolumeToMax()` + `1.0f` player gain) |
| **On Cat Sighting: Random `.mp3` Playback + 15s Holdover** | **YES** (continuous random track chaining + 15s holdover) | **YES** (continuous random track chaining + 15s holdover) |
| **On Cat Sighting: Camera Overlay & HUD Status** | **YES** (shows orange cat bounding box + `🔊 <track>` status) | **YES** (shows orange cat bounding box + `🔊 <track>` status) |
| **On Cat Sighting: Auto-Set `Point B` & Move Robot** | **NO** (robot never moves automatically toward cat) | **YES** (sets `Point B` to cat floor position & starts navigation if in-bounds & BLE connected) |
| **On User Screen Tap Inside Calibrated Quad** | **YES** (sets `Point B` to tapped floor coordinate & drives robot) | **NO** (prompts user to switch to Manual Mode to tap `Point B`) |

---

## 3. Repellent Playback State Transitions (`ControllerViewModel`)

1. **Idle / Silent (`isRepellentSoundPlaying == false`, `activeRepellentTrack == null`)**:
   - Initial state when no cat has been detected in the last 15 seconds.
2. **Cat Detected in Either `MANUAL` or `AUTO_CAT_DETECTION` Mode (`onCatDetectionProcessed(detectedCat != null)`)**:
   - Guard: Ignored if `isRecalibrating == true` or `systemState == SystemState.EMERGENCY_STOP`.
   - Enforce `100%` volume via `repellentSoundPlayer.setVolumeToMax()`.
   - Record `lastCatDetectedTimestampMs = clockMs()`.
   - Cancel any pending holdover countdown job and launch a new `15,000 ms` (`REPELLENT_HOLDOVER_MS`) countdown job.
   - If `!isRepellentSoundPlaying`:
     - Select a random `.mp3` track from `repellentSoundPlayer.availableTracks()` using injected `random: Random`.
     - Start playback via `repellentSoundPlayer.playTrack(selectedTrack, onTrackCompleted = ::onRepellentTrackCompleted)`.
     - Update `TelemetrySnapshot` (`isRepellentSoundPlaying = true`, `activeRepellentTrack = selectedTrack`).
3. **Track Finishes While Session Active (`onRepellentTrackCompleted`)**:
   - If `isRepellentSoundPlaying == true`, `!isRecalibrating`, and `systemState != SystemState.EMERGENCY_STOP` (regardless of whether `targetingMode` is `MANUAL` or `AUTO_CAT_DETECTION`):
     - Select the next random track from `repellentSoundPlayer.availableTracks()` and play it at `100%` volume.
4. **Mode Switch (`TargetingModeChanged(MANUAL <-> AUTO_CAT_DETECTION)`)**:
   - Switching `AUTO_CAT_DETECTION -> MANUAL` halts autonomous cat-chasing motor navigation and clears auto-assigned `Point B`, while **preserving** `isRepellentSoundPlaying`, `activeRepellentTrack`, and `repellentHoldoverJob`.
   - Switching `MANUAL -> AUTO_CAT_DETECTION` enables automatic cat-chasing while **preserving** any ongoing repellent audio playback.
5. **Cat Out of Sight (`onCatDetectionProcessed(null)`)**:
   - `detectedCat` is cleared to `null`, while `isRepellentSoundPlaying` remains `true` until `15,000 ms` elapses after `lastCatDetectedTimestampMs`.
   - When `15,000 ms` expires without a new cat sighting, `stopRepellentSound()` stops the player and resets `isRepellentSoundPlaying = false, activeRepellentTrack = null`.
6. **Immediate Emergency / Lifecycle Cutoff (`EmergencyStopClicked`, `ToggleRecalibrateClicked` [entering], `onActivityPaused`, `onCleared`)**:
   - Cancels `repellentHoldoverJob`, calls `repellentSoundPlayer.stop()`, and sets `isRepellentSoundPlaying = false, activeRepellentTrack = null`.
