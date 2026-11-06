# RobotJ Fixed-Camera Controller Constitution

## Core Principles

### I. Real-Time Vision & Control Latency (< 80 ms End-to-End)
The vision-to-actuation pipeline MUST maintain an end-to-end latency at or below 80 ms (60 ms target) from camera frame capture to BLE GATT packet transmission:
- Camera frame acquisition MUST use Android CameraX `ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST` at >= 30 FPS to prevent frame queue lag.
- Frame transfers from `ImageProxy` (`YUV_420_888` / `RGBA_8888`) to OpenCV `Mat` MUST use direct byte buffer extraction or native pointers without intermediate file I/O or full-frame `Bitmap` allocations.
- Every native `Mat` and `ImageProxy` instance MUST be explicitly released (`mat.release()`, `imageProxy.close()`) inside `try-finally` blocks to prevent native heap exhaustion and GC pauses.

*Rationale*: Closed-loop trajectory control of an uninstrumented differential-drive robot via overhead camera feedback degrades rapidly into oscillation and overshoot when control loop latency exceeds 80 ms.

### II. Multi-Threaded Isolation & Non-Blocking Concurrency
System execution MUST be strictly partitioned across five isolated concurrency contexts so that heavy computer vision or BLE I/O never blocks UI rendering or control loop timing:
- **Main / UI Thread**: Dedicated exclusively to Jetpack Compose rendering, telemetry HUD updates, and touch calibration interactions at 60 Hz.
- **Camera Thread**: Dedicated background executor for CameraX frame delivery at 30 FPS.
- **Vision Thread**: Kotlin Coroutine `Dispatchers.Default` context for OpenCV ArUco detection and sub-pixel corner refinement (`CORNER_REFINE_SUBPIX`).
- **Control Thread**: Fixed-rate 20 Hz (50 ms) ticker executing homography projection, PID/Pure Pursuit math, and optical watchdog evaluation.
- **BLE Transport Thread**: Dedicated single-threaded I/O context managing GATT writes (`WRITE_TYPE_NO_RESPONSE`) at 10–20 Hz via a single-element overwrite queue that drops stale unsent commands in favor of the latest control output.

*Rationale*: Coupling camera analysis, PID ticking, or GATT callbacks onto a shared thread introduces jitter and backpressure stalls that violate real-time control guarantees.

### III. Floor-Plane Homography & Metric-Space Control
All navigation vectors, heading errors, cross-track errors, and arrival tolerances MUST be computed in homography-projected floor-plane coordinates $(x, y, \theta_{\text{floor}})$, never in raw camera pixel space $(u, v, \theta_{\text{px}})$:
- Both the detected marker centroid and its forward orientation vector MUST be projected through the $3 \times 3$ perspective matrix $H$ (`Imgproc.getPerspectiveTransform`) before computing ground heading $\theta_{\text{floor}}$.
- Floor calibration MUST support dynamic on-demand recalibration from the UI whenever the system is not actively driving, halting active navigation safely before unlocking the 4 corner handles.
- Calibrated quad coordinates MUST persist across application restarts and support explicit reset to default frame bounds.

*Rationale*: An overhead camera mounted at an oblique angle introduces perspective distortion where pixel distances and angles vary across the floor; accurate closed-loop steering requires metric ground-plane geometry.

### IV. Fail-Safe Hardware & Watchdog Guarantees (NON-NEGOTIABLE)
Because the Apitor Robot J lacks onboard obstacle or localization sensors, the host controller MUST enforce deterministic safety guards at all times:
- **State Machine Enforcement**: System transitions (`DISCONNECTED`, `CONNECTING`, `IDLE_UNSET`, `READY_CALIBRATED`, `NAVIGATING`, `TRACKING_LOST`, `ARRIVED`, `EMERGENCY_STOP`) MUST be governed by a single atomic `StateFlow` state machine that rejects invalid transitions (e.g., entering `NAVIGATING` without valid calibration and waypoints).
- **300 ms Optical Watchdog**: If the robot's ArUco marker is unobserved or out of calibrated bounds for > 300 ms during `NAVIGATING`, the controller MUST immediately transition to `TRACKING_LOST` and transmit zero motor effort (`PWM_L = 0, PWM_R = 0`).
- **3.0 s Escalation & Disconnect Halt**: If tracking is not re-acquired within 3.0 s, or if the BLE GATT connection drops mid-transit, the system MUST transition immediately to `EMERGENCY_STOP` / `DISCONNECTED` and zero all motor outputs.
- **Emergency Stop Override**: A persistent, high-contrast Emergency Stop button MUST remain accessible on screen to immediately transmit `PWM = [0, 0]` three consecutive times and lock autonomous motion until manually reset.

*Rationale*: Unchecked motor persistence during optical occlusion, boundary exit, or wireless dropout risks driving physical hardware into walls, obstacles, or people.

### V. Verification-First & Hardware-Decoupled Testability
Core domain logic MUST be decoupled from Android framework and physical hardware dependencies so that mathematical and state invariants are verifiable via automated unit tests prior to field runs:
- Homography projection, ArUco pose math, PID/Pure Pursuit steering with integral anti-windup and pivot-in-place divergence guards, Apitor BLE byte packet serialization/checksums, and state machine transitions MUST have deterministic unit test suites.
- Integration verification MUST validate camera-to-vision latency (< 25 ms), 20 Hz BLE throughput without `GATT_INSUFFICIENT_RESOURCES`, and 300 ms watchdog cutoff timing before autonomous point-to-point field testing.

*Rationale*: Debugging mathematical coordinate transforms, binary BLE payloads, or race conditions exclusively through live physical robot runs is slow, non-reproducible, and unsafe.

## System & Hardware Constraints

- **Target Platform & Toolchain**: Native Android application written in Kotlin (Java 11 bytecode target, `minSdk = 24`, `targetSdk = 37`), using Jetpack Compose for UI, AndroidX CameraX for video capture, OpenCV Android SDK (`DICT_4X4_50` / `DICT_6X6_250`) for vision, and Android BLE GATT APIs.
- **Hardware Protocol**: Apitor Robot J differential-drive communication over BLE GATT using `WRITE_TYPE_NO_RESPONSE`, throttled to a maximum dispatch rate of 20 Hz (50 ms minimum interval) with signed motor effort clamped to `[-100, +100]`.
- **Thermal & Resource Management**: The application MUST monitor device thermal state (`PowerManager.OnThermalStatusChangedListener` on API 29+) and mitigate `THERMAL_STATUS_SEVERE` or higher by dynamically reducing resolution (1080p to 720p), cropping detection ROI, or throttling analysis to 15 FPS. CPU wake locks MUST be released immediately when the app pauses or backgrounds.

## Development Workflow & Quality Gates

- **Spec-Driven Phased Delivery**: Implementation MUST follow the sequenced architecture phases (Environment/Domain Models → BLE Subsystem → Vision Pipeline → Homography & Recalibration → Motion Controller & State Machine → UI/Telemetry HUD → Field Integration).
- **Quality Gates**:
  1. All unit tests for coordinate math, PID control, state transitions, and BLE packet formatting MUST pass before enabling live hardware actuation in a phase.
  2. Native resource lifecycles (`ImageProxy`, OpenCV `Mat`, `BluetoothGatt`, coroutine scopes) MUST be audited in every code review for leak-free cleanup.
  3. Changes to control loop rates, safety timeouts (300 ms / 3.0 s), or state machine guards require explicit updates to the feature specification and acceptance test suite.

## Governance

This Constitution supersedes ad-hoc implementation shortcuts across all specifications, implementation plans, task lists, and source code within the repository.
- **Amendment Procedure**: Any modification to Core Principles, safety timeouts, or latency budgets MUST be documented via a pull request or constitution update that includes a rationale, a Sync Impact Report, and corresponding updates to affected specifications (`docs/spec.md` or feature specs).
- **Versioning Policy**: This document follows Semantic Versioning (`MAJOR.MINOR.PATCH`):
  - **MAJOR**: Removal or backward-incompatible redefinition of a Core Principle or mandatory safety guard.
  - **MINOR**: Addition of a new Core Principle, governance section, or materially expanded architectural constraint.
  - **PATCH**: Wording clarifications, formatting fixes, or non-semantic refinements.
- **Compliance Review**: Every `/speckit-plan`, `/speckit-tasks`, and `/speckit-implement` execution MUST verify compliance with these five Core Principles before marking deliverables complete.

**Version**: 1.0.0 | **Ratified**: 2026-11-06 | **Last Amended**: 2026-11-06
