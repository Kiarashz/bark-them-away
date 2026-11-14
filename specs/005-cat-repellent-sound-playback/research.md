# Phase 0 Research: Cat-Triggered Random Repellent Sound Playback with 15-Second Holdover

**Feature**: `005-cat-repellent-sound-playback`  
**Date**: 2026-11-14  
**Spec**: [spec.md](spec.md)

## Research Decisions

### 1. Packaging & Dynamic Discovery of `.mp3` Files (`assets/repellent_sounds/` vs. `res/raw/`)
- **Decision**: Package `vacuum-cleaner-1.mp3` and `vacuum-cleaner-2.mp3` inside `app/src/main/assets/repellent_sounds/` and enumerate all `.mp3` files dynamically at runtime via `context.assets.list("repellent_sounds")`.
- **Rationale**:
  - Android's `res/raw/` directory rejects filenames containing hyphens (`vacuum-cleaner-1.mp3` causes an AAPT2 resource compilation failure unless renamed) and requires reflection or hardcoded `R.raw.*` IDs to enumerate.
  - By contrast, `app/src/main/assets/repellent_sounds/` accepts the exact filenames `vacuum-cleaner-1.mp3` and `vacuum-cleaner-2.mp3` as-is, packages them directly into the APK, and allows `AssetManager.list("repellent_sounds")` to automatically discover any additional `.mp3` files the user drops into that folder in the future (`FR-001`, `FR-002`).
  - `AssetManager.openFd("repellent_sounds/$fileName")` provides a direct `AssetFileDescriptor` (`fileDescriptor`, `startOffset`, `length`) to `MediaPlayer.setDataSource(...)` with zero temp-file copying.
- **Alternatives Considered**:
  - *Storing files in `app/src/main/res/raw/`*: Rejected because `vacuum-cleaner-1.mp3` contains hyphens (invalid Android resource identifier) and adding new `.mp3` files later would require either renaming files or updating code/reflection logic.

### 2. Continuous Random Playback & Track-Completion Chaining
- **Decision**: Introduce a hardware-decoupled `RepellentSoundPlayer` interface (`audio/RepellentSoundPlayer.kt`) implemented by `AndroidRepellentSoundPlayer` (`audio/AndroidRepellentSoundPlayer.kt`). When playback is triggered or when an active track finishes (`MediaPlayer.OnCompletionListener`), `ControllerViewModel` selects a random track from `repellentSoundPlayer.availableTracks()` and starts it immediately as long as the repellent session is still active.
- **Rationale**:
  - Guarantees gapless continuous random playback regardless of whether individual `.mp3` files are 3 seconds long or 60 seconds long (`FR-005`).
  - Decoupling `RepellentSoundPlayer` behind an interface allows deterministic JVM unit tests in `ControllerViewModelRepellentSoundTest` to simulate track completion and verify random track rotation and 15-second holdover cutoff without Android framework dependencies (`Constitution Principle V`).
- **Alternatives Considered**:
  - *Using `MediaPlayer.isLooping = true` on a single track*: Rejected because `isLooping = true` repeats the same file forever instead of picking randomly from the `.mp3` pool when a track finishes.

### 3. 15-Second Post-Detection Holdover Timer & Re-Detection Reset
- **Decision**:
  - Maintain `lastCatDetectedTimestampMs: Long?` and an active holdover coroutine `Job` inside `ControllerViewModel`.
  - Whenever `onCatDetectionProcessed(detectedCat)` receives a non-null `DetectedCat` while in `PointBTargetingMode.AUTO_CAT_DETECTION` (and `!isRecalibrating`):
    1. Update `lastCatDetectedTimestampMs = clockMs()`.
    2. If `!isRepellentSoundPlaying`, pick a random track from `repellentSoundPlayer.availableTracks()` and call `repellentSoundPlayer.playTrack(...)`.
    3. Restart the holdover coroutine timer for `REPELLENT_HOLDOVER_MS = 15_000L` (`15 seconds`).
  - When `detectedCat == null` (cat out of sight), the holdover coroutine continues counting down from the last `lastCatDetectedTimestampMs`; if no new cat detection arrives before `15_000L` ms elapse, `repellentSoundPlayer.stop()` is called and `isRepellentSoundPlaying` resets to `false`.
  - Importantly, triggering repellent sound happens in `onCatDetectionProcessed` **before** checking BLE connection or robot pose preconditions so that the phone plays loud repellent sounds upon cat detection even when the Robot J is disconnected or not implemented (`FR-004`).
- **Rationale**:
  - Directly satisfies `FR-003`–`FR-008` and `SC-001`–`SC-003` with deterministic virtual-time testability via `kotlinx-coroutines-test`.
- **Alternatives Considered**:
  - *Stopping sound immediately when `detectedCat == null`*: Rejected because the user explicitly requested continuous playback while the cat is in sight plus an additional 15 seconds after the last cat detection.

### 4. Loud Playback & Immediate Cutoff on Mode Switch / E-Stop / Lifecycle Pause
- **Decision**:
  - Configure `MediaPlayer` with `AudioAttributes.USAGE_MEDIA` and `CONTENT_TYPE_MUSIC` / `SONIFICATION`, set `mediaPlayer.setVolume(1.0f, 1.0f)`, and raise `AudioManager.STREAM_MUSIC` volume to maximum (`getStreamMaxVolume(AudioManager.STREAM_MUSIC)`) when starting repellent playback.
  - Immediately cancel the holdover job and invoke `repellentSoundPlayer.stop()` whenever:
    - The operator switches from `AUTO_CAT_DETECTION` to `MANUAL` (`TargetingModeChanged(MANUAL)`),
    - The operator presses `EmergencyStopClicked`,
    - The operator enters floor calibration (`ToggleRecalibrateClicked`), or
    - `onActivityPaused()` / `onCleared()` is called.
- **Rationale**: Ensures loud cat-repelling volume during active detection while guaranteeing instant silence ($\le 100\text{ ms}$) when the user switches to Manual Mode, hits E-Stop, or backgrounds the app (`FR-009`, `SC-004`).
