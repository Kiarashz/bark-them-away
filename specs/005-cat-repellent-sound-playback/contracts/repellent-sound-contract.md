# Audio & UI Contract: Cat-Triggered Random Repellent Sound Playback with 15-Second Holdover

**Feature**: `005-cat-repellent-sound-playback`  
**Date**: 2026-11-14

## 1. Bundled Asset Directory Contract (`app/src/main/assets/repellent_sounds/`)

- All repellent `.mp3` files are stored in `app/src/main/assets/repellent_sounds/`.
- Initial bundled files copied from `~/Downloads`:
  - `app/src/main/assets/repellent_sounds/vacuum-cleaner-1.mp3`
  - `app/src/main/assets/repellent_sounds/vacuum-cleaner-2.mp3`
- Any additional `.mp3` file (case-insensitive `.mp3` extension) placed in `app/src/main/assets/repellent_sounds/` is automatically discovered via `AssetManager.list("repellent_sounds")` at runtime and included in the random selection pool (`FR-001`, `FR-002`).

---

## 2. `RepellentSoundPlayer` Contract (`audio/RepellentSoundPlayer.kt`)

```kotlin
interface RepellentSoundPlayer {
    fun availableTracks(): List<String>
    fun playTrack(trackName: String, onTrackCompleted: () -> Unit = {}): Boolean
    fun stop()
    fun release()
}
```

- `AndroidRepellentSoundPlayer(context: Context)`:
  - Discovers all `.mp3` files in `assets/repellent_sounds/`.
  - Boosts `AudioManager.STREAM_MUSIC` volume to maximum and configures `MediaPlayer` with `1.0f` left/right volume.
  - Invokes `onTrackCompleted` on the main/caller thread when a track finishes so the next random track starts without gap.

---

## 3. `ControllerViewModel` Holdover & Cutoff Contract (`ui/ControllerViewModel.kt`)

- Constant: `REPELLENT_HOLDOVER_MS = 15_000L` (`15 seconds`).
- When `targetingMode == PointBTargetingMode.AUTO_CAT_DETECTION` and `!isRecalibrating`:
  - `onCatDetectionProcessed(detectedCat != null)` starts random repellent sound playback immediately (if not already playing) and (re)starts a `15,000 ms` holdover countdown timer—**even if BLE is disconnected or the robot marker is not visible** (`FR-003`, `FR-004`).
  - `onCatDetectionProcessed(null)` leaves repellent sound playing until `15,000 ms` after the last non-null `detectedCat` (`FR-006`, `FR-007`).
  - Switching to `PointBTargetingMode.MANUAL`, pressing `"EMERGENCY STOP"`, entering `"Recalibrate Floor"`, or pausing the Activity immediately stops playback and cancels the timer (`FR-009`).

---

## 4. `TelemetryHudPanel` Audio Status Contract (`ui/TelemetryHudPanel.kt`)

- In the **Point B Targeting Mode** bar:
  - When `telemetry.isRepellentSoundPlaying == true`:
    - Displays active sound status badge/subtext including `telemetry.activeRepellentTrack` (e.g., `"🔊 Playing: vacuum-cleaner-1.mp3 (15s holdover active)"` when cat is out of sight, or `"🔊 Playing: vacuum-cleaner-1.mp3"` while cat is in sight).
