# Feature Specification: Vision-Guided Robotics Controller

**Feature Branch**: `001-vision-guided-robot-nav`

**Created**: 2026-11-06

**Status**: Draft

**Input**: User description: "use docs/spec.md as guide to create spec but use your judgment to split the work into phases or task it the existing one does not look fit for purpose."

## User Scenarios & Testing *(mandatory)*

<!--
  Work is structured into 5 vertical, independently testable delivery slices (P1 -> P5).
  Unlike a purely horizontal layer-by-layer build where the UI and Emergency Stop arrive last,
  each slice below pairs core subsystem capabilities with the operator controls and visual feedback
  needed to test and demonstrate it safely on its own.
-->

### User Story 1 - Robot Connection, Manual Drive & Emergency Stop (Priority: P1)

An operator launches the controller application, discovers and connects to the differential-drive robot over short-range wireless communication, verifies motor responsiveness using manual drive controls, and can halt the robot immediately at any time via a persistent Emergency Stop (E-Stop) button or automatic disconnect safeguard.

**Why this priority**: Safe, deterministic wireless motor actuation and an immediate Emergency Stop override are foundational prerequisites before any autonomous motion can be tested on physical hardware. Delivering connection management, packet serialization, rate-limited transmission, and E-Stop in Slice 1 provides an immediately usable hardware diagnostic and safety baseline.

**Independent Test**: Can be fully tested by pairing with the physical robot (or a wireless protocol simulator), sending manual left/right motor effort commands, verifying smooth movement without transmission buffer overflows, and pressing the Emergency Stop button to confirm instantaneous motor cutoff and UI lock.

**Acceptance Scenarios**:

1. **Given** the robot is powered on and advertising nearby, **When** the operator initiates a connection from the controller, **Then** the system connects within 10 seconds, transitions from `DISCONNECTED` through `CONNECTING` to `IDLE_UNSET`, and displays connected status in the telemetry panel.
2. **Given** an active robot connection, **When** motor effort commands are dispatched continuously at up to 20 Hz, **Then** the robot motors respond proportionally to signed left/right effort levels (`-100%` to `+100%`) without command queuing lag or packet buffer overflow.
3. **Given** the robot motors are actively running, **When** the operator taps the persistent red Emergency Stop button, **Then** the system immediately transmits zero-speed motor commands (`[0, 0]`) three consecutive times, transitions to `EMERGENCY_STOP`, and blocks further motion commands until the operator explicitly resets the state.
4. **Given** an active connection, **When** the wireless link drops unexpectedly, **Then** the system immediately halts all command dispatch, transitions to `DISCONNECTED`, alerts the operator, and initiates background reconnection scanning.

---

### User Story 2 - Live Overhead Visual Tracking & Pose Overlay (Priority: P2)

An operator views a real-time video feed from the stationary overhead camera with a graphical overlay that detects the fiducial marker mounted flat on top of the robot, displaying its bounding box, marker ID, center position, heading arrow, and live vision processing frame rate.

**Why this priority**: Before calibrating floor geometry or running closed-loop steering, the operator needs visual confirmation that the overhead camera framing, indoor lighting, and fiducial marker detection achieve real-time frame rates ($\ge 30\text{ FPS}$) and stable pose extraction without freezing the user interface.

**Independent Test**: Can be fully tested by placing a fiducial marker in the camera's field of view, moving and rotating it across the floor, and verifying on-screen that the bounding box, center indicator, and directional heading arrow track the marker smoothly at $\ge 30\text{ FPS}$ while UI controls remain responsive at 60 Hz.

**Acceptance Scenarios**:

1. **Given** the application has camera permission and displays the live camera view, **When** the robot's fiducial marker enters the camera frame, **Then** the overlay renders the marker bounding box, marker ID label, center point, and directional heading vector aligned with the marker's forward edge.
2. **Given** the live camera stream is running continuously, **When** the vision pipeline processes incoming frames, **Then** frame acquisition and marker detection sustain at least 30 FPS and complete marker extraction within 25 ms per frame without dropping UI responsiveness.
3. **Given** minor frame-to-frame optical noise under indoor lighting, **When** the robot remains stationary or moves steadily, **Then** temporal pose smoothing prevents single-frame jitter in reported position and heading.

---

### User Story 3 - Interactive Floor Calibration & On-Demand Recalibration (Priority: P3)

An operator defines the navigable floor zone by dragging four corner handles on the live camera preview to match a rectangular area on the floor (with configurable real-world metric dimensions or normalized bounds), transforming raw camera pixel positions and heading angles into true ground-plane coordinates, and can trigger recalibration on demand if the overhead camera mount is bumped or repositioned.

**Why this priority**: An overhead camera mounted at an angle introduces perspective distortion where pixel distances and angles vary across the image. Accurate closed-loop navigation requires projecting all tracked positions and heading vectors into a calibrated ground plane first, and keeping recalibration accessible throughout operation.

**Independent Test**: Can be fully tested by dragging the 4 calibration handles onto the corners of a measured rectangular floor area, placing the robot marker at known physical coordinates and orientations on the floor, verify that the telemetry panel reports accurate metric ground coordinates $(x, y)$ and floor heading $\theta_{\text{floor}}$, restarting the app to verify persistence, and using "Recalibrate Floor" after shifting the camera angle.

**Acceptance Scenarios**:

1. **Given** the system is in `IDLE_UNSET` or calibration mode, **When** the operator drags the 4 corner handles $(p_0, p_1, p_2, p_3)$ on the live camera view and confirms calibration, **Then** the system computes the perspective transformation, locks the handles, and projects marker positions $(u, v)$ and heading vectors into ground-plane coordinates $(x, y, \theta_{\text{floor}})$.
2. **Given** a completed floor calibration, **When** the operator closes and relaunches the application, **Then** the previously saved calibration quad and perspective transformation are automatically restored, or can be returned to default frame corners via "Reset Calibration".
3. **Given** the camera mount is accidentally shifted while the system is idle or paused, **When** the operator taps "Recalibrate Floor" from the toolbar, **Then** the 4 corner drag handles unlock on the live preview and dynamically update the ground-plane mapping upon confirmation without requiring an application restart.
4. **Given** the robot is actively `NAVIGATING`, **When** the operator taps "Recalibrate Floor", **Then** the system safely pauses navigation and stops the robot before unlocking the calibration handles.

---

### User Story 4 - Autonomous Point-to-Point Waypoint Navigation (Priority: P4)

An operator defines an origin (Point A) and a target destination (Point B) on the calibrated floor via screen taps or coordinate entry, initiates autonomous navigation, observes real-time telemetry (ground position, heading error, distance to target, motor outputs, end-to-end latency, and planned path vector), and watches the robot drive smoothly along the path and stop within the target tolerance radius of Point B.

**Why this priority**: This story delivers the core end-to-end value of the system—autonomous closed-loop navigation from Point A to Point B—by combining wireless actuation (P1), visual pose tracking (P2), and ground-plane perspective correction (P3) under a closed-loop steering controller.

**Independent Test**: Can be fully tested by placing the robot at Point A on a calibrated floor, tapping Point B 1.5 meters away, pressing "START NAV", and verifying that the robot steers along the path, scales speed down during sharp turns and final approach, and stops automatically within 5 cm of Point B with state transitioning to `ARRIVED`.

**Acceptance Scenarios**:

1. **Given** the floor is calibrated and the operator sets Point A and Point B within the calibrated boundary, **When** both waypoints are valid, **Then** the system transitions to `READY_CALIBRATED`, draws the green Point A marker, red Point B marker with tolerance radius circle, and dynamic path vector on the camera overlay, and enables the "START NAV" button.
2. **Given** the system is in `READY_CALIBRATED`, **When** the operator taps "START NAV", **Then** the system transitions to `NAVIGATING` and executes a 20 Hz closed-loop control cycle that computes ground-plane heading error $\Delta \theta$ and cross-track error $e(t)$ and transmits differential motor commands within an end-to-end latency of 80 ms.
3. **Given** the robot is `NAVIGATING` with a large initial heading error ($|\Delta \theta| > 90^\circ$), **When** the control loop evaluates motor outputs, **Then** forward cruise speed is suppressed to perform an in-place pivot turn until heading aligns within $\pm 20^\circ$ of the target vector before ramping forward speed.
4. **Given** the robot is approaching Point B, **When** the ground-plane distance $d$ to Point B enters the deceleration ramp zone and reaches $\le R_{\text{target}}$ (default $0.05\text{ m}$ / $5\text{ cm}$) for 3 consecutive control ticks, **Then** the system sends zero motor commands (`[0, 0]`), plays an arrival notification chime, and transitions to `ARRIVED`.

---

### User Story 5 - Optical Loss Watchdog, Boundary Protection & Thermal Resilience (Priority: P5)

During autonomous navigation, the system continuously monitors for optical occlusion (marker lost), floor boundary exits, wheel slip/overshoot, and host device thermal stress—automatically halting the robot within 300 ms if tracking is lost, resuming if the marker reappears within 3.0 seconds, escalating to Emergency Stop if lost beyond 3.0 seconds or out of bounds, and adapting processing load under high device temperatures.

**Why this priority**: Real-world indoor environments introduce transient shadows, specular floor glare, people stepping through the camera view, smooth floor slip, and thermal buildup during extended sessions. This slice hardens the autonomous controller against environmental edge cases.

**Independent Test**: Can be tested during active navigation by covering the robot's marker for 1 second (verifying stop within 300 ms and automatic resumption when uncovered), covering the marker for > 3 seconds (verifying transition to `EMERGENCY_STOP`), and pushing the robot outside the calibrated floor quad (verifying immediate safety stop).

**Acceptance Scenarios**:

1. **Given** the system is in `NAVIGATING` state, **When** the robot's fiducial marker is occluded or undetected for more than 300 ms, **Then** the watchdog triggers an immediate transition to `TRACKING_LOST` and transmits zero motor effort (`[0, 0]`) within $300\text{ ms} \pm 20\text{ ms}$.
2. **Given** the system is in `TRACKING_LOST` state, **When** the fiducial marker is re-detected with a valid pose within 3.0 seconds of loss, **Then** the system cancels the escalation timer and automatically resumes `NAVIGATING`.
3. **Given** the system is in `TRACKING_LOST` state, **When** 3.0 seconds elapse without re-acquiring the marker, **Then** the system automatically transitions to `EMERGENCY_STOP` and displays an operator alert modal.
4. **Given** the robot is `NAVIGATING`, **When** its projected ground-plane position $(x, y)$ exits the calibrated floor boundary $[0.0, 1.0] \times [0.0, 1.0]$, **Then** the system immediately halts the motors and triggers `TRACKING_LOST` / `EMERGENCY_STOP` to prevent collision with surrounding walls or furniture.
5. **Given** extended operation causes host device thermal status to reach severe or critical levels, **When** a thermal threshold event is received, **Then** the system dynamically reduces vision processing load (downscaling capture resolution, cropping the detection region of interest around the last known robot position, or stepping frame analysis down to 15 FPS) and releases wake locks immediately when backgrounded.

---

### Edge Cases

- **Optical Occlusion & Glare**: When overhead lighting casts glare on the marker or an obstacle blocks line-of-sight, the system retains the last known position for up to 300 ms, halts motors at 300 ms (`TRACKING_LOST`), auto-resumes if re-acquired within 3.0 s, and locks into `EMERGENCY_STOP` after 3.0 s.
- **Camera Mount Bumped Mid-Session**: If the stationary phone mount shifts, the operator can trigger "Recalibrate Floor" at any time; if currently navigating, the system safely pauses navigation and stops the robot before unlocking the 4 calibration handles.
- **Wheel Slip & Integral Windup**: On low-friction kitchen tiles or hardwood, integral steering accumulation is clamped ($\pm 30\%$ effort maximum) to prevent windup saturation if the robot stalls or slips.
- **Severe Heading Divergence ($|\Delta \theta| > 90^\circ$)**: Forward velocity is zeroed so the robot pivots in place until pointing within $\pm 20^\circ$ of the target before resuming forward travel.
- **Target Overshoot**: If momentum carries the robot past Point B before 3 consecutive ticks confirm arrival, the controller dynamically recomputes the vector to Point B and scales approach speed down proportionally without requiring manual restart.
- **Out-of-Bounds Excursion**: Waypoints A and B cannot be placed outside the calibrated floor quad, and any robot excursion outside normalized bounds $[0.0, 1.0] \times [0.0, 1.0]$ immediately halts motor actuation.
- **Wireless Packet Congestion / Disconnect**: Outgoing motor commands use a single-slot overwrite buffer (discarding stale unsent commands) throttled to 20 Hz maximum; unexpected disconnect immediately transitions to `DISCONNECTED` and zeroes motor outputs.

## Requirements *(mandatory)*

### Functional Requirements

#### Phase 1 / Slice 1: Wireless Robot Link, State Machine & Safety Controls
- **FR-001**: System MUST discover nearby compatible robots by filtering wireless advertisements by service identifier or device name prefix ("Apitor", "Robot J") and establish a connection with a 10-second connection timeout guard.
- **FR-002**: System MUST format differential motor commands into binary packets containing the protocol header, signed left motor effort (`-100` to `+100`), signed right motor effort (`-100` to `+100`), and payload checksum.
- **FR-003**: System MUST throttle outgoing motor command packets to a maximum rate of 20 Hz (minimum 50 ms interval) using unacknowledged low-latency writes and a single-element overwrite buffer that discards stale unsent commands.
- **FR-004**: System MUST enforce a deterministic state machine (`DISCONNECTED`, `CONNECTING`, `IDLE_UNSET`, `READY_CALIBRATED`, `NAVIGATING`, `TRACKING_LOST`, `ARRIVED`, `EMERGENCY_STOP`) with explicit transition guards that prevent autonomous motion unless connected, calibrated, and configured with valid waypoints.
- **FR-005**: System MUST provide a persistent, high-contrast Emergency Stop button that immediately transmits zero motor effort (`[0, 0]`) three consecutive times, transitions to `EMERGENCY_STOP`, and requires explicit manual operator reset before resuming.
- **FR-006**: System MUST automatically abort active navigation, zero motor commands, alert the operator, and initiate background reconnection if the wireless connection drops mid-operation.

#### Phase 2 / Slice 2: Live Camera Stream & Fiducial Pose Tracking
- **FR-007**: System MUST capture live overhead video using a 4:3 full-sensor aspect ratio ($1280 \times 960$ via `RATIO_4_3_FALLBACK_AUTO_STRATEGY`) at $\ge 30\text{ FPS}$ with an ultra-wide `0.5x` zoom ratio (`setLinearZoom(0f)` and `zoomState`-observed `setZoomRatio(0.5f)` to switch to the physical ultra-wide lens and capture the entire room) in a dedicated non-overlapping viewport above the Telemetry HUD, using a latest-frame-only backpressure policy that drops stale buffered frames.
- **FR-008**: System MUST detect square fiducial markers (`4x4_50` or `6x6_250` dictionaries) in incoming frames using sub-pixel corner refinement and extract the marker centroid $(u, v)$ and image-plane heading angle $\theta_{\text{px}}$ from the marker's top-edge vector.
- **FR-009**: System MUST apply temporal smoothing (Exponential Moving Average or Kalman filtering) to extracted pose coordinates to suppress single-frame optical jitter.
- **FR-010**: System MUST render a real-time graphical overlay on the live camera feed showing the detected marker bounding box, tag ID label, center indicator, directional heading arrow, and vision processing FPS.

#### Phase 3 / Slice 3: Floor-Plane Homography & Dynamic Recalibration
- **FR-011**: System MUST provide an interactive calibration overlay with 4 draggable corner handles $(p_0, p_1, p_2, p_3)$ on the live camera feed that map to user-configurable metric floor dimensions (e.g., $2.0\text{ m} \times 1.5\text{ m}$) or normalized floor coordinates $[0.0, 1.0] \times [0.0, 1.0]$.
- **FR-012**: System MUST compute a $3 \times 3$ perspective transformation matrix $H$ from the 4 calibration points and project both the marker center $(u, v)$ and its forward heading vector into ground-plane coordinates $(x, y, \theta_{\text{floor}})$.
- **FR-013**: System MUST persist calibration handle coordinates across application restarts and provide a "Reset Calibration" action to restore default frame corners.
- **FR-014**: System MUST allow the operator to trigger "Recalibrate Floor" on demand from the toolbar at any time; if triggered during active navigation, the system MUST first pause navigation and halt the robot before unlocking the calibration handles.

#### Phase 4 / Slice 4: Waypoint Setup, Closed-Loop Navigation & Telemetry HUD
- **FR-015**: Users MUST be able to set Waypoint A (Origin) and Waypoint B (Target) via direct screen taps on the camera preview or coordinate input fields, validated to lie within the calibrated floor boundary.
- **FR-016**: System MUST execute a 20 Hz closed-loop steering controller during `NAVIGATING` that calculates ground-plane heading error $\Delta \theta \in [-\pi, \pi]$, cross-track error $e(t)$ relative to segment $AB$, and steering effort $\omega(t)$ using configurable proportional, integral, derivative, and cross-track gains ($K_p, K_i, K_d, K_{\text{ct}}$).
- **FR-017**: System MUST dynamically scale target velocity by reducing speed proportionally during sharp turns, clamping integral windup to $\pm 30\%$, executing in-place pivot turns when $|\Delta \theta| > 90^\circ$ until aligned within $\pm 20^\circ$, and ramping speed down smoothly within approach distance $D_{\text{ramp}}$ of Point B.
- **FR-018**: System MUST transition to `ARRIVED`, transmit zero motor effort (`[0, 0]`), and play an arrival chime when ground-plane distance $d$ to Point B remains within configurable tolerance $R_{\text{target}}$ (default $0.05\text{ m}$ / $5\text{ cm}$) for 3 consecutive control ticks.
- **FR-019**: System MUST display a real-time Telemetry HUD showing ground position $(x, y)$, heading $\theta_{\text{floor}}$, heading error $\Delta \theta$, distance to Point B, left/right motor effort outputs, vision FPS, wireless link status, and end-to-end pipeline latency, alongside toolbar actions (`Recalibrate Floor`, `Set Point A`, `Set Point B`, `START NAV`, `PAUSE`, `RESET`, and `EMERGENCY STOP`).

#### Phase 5 / Slice 5: Optical Watchdog, Boundary Guards & Thermal Adaptation
- **FR-020**: System MUST monitor marker visibility on every control tick and transition from `NAVIGATING` to `TRACKING_LOST` while sending zero motor effort (`[0, 0]`) if the robot marker is unobserved for more than 300 ms.
- **FR-021**: System MUST automatically resume `NAVIGATING` if the marker is re-acquired with a valid pose within 3.0 seconds of entering `TRACKING_LOST`, or automatically escalate to `EMERGENCY_STOP` with an operator modal alert if 3.0 seconds elapse without re-acquisition.
- **FR-022**: System MUST immediately halt the robot and transition to `TRACKING_LOST` / `EMERGENCY_STOP` if the projected robot coordinate $(x, y)$ exits the calibrated floor boundary.
- **FR-023**: System MUST monitor device thermal status and mitigate severe or critical thermal states by dynamically reducing capture resolution (1080p to 720p), cropping detection region of interest around the last known robot position, or stepping frame analysis to 15 FPS, while releasing CPU wake locks whenever the app is paused or backgrounded.

### Key Entities

- **RobotPose**: Represents the tracked spatial state of the robot at a given timestamp, including raw image centroid $(u, v)$, image heading $\theta_{\text{px}}$, homography-projected ground coordinates $(x, y)$, ground heading $\theta_{\text{floor}}$, marker ID, and detection confidence/visibility flag.
- **HomographyCalibration**: Represents the 4 image-plane corner points $(p_0 \dots p_3)$, corresponding metric or normalized floor destination rectangle dimensions, and the resulting $3 \times 3$ perspective transformation matrix $H$.
- **NavigationWaypoints**: Represents the configured origin (Point A), destination (Point B), configurable target arrival tolerance radius $R_{\text{target}}$, and approach deceleration ramp distance $D_{\text{ramp}}$ in ground-plane coordinates.
- **MotorCommand**: Represents a time-stamped differential drive actuation command containing clamped left and right motor effort percentages (`-100` to `+100`) and serialized binary packet payload with checksum.
- **SystemState & TelemetrySnapshot**: Represents the current operational state (`DISCONNECTED`, `CONNECTING`, `IDLE_UNSET`, `READY_CALIBRATED`, `NAVIGATING`, `TRACKING_LOST`, `ARRIVED`, `EMERGENCY_STOP`), real-time control errors ($\Delta \theta$, cross-track error $e(t)$, distance $d$), vision FPS, and end-to-end latency metrics.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: End-to-end control latency from camera frame capture to wireless motor command dispatch remains under 80 ms (with a 60 ms nominal target), and visual marker detection completes in under 25 ms per frame at $\ge 30\text{ FPS}$.
- **SC-002**: In field navigation trials over a 1.5-meter path on an indoor floor, the robot autonomously navigates from Point A to Point B and stops within a 5 cm ($0.05\text{ m}$) radius of Point B in 10 out of 10 consecutive runs.
- **SC-003**: When the robot's fiducial marker is physically occluded during active navigation, zero-speed motor commands (`[0, 0]`) are transmitted within $300\text{ ms} \pm 20\text{ ms}$ in 100% of test trials, and permanent occlusion triggers `EMERGENCY_STOP` at 3.0 seconds.
- **SC-004**: Continuous 20 Hz wireless command transmission over a 10-minute stress test produces zero transmission buffer overflow errors and zero unhandled disconnects.
- **SC-005**: Operators can complete a 4-point floor recalibration after shifting the camera perspective and resume accurate navigation in under 30 seconds without restarting the application.

## Assumptions

- The host smartphone is mounted overhead in a stationary fixture with an unobstructed oblique or top-down view of an indoor floor area with sufficient ambient lighting for contrast-based fiducial marker detection.
- The target robot is a differential-drive mobile robot (Apitor Robot J) fitted with a flat, high-contrast square fiducial marker (`4x4_50` or `6x6_250`) on its top surface whose forward edge aligns with the robot's forward drive axis.
- The floor surface within the calibrated 4-point boundary is planar and free of unmapped physical obstacles between Point A and Point B (all sensing is performed via the overhead camera).
- The reverse-engineered binary wireless motor control protocol supports unacknowledged write operations at up to 20 Hz within standard indoor Bluetooth Low Energy range (< 10 meters).
