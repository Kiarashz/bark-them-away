# Phase 0 Research: Automatic Cat Detection & Mode-Switched Point B Targeting

**Feature**: `004-cat-detection-auto-target`  
**Date**: 2026-11-07  
**Spec**: [spec.md](spec.md)

## Research Decisions

### 1. On-Device Cat Detection Engine & Model Architecture
- **Decision**: Introduce a hardware-decoupled `CatDetector` interface (`vision/CatDetector.kt`) backed by a quantized COCO SSD MobileNet V1 TensorFlow Lite model (`app/src/main/assets/ssd_mobilenet_v1.tflite`, ~4 MB) evaluated via `org.tensorflow:tensorflow-lite` (`Interpreter`), filtering specifically for the COCO `"cat"` class (confidence $\ge 0.45$) and excluding any bounding box that overlaps the robot's detected ArUco marker.
- **Rationale**:
  - Unlike frontal-face Haar cascades, a COCO SSD MobileNet V1 detector recognizes cats from overhead, oblique, side-profile, sitting, and walking postures (as well as test photos/videos of cats placed on the floor).
  - Quantized `uint8` SSD MobileNet V1 (`300x300` input) executes in $\sim 20\text{–}35\text{ ms}$ on Google Pixel 7 Pro CPU/NNAPI and requires only ~4 MB of APK asset storage with zero internet dependency.
  - Decoupling behind `CatDetector` allows deterministic JVM unit tests in `ControllerViewModel` and `CameraFrameAnalyzer` without requiring native TFLite/OpenCV runtime binaries on the host JVM.
- **Alternatives Considered**:
  - *OpenCV `CascadeClassifier` (`haarcascade_frontalcatface.xml`)*: Rejected as primary detector because an overhead ceiling/tripod camera views cats from above/oblique angles where frontal facial features are rarely visible.
  - *Cloud vision API*: Rejected because network round-trip latency ($> 300\text{ ms}$) violates real-time responsiveness and requires internet connectivity.

### 2. Dual-Stream Concurrency: Protecting 30 FPS ArUco Tracking Latency (< 80 ms)
- **Decision**: Keep the 30 FPS Y-plane ArUco marker detector on its dedicated fast coroutine path, and run `CatDetector` on an independent, conflated background coroutine (`AtomicBoolean` gate + minimum interval of `200 ms` / 5 Hz) that **only executes when `PointBTargetingMode == AUTO_CAT_DETECTION`**.
- **Rationale**: Constitution Principle I mandates $\le 80\text{ ms}$ end-to-end latency for robot pose tracking and 20 Hz PID control. Running cat inference asynchronously at 5 Hz on full-color (YUV-to-RGB downscaled `300x300`) frames only when Auto Mode is enabled ensures 0 ms impact in Manual Mode and zero frame-queue blocking on the ArUco tracking loop in Auto Mode.
- **Alternatives Considered**:
  - *Running cat detection synchronously inside the 30 FPS ArUco analyzer coroutine*: Rejected because adding 25–35 ms of neural network inference to every camera frame would halve the ArUco pose update rate and risk triggering the 300 ms optical loss watchdog.

### 3. Projecting Cat 2D Bounding Box to Ground Floor Coordinates & Jitter Deadband
- **Decision**:
  - Compute the cat's ground contact point in upright image pixel coordinates as the bottom-center of the bounding box (`Point2D(x = (left + right) / 2.0, y = bottom * 0.9 + top * 0.1)`) so perspective homography projection maps where the cat's paws/body rest on the floor.
  - Project that ground contact point through `HomographyMath.imageToFloor(groundPointPx, calibration.matrixH)` into floor coordinates $(X_{\text{cat}}, Y_{\text{cat}})$.
  - Apply a **$0.15\text{ m}$ ($15\text{ cm}$) retargeting deadband** (`CAT_RETARGET_DEADBAND_METERS = 0.15`): when **Point B** is already active in Auto Mode, only update `pointBMeters` (and re-anchor implied `pointAMeters` to the robot's current position) when the newly detected cat floor position shifts by $\ge 0.15\text{ m}$ from the current `pointBMeters` (or when `systemState != NAVIGATING`).
- **Rationale**: Bounding-box edges naturally fluctuate by a few pixels frame-to-frame. A $15\text{ cm}$ ground-plane deadband prevents resetting the PID controller's arrival tick counter and integral state on every inference tick while still immediately tracking a cat that walks to a new spot.
- **Alternatives Considered**:
  - *Updating Point B on every single cat detection frame without a deadband*: Rejected because continuous waypoint resets would reset `consecutiveArrivalTicks` and cause jerky steering oscillations.

### 4. Mode Switch Default & Transition Semantics
- **Decision**:
  - Define `enum class PointBTargetingMode { MANUAL, AUTO_CAT_DETECTION }` with default `MANUAL`.
  - Whenever `"Connect BLE"` is tapped (`ConnectBleClicked`), reset `targetingMode = PointBTargetingMode.MANUAL` per `FR-002`.
  - Provide a compact Material3 `Switch` (labeled `"Point B: Manual Tap"` vs. `"Point B: Auto (Cat)"`) in `TelemetryHudPanel`.
  - Switching from `AUTO_CAT_DETECTION` $\to$ `MANUAL` immediately stops auto-retargeting, halts active auto-navigation (`PWM = [0, 0]`), clears the auto-assigned `NavigationWaypoints`, and allows immediate manual floor taps.
  - While in `AUTO_CAT_DETECTION`, manual screen taps on the floor do not overwrite Point B and instead display: `"Auto (Cat) mode is active — switch to Manual mode to tap Point B on the screen."`
- **Rationale**: Satisfies `FR-001`–`FR-004` and `FR-010`, giving the operator a predictable switch between manual tap play and autonomous cat targeting.
