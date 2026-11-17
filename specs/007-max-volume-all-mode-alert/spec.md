# Feature Specification: Maximum Volume Repellent Sound Playback Across Both Manual and Auto Modes

**Feature Branch**: `007-max-volume-all-mode-alert`

**Created**: 2026-11-16

**Status**: Draft

**Input**: User description: "on cat detection, the sound played is not in high volume. please update the code so on cat detection, other than randomly selecting one of the mp3 files to be played, it also sets the volume to 100%. also double check if the sound is played wheather if the robot movement is set to manual or auto (on cat detection). the app should move the robot toward cat when it is in auto mode and also play the alert mp3 files. if it is in manual mode, it still should play the alert on cat detection but movement is only by manual tap by the user inside the claibrated area."

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Automatic 100% Volume Boost Upon Cat Detection (Priority: P1)

When a cat is detected in the camera view, the app must ensure the repellent alert sound is played at maximum volume (`100%`), rather than relying on whatever low or muted media volume level the phone happened to be set to previously. Before or upon playing the randomly selected repellent `.mp3` track, the system sets both the device's media audio stream volume and the player's track volume to `100%` so the acoustic deterrent is always loud and effective.

**Why this priority**: If the phone's system media volume was previously turned down, setting only the internal player gain still results in quiet or inaudible sound that fails to deter the cat. Automatically setting the volume to `100%` guarantees maximum acoustic deterrence on every cat sighting.

**Independent Test**: Can be fully tested by manually turning the phone's media volume down to a low level (e.g., 10% or muted), triggering cat detection in the camera view, and verifying that the phone's media volume immediately jumps to `100%` while a randomly selected repellent `.mp3` plays at full loudness.

**Acceptance Scenarios**:

1. **Given** the device's media volume is set below `100%` (including low or muted), **When** a cat is detected in the camera view, **Then** the system automatically sets the volume to `100%` maximum and plays a randomly selected repellent `.mp3` track at full volume.
2. **Given** a cat remains in sight across multiple consecutive random track selections (or during the post-detection holdover window), **When** each subsequent random `.mp3` track starts playing, **Then** playback continues at `100%` volume.

---

### User Story 2 - Cat Detection Alert Sound Plays in Both Manual Mode and Auto Mode (Priority: P1)

Vision-based cat detection and repellent `.mp3` alert playback operate continuously whenever the camera is active, regardless of whether robot movement targeting is set to **Manual Mode** or **Auto Mode**. When a cat is detected while the app is in **Manual Mode**, the app still triggers the `100%`-volume random `.mp3` alert sound (and displays the cat detection indicator), while robot movement remains strictly controlled only by the user manually tapping inside the calibrated floor area.

**Why this priority**: The user wants the acoustic cat deterrent to protect the area at all times—even when the robot is in **Manual Mode** (which is the default mode on app launch and BLE connection)—while keeping autonomous robot chasing exclusive to **Auto Mode**.

**Independent Test**: Can be fully tested by leaving the app in **Manual Mode** (default), presenting a cat to the camera, and verifying that (a) the random repellent `.mp3` immediately plays at `100%` volume, (b) the robot does **not** automatically move toward the cat, and (c) tapping inside the calibrated floor area still drives the robot to the tapped location.

**Acceptance Scenarios**:

1. **Given** the robot movement mode is set to **Manual Mode**, **When** a cat is detected in the camera view, **Then** the app sets the volume to `100%` and plays a randomly selected repellent `.mp3` file, AND the robot does **not** automatically move toward the cat.
2. **Given** the robot movement mode is set to **Manual Mode** and repellent alert audio is playing due to a detected cat, **When** the user taps a destination inside the calibrated floor area, **Then** the robot moves to the user-tapped destination inside the calibrated area while the cat alert sound continues according to cat detection state.
3. **Given** a cat is detected and repellent audio is playing, **When** the user toggles the robot movement switch between **Manual Mode** and **Auto Mode**, **Then** the repellent alert sound is not silenced by the mode switch and continues playing as long as the cat is detected (plus the 15-second holdover window).

---

### User Story 3 - Coordinated Auto-Mode Robot Pursuit and Alert Sound Playback (Priority: P2)

When the robot movement mode is set to **Auto Mode** and a cat is detected inside the calibrated floor area, the app simultaneously (1) sets the volume to `100%` and plays a randomly selected repellent `.mp3` file, and (2) automatically sets the destination (**Point B**) to the cat's floor position and moves the robot toward the cat.

**Why this priority**: Confirms that enabling full-time alert sound across both modes preserves the complete dual-action deterrent (autonomous robot pursuit + loud `100%` audio alert) when **Auto Mode** is active.

**Independent Test**: Can be tested by switching to **Auto Mode** with a connected and calibrated robot, placing a cat inside the calibrated floor area, and verifying that the robot automatically drives toward the cat while a random `.mp3` alert plays at `100%` volume.

**Acceptance Scenarios**:

1. **Given** the robot movement mode is set to **Auto Mode** and the robot is connected and calibrated, **When** a cat is detected inside the calibrated floor area, **Then** the app sets volume to `100%`, plays a randomly selected repellent `.mp3` track, and automatically moves the robot toward the cat's position.
2. **Given** the robot movement mode is set to **Auto Mode** and the robot is disconnected or outside the calibrated floor area, **When** a cat is detected in the camera view, **Then** the app still sets volume to `100%` and plays the randomly selected repellent `.mp3` alert even though the robot cannot move.

---

### Edge Cases

- **Device volume manually lowered before detection**: Even if the device media stream was previously muted or turned down, triggering cat detection forces the media volume back to `100%` so the alert is never silent.
- **Switching between Manual Mode and Auto Mode during active alert**: Toggling the movement mode switch between **Manual** and **Auto** affects only whether **Point B** is automatically assigned to the cat (`Auto`) or set exclusively by user taps inside the calibrated quad (`Manual`); it does not interrupt ongoing cat detection or active repellent sound playback.
- **Emergency Stop vs. Mode Switch**: Pressing **Emergency Stop** or closing/backgrounding the app still halts robot motion and silences active repellent audio immediately, whereas switching between **Manual** and **Auto** movement modes keeps cat detection and alert audio active.
- **Fixed-volume or DND restricted devices**: If the host device restricts programmatic system volume changes (e.g., strict fixed-volume policy), the app attempts the `100%` system media stream volume boost, sets player gain to `100%`, and continues playing without crashing.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: Upon detecting a cat in the camera view (and before starting each randomly selected repellent `.mp3` track), the system MUST set both the device media audio stream volume and the audio player volume to `100%` (maximum volume).
- **FR-002**: The vision pipeline MUST run cat detection continuously whenever camera monitoring is active, regardless of whether the robot movement mode is set to **Manual Mode** or **Auto Mode**.
- **FR-003**: When a cat is detected while the app is in **Manual Mode**, the system MUST play a randomly selected repellent `.mp3` file at `100%` volume (with the standard continuous playback and 15-second post-detection holdover behavior).
- **FR-004**: When the app is in **Manual Mode**, the system MUST NOT automatically set **Point B** or move the robot toward a detected cat; robot movement in **Manual Mode** MUST occur only when the user manually taps a destination inside the calibrated floor area.
- **FR-005**: When a cat is detected while the app is in **Auto Mode**, the system MUST both (a) play a randomly selected repellent `.mp3` file at `100%` volume and (b) automatically set **Point B** to the cat's calibrated floor coordinates and move the robot toward the cat (when the robot is connected and within calibrated bounds).
- **FR-006**: Switching the robot movement mode between **Manual Mode** and **Auto Mode** MUST NOT stop or cancel active cat-detection repellent sound playback or its 15-second post-detection holdover timer.
- **FR-007**: Pressing **Emergency Stop** or backgrounding/closing the app MUST still immediately stop active repellent sound playback and cancel any pending holdover countdown.
- **FR-008**: The live camera overlay and HUD MUST display cat detection visual feedback and active repellent sound status in both **Manual Mode** and **Auto Mode** whenever a cat is detected or repellent sound is playing.

### Key Entities

- **Robot Movement Targeting Mode**: Controls how the robot's navigation destination (**Point B**) is assigned (`MANUAL` = only via user tap inside the calibrated floor area; `AUTO_CAT_DETECTION` = automatically set to the detected cat's floor position). Does not disable cat detection or repellent alert audio.
- **Repellent Sound Controller**: Manages random `.mp3` track selection from the bundled sound pool, enforces `100%` device media stream and player volume upon playback, and maintains continuous playback plus the 15-second holdover timer across both **Manual** and **Auto** movement modes.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: In 100% of cat detection events (even when device media volume was previously set to 0% or 20%), the device media volume and player output volume are automatically raised to `100%` within `250 ms` of cat detection.
- **SC-002**: In **Manual Mode**, 100% of cat detections trigger random `.mp3` alert playback at `100%` volume while 0% of cat detections cause uncommanded robot movement; 100% of valid user taps inside the calibrated floor area move the robot to the tapped point.
- **SC-003**: In **Auto Mode**, 100% of in-bounds cat detections simultaneously trigger random `.mp3` alert playback at `100%` volume and initiate autonomous robot movement toward the detected cat within `500 ms`.
- **SC-004**: Toggling between **Manual Mode** and **Auto Mode** while a cat alert is playing maintains uninterrupted audio playback 100% of the time until 15 seconds after the last cat detection (or until **Emergency Stop** is pressed).

## Assumptions

- This specification updates the mode-scoping assumption from Feature `005` (`005-cat-repellent-sound-playback`): repellent sound playback and overhead cat detection are now active in **both Manual Mode and Auto Mode**, whereas only autonomous robot movement toward the cat is gated by **Auto Mode**.
- Setting volume to `100%` applies to the device's system media playback stream as well as the internal audio player's output level, ensuring maximum audible output without requiring special privileged permissions.
- All existing behaviors from Feature `005` (random selection from bundled `.mp3` files, continuous track chaining while cat is in sight, and 15-second holdover after last sighting) remain unchanged.
