# Feature Specification: Automatic Cat Detection & Mode-Switched Point B Targeting

**Feature Branch**: `004-cat-detection-auto-target`

**Created**: 2026-11-07

**Status**: Draft

**Input**: User description: "for the 3rd iteration, the point b should be auto set by the app itself if there is acat detected on the camera. point be should be set to where the cat is. still users should be able to tap and play with the bot moving around. users should be able to switch between the manual point b or auto point b selection. by default when users top on 'Connect BLE' app should be on manual mode. a switch can change the mode to auto/cat-detection mode."

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Mode Switch Between Manual Tap Mode (Default) and Auto Cat-Detection Mode (Priority: P1)

An operator wants to freely play with the robot by tapping destinations on the floor, and also be able to flip a switch so the robot automatically targets a cat when one enters the camera view. When the user taps **"Connect BLE"**, the app always starts in **Manual Mode** by default so the user can immediately tap on the floor to move the robot around. A dedicated mode switch on the control panel lets the user switch between **Manual Point B Selection** and **Auto (Cat-Detection) Point B Selection** at any time.

**Why this priority**: Preserving Manual Mode as the default on BLE connection guarantees existing tap-to-drive playability while giving the operator explicit, predictable control over when autonomous cat-chasing ("Bark Them Away") is armed.

**Independent Test**: Can be fully tested by launching the app, tapping `"Connect BLE"`, verifying the mode switch defaults to **Manual Mode**, tapping the floor to drive the robot manually, and toggling the switch to **Auto (Cat) Mode** and back.

**Acceptance Scenarios**:

1. **Given** the operator taps `"Connect BLE"` to start a session, **When** the wireless connection succeeds, **Then** the targeting mode defaults to **Manual Mode** and the mode switch visibly indicates **Manual Mode**.
2. **Given** the session is in **Manual Mode**, **When** the operator taps any valid location inside the calibrated floor area, **Then** **Point B** is set to the tapped location and the robot immediately drives there (identical to Iteration 2 behavior).
3. **Given** the operator is on the main control screen, **When** the operator toggles the targeting mode switch, **Then** the system switches cleanly between **Manual Mode** and **Auto (Cat-Detection) Mode** and updates the status indicator accordingly.
4. **Given** the operator disconnects and reconnects via `"Connect BLE"`, **When** the new connection is established, **Then** the targeting mode resets to **Manual Mode** by default.

---

### User Story 2 - Automatic Point B Assignment & Navigation Upon Cat Detection (Priority: P2)

When the operator switches the app into **Auto (Cat-Detection) Mode**, the overhead vision system monitors the camera feed for any cat present in the scene. Whenever a cat is detected inside the calibrated floor area (and the robot is connected and detected inside the calibrated floor area), the app automatically sets **Point B** to the cat's floor position, implies **Point A** from the robot's current standing position, and drives the robot toward the cat.

**Why this priority**: This delivers the core "Bark Them Away" autonomous behavior—allowing the system to detect a cat in the monitored floor zone and automatically dispatch the robot to that spot without human intervention.

**Independent Test**: Can be tested by connecting BLE, toggling the switch to **Auto (Cat-Detection) Mode**, placing a cat (or a clear test image/video of a cat) inside the calibrated floor quad in view of the camera, and verifying that **Point B** is automatically placed at the cat's floor coordinates and the robot begins driving toward it.

**Acceptance Scenarios**:

1. **Given** the session is connected and the mode switch is set to **Auto (Cat-Detection) Mode** with the robot standing inside the calibrated floor area, **When** a cat is detected inside the calibrated floor area, **Then** the app automatically sets **Point B** to the cat's floor coordinates, sets implied **Point A** to the robot's standing position, and starts autonomous navigation toward **Point B**.
2. **Given** the robot is navigating toward a detected cat in **Auto (Cat-Detection) Mode**, **When** the cat moves to a new location inside the calibrated floor area (by more than the $15\text{ cm}$ retargeting threshold), **Then** **Point B** automatically updates to the cat's new floor location and the robot redirects toward the updated **Point B**.
3. **Given** the mode switch is set to **Auto (Cat-Detection) Mode** and no cat is currently detected in the camera view, **When** the system processes camera frames, **Then** no new **Point B** is auto-assigned and the status message indicates that Auto Mode is scanning for a cat.
4. **Given** the mode switch is set to **Auto (Cat-Detection) Mode** and a cat is detected outside the calibrated floor boundary, **When** the cat's position is evaluated, **Then** the system does not set **Point B** outside the calibrated boundary and displays a diagnostic message indicating the detected cat is outside the calibrated floor area.

---

### User Story 3 - Cat Detection Visual Overlay & Safe Mode Transitions (Priority: P3)

When a cat is detected in **Auto (Cat-Detection) Mode**, the live camera overlay highlights the detected cat with a bounding box and label so the operator can see what triggered **Point B**. Additionally, switching from **Auto Mode** back to **Manual Mode** (or pressing `"Recalibrate Floor"` / `"EMERGENCY STOP"`) immediately stops automatic cat retargeting and restores full manual control.

**Why this priority**: Visual feedback on the camera overlay allows the operator to verify real-time cat detection accuracy and understand why **Point B** was placed at a specific location.

**Independent Test**: Can be tested in **Auto Mode** by presenting a cat to the camera, verifying the cat bounding box and confidence label appear on the overlay alongside **Point B**, and toggling the switch back to **Manual Mode** to verify manual screen taps immediately work again.

**Acceptance Scenarios**:

1. **Given** the app is in **Auto (Cat-Detection) Mode** and a cat is detected in the camera frame, **When** viewing the live camera overlay, **Then** a distinct bounding box and `"CAT"` label are rendered around the detected cat alongside the **Point B** target reticle at the cat's ground position.
2. **Given** the robot is actively driving toward an auto-detected cat in **Auto Mode**, **When** the operator toggles the switch back to **Manual Mode**, **Then** automatic cat retargeting stops immediately, the robot halts (or awaits the next manual tap), and the operator can tap anywhere inside the floor quad to set **Point B** manually.
3. **Given** the app is in **Auto Mode**, **When** the operator taps on the camera screen directly, **Then** a prompt informs the operator that Auto Cat-Detection Mode is active (or instructs them to toggle the switch to Manual Mode to tap **Point B** manually).

---

### Edge Cases

- **Multiple cats visible simultaneously**: If more than one cat is detected inside the calibrated floor area at the same time, the system selects the highest-confidence cat detection inside the calibrated floor boundary as **Point B**.
- **Cat detected while robot marker is missing or out of bounds**: If a cat is detected inside the calibrated floor area in **Auto Mode**, but the robot's overhead marker is not currently visible or the robot is outside the calibrated floor area, the system does not start motor motion and displays a diagnostic message explaining why autonomous dispatch is waiting (e.g., robot not found or out of bounds).
- **Minor cat bounding-box jitter**: To prevent constant path resets from slight frame-to-frame bounding-box fluctuations while a cat is sitting still, **Point B** is only updated in **Auto Mode** when the cat's projected floor position shifts by at least $0.15\text{ m}$ ($15\text{ cm}$) from the active **Point B** (or when **Point B** is not yet set).
- **Cat leaves the camera view mid-navigation**: If the cat walks out of the camera view after **Point B** was already set inside the calibrated floor area, the robot completes navigation to that last valid **Point B** inside the floor boundary and stops upon arrival (`ARRIVED`), then resumes scanning for a cat.
- **Toggling `"Recalibrate Floor"` while in Auto Mode**: Entering floor calibration mode pauses active navigation, zeroes motors, and disables automatic cat targeting until calibration is confirmed.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: System MUST provide two selectable Point B targeting modes: **Manual Mode** (user taps the screen to set Point B) and **Auto Mode** (system automatically sets Point B to a detected cat's floor position).
- **FR-002**: System MUST default to **Manual Mode** whenever the app launches and whenever the user taps `"Connect BLE"` to establish a connection.
- **FR-003**: System MUST provide a visible mode switch in the control panel allowing the user to toggle between **Manual Mode** and **Auto (Cat-Detection) Mode** at any time.
- **FR-004**: While in **Manual Mode**, the system MUST preserve direct tap-to-drive behavior (any valid tap inside the calibrated floor area sets **Point B**, implies **Point A** from the robot's standing position, and drives the robot to **Point B**) and MUST NOT overwrite **Point B** from cat detections.
- **FR-005**: While in **Auto Mode**, the vision pipeline MUST detect cats in the overhead camera view and project the detected cat's ground position into calibrated floor coordinates $(X_{\text{cat}}, Y_{\text{cat}})$ using the active floor homography.
- **FR-006**: While in **Auto Mode**, when a cat is detected inside the calibrated floor boundary $[0..W, 0..H]$ (with confidence meeting the detection threshold) and the robot is connected and detected inside the calibrated floor boundary, the system MUST automatically set **Point B** to $(X_{\text{cat}}, Y_{\text{cat}})$, set implied **Point A** to the robot's current standing position, and immediately start or update autonomous navigation toward **Point B**.
- **FR-007**: While in **Auto Mode**, to prevent bounding-box jitter from continuously resetting the controller, the system MUST only retarget an already-active **Point B** when the detected cat's floor position moves by at least $0.15\text{ m}$ ($15\text{ cm}$) from the current **Point B** or when no active **Point B** is being pursued.
- **FR-008**: While in **Auto Mode**, if a cat is detected but autonomous navigation cannot start because BLE is disconnected, the robot is not found, the robot is outside the calibrated floor area, or the cat is outside the calibrated floor area, the system MUST keep motors halted and display a clear diagnostic message explaining why **Point B** could not be engaged.
- **FR-009**: When a cat is detected in **Auto Mode**, the live camera overlay MUST render a visual bounding box and label for the detected cat alongside the **Point B** reticle and trajectory line.
- **FR-010**: When the user switches from **Auto Mode** to **Manual Mode**, the system MUST immediately stop automatic cat retargeting, halt any active auto-navigation, clear the auto-assigned **Point B**, and allow immediate manual tap-to-drive on the screen.

### Key Entities

- **Point B Targeting Mode**: The active targeting policy (`MANUAL` vs. `AUTO_CAT_DETECTION`), defaulting to `MANUAL` upon `"Connect BLE"` and toggled via the UI switch.
- **Detected Cat**: A visual detection of a cat in the overhead camera frame, characterized by its image bounding box, ground contact point in image coordinates, homography-projected floor coordinates $(X_{\text{cat}}, Y_{\text{cat}})$ in meters, and detection confidence score.
- **Destination Waypoint (Point B)**: The target floor coordinate $(X_B, Y_B)$ in meters, set either by a user screen tap (in `MANUAL` mode) or automatically from a detected cat's floor coordinate (in `AUTO_CAT_DETECTION` mode).

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: 100% of new BLE connections initiated via `"Connect BLE"` start in **Manual Mode** by default, allowing immediate single-tap manual play.
- **SC-002**: Users can switch between **Manual Mode** and **Auto (Cat-Detection) Mode** with a single toggle interaction on the HUD panel, taking effect within $100\text{ ms}$.
- **SC-003**: In **Auto Mode**, when a cat is clearly visible within the calibrated floor area and the robot is ready inside the floor area, the system automatically sets **Point B** to the cat's floor position and initiates robot motion within $500\text{ ms}$ of cat detection.
- **SC-004**: Maintaining $\ge 15\text{ FPS}$ overall vision and control responsiveness while running both robot marker tracking and cat detection in **Auto Mode**, without violating the $300\text{ ms}$ optical loss safety cutoff.

## Assumptions

- In **Auto Mode**, the cat's ground position on the floor is approximated by projecting the bottom-center (or centroid) of the cat's 2D bounding box through the $3 \times 3$ floor homography matrix $H$.
- To preserve high frame-rate ArUco marker tracking ($\le 80\text{ ms}$ control latency) on the robot, cat detection in **Auto Mode** can run asynchronously or at a throttled cadence (e.g., every 2–5 frames / 5–10 Hz) on a background coroutine without blocking 30 FPS ArUco pose updates.
- On-device cat detection uses a lightweight embedded object detector (such as a bundled MobileNet SSD / EfficientDet-Lite TFLite / OpenCV DNN model trained on COCO class `15` / `"cat"`) packaged offline within the app so no internet connection is required.
