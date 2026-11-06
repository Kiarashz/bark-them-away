# Phase 1 Data Model: Vision-Guided Robotics Controller

**Feature**: `001-vision-guided-robot-nav`
**Date**: 2026-11-06

## 1. Core Value Objects & Domain Entities

### `Point2D`
Represents a 2D coordinate in either image pixel space $(u, v)$, normalized floor space $[0.0, 1.0]^2$, or metric ground space $(x, y)$ in meters.
- `x: Double` — Horizontal coordinate ($u$ in pixels, or $x$ in meters/normalized).
- `y: Double` — Vertical coordinate ($v$ in pixels, or $y$ in meters/normalized).
- **Operations**: `distanceTo(other: Point2D): Double`, `angleTo(other: Point2D): Double`.

### `DetectedMarker`
Raw vision pipeline output from a single analyzed camera frame prior to homography projection.
- `id: Int` — Decoded ArUco marker ID.
- `cornersPx: List<Point2D>` — Exactly 4 sub-pixel refined corner coordinates `[c0, c1, c2, c3]` in clockwise order starting from top-left.
- `centroidPx: Point2D` — Mean of the 4 corner coordinates $(u, v)$.
- `headingRadPx: Double` — Orientation angle $\theta_{\text{px}} = \text{atan2}(c_1.y - c_0.y, c_1.x - c_0.x) \in [-\pi, \pi]$.
- `timestampMs: Long` — Monotonic frame capture timestamp (`SystemClock.elapsedRealtime()`).
- `detectionLatencyMs: Long` — Time elapsed from frame capture to marker extraction completion.

### `HomographyCalibration`
Defines the projective mapping between camera image coordinates and the physical floor plane.
- `imageCornersPx: List<Point2D>` — 4 draggable handle coordinates `[p0, p1, p2, p3]` (Top-Left, Top-Right, Bottom-Right, Bottom-Left) in preview/image space.
- `floorWidthMeters: Double` — Real-world width of the calibrated floor zone (default `2.0` m; must be `> 0.1`).
- `floorHeightMeters: Double` — Real-world height/depth of the calibrated floor zone (default `1.5` m; must be `> 0.1`).
- `matrixH: DoubleArray` — Flattened 9-element row-major $3 \times 3$ homography matrix mapping image $(u, v) \to$ metric floor $(x, y)$.
- `inverseMatrixH: DoubleArray` — Flattened 9-element row-major $3 \times 3$ inverse homography matrix mapping metric floor $(x, y) \to$ image $(u, v)$ for UI path rendering.
- **Validation Rules**:
  - `imageCornersPx.size == 4`
  - Polygon formed by `[p0, p1, p2, p3]` MUST be strictly convex and non-degenerate ($\det(H) \neq 0$).

### `RobotPose`
Smoothed, ground-projected spatial state of the robot used by the closed-loop motion controller.
- `positionMeters: Point2D` — Smoothed ground-plane position $(x, y)$ in meters.
- `normalizedPosition: Point2D` — Normalized floor coordinates $(x / W, y / H)$ where inside calibrated bounds corresponds to $[0.0, 1.0] \times [0.0, 1.0]$.
- `headingRadFloor: Double` — Smoothed ground-plane heading angle $\theta_{\text{floor}} \in [-\pi, \pi]$, computed by projecting both `centroidPx` and `centroidPx + (cos(headingRadPx), sin(headingRadPx))` through $H$.
- `rawCentroidPx: Point2D` — Image-plane centroid for UI overlay rendering.
- `rawCornersPx: List<Point2D>` — Image-plane corners for UI bounding box rendering.
- `markerId: Int` — Detected ArUco tag ID.
- `isWithinBounds: Boolean` — `true` iff `normalizedPosition.x in 0.0..1.0 && normalizedPosition.y in 0.0..1.0`.
- `timestampMs: Long` — Timestamp of the pose sample.

### `NavigationWaypoints`
Configured origin and destination points on the calibrated floor plane.
- `pointAMeters: Point2D?` — Origin waypoint in metric floor coordinates.
- `pointBMeters: Point2D?` — Target destination waypoint in metric floor coordinates.
- `toleranceRadiusMeters: Double` — Arrival threshold $R_{\text{target}}$ (default `0.05` m / `5` cm; configurable `0.02..0.50` m).
- `rampDistanceMeters: Double` — Approach deceleration ramp radius $D_{\text{ramp}}$ (default `0.30` m).
- **Validation Rules**:
  - `isComplete`: Both `pointAMeters` and `pointBMeters` are non-null and lie within $[0, W] \times [0, H]$.

### `PidControllerConfig`
Tunable parameters for the 20 Hz closed-loop steering and speed profile controller.
- `kp: Double` — Proportional heading gain (default `45.0`).
- `ki: Double` — Integral heading gain (default `2.0`).
- `kd: Double` — Derivative heading gain (default `8.0`).
- `kCrossTrack: Double` — Cross-track perpendicular error gain $K_{\text{ct}}$ (default `25.0`).
- `maxIntegralEffort: Double` — Anti-windup clamp ceiling (default `30.0` PWM units).
- `cruiseSpeedPwm: Int` — Base forward effort percentage $V_{\text{cruise}}$ (default `70`, range `20..100`).
- `turnSlowdownFactor: Double` — Heading-based deceleration coefficient $k_{\text{turn}}$ (default `0.8`).
- `pivotEnterThresholdRad: Double` — Heading error above which robot pivots in place ($90^\circ = \pi/2$).
- `pivotExitThresholdRad: Double` — Heading error below which robot resumes forward motion ($20^\circ = \pi/9$).

### `MotorCommand`
Differential drive actuation command dispatched to the BLE subsystem.
- `leftPwm: Int` — Clamped left motor effort $\in [-100, +100]$.
- `rightPwm: Int` — Clamped right motor effort $\in [-100, +100]$.
- `timestampMs: Long` — Generation timestamp for end-to-end latency calculation.
- **Serialization**:
  - `toPacketBytes(): ByteArray` $\to$ `byteArrayOf(0xAB.toByte(), 0xCD.toByte(), leftPwm.toByte(), rightPwm.toByte(), checksumByte)` where `checksumByte = (0xAB xor 0xCD xor (leftPwm and 0xFF) xor (rightPwm and 0xFF)).toByte()`.

---

## 2. State Machine & Telemetry Entities

### `SystemState` (Enum)
- `DISCONNECTED` — No active BLE GATT connection; all motor outputs forced to `0`.
- `CONNECTING` — BLE GATT connection & service discovery in progress (10 s timeout).
- `IDLE_UNSET` — BLE connected; awaiting floor homography calibration and/or Waypoints A & B.
- `READY_CALIBRATED` — BLE connected, homography calibrated, and Waypoints A & B valid inside floor bounds. Ready to navigate or recalibrate.
- `NAVIGATING` — 20 Hz closed-loop control active; robot driving toward Point B; 300 ms optical watchdog active.
- `TRACKING_LOST` — Marker unobserved for $> 300\text{ ms}$ during `NAVIGATING`; motors immediately commanded to `[0, 0]`; 3.0 s re-acquisition timer active.
- `ARRIVED` — Distance $d \le R_{\text{target}}$ maintained for 3 consecutive control ticks; motors commanded to `[0, 0]`.
- `EMERGENCY_STOP` — Operator E-Stop pressed, tracking lost $> 3.0\text{ s}$, or out-of-bounds excursion; `[0, 0]` transmitted $3\times$ consecutively; requires explicit manual reset.

### State Transition Matrix

| Current State | Event / Trigger | Guard Condition | Next State | Immediate Action |
|---|---|---|---|---|
| `DISCONNECTED` | `ConnectRequested` | BLE adapter enabled | `CONNECTING` | Start 10 s timeout timer & GATT connect |
| `CONNECTING` | `GattReady` | Motor characteristic discovered | `IDLE_UNSET` or `READY_CALIBRATED` | Cancel timeout; restore calibration if saved |
| `CONNECTING` | `ConnectionFailed` / `Timeout` | 10 s elapsed or GATT error | `DISCONNECTED` | Close GATT, force `PWM=[0,0]` |
| `IDLE_UNSET` | `CalibrationAndWaypointsConfirmed` | Valid $H$ matrix & Points A, B in bounds | `READY_CALIBRATED` | Persist quad, lock calibration handles |
| `READY_CALIBRATED` | `RecalibrateRequested` | None | `IDLE_UNSET` | Unlock 4 corner handles |
| `READY_CALIBRATED` | `StartNavRequested` | Valid $H$, Points A & B, pose visible | `NAVIGATING` | Reset PID integral, start 20 Hz loop |
| `NAVIGATING` | `RecalibrateRequested` / `PauseRequested` | None | `IDLE_UNSET` / `READY_CALIBRATED` | Stop 20 Hz loop, send `PWM=[0,0]` |
| `NAVIGATING` | `MarkerLostTimeout` | Unobserved $> 300\text{ ms}$ | `TRACKING_LOST` | Send `PWM=[0,0]`, start 3.0 s timer |
| `NAVIGATING` | `OutOfBoundsDetected` | `normalizedPosition` $\notin [0,1]^2$ | `EMERGENCY_STOP` | Send `PWM=[0,0]` $3\times$, show modal |
| `NAVIGATING` | `TargetReached` | $d \le R_{\text{target}}$ for 3 ticks | `ARRIVED` | Send `PWM=[0,0]`, trigger arrival chime |
| `TRACKING_LOST` | `MarkerReacquired` | Valid pose within $\le 3.0\text{ s}$ | `NAVIGATING` | Cancel 3.0 s timer, resume 20 Hz loop |
| `TRACKING_LOST` | `ReacquireTimeout` | Unobserved $> 3.0\text{ s}$ | `EMERGENCY_STOP` | Send `PWM=[0,0]` $3\times$, show modal |
| `ANY` | `EmergencyStopPressed` | None (highest priority override) | `EMERGENCY_STOP` | Send `PWM=[0,0]` $3\times$, lock UI modal |
| `ANY (Connected)` | `GattDisconnected` | Link dropped | `DISCONNECTED` | Stop loop, alert user, auto-reconnect scan |
| `EMERGENCY_STOP` | `ManualResetConfirmed` | Operator dismisses E-Stop modal | `READY_CALIBRATED` / `IDLE_UNSET` / `DISCONNECTED` | Clear fault state based on connection/calibration |

### `TelemetrySnapshot`
Immutable UI state snapshot emitted to the Compose HUD at up to 60 Hz.
- `systemState: SystemState`
- `bleDeviceName: String?`
- `robotPose: RobotPose?`
- `headingErrorDeg: Double`
- `crossTrackErrorMeters: Double`
- `distanceToTargetMeters: Double?`
- `lastMotorCommand: MotorCommand`
- `visionFps: Double`
- `endToEndLatencyMs: Long`
- `isRecalibrating: Boolean`
- `thermalStatusLevel: Int`
- `alertMessage: String?`
