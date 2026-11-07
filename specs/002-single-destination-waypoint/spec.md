# Feature Specification: Direct Tap-to-Drive Navigation After BLE Connection

**Feature Branch**: `002-single-destination-waypoint`

**Created**: 2026-11-07

**Status**: Draft

**Input**: User description: "let's make an update. as we don't want point A anymore, no need for 'Set Point A', 'Set Point B', 'Reset', and 'Start NAV' buttons anymore. once user taps on 'Connect BLE' button, the game should be considered as started and any tap on the screen, should be considered as 'Point B' selected. if robot is not found yet or is not in the expected area, a message should let user know why tap did not work for setting point B."

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Direct Tap-to-Drive After Connecting BLE (Priority: P1)

An operator wants an effortless, game-like control experience: once they tap **"Connect BLE"** and the robot connects, the session is immediately active. There are no `"Set Point A"`, `"Set Point B"`, `"RESET"`, or `"START NAV"` buttons to press. Instead, any tap on the calibrated floor area of the camera view immediately sets that location as the destination (**Point B**), implies the robot's current standing position as the starting point (**Point A**), and drives the robot to the tapped destination.

**Why this priority**: Eliminating the entire waypoint setup toolbar (`"Set Point A"`, `"Set Point B"`, `"RESET"`, `"START NAV"`) transforms a multi-step engineering workflow into an instant single-tap interaction where tapping the floor directly commands the robot to go there.

**Independent Test**: Can be fully tested by launching the app, verifying that `"Set Point A"`, `"Set Point B"`, `"RESET"`, and `"START NAV"` buttons are absent, tapping `"Connect BLE"`, and tapping a floor location inside the calibrated area to watch the robot immediately drive to the tapped point.

**Acceptance Scenarios**:

1. **Given** the operator views the main control panel in any state, **When** inspecting the toolbar controls, **Then** the `"Set Point A"`, `"Set Point B"`, `"RESET"`, and `"START NAV"` buttons are completely removed from the interface.
2. **Given** the operator has tapped `"Connect BLE"` (connection active) and the robot is standing inside the calibrated floor area, **When** the operator taps any valid point inside the calibrated floor area on the camera screen, **Then** the system sets the tapped point as **Point B**, anchors implied **Point A** to the robot's current standing position, and immediately begins autonomous navigation toward **Point B**.
3. **Given** the robot has arrived at a previous **Point B** (or is currently driving toward a previous **Point B**), **When** the operator taps a new valid location inside the calibrated floor area, **Then** **Point B** immediately updates to the new tapped location, implied **Point A** refreshes to the robot's current position, and the robot navigates toward the new **Point B**.

---

### User Story 2 - Clear Feedback When Screen Tap Cannot Set Destination (Priority: P2)

When the operator taps the screen to send the robot to a destination (**Point B**), if the robot cannot be found by the overhead camera, is standing outside the calibrated floor area, or the tap itself is outside the calibrated area, the system rejects the tap and displays a specific, human-readable message explaining why the tap did not work.

**Why this priority**: Because every screen tap is now a direct drive command, the operator needs immediate, unambiguous feedback whenever a tap is ignored due to missing marker visibility or boundary constraints.

**Independent Test**: Can be tested after connecting BLE by tapping the screen while (a) covering the robot marker, (b) placing the robot outside the calibrated quad, and (c) tapping outside the calibrated quad, verifying that each scenario displays a distinct explanatory message and keeps motors halted.

**Acceptance Scenarios**:

1. **Given** the session is active after connecting BLE but the robot's marker is not currently detected in the camera view, **When** the operator taps on the screen to set **Point B**, **Then** the destination is not set, the robot does not move, and a message informs the operator that **Point B** could not be set because the robot is not currently found in the camera view.
2. **Given** the session is active and the robot is detected, but the robot is standing outside the calibrated floor boundary, **When** the operator taps on the screen to set **Point B**, **Then** the destination is not set, the robot does not move, and a message informs the operator that **Point B** could not be set because the robot is outside the expected calibrated floor area.
3. **Given** the session is active and the robot is inside the calibrated floor area, **When** the operator taps a screen location that projects outside the calibrated floor boundary, **Then** the tap is rejected and a message informs the operator that the tapped destination is outside the expected calibrated floor area.
4. **Given** the operator has not yet connected to the robot via `"Connect BLE"`, **When** the operator taps on the camera preview screen, **Then** a message informs the operator to tap `"Connect BLE"` first to start the session.

---

### User Story 3 - Visual Trajectory Feedback & Coexistence with Calibration and Safety Controls (Priority: P3)

While direct tap-to-drive simplifies navigation to a single tap, the operator still sees the visual target reticle for **Point B** and the reference trajectory line from the robot's implied starting position (**Point A**) to **Point B** on the camera overlay, and can still use `"Recalibrate Floor"` and `"EMERGENCY STOP"` safely at any time.

**Why this priority**: Preserves visual clarity of where the robot is heading and ensures that floor calibration drag gestures and emergency stop overrides never conflict with tap-to-drive.

**Independent Test**: Can be tested by tapping a valid destination to verify the trajectory line and **Point B** reticle appear, toggling `"Recalibrate Floor"` to verify corner dragging does not trigger navigation, and pressing `"EMERGENCY STOP"` to verify immediate motor cutoff.

**Acceptance Scenarios**:

1. **Given** the operator taps a valid **Point B** on the floor, **When** navigation begins, **Then** the camera overlay displays the **Point B** target reticle (with arrival tolerance circle) and the line segment from the robot's implied starting position to **Point B**.
2. **Given** the operator activates `"Recalibrate Floor"` mode, **When** dragging the 4 floor corner handles on the screen, **Then** screen touches adjust the calibration handles and do not trigger **Point B** selection or robot movement until calibration is confirmed.
3. **Given** the robot is navigating toward a tapped **Point B**, **When** the operator presses `"EMERGENCY STOP"`, **Then** the robot halts immediately, clears active navigation, and locks motor output until reset.

---

### Edge Cases

- **Tapping while the robot is already moving (`NAVIGATING`)**: Tapping a new valid location inside the calibrated floor boundary while the robot is mid-transit dynamically updates **Point B** to the new location and re-anchors implied **Point A** to the robot's current position without requiring a stop or reset button.
- **Tapping when the robot is mid-transit and temporarily loses tracking (`TRACKING_LOST`)**: If the operator taps the screen while the robot marker is currently unobserved, the system displays the message explaining that the robot is not currently found and does not overwrite the active recovery watchdog.
- **Tapping within the arrival tolerance radius (10 cm) of the robot's current position**: If the operator taps right where the robot is already standing, **Point B** is placed at that spot and the system immediately completes arrival within 3 control cycles with the arrival chime.
- **BLE disconnection during an active session**: If the wireless connection drops, the session returns to the disconnected state, motors halt, active **Point B** navigation stops, and subsequent screen taps prompt the operator to reconnect via `"Connect BLE"`.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: System MUST remove the `"Set Point A"`, `"Set Point B"`, `"RESET"`, and `"START NAV"` buttons from the user interface.
- **FR-002**: System MUST treat the navigation session ("game") as active once the operator taps `"Connect BLE"` and establishes a wireless connection to the robot (provided floor calibration mode and Emergency Stop are not active).
- **FR-003**: When the session is active and not in floor recalibration mode, any single tap on the camera preview screen MUST be evaluated as a request to set the destination (**Point B**) and immediately drive there.
- **FR-004**: When evaluating a screen tap for **Point B**, if the robot is not yet connected via BLE, the system MUST reject the tap and display a message instructing the user to connect via `"Connect BLE"` first.
- **FR-005**: When evaluating a screen tap for **Point B**, if the robot's overhead marker is not currently detected in the camera view, the system MUST reject the tap and display a clear message explaining that **Point B** could not be set because the robot is not found.
- **FR-006**: When evaluating a screen tap for **Point B**, if the robot is currently detected outside the calibrated floor boundary, the system MUST reject the tap and display a clear message explaining that **Point B** could not be set because the robot is not inside the expected calibrated floor area.
- **FR-007**: When evaluating a screen tap for **Point B**, if the tapped screen location projects outside the calibrated floor boundary, the system MUST reject the tap and display a clear message explaining that the tapped destination is outside the expected calibrated floor area.
- **FR-008**: When a screen tap passes connection, robot visibility, robot in-bounds, and tap in-bounds checks, the system MUST automatically set implied **Point A** to the robot's current standing floor coordinates, set **Point B** to the tapped floor coordinates, and immediately start (or update) closed-loop autonomous navigation toward **Point B**.
- **FR-009**: While `"Recalibrate Floor"` mode is active, screen touch gestures MUST only manipulate the 4 calibration corner handles and MUST NOT trigger **Point B** selection or robot motion.

### Key Entities

- **Destination Waypoint (Point B)**: The target floor coordinate $(X_B, Y_B)$ in meters set directly by tapping on the camera view, paired with the $0.10\text{ m}$ arrival tolerance radius.
- **Implied Starting Origin (Point A)**: The floor coordinate $(X_A, Y_A)$ in meters automatically captured from the robot's standing position at the moment a valid **Point B** tap occurs, used as the origin of the reference trajectory line and cross-track error calculation.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: After connecting to the robot via `"Connect BLE"`, operators can initiate or redirect autonomous navigation to any valid floor location with a single screen tap (1 tap total, down from 4 button/screen interactions previously).
- **SC-002**: 100% of screen taps made when the robot is missing, outside the calibrated area, or when the tap is outside the calibrated area result in zero motor movement and display a specific diagnostic message within $100\text{ ms}$ explaining the exact reason.
- **SC-003**: Zero navigation-mode buttons (`"Set Point A"`, `"Set Point B"`, `"RESET"`, `"START NAV"`) remain in the HUD panel, freeing vertical screen space for the overhead camera view.
- **SC-004**: All existing closed-loop navigation accuracy ($10\text{ cm}$ arrival tolerance) and fail-safe watchdog guarantees ($300\text{ ms}$ optical loss stop, $3.0\text{ s}$ escalation, out-of-bounds immediate stop, and persistent `"EMERGENCY STOP"`) continue to pass 100% of verification checks.

## Assumptions

- The operator starts the session by tapping `"Connect BLE"`; once connected, the robot is ready to accept tap-to-drive commands immediately using the saved (or default) floor calibration quad.
- Tapping a new valid location on the floor while the robot is already navigating toward an earlier **Point B** immediately retargets the robot to the newly tapped **Point B** from its current position.
- Manual diagnostic drive sliders and `"EMERGENCY STOP"` / `"Recalibrate Floor"` controls remain available for hardware diagnostics, calibration, and safety overrides.
