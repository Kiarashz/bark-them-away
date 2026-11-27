# Phase 0 Research: ArUco Automatic Floor Calibration (`011-aruco-floor-autocalibration`)

**Date**: 2026-11-27  
**Spec**: [spec.md](spec.md)

## Research Decisions & Technical Rationale

### 1. Planar Square Pose Estimation Strategy (`solvePnP` IPPE_SQUARE + Hardware-Decoupled Pure-Kotlin Solver)

- **Decision**: Define a hardware-decoupled `MarkerPoseEstimator` interface in `homography/` with two implementations:
  1. **Production Android runtime**: `OpenCvMarkerPoseEstimator` wrapping OpenCV 4.10.0 `Calib3d.solvePnPGeneric(..., Calib3d.SOLVEPNP_IPPE_SQUARE)` with camera intrinsics $K$ and optional radial/tangential distortion coefficients $D$, explicitly releasing every native `Mat` / `MatOfPoint2f` / `MatOfPoint3f` / `MatOfDouble` inside `try-finally` blocks (Constitution Principle I).
  2. **Deterministic JVM fallback / test runtime**: `PureKotlinPlanarPoseEstimator` computing rigid 6-DOF pose $(R, t)$ directly from $K^{-1} H_{\text{marker}}$ with SVD/Gram-Schmidt $SO(3)$ orthonormalization and Gauss-Newton reprojection refinement (zero JNI dependencies, 100% JVM-testable per Constitution Principle V).
- **Rationale**:
  - A square ArUco marker of physical side length $L$ meters defines 4 coplanar 3D object points: $(-L/2, -L/2, 0)$, $(+L/2, -L/2, 0)$, $(+L/2, +L/2, 0)$, $(-L/2, +L/2, 0)$ (matching OpenCV `SOLVEPNP_IPPE_SQUARE`'s exact expected corner ordering `[TL, TR, BR, BL]` in counter-clockwise/clockwise camera frame).
  - Unlike an unconstrained 8-DOF 4-corner homography fit directly to a small 40–80 px marker (which introduces severe projective skew and anisotropic scale error when extrapolated across a 2–4 m room), rigid 6-DOF pose estimation enforces $R \in SO(3)$ (`r1 ⊥ r2`, `‖r1‖ = ‖r2‖ = 1`), removing shear and scale distortion.
  - `SOLVEPNP_IPPE_SQUARE` specifically solves planar squares analytically and returns up to 2 pose solutions (`rvecs`, `tvecs`, `reprojErr`) representing the planar pose ambiguity, enabling deterministic ambiguity resolution across single-spot plausibility checks and multi-spot coplanarity scoring.
- **Alternatives Considered**:
  - *Raw 4-corner `getPerspectiveTransform` on a single marker*: Rejected because 0.5 px corner noise on a 50 px marker causes >25% scale/tilt error 1.5 m away.
  - *ARCore plane detection*: Rejected because ARCore SLAM requires physical phone movement (breaks stationary overhead mount) and binds to the `1.0x` main camera instead of the app's `0.5x` ultra-wide lens.
  - *ChArUco calibration board*: Rejected because requiring users to print and carry a multi-marker checkerboard adds unnecessary hardware friction when the robot already carries an ArUco marker.

---

### 2. Camera2 Intrinsics Extraction for Stationary `0.5x` Ultra-Wide Overhead Camera

- **Decision**: Introduce `CameraIntrinsics` (pure Kotlin value object: `fx`, `fy`, `cx`, `cy`, `distortionCoeffs`, `frameWidthPx`, `frameHeightPx`, `source: IntrinsicsSource`) and an Android `Camera2IntrinsicsExtractor` bound via CameraX `Camera2CameraInfo` + `CameraManager`:
  1. **Physical ultra-wide sub-camera resolution**: On logical multi-camera devices (API 28+, e.g., Google Pixel), when active zoom ratio `< 0.9f` (the app's `0.5x` ultra-wide target), query `CameraCharacteristics.getPhysicalCameraIds()` (or `CaptureResult.LOGICAL_MULTI_CAMERA_ACTIVE_PHYSICAL_ID` on API 29+) and select the physical back sub-camera with the shortest focal length (`LENS_INFO_AVAILABLE_FOCAL_LENGTHS`).
  2. **Primary source (`FACTORY_CALIBRATED`)**: Read `LENS_INTRINSIC_CALIBRATION` (`[fx, fy, cx, cy, s]`) and `LENS_DISTORTION` (`[k1, k2, k3, p1, p2]`) defined in `SENSOR_INFO_ACTIVE_ARRAY_SIZE`, scale uniformly (accounting for any center-crop between active array aspect ratio and raw `ImageAnalysis` `4:3` buffer dimensions), adjust focal length if effective digital zoom `> 1.0`, and rotate `(fx, fy, cx, cy)` into **upright image coordinates** using the exact same `rotationDegrees` (`0/90/180/270`) mapping as `ArUcoPoseExtractor.rotatePointToUpright`.
  3. **Secondary fallback (`SENSOR_GEOMETRY_ESTIMATE`)**: If `LENS_INTRINSIC_CALIBRATION` is absent or all-zero, estimate pinhole intrinsics from `LENS_INFO_AVAILABLE_FOCAL_LENGTHS[0]` and `SENSOR_INFO_PHYSICAL_SIZE`, scaling by active `zoomRatio` relative to `1.0f` when no physical ultra-wide sub-camera is exposed, and flag `source = SENSOR_GEOMETRY_ESTIMATE` so the UI displays a gentle precision warning recommending multi-spot refinement.
  4. **Final fallback (`DEFAULT_FOV_ESTIMATE`)**: If neither is readable, assume a conservative ultra-wide/wide horizontal FOV (`100°` at `zoom <= 0.7f`, `68°` otherwise) centered at `(frameW / 2, frameH / 2)` with zero distortion and emit a clear warning.
- **Rationale**:
  - CameraX `ImageAnalysis` operates in raw sensor orientation and `CameraFrameAnalyzer` rotates detected marker corners into upright coordinates (`uprightWidth × uprightHeight`). Transforming intrinsics cleanly into upright pixel coordinates keeps all downstream math (`ArUcoFloorCalibrator`, `HomographyMath`, `CameraOverlayCanvas`) in one unified coordinate space with zero orientation mismatches.
  - Handling physical sub-cameras explicitly avoids the classic Android bug where reading `LENS_INTRINSIC_CALIBRATION` from the logical camera returns `1.0x` main-lens focal length while the camera is actually streaming from the `0.5x` ultra-wide sensor (which would cause a ~2× metric scale error!).
- **Alternatives Considered**:
  - *Hardcoded focal length / FOV*: Rejected because focal length varies ~2× across `0.5x` vs `1.0x` lenses and across Android phone models, which would violate `SC-003` (`±8%` metric distance accuracy).
  - *User-run checkerboard camera calibration*: Rejected as excessive setup friction.

---

### 3. Unified 3D Floor Plane → 3×3 Metric Homography Projection (`matrixH` / `inverseMatrixH`)

- **Decision**: Project the solved 3D floor plane $(\mathbf{n}, d)$ directly into an exact $3 \times 3$ projective homography pair (`matrixH`: image px → floor meters, `inverseMatrixH`: floor meters → image px) using a camera-aligned orthonormal floor basis $(\mathbf{e}_x, \mathbf{e}_y, \mathbf{O}_{\text{floor}})$:
  - Floor plane equation in camera coordinates: $\mathbf{n} \cdot \mathbf{P} = d$ with $\mathbf{n}$ oriented toward the camera ($n_z < 0$) and $d = \mathbf{n} \cdot \mathbf{t}_{\text{anchor}} < 0$ (so camera is on the positive side of the floor at height $h = -d > 0$).
  - Orthonormal floor axes aligned to image right (`+X`) and image down (`+Y`):
    $$\mathbf{e}_x = \text{normalize}\big((1, 0, 0) - ((1, 0, 0) \cdot \mathbf{n})\mathbf{n}\big), \quad \mathbf{e}_y = \text{normalize}(\mathbf{n} \times \mathbf{e}_x) \text{ (flipped if } e_{y,y} < 0\text{)}$$
  - Fixed floor origin $\mathbf{O}_{\text{floor}}$: Intersect the ray through the frame's top-left reference point `(0.15 * frameW, 0.15 * frameH)` (or image center shifted by a fixed offset if that ray is near-horizon) with the floor plane **once at solve time**, locking $\mathbf{O}_{\text{floor}}$ independently of any later safe-boundary handle edits.
  - Floor-to-image projective matrix:
    $$H_{\text{floor}\to\text{img}} = K \cdot \begin{bmatrix} \mathbf{e}_x & \mathbf{e}_y & \mathbf{O}_{\text{floor}} \end{bmatrix}, \quad H_{\text{img}\to\text{floor}} = H_{\text{floor}\to\text{img}}^{-1}$$
- **Rationale**:
  - Mathematically exact for any planar floor in pinhole camera coordinates: every 2D pixel $(u, v)$ maps via $H_{\text{img}\to\text{floor}}$ to its true 3D ray–plane intersection $(x, y)$ in meters!
  - Preserves **100% compatibility** with `HomographyMath.imageToFloor`, `HomographyMath.floorToImage`, `HomographyMath.transformHeading`, `PidMotionController`, and `ClosedLoopNavigationCoordinator`—meaning **zero added latency** on the 30 FPS / 20 Hz real-time pipeline (Constitution Principle I & III).
  - Because $\mathbf{O}_{\text{floor}}$ and $H_{\text{img}\to\text{floor}}$ are locked at auto-calibration solve time, dragging the safe drive boundary handles later produces **literally `0.0 mm` drift** in metric floor coordinates (`SC-005`).
- **Alternatives Considered**:
  - *Re-running 3D ray-plane intersections on every 20 Hz control tick*: Unnecessary; multiplying by a $3 \times 3$ homography matrix is algebraically identical to pinhole ray-plane intersection while reusing all existing tested code.
  - *Anchoring origin to `safeBoundaryCornersPx[0]`*: Rejected because dragging corner `P0` would shift the metric coordinate origin and violate `SC-005`.

---

### 4. Multi-Spot Refinement (`1..3` Samples) & Planar Ambiguity Resolution

- **Decision**: Support `1` to `3` spatially distinct `ArUcoCalibrationSample` captures in a calibration session:
  - **1 sample**: Run `MarkerPoseEstimator` to obtain up to 2 IPPE pose candidates. Select the physically plausible candidate (`t_z > 0.15 m`, normal facing camera `n_z < -0.15`, lowest pixel reprojection error). Reject if `reprojectionErrorPx > 6.0` or grazing angle `|n_z| < 0.2` (near-edge-on).
  - **2–3 samples**: For each sample $k \in \{1..N\}$, collect its 1–2 pose candidates. Evaluate all $2^N$ combinations (at most $2^3 = 8$ combinations, taking `< 0.1 ms` in Kotlin!):
    - For each combination, gather all $4N$ 3D marker corner points in camera space, fit the best-fit 3D plane $(\mathbf{n}, d)$ via closed-form $3 \times 3$ covariance Jacobi eigendecomposition (smallest eigenvector = plane normal $\mathbf{n}$, $d = \mathbf{n} \cdot \bar{\mathbf{P}}$), and score the combination by `planeResidualMeters + normalDispersionWeight + reprojectionErrorWeight`.
    - Select the best combination, refine the plane scale $d$ so that the mean projected side length across all $4N$ marker edges equals the exact physical side length $L$ (guaranteeing metric scale accuracy even if individual sample depths have slight noise), and re-verify reprojection & scale error across all samples.
  - **Distinct-spot guard**: Reject `"Add Sample"` if the new marker centroid is closer than `12%` of the frame diagonal to any previously collected sample centroid (preserving prior samples and prompting the operator to move the marker further away).
- **Rationale**:
  - Checking all $\le 8$ IPPE combinations against 3D coplanarity across 2–3 spots completely eliminates the single-marker IPPE tilt flip ambiguity—the #1 failure mode of single-marker planar pose estimation on small markers—while keeping the math 100% deterministic, closed-form, fast (`< 1 ms`), and pure Kotlin.
- **Alternatives Considered**:
  - *Requiring 3 samples before Confirm is enabled*: Rejected because `US1` and `US3` require 1-tap instant confirmation with optional 2nd/3rd refinement.
  - *Iterative Levenberg-Marquardt bundle adjustment across samples*: Overkill for 1–3 samples; exhaustive $2^N \le 8$ IPPE combination + covariance plane fit + closed-form scale lock achieves sub-percent precision in `< 1 ms`.

---

### 5. Stability Capture Burst (`CalibrationSampleCollector`)

- **Decision**: Implement a pure-Kotlin `CalibrationSampleCollector` fed on each vision frame while a capture burst is active:
  - Collects `TARGET_BURST_FRAMES = 8` valid frames within `CAPTURE_TIMEOUT_MS = 3_000L` (at 30 FPS completes in `~270 ms`, well under the 3-second FR-003 ceiling).
  - Validates each frame: consistent `marker.id`, minimum marker span `>= 20.0 px` (rejects tiny noisy blobs), and corner stability (max Euclidean deviation of any corner from the running burst mean `<= 4.0 px`; if exceeded, aborts the burst immediately with a clear `"Marker moved during capture — hold steady and try again"` error).
  - Averages the 4 sub-pixel corners across the 8 frames to reduce corner localization noise by $\approx 2.8\times$.
- **Rationale**:
  - Single-frame corner jitter on `0.5x` ultra-wide streams can be `0.5–1.5 px`, which disproportionately perturbs `solvePnP` tilt estimation. Averaging 8 stationary frames takes `< 0.3 s` and yields dramatically steadier floor grids and scale accuracy.
- **Alternatives Considered**:
  - *Single-frame instant snapshot*: Too sensitive to motion blur and frame-to-frame corner jitter.
  - *Long 30-frame burst*: Feels sluggish (~1–2 seconds) and increases chance of hand/robot bump.

---

### 6. Decoupled Safe Drive Boundary Containment & Backwards-Compatible Watchdog Integration

- **Decision**: Add `HomographyMath.isPointInsideConvexQuad(point: Point2D, quadCorners: List<Point2D>): Boolean` and store `safeBoundaryCornersPx` (4 convex corners in image space) + derived `safeBoundaryCornersMeters` (projected through `matrixH`) on `HomographyCalibration`.
  - Provide helper methods on `HomographyCalibration`:
    - `isImagePointInSafeBoundary(pointPx: Point2D): Boolean`
    - `isFloorPointInSafeBoundary(pointMeters: Point2D): Boolean`
    - `withUpdatedSafeBoundary(newCornersPx: List<Point2D>): HomographyCalibration` — returns a copy with updated `safeBoundaryCornersPx` and updated bounding-box `floorWidthMeters`/`floorHeightMeters` while keeping `matrixH` and `inverseMatrixH` **bitwise identical** (`SC-005`).
  - Update `RobotPose` with an explicit `val isWithinSafeBoundary: Boolean? = null` property so `isWithinBounds` evaluates `isWithinSafeBoundary ?: (normalizedPosition.x in 0.0..1.0 && normalizedPosition.y in 0.0..1.0)`.
    - `ControllerViewModel` and `PoseSmoother` evaluate `activeCal.isFloorPointInSafeBoundary(filteredPos)` and populate `isWithinSafeBoundary`.
    - `OpticalWatchdog` checks `latestPose.isWithinBounds` unchanged — immediately preserving `100%` out-of-bounds emergency stop enforcement for any irregular convex safe drive boundary while keeping all existing `OpticalWatchdogTest` unit tests passing!
  - In `ControllerViewModel`:
    - Tap-to-drive (`handleScreenTappedForWaypoint`) checks `activeCal.isImagePointInSafeBoundary(tapPointPx)` (and `activeCal.isFloorPointInSafeBoundary(projectedMeters)`).
    - Auto cat targeting (`onCatDetectionProcessed`) checks `activeCal.isFloorPointInSafeBoundary(catFloorPos)`.
- **Rationale**:
  - Cleanly decouples safe-zone containment from `[0..W] × [0..H]` axis-aligned rectangular coordinates without breaking `OpticalWatchdog`, `PidMotionController`, or existing unit tests.
- **Alternatives Considered**:
  - *Recomputing `matrixH` when handles move*: Explicitly forbidden by `FR-007` and `SC-005`.
  - *N-vertex arbitrary polygon editor*: Spec (`FR-007`, `FR-008`, `US2`) explicitly specifies keeping the 4 draggable boundary handles (convex 4-corner polygon) for fast, uncluttered touch UX on mobile screens.

---

### 7. Calibration Storage Schema v2 & Safe Legacy v1 Upgrade Handling

- **Decision**: Upgrade `CalibrationStorage` / `SharedPreferencesCalibrationStorage` to `SCHEMA_VERSION = 2`:
  - Persist `schema_version = 2`, `calibration_mode = "ARUCO_AUTO"`, full IEEE-754 `Double` bits (`putLong(v.toRawBits())`) for all 9 elements of `matrixH`, the 4 `safeBoundaryCornersPx` coordinates, `marker_size_cm`, `sample_count`, `reprojection_error_px`, `calibrated_frame_width_px`, `calibrated_frame_height_px`, and `estimated_width_meters`/`estimated_height_meters`.
  - **Legacy v1 detection (`FR-012`)**: When `has_saved_calibration == true` and `schema_version < 2` (old v1 `2.0 m × 1.5 m` rectangle calibration), `load()` clears the incompatible v1 keys and returns a `LegacyUpgradeDetected` signal (or `wasLegacyCleared = true`) so `ControllerViewModel` initializes uncalibrated (`isFloorCalibrated = false`), blocks autonomous navigation safely, and displays a clear prompt directing the operator to tap `"Recalibrate Floor"` and run ArUco Auto-Calibration.
  - Also persist `marker_size_cm` independently across resets so the operator does not have to re-type their printed marker size every time they tap `"Reset"`.
- **Rationale**:
  - Storing `matrixH` entries as 64-bit `Double` raw bits prevents precision corruption in projective perspective terms `h6, h7` (~`1e-4`), guaranteeing exact restoration across app restarts (`SC-006`).
  - Explicitly detecting and clearing legacy v1 calibrations satisfies `FR-012` cleanly without crashing or misleadingly navigating with unmeasured `2.0 m × 1.5 m` scale.
- **Alternatives Considered**:
  - *Silently keeping v1 rectangle calibrations active*: Rejected because it violates `FR-001` and `FR-012` and risks silently mis-scaled navigation after upgrade.
