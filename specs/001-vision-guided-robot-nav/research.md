# Phase 0 Research: Vision-Guided Robotics Controller

**Feature**: `001-vision-guided-robot-nav`
**Date**: 2026-11-06

## 1. Zero-Copy CameraX to OpenCV Grayscale Pipeline

- **Decision**: Use AndroidX CameraX `ImageAnalysis` configured with `AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY` ($1280 \times 960$), `STRATEGY_KEEP_ONLY_LATEST`, `OUTPUT_IMAGE_FORMAT_YUV_420_888`, and ultra-wide `0.5x` zoom (`cameraControl.setLinearZoom(0f)` plus `cameraInfo.zoomState` observer calling `cameraControl.setZoomRatio(0.5f.coerceIn(minZoomRatio, maxZoomRatio))` once the Camera2 session initializes its ultra-wide zoom bounds, placed in a dedicated upper viewport above the HUD so the floor under the camera is never covered), extracting `imageProxy.planes[0]` (the 8-bit luminance `Y` plane) directly into an OpenCV `Mat(height, width, CvType.CV_8UC1)` buffer with `try-finally` lifecycle management (`mat.release()` and `imageProxy.close()`).
- **Rationale**:
  - Fiducial marker detection (ArUco `DICT_4X4_50` / `DICT_6X6_250`) and sub-pixel corner refinement (`CORNER_REFINE_SUBPIX`) operate exclusively on single-channel 8-bit grayscale intensities.
  - Because `YUV_420_888` plane 0 is already an uncompressed grayscale luminance plane, reading its `ByteBuffer` directly avoids expensive YUV-to-RGBA color space conversion and eliminates `Bitmap` heap allocations on every 33.3 ms frame.
  - When the camera hardware pads rows (`rowStride > width`), copying row-by-row into a pre-allocated contiguous byte array or constructing a stepped sub-matrix keeps memory transfer under 3–5 ms at 1080p/720p, well within the 15 ms capture budget.
- **Alternatives Considered**:
  - `OUTPUT_IMAGE_FORMAT_RGBA_8888` with `Bitmap` conversion: Rejected because allocating and converting 8 MB RGBA buffers at 30 FPS triggers frequent garbage collection pauses and adds 12–20 ms latency per frame.
  - Camera2 API raw `ImageReader`: Rejected because CameraX `ImageAnalysis` provides lifecycle awareness, automatic sensor rotation metadata, and deterministic `STRATEGY_KEEP_ONLY_LATEST` backpressure out of the box.

## 2. OpenCV Android SDK & JVM-Testable Homography / Vision Architecture

- **Decision**: Integrate the official Maven Central OpenCV Android package (`org.opencv:opencv:4.10.0`) for runtime ArUco detection (`org.opencv.objdetect.ArucoDetector`) and perspective math, while encapsulating 2D projective homography math ($3 \times 3$ DLT/Gaussian solver and projective transformation) in a pure-Kotlin `HomographyMath` utility alongside the OpenCV `Imgproc.getPerspectiveTransform` adapter.
- **Rationale**:
  - `org.opencv:opencv:4.10.0` bundles native `.so` binaries for `arm64-v8a`, `armeabi-v7a`, `x86`, and `x86_64` directly via Gradle without requiring manual Android Studio SDK module imports.
  - Standard JUnit 4 unit tests (`./gradlew testDebugUnitTest`) execute on the host JVM where Android AAR `.so` libraries are not loaded by default. Providing a pure-Kotlin 8-DOF perspective solver (`HomographyMath`) verified to match `Imgproc.getPerspectiveTransform` to within $10^{-9}$ allows 100% of homography calibration, forward/inverse point projection, and heading vector transformation tests to execute rapidly on the JVM per Constitution Principle V.
- **Alternatives Considered**:
  - Running all math tests strictly as Android Instrumented Tests (`connectedAndroidTest`): Rejected because requiring a physical device or emulator for basic math, PID, and state machine unit tests violates Principle V (Hardware-Decoupled Testability) and slows CI/CD feedback.
  - BoofCV: Rejected because the project specification and constitution explicitly standardize on OpenCV ArUco dictionaries (`DICT_4X4_50`, `DICT_6X6_250`).

## 3. Multi-Threaded Execution & Conflated 20 Hz BLE Transport

- **Decision**: Partition runtime execution across five dedicated coroutine/executor contexts and use a conflated single-element command channel (`Channel.CONFLATED`) polled by a rate-limited 20 Hz BLE writer executing `BluetoothGatt.writeCharacteristic` with `BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE`.
- **Rationale**:
  - Isolating UI (Main thread, 60 Hz), Camera capture (CameraX executor, 30 FPS), Vision analysis (`Dispatchers.Default`, 30 FPS), Control loop (fixed 50 ms ticker coroutine, 20 Hz), and BLE I/O (single-thread executor, $\le 20\text{ Hz}$) ensures zero thread contention.
  - A conflated single-element channel guarantees that if the Android BLE stack takes slightly longer than 50 ms on a single write, intermediate PID outputs are overwritten by the freshest control calculation rather than building up a stale queue (`NFR-REL-01`).
  - Emergency Stop (`EMERGENCY_STOP`) bypasses normal rate throttling to immediately dispatch three consecutive `[0, 0]` stop frames.
- **Alternatives Considered**:
  - `WRITE_TYPE_DEFAULT` (acknowledged GATT writes): Rejected because waiting for link-layer GATT acknowledgments limits throughput to ~5–8 Hz on many Android chipsets and introduces unbounded round-trip latency spikes.
  - Unbuffered/FIFO command queues: Rejected because queued motor commands cause control phase lag and `GATT_INSUFFICIENT_RESOURCES` errors.

## 4. Closed-Loop Steering: PID + Cross-Track + Pivot-in-Place Hybrid

- **Decision**: Implement a unified 20 Hz trajectory controller operating on homography-projected ground coordinates $(x, y, \theta_{\text{floor}})$ that combines PID heading error control ($\Delta \theta$), cross-track distance correction ($e(t)$), integral anti-windup clamping ($\pm 30\%$), turn-dependent cruise deceleration, approach distance ramping ($D_{\text{ramp}}$), and an explicit pivot-in-place mode when $|\Delta \theta| > 90^\circ$ (releasing when $|\Delta \theta| \le 20^\circ$).
- **Rationale**:
  - Differential-drive Lego/Apitor robots exhibit non-linear friction and wheel slip on kitchen floors. Pure Pursuit alone struggles when initialized facing away from the target, whereas pure PID without cross-track feedback drifts parallel to the desired path segment $AB$.
  - Suppressing forward translation ($V_{\text{target}} = 0$) when $|\Delta \theta| > 90^\circ$ prevents wide sweeping arcs that could drive the robot outside the calibrated camera view before it aligns with Point B.
- **Alternatives Considered**:
  - Raw screen-pixel PID control: Prohibited by Constitution Principle III because oblique camera perspective warps scale and angles across the floor.
  - Constant-speed bang-bang steering: Rejected due to severe oscillation and target overshooting.

## 5. Calibration Persistence & Dynamic On-Demand Recalibration

- **Decision**: Persist the 4 normalized/pixel calibration quad corners and metric floor dimensions in Android `SharedPreferences` (backed by a repository interface `CalibrationRepository` with an in-memory fake for unit tests) and allow transitioning into calibration mode from any non-driving state (or automatically pausing active navigation first).
- **Rationale**:
  - `SharedPreferences` has zero external dependency overhead, loads synchronously on startup, and persists reliably across app restarts (`FR-013`).
  - Decoupling persistence via `CalibrationRepository` enables deterministic unit testing of startup restoration, on-demand recalibration, and reset flows.
- **Alternatives Considered**:
  - Room SQLite database: Overkill for storing 4 2D corner points and 2 metric dimensions.
