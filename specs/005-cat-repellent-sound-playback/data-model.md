# Phase 1 Data Model: Cat-Triggered Random Repellent Sound Playback with 15-Second Holdover

**Feature**: `005-cat-repellent-sound-playback`  
**Date**: 2026-11-14  
**Spec**: [spec.md](spec.md)

## 1. Domain & Telemetry Extensions

### `TelemetrySnapshot` Extensions (`domain/model/TelemetrySnapshot.kt`)
Extends the UI telemetry snapshot with repellent sound playback state so the HUD can display live acoustic deterrent status (`FR-010`):

| New Field | Type | Default | Description |
|-----------|------|---------|-------------|
| `isRepellentSoundPlaying` | `Boolean` | `false` | `true` whenever a repellent `.mp3` track is actively playing (both while a cat is in sight and during the 15-second post-detection holdover window). |
| `activeRepellentTrack` | `String?` | `null` | Filename of the currently playing `.mp3` track (e.g., `"vacuum-cleaner-1.mp3"`), or `null` when silent. |

---

## 2. Audio Subsystem Contracts & State Transitions

### `RepellentSoundPlayer` (`audio/RepellentSoundPlayer.kt`)
Hardware-decoupled interface for discovering and playing bundled repellent `.mp3` tracks:

| Method | Signature | Behavior |
|--------|-----------|----------|
| `availableTracks` | `fun availableTracks(): List<String>` | Returns all `.mp3` filenames discovered in `assets/repellent_sounds/` (sorted deterministically, e.g., `["vacuum-cleaner-1.mp3", "vacuum-cleaner-2.mp3"]`). |
| `playTrack` | `fun playTrack(trackName: String, onTrackCompleted: () -> Unit): Boolean` | Starts playing `trackName` loudly (`1.0f` volume); invokes `onTrackCompleted` when the track reaches its natural end so the caller can immediately chain another random track. |
| `stop` | `fun stop()` | Immediately stops and resets any active audio playback. |
| `release` | `fun release()` | Releases underlying native media player resources on Activity/ViewModel cleanup. |

---

### Repellent Playback State Transitions in `ControllerViewModel`

1. **Idle / Silent (`isRepellentSoundPlaying == false`, `activeRepellentTrack == null`)**:
   - Default state on launch and in `PointBTargetingMode.MANUAL`.
2. **Cat Detected in `AUTO_CAT_DETECTION` Mode (`onCatDetectionProcessed(detectedCat != null)`)**:
   - Record `lastCatDetectedTimestampMs = clockMs()`.
   - Cancel any previous holdover countdown job and schedule a new `15,000 ms` (`REPELLENT_HOLDOVER_MS`) countdown job.
   - If `!isRepellentSoundPlaying`:
     - Pick a random track from `repellentSoundPlayer.availableTracks()` using the injected `random: Random`.
     - Start playback via `repellentSoundPlayer.playTrack(track, onTrackCompleted = ::handleRepellentTrackCompleted)`.
     - Update `TelemetrySnapshot` with `isRepellentSoundPlaying = true, activeRepellentTrack = track`.
3. **Track Finishes While Session Active (`handleRepellentTrackCompleted`)**:
   - If `isRepellentSoundPlaying` is still `true` and `targetingMode == AUTO_CAT_DETECTION`:
     - Pick a random track from `repellentSoundPlayer.availableTracks()` and start it immediately (`playTrack`), updating `activeRepellentTrack`.
4. **Cat Out of Sight (`onCatDetectionProcessed(null)`)**:
   - `isRepellentSoundPlaying` remains `true` while the `15,000 ms` holdover job is running.
   - If a cat is detected again before `15,000 ms` elapses, step 2 resets the `15,000 ms` countdown without interrupting the currently playing track.
   - When `15,000 ms` elapses since `lastCatDetectedTimestampMs` with no new cat detection, `stopRepellentSound()` is invoked: `repellentSoundPlayer.stop()`, `isRepellentSoundPlaying = false`, `activeRepellentTrack = null`.
5. **Immediate Cutoff (`TargetingModeChanged(MANUAL)`, `EmergencyStopClicked`, `ToggleRecalibrateClicked`, `onActivityPaused`, `onCleared`)**:
   - Immediately cancels the holdover countdown job, calls `repellentSoundPlayer.stop()`, and sets `isRepellentSoundPlaying = false, activeRepellentTrack = null`.
