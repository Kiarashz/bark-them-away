
You are an expert systems and software architect following the GitHub Spec Kit methodology.

Generate a comprehensive, production-ready `spec.md` for a mobile vision-guided robotics controller Android application. Do not write implementation code; focus on functional requirements, system architecture, data models, state management, edge cases, and testable acceptance criteria.

---

### Project Overview
The target application is a native Android app running on a physically fixed, stationary smartphone. The phone camera is pointed at an indoor floor area (kitchen). The app will guide an Apitor Robot J via Bluetooth Low Energy (BLE) from an origin (Point A) to a target destination (Point B).

The robot has no onboard navigation sensors. All sensing, localization, and trajectory corrections are performed by the fixed Android phone processing its own live camera feed in real time.

---

### System Parameters & Architectural Constraints

1. **Target Hardware & Environment:**
    - **Host Device:** Android smartphone (fixed perspective, stationary mount overlooking floor).
    - **Robot Hardware:** Apitor Robot J (Lego-compatible differential-drive robot, no onboard telemetry).
    - **Communication:** BLE GATT connection. The protocol has already been reverse-engineered; it supports differential steering and variable speed/throttle commands (PWM/effort levels).

2. **Perception & Tracking:**
    - Tracking relies on an **ArUco / AprilTag** fiducial marker mounted flat on the top of the robot.
    - The vision pipeline (e.g., OpenCV for Android) processes incoming camera frames to extract:
        - Real-time 2D pixel coordinates $(x, y)$.
        - Orientation/heading angle $\theta$.
    - The user can calibrate/define Point A and Point B on the live camera preview via screen taps or coordinate configuration.

3. **Motion Control & Closed-Loop Steering:**
    - Continuous closed-loop controller (e.g., Pure Pursuit or PID cross-track/heading controller).
    - Dynamic speed scaling:
        - Full cruise speed along straight segments.
        - Proportional deceleration for sharp heading adjustments.
        - Deceleration ramp to a smooth stop within a configurable radius of Point B.
    - Closed-loop loop rate target: 10–20 Hz control updates sent via BLE.

4. **Safety & Failsafe Routines:**
    - **Heartbeat & Watchdog:** Immediate robot stop command sent if marker tracking is lost for >300 ms or if BLE packets drop.
    - **Manual Override:** On-screen emergency stop (E-stop) button that halts all motors instantly.

---

### Structure of `spec.md` to Deliver

Structure the generated `spec.md` with the following distinct sections:

1. **Architecture & Pipeline Diagram:**
    - ASCII or structured data flow: `Camera Frame -> OpenCV Tag Detection -> Pose Estimator (x, y, θ) -> Path & Heading Controller -> Differential Speed/Steering Calculator -> BLE GATT Packet Writer`.

2. **Functional Requirements:**
    - Camera stream pipeline (resolution, target FPS, thread separation to prevent UI freezes).
    - Coordinate transformation (camera frame coordinates to normalized floor navigation coordinates).
    - Waypoint navigation logic (Point A initialization, path generation, tolerance radius around Point B).
    - BLE subsystem: scan, connect, service discovery, payload generation, command throttling, auto-reconnect, disconnect handling.
    - UI/UX overlays: live camera view, Point A/B markers, planned path vector, tracked robot bounding box with heading indicator, telemetry HUD (current speed, heading error, distance to B, BLE status).

3. **Non-Functional Requirements:**
    - Latency budget (frame capture to BLE transmission under 80 ms).
    - Thermal & battery management (efficient frame processing without thermal throttling).
    - BLE transmission rate and buffer management.

4. **State Machine & Control Loop:**
    - Define states: `DISCONNECTED`, `CONNECTING`, `IDLE_UNSET`, `READY_CALIBRATED`, `NAVIGATING`, `TRACKING_LOST`, `ARRIVED`, `EMERGENCY_STOP`.
    - Explicit transition triggers and safety guards for each state.

5. **Edge Cases & Failure Recovery:**
    - Optical occlusion (marker blocked or glare/shadow interference).
    - Wheel slip/drift and overshooting.
    - BLE connection dropped mid-transit.

6. **Acceptance Criteria & Verification Checklist:**
    - Unit and integration test checklists for each component prior to coding.

---

### Output Requirements
1. Output the complete `spec.md`.
2. Conclude with a structural outline for `plan.md` outlining the sequenced implementation phases, milestone deliverables, and testing checkpoints.


### Perception & Tracking
- **Floor-Plane Homography (Perspective Correction):**
    - The app must include a one-time calibration routine using a 4-point perspective transform (`getPerspectiveTransform`).
    - The user defines 4 points on the floor defining a known rectangular boundary or ground plane.
    - All tracked marker positions $(u, v)$ and heading vectors are projected through the homography matrix $H$ into metric/normalized floor coordinates $(x, y)$ before feeding the steering controller.
    - The PID/Pure Pursuit control loop must calculate heading error $\Delta \theta$, cross-track error $e$, and arrival distance to Point B using these transformed floor coordinates rather than raw screen pixel coordinates.