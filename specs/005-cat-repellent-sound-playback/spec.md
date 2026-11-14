# Feature Specification: Cat-Triggered Random Repellent Sound Playback with 15-Second Holdover

**Feature Branch**: `005-cat-repellent-sound-playback`

**Created**: 2026-11-14

**Status**: Draft

**Input**: User description: "for the 5th iteration of the code, I want the app to play randomly one of the mp3 files we add to its resources uppon cat detection. so other than moving the robot j, which is not implemented, I want the repelling sounds to be played loudly too. currently there are two mp3 files in ~/Downloads folder named vacuum-cleaner-1.mp3 and vacuum-cleaner-2.mp3 that I want you to add into approperiate folder in the android project folder. they should be packaged into the final app. I may add few more mp3 files latter to the resources folder. so app will pick and play randomly until the cat is out of sight and 15 seconds passed after last time cat has been been detected. so the sounds should play continuesly as long as cat is in sight and once out of sight or undetected, still play for additional 15 seconds."

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Immediate Loud Random Repellent Sound Playback Upon Cat Detection (Priority: P1)

When the app is monitoring in **Auto (Cat-Detection) Mode** and a cat is detected in the camera view, the app immediately selects one of the bundled repellent sound files at random (initially `vacuum-cleaner-1.mp3` or `vacuum-cleaner-2.mp3`) and plays it loudly to scare the cat away. This acoustic deterrent works both alongside robot movement and independently—even when the robot is not connected or not moving—so the phone itself acts as an immediate cat-repelling alarm.

**Why this priority**: Playing loud repellent audio (such as vacuum cleaner sounds) immediately upon cat sighting delivers the core deterrent behavior even if the physical robot is disconnected, stationary, or still in transit toward the cat.

**Independent Test**: Can be fully tested by launching the app, switching to **Auto (Cat-Detection) Mode** (with or without BLE connected), placing a cat in view of the camera, and verifying that one of the bundled vacuum cleaner sound tracks immediately begins playing loudly.

**Acceptance Scenarios**:

1. **Given** the app is in **Auto (Cat-Detection) Mode** and repellent sound is currently silent, **When** a cat is detected in the camera view, **Then** the app immediately picks one of the bundled repellent sound files at random and plays it loudly.
2. **Given** the app is in **Auto (Cat-Detection) Mode** and the physical robot is disconnected or stationary, **When** a cat is detected in the camera view, **Then** the repellent sound still plays loudly without requiring an active robot connection.
3. **Given** a cat remains continuously in sight longer than the duration of a single sound file, **When** the currently playing sound track finishes, **Then** the app immediately selects and plays another random sound track from the bundled collection so playback remains continuous without gaps.

---

### User Story 2 - Continuous Playback With 15-Second Post-Detection Holdover After Cat Leaves Sight (Priority: P2)

When a detected cat moves out of the camera view (or becomes undetected), the repellent sound does not cut off abruptly. Instead, the app continues playing the repellent sounds for an additional **15 seconds** after the last time the cat was detected. If the cat reappears within those 15 seconds, continuous playback stays active and the 15-second holdover timer resets upon the next disappearance.

**Why this priority**: Sustaining the repellent sound for 15 seconds after the cat leaves the camera frame ensures the cat is thoroughly deterred from lingering just outside the camera boundary and prevents rapid on/off audio flickering when a cat briefly leaves or is momentarily occluded.

**Independent Test**: Can be tested by triggering cat detection in **Auto Mode** so audio playback starts, removing the cat from the camera view, and verifying with a stopwatch that the repellent sound continues playing for 15 seconds after the last cat detection before stopping automatically.

**Acceptance Scenarios**:

1. **Given** repellent audio is playing because a cat was detected in **Auto Mode**, **When** the cat leaves the camera view (no longer detected), **Then** the repellent sound continues playing for an additional 15 seconds from the last detection timestamp and then stops automatically.
2. **Given** the cat has left the camera view and the 15-second post-detection holdover countdown is in progress, **When** a cat is detected again before the 15 seconds expire, **Then** the 15-second holdover countdown is canceled/reset and continuous playback continues uninterrupted while the cat is in sight.
3. **Given** the 15-second holdover countdown is active and the current audio track reaches its end before the 15 seconds expire, **When** the track finishes, **Then** the app randomly selects and starts another bundled sound track until the 15-second holdover period elapses, at which point playback stops immediately.

---

### User Story 3 - Extensible Bundled Sound Collection & Immediate Manual Override (Priority: P3)

The bundled sound collection initially includes `vacuum-cleaner-1.mp3` and `vacuum-cleaner-2.mp3` packaged directly inside the application, and automatically includes any additional audio files added to that bundled sound folder in future updates without requiring code changes to the random selection logic. Additionally, if the operator switches back to **Manual Mode** or presses **Emergency Stop**, active sound playback stops immediately.

**Why this priority**: Allowing new audio files to be dropped into the bundled sound folder makes it easy to expand the variety of repellent noises over time, while immediate silencing on mode switch or Emergency Stop gives the operator instant control over loud audio.

**Independent Test**: Can be tested by verifying that both `vacuum-cleaner-1.mp3` and `vacuum-cleaner-2.mp3` are packaged in the app and selectable at random, and that toggling the mode switch from **Auto Mode** to **Manual Mode** (or pressing **Emergency Stop**) during active sound playback or during the 15-second holdover window immediately silences the audio.

**Acceptance Scenarios**:

1. **Given** `vacuum-cleaner-1.mp3` and `vacuum-cleaner-2.mp3` (plus any future audio tracks placed in the bundled sound folder) are packaged with the app, **When** repellent playback is triggered across multiple detections or track transitions, **Then** tracks are chosen randomly from the full set of available bundled sound files.
2. **Given** repellent audio is actively playing (either while a cat is in sight or during the 15-second post-detection holdover), **When** the operator switches the targeting mode to **Manual Mode** or activates **Emergency Stop**, **Then** audio playback and the 15-second holdover timer stop immediately.

---

### Edge Cases

- **Cat detected while robot is not connected or outside floor quad**: Repellent sound playback is triggered whenever a cat is detected in **Auto (Cat-Detection) Mode**, even if BLE is disconnected or the robot cannot drive, ensuring the acoustic deterrent always operates.
- **Audio track shorter than the 15-second holdover window**: If a track ends while the 15-second holdover timer still has remaining time, the next randomly selected track begins playing immediately and is stopped as soon as the 15-second timer expires.
- **Audio track longer than the 15-second holdover window**: When the 15-second holdover timer expires after the last cat sighting, playback is stopped immediately even if the current audio file has not reached its natural end.
- **App backgrounded or closed while sound is playing**: Pausing or closing the app immediately stops repellent audio playback and releases audio output resources so sound does not continue uncontrollably in the background.
- **Only one sound file or empty sound folder**: If only one sound file is present, it loops continuously while active; if no sound files are available or a file fails to load, the app logs a warning and continues vision/navigation without crashing.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: System MUST package `vacuum-cleaner-1.mp3` and `vacuum-cleaner-2.mp3` (copied from the user's `~/Downloads` folder) into the application's bundled repellent sound resource directory so they are included in the final packaged app for offline playback.
- **FR-002**: System MUST dynamically discover all audio files present in the bundled repellent sound directory so that additional `.mp3` files added to that folder in the future are automatically included in the random playback pool.
- **FR-003**: While in **Auto (Cat-Detection) Mode**, whenever a cat is detected in the camera view, the system MUST immediately start playing a randomly selected repellent sound track from the bundled pool if repellent audio is not already playing.
- **FR-004**: System MUST play repellent sounds at loud/full player volume and operate independently of robot BLE connection or motion state so that sounds play upon cat detection even when the robot is disconnected or stationary.
- **FR-005**: As long as a cat remains detected in sight (or while the 15-second post-detection holdover period is still active), whenever the currently playing sound track finishes, the system MUST immediately select and play another track at random from the bundled pool so playback is continuous.
- **FR-006**: Every time a cat is detected in **Auto (Cat-Detection) Mode**, the system MUST record the latest cat detection timestamp and keep the repellent sound active until 15 seconds (`15,000 ms`) have elapsed since that last detection timestamp.
- **FR-007**: When the cat is no longer detected in the camera view, the system MUST continue playing the repellent sounds for an additional 15 seconds after the last detection timestamp, and MUST immediately stop audio playback once those 15 seconds elapse without a new cat sighting.
- **FR-008**: If a cat is re-detected while the 15-second post-detection holdover countdown is running, the system MUST cancel the pending stop, refresh the last-detected timestamp, and continue uninterrupted playback.
- **FR-009**: When the user switches from **Auto (Cat-Detection) Mode** to **Manual Mode**, triggers **Emergency Stop**, or backgrounds/closes the app, the system MUST immediately stop any active repellent sound playback and cancel any active 15-second holdover countdown.
- **FR-010**: System MUST indicate on the user interface when repellent sound playback is active (including during the 15-second post-detection holdover countdown) so the operator can see why sound is playing.

### Key Entities

- **Repellent Sound Pool**: The collection of bundled `.mp3` audio tracks packaged with the application (initially `vacuum-cleaner-1.mp3` and `vacuum-cleaner-2.mp3`, extensible by adding more `.mp3` files to the bundled folder).
- **Repellent Playback Session**: The active audio deterrent state (`SILENT`, `PLAYING_CAT_IN_SIGHT`, `PLAYING_HOLDOVER_COUNTDOWN`), tracking the currently playing track name, last cat detection timestamp, and remaining holdover time out of 15 seconds.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: In **Auto (Cat-Detection) Mode**, repellent audio playback begins within `250 ms` of a cat being detected in the camera view, regardless of whether the robot is connected via BLE.
- **SC-002**: 100% ofbundled `.mp3` files in the repellent sound folder (`vacuum-cleaner-1.mp3`, `vacuum-cleaner-2.mp3`, and any subsequently added `.mp3` files) are packaged into the app and eligible for random selection without internet connectivity.
- **SC-003**: When a detected cat leaves the camera view, repellent audio continues playing continuously for `15.0 seconds` ($\pm 0.5\text{ seconds}$) after the final cat sighting before stopping automatically.
- **SC-004**: Switching from **Auto Mode** to **Manual Mode** or pressing **Emergency Stop** silences active repellent audio within `100 ms`.

## Assumptions

- Repellent sound playback is active only when the operator has switched the app into **Auto (Cat-Detection) Mode**; in **Manual Mode** (the default on launch and `"Connect BLE"`), no automatic cat repellent sounds are triggered.
- "Loud" playback means the application sets its media player track volume to maximum (`1.0` / `100%`) and requests boosts/focus on the device's media audio stream so the deterrent sound is clearly audible across the room.
- Any cat detected in the camera view with confidence meeting the cat detector threshold while in **Auto Mode** triggers the repellent sound (even if the cat is near the edge of the camera frame or the robot is not yet connected).
