# Interface & UI Contract: ArUco Automatic Floor Calibration (`011-aruco-floor-autocalibration`)

**Date**: 2026-11-27  
**Spec**: [spec.md](spec.md)  
**Data Model**: [data-model.md](data-model.md)

## 1. Marker Pose Estimation Contract (`MarkerPoseEstimator`)

Decouples native OpenCV `Calib3d.solvePnPGeneric(SOLVEPNP_IPPE_SQUARE)` from pure-Kotlin floor-plane math for deterministic JVM testing (Constitution Principle V).

```kotlin
data class PlanarPoseCandidate(
    val rotationMatrix3x3: DoubleArray, // Row-major 3x3 R in SO(3) mapping marker -> camera
    val translationMeters: DoubleArray, // 3-element t = [tx, ty, tz] in camera coordinates (meters)
    val reprojectionErrorPx: Double     // RMS pixel reprojection error across the 4 marker corners
)

fun interface MarkerPoseEstimator {
    /**
     * Estimates up to 2 rigid 6-DOF pose candidates (IPPE planar ambiguity pair) for a square
     * planar ArUco marker of physical side length [markerSizeMeters] given its 4 upright image
     * corners [cornersPx] ([c0=TL, c1=TR, c2=BR, c3=BL]) and upright [intrinsics].
     */
    fun estimateSquarePoseCandidates(
        cornersPx: List<Point2D>,
        markerSizeMeters: Double,
        intrinsics: CameraIntrinsics
    ): List<PlanarPoseCandidate>
}
```

**Invariants**:
- Implementations MUST return candidates sorted by ascending `reprojectionErrorPx`.
- `OpenCvMarkerPoseEstimator` MUST release every allocated OpenCV `Mat` inside `try-finally` blocks (Constitution Principle I).
- `PureKotlinPlanarPoseEstimator` MUST run on standard JVM with zero Android/OpenCV native calls.

---

## 2. Floor Plane Auto-Calibrator Contract (`ArUcoFloorCalibrator`)

Pure-Kotlin solver converting `1..3` `ArUcoCalibrationSample` captures + `CameraIntrinsics` + `safeBoundaryCornersPx` into a complete `HomographyCalibration` (`CalibrationMode.ARUCO_AUTO`).

```kotlin
sealed interface AutoCalibrationSolveResult {
    data class Success(
        val calibration: HomographyCalibration,
        val planeNormalCamera: DoubleArray, // Unit normal n facing camera (n_z < 0)
        val cameraHeightMeters: Double,     // Perpendicular camera distance to floor plane (> 0)
        val qualityWarning: String?         // Optional operator advisory (e.g., low angle / estimated intrinsics)
    ) : AutoCalibrationSolveResult

    data class Failure(
        val reason: String                  // Actionable user-facing message
    ) : AutoCalibrationSolveResult
}
```

**Guaranteed Properties**:
- Accepts `samples.size in 1..3`; rejects empty list or invalid marker sizes outside `2.0..100.0 cm`.
- Rejects physically implausible poses (`t_z <= 0.15 m`, `|n_z| < 0.20`, or `reprojectionErrorPx > 6.0 px`).
- For `samples.size in 2..3`, evaluates all $2^N$ IPPE pose combinations, selects the most coplanar/consistent combination, fits the 3D plane via $3 \times 3$ covariance eigendecomposition, and locks metric scale so mean projected marker edge length equals `markerSizeMeters`.
- Produces `matrixH` (`imagePx -> floorMeters`) and `inverseMatrixH` (`floorMeters -> imagePx`) anchored to a fixed floor origin independent of `safeBoundaryCornersPx`, guaranteeing `< 1e-6 m` metric drift when safe boundary handles move (`SC-005`).

---

## 3. Stability Burst Collector Contract (`CalibrationSampleCollector`)

Pure-Kotlin frame accumulator invoked on each `onVisionFrameProcessed` tick while `isCapturingBurst == true`.

```kotlin
sealed interface BurstCaptureUpdate {
    data class InProgress(val collectedFrames: Int, val targetFrames: Int) : BurstCaptureUpdate
    data class Completed(val sample: ArUcoCalibrationSample) : BurstCaptureUpdate
    data class Failed(val reason: String) : BurstCaptureUpdate
}
```

**Validation Rules**:
- Target frames: `8` consecutive valid detections.
- Timeout: `3_000 ms` from burst start (`FR-003`).
- Minimum marker span: `>= 20.0 px`.
- Stability threshold: max corner deviation from running mean `<= 4.0 px` (otherwise fails immediately with motion warning).
- Multi-spot distinctness (`existingSamples.isNotEmpty()`): centroid distance to every existing sample must be `>= 0.12 * hypot(frameWidthPx, frameHeightPx)` (otherwise fails without discarding prior samples).

---

## 4. Camera Intrinsics Contract (`Camera2IntrinsicsExtractor`)

Android CameraX/Camera2 interop adapter that resolves upright `CameraIntrinsics` for the active physical lens (including `0.5x` ultra-wide).

- **Inputs**: `Context` (`CameraManager`), active `CameraInfo` (`Camera2CameraInfo`), `activeZoomRatio: Float`, `rawWidthPx: Int`, `rawHeightPx: Int`, `rotationDegrees: Int`.
- **Output**: `CameraIntrinsics` in **upright** pixel coordinates matching `CameraFrameAnalyzer`'s emitted `(uprightWidth, uprightHeight)` frame.
- **Fallback Chain**:
  1. Active physical sub-camera (shortest focal length when `activeZoomRatio < 0.9f`) `LENS_INTRINSIC_CALIBRATION` + `LENS_DISTORTION` → `FACTORY_CALIBRATED`.
  2. Physical/logical `LENS_INFO_AVAILABLE_FOCAL_LENGTHS` + `SENSOR_INFO_PHYSICAL_SIZE` (adjusted for zoom ratio) → `SENSOR_GEOMETRY_ESTIMATE`.
  3. Default FOV pinhole estimate (`100°` ultra-wide / `68°` wide) → `DEFAULT_FOV_ESTIMATE`.

---

## 5. UI Intent & Full-Screen Auto-Calibration Contract

### New / Updated `ControllerIntent` Variants
```kotlin
sealed interface ControllerIntent {
    // Existing intents preserved...
    data object ToggleRecalibrateClicked : ControllerIntent
    data class UpdateCalibrationHandle(val index: Int, val newPointPx: Point2D) : ControllerIntent
    data object ResetCalibrationClicked : ControllerIntent

    // New ArUco Auto-Calibration intents:
    data class MarkerSizeCmChanged(val inputText: String) : ControllerIntent
    data object AutoCalibrateClicked : ControllerIntent
    data object AddCalibrationSampleClicked : ControllerIntent
    data object ConfirmAutoCalibrationClicked : ControllerIntent

    // Retained overloaded / default compatibility if needed for legacy test calls:
    data class ConfirmCalibrationClicked(
        val floorWidthMeters: Double = 2.0,
        val floorHeightMeters: Double = 1.5
    ) : ControllerIntent
}
```

### Full-Screen `CalibrationOverlayBar` Layout Contract
Rendered at the bottom of the full-screen camera preview while `telemetry.isRecalibrating == true` (hiding `TelemetryHudPanel`, preserving `003` SC-001/SC-002):
1. **Status & Quality Row**:
   - Live ArUco detection badge (`"Tag #0 Detected"` green vs `"Place ArUco Tag in View"` amber).
   - Sample counter & quality badge when `samples.isNotEmpty()` (e.g., `"Samples: 1/3 • Quality: HIGH • Zone ~2.4m × 1.8m"`).
   - Actionable status/error text (burst progress `"Capturing steady marker (4/8)..."`, warnings, or `"Adjust cyan handles to fence safe drive zone, or tap Confirm."`).
2. **Marker Size + Capture Row**:
   - Compact numeric field `"Marker (cm)"` (default `10.0`, inline validation error if outside `2.0..100.0`).
   - Primary capture button:
     - When `samples.isEmpty()`: **`Auto-Calibrate`** (enabled when `parsedMarkerSizeCm != null && !isCapturingBurst`).
     - When `samples.size in 1..2`: **`Add Sample (N/3)`** (enabled when `parsedMarkerSizeCm != null && !isCapturingBurst`).
     - When `samples.size == 3`: disabled **`Max 3/3`**.
3. **Action Row**:
   - **`Reset`**: Clears captured samples, clears saved calibration, restores default `15%..85%` inset safe boundary handles, stays in full-screen calibration mode.
   - **`Cancel`**: Discards unsaved session edits, restores `preEditCalibration`, exits full-screen calibration mode.
   - **`Confirm`**: Enabled only when `candidateCalibration != null && isSafeBoundaryConvex`. Persists auto-calibration + safe boundary, exits full-screen calibration mode, transitions connected BLE session to `READY_CALIBRATED`.

### `CameraOverlayCanvas` Visual Contract
- **Perspective-Aligned `0.5 m` Metric Floor Grid** (rendered while `isRecalibrating && candidateCalibration != null`):
  - Projects true `0.5 m` spaced floor lines `(x = k * 0.5 m)` and `(y = k * 0.5 m)` through `candidateCalibration.inverseMatrixH` into screen coordinates (clipped to the visible image frame), giving operators immediate visual proof that the floor plane is flat and true-to-scale.
  - Renders small markers for already-captured sample centroids (`#1`, `#2`, `#3`) so the operator can easily see where previous spots were sampled during multi-spot refinement.
- **Decoupled Safe Drive Boundary Overlay** (rendered in both full-screen calibration and normal view):
  - 4 draggable handles `B0..B3` in full-screen calibration mode (locked thin cyan polygon in normal mode).
  - Corner labels show true auto-calibrated metric coordinates `(x.xxm, y.yym)` when auto-calibrated, or `"B0".."B3"` before auto-calibration completes.
  - Turns red with validation warning if dragged into a concave, self-intersecting, or degenerate (`< 1000 px²`) shape.
- **Viewport Consistency**: All metric grid points, sample markers, and safe boundary handles pass exclusively through `CameraViewportMapper` (`FIT_CENTER`), guaranteeing zero visual drift between full-screen and split-screen views (`FR-011`, `SC-006`).

---

## 6. Storage & Legacy Migration Contract (`CalibrationStorage` v2)

```kotlin
data class StoredCalibrationData(
    val schemaVersion: Int = SCHEMA_VERSION_V2,
    val calibrationMode: CalibrationMode = CalibrationMode.ARUCO_AUTO,
    val cornersPx: List<Point2D>,               // Safe drive boundary 4 corners
    val matrixH: DoubleArray? = null,           // 9 doubles (required for v2 ARUCO_AUTO)
    val floorWidthMeters: Double,
    val floorHeightMeters: Double,
    val markerSizeCm: Double = DEFAULT_MARKER_SIZE_CM,
    val sampleCount: Int = 1,
    val reprojectionErrorPx: Double = 0.0,
    val quality: CalibrationQuality = CalibrationQuality.MEDIUM,
    val calibratedFrameWidthPx: Int = 0,
    val calibratedFrameHeightPx: Int = 0
)
```

- **Legacy v1 Upgrade**: If `SharedPreferences` contains `has_saved_calibration == true` with `schema_version < 2`, `CalibrationRepository.loadCalibrationWithMigrationStatus()` clears the obsolete v1 rectangle calibration keys, preserves default `markerSizeCm = 10.0`, and reports `wasLegacyCleared = true` so the ViewModel enters an uncalibrated state with an upgrade prompt rather than crashing or navigating on legacy `2.0 m × 1.5 m` scale.
- **Navigation Gate**: When `isFloorCalibrated == false` (fresh install, after `"Reset"`, or after legacy v1 migration), tapping the screen in Manual Mode or detecting a cat in Auto Mode MUST NOT dispatch robot motion and MUST display `"Floor not calibrated — tap 'Recalibrate Floor' and run Auto-Calibrate first."` (while manual diagnostic sliders and cat repellent audio continue working per existing safety rules).
