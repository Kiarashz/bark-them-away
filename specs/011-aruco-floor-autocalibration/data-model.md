# Phase 1 Data Model: ArUco Automatic Floor Calibration (`011-aruco-floor-autocalibration`)

**Date**: 2026-11-27  
**Spec**: [spec.md](spec.md)  
**Research**: [research.md](research.md)

## Domain Entities & Relationships

```text
CameraIntrinsics (fx, fy, cx, cy, D, frameW, frameH, source)
        │
        ▼
ArUcoCalibrationSample (1..3 samples, each averaged over 8 stationary frames)
        │
        ▼  [ArUcoFloorCalibrator + MarkerPoseEstimator]
AutoCalibrationResult (matrixH, inverseMatrixH, quality, reprojectionErrorPx, sampleCount, markerSizeCm)
        │
        ├── combined with ──▶ Safe Drive Boundary (4 convex imageCornersPx, decoupled from matrixH)
        ▼
HomographyCalibration (calibrationMode=ARUCO_AUTO, matrixH, inverseMatrixH, imageCornersPx,
                       safeBoundaryCornersMeters, markerSizeCm, sampleCount, quality, ...)
        │
        ├── persisted via ──▶ CalibrationStorage (Schema v2)
        ├── queried by ─────▶ RobotPose.isWithinBounds / OpticalWatchdog / Tap-to-Drive / Cat Auto-Target
        └── rendered by ────▶ CameraOverlayCanvas (0.5 m metric floor grid + 4 safe boundary handles)
```

---

### 1. `CalibrationMode` (Enum)
Identifies how the active `HomographyCalibration` was produced.

| Value | Meaning |
| :--- | :--- |
| `ARUCO_AUTO` | Metric floor plane solved automatically from 1..3 ArUco marker samples (`solvePnP`); safe drive boundary decoupled from `matrixH`. |
| `UNCALIBRATED_DEFAULT` | Placeholder uncalibrated state (before operator confirms ArUco auto-calibration or after `"Reset"` / legacy v1 upgrade). Autonomous navigation is blocked. |
| `LEGACY_RECTANGLE` | Retained solely for internal test compatibility / explicit legacy migration detection; never created by the production calibration UI. |

---

### 2. `IntrinsicsSource` (Enum) & `CameraIntrinsics` (Value Object)
Represents upright camera optical parameters aligned with `CameraFrameAnalyzer`'s upright output frame.

| Field | Type | Constraints / Validation |
| :--- | :--- | :--- |
| `fx` | `Double` | Must be `> 0.0` (focal length in upright image X pixels) |
| `fy` | `Double` | Must be `> 0.0` (focal length in upright image Y pixels) |
| `cx` | `Double` | Principal point X in upright image pixels (`0.0 < cx < frameWidthPx`) |
| `cy` | `Double` | Principal point Y in upright image pixels (`0.0 < cy < frameHeightPx`) |
| `distortionCoeffs` | `DoubleArray` | Size `0` or `5` (`[k1, k2, p1, p2, k3]`); default empty (zero distortion) |
| `frameWidthPx` | `Int` | Must be `> 0` |
| `frameHeightPx` | `Int` | Must be `> 0` |
| `source` | `IntrinsicsSource` | `FACTORY_CALIBRATED`, `SENSOR_GEOMETRY_ESTIMATE`, or `DEFAULT_FOV_ESTIMATE` |
| `activeZoomRatio` | `Float` | Active CameraX zoom ratio (e.g., `0.5f`) |

**Behavior**:
- `isEstimated: Boolean`: `source != IntrinsicsSource.FACTORY_CALIBRATED`.
- `scaledToFrame(newWidthPx: Int, newHeightPx: Int): CameraIntrinsics`: proportionally rescales `fx, fy, cx, cy` if analyzed frame resolution changes (e.g., under thermal downscaling from 1080p to 720p).

---

### 3. `ArUcoCalibrationSample` (Value Object)
Represents one verified stationary observation of the printed ArUco marker on the floor during calibration.

| Field | Type | Constraints / Validation |
| :--- | :--- | :--- |
| `markerId` | `Int` | Detected ArUco tag ID (`>= 0`) |
| `averagedCornersPx` | `List<Point2D>` | Exactly 4 clockwise upright corners `[c0, c1, c2, c3]` forming a strictly convex quad with max span `>= 20.0 px` |
| `centroidPx` | `Point2D` | Arithmetic mean of `averagedCornersPx` |
| `markerSizeMeters` | `Double` | Physical side length in meters (`0.02..1.00`, i.e., `2.0 cm..100.0 cm`) |
| `frameCount` | `Int` | Number of consecutive stationary frames averaged (`>= 1`, default `8`) |
| `maxCornerJitterPx` | `Double` | Max corner deviation across the burst (`>= 0.0`, must be `<= 4.0 px` to be accepted) |
| `capturedTimestampMs` | `Long` | Capture completion monotonic timestamp |

---

### 4. `CalibrationQuality` (Enum)
Human-readable calibration confidence tier surfaced in the calibration UI.

| Value | Criteria |
| :--- | :--- |
| `HIGH` | `reprojectionErrorPx <= 1.5` AND `(sampleCount >= 2 OR |planeNormalZ| >= 0.55)` AND `!intrinsics.isEstimated` |
| `MEDIUM` | `reprojectionErrorPx <= 3.5` AND `|planeNormalZ| >= 0.30` (or `intrinsics.isEstimated` with low reprojection error) |
| `LOW` | `reprojectionErrorPx in (3.5..6.0]` OR `|planeNormalZ| in [0.20..0.30)` — warns operator and suggests adding a 2nd/3rd sample |

*(Solutions with `reprojectionErrorPx > 6.0`, inverted plane `t_z <= 0.15 m`, or grazing angle `|planeNormalZ| < 0.20` are rejected outright rather than returned as `LOW`.)*

---

### 5. `HomographyCalibration` (Updated Core Domain Model)
Extends the existing `HomographyCalibration` while maintaining clean compatibility with downstream navigation and tests.

| Field | Type | Constraints / Notes |
| :--- | :--- | :--- |
| `imageCornersPx` | `List<Point2D>` | Exactly 4 strictly convex corners `[p0, p1, p2, p3]` defining the **Safe Drive Boundary (Keep-In Zone)** in upright image pixels (area `>= 1000.0 px²`). |
| `floorWidthMeters` | `Double` | Positive (`> 0.1 m`). In `ARUCO_AUTO` mode, reflects the computed metric bounding width of the safe drive boundary (for HUD display); never used to distort `matrixH`. |
| `floorHeightMeters` | `Double` | Positive (`> 0.1 m`). In `ARUCO_AUTO` mode, reflects the computed metric bounding height of the safe drive boundary (for HUD display). |
| `matrixH` | `DoubleArray` | 9-element row-major non-singular `3×3` matrix (`imagePx -> floorMeters`). In `ARUCO_AUTO` mode, derived strictly from ArUco 3D floor-plane calibration and **never modified by boundary handle drags**. |
| `inverseMatrixH` | `DoubleArray` | 9-element row-major `3×3` inverse matrix (`floorMeters -> imagePx`). |
| `calibrationMode` | `CalibrationMode` | Default `CalibrationMode.LEGACY_RECTANGLE` for existing constructor callers; `CalibrationMode.ARUCO_AUTO` for auto-calibrated instances; `CalibrationMode.UNCALIBRATED_DEFAULT` before confirmation. |
| `markerSizeCm` | `Double` | Physical marker side length in centimeters (`2.0..100.0`, default `10.0`). |
| `sampleCount` | `Int` | Number of ArUco floor samples used (`0..3`). |
| `reprojectionErrorPx` | `Double` | Mean corner reprojection residual in pixels (`>= 0.0`). |
| `quality` | `CalibrationQuality` | `HIGH`, `MEDIUM`, or `LOW`. |
| `calibratedFrameWidthPx` | `Int` | Upright image width at calibration time (default `0` if unspecified). |
| `calibratedFrameHeightPx` | `Int` | Upright image height at calibration time (default `0` if unspecified). |

**Derived Properties & Methods**:
- `isConfirmedAutoCalibrated: Boolean` → `calibrationMode == CalibrationMode.ARUCO_AUTO && sampleCount >= 1`
- `safeBoundaryCornersMeters: List<Point2D>` → `imageCornersPx.map { HomographyMath.imageToFloor(it, matrixH) }`
- `isImagePointInSafeBoundary(pointPx: Point2D): Boolean` → `HomographyMath.isPointInsideConvexQuad(pointPx, imageCornersPx)`
- `isFloorPointInSafeBoundary(pointMeters: Point2D): Boolean` → `HomographyMath.isPointInsideConvexQuad(pointMeters, safeBoundaryCornersMeters)`
- `withUpdatedSafeBoundary(newCornersPx: List<Point2D>): HomographyCalibration` → validates strict convexity of `newCornersPx`, recomputes display `floorWidthMeters`/`floorHeightMeters` from the bounding span of `newCornersPx` projected through the unchanged `matrixH`, and returns a copy with **identical `matrixH` and `inverseMatrixH`**.

---

### 6. `AutoCalibrationSessionState` (Transient UI & ViewModel State)
Holds the live state of an active full-screen calibration session (`ControllerViewModel.calibrationSession`).

| Field | Type | Default / Rules |
| :--- | :--- | :--- |
| `markerSizeInputText` | `String` | Persisted marker size formatted (e.g., `"10.0"`) |
| `parsedMarkerSizeCm` | `Double?` | Non-null iff valid finite number in `2.0..100.0` |
| `markerSizeError` | `String?` | Inline error message when `parsedMarkerSizeCm == null` |
| `isCapturingBurst` | `Boolean` | `true` while `CalibrationSampleCollector` is actively accumulating frames |
| `captureProgressFrames` | `Int` | `0..8` frames collected in the current burst |
| `captureTargetFrames` | `Int` | `8` |
| `samples` | `List<ArUcoCalibrationSample>` | `0..3` accepted floor samples in this session |
| `candidateCalibration` | `HomographyCalibration?` | Non-null once `>= 1` sample has produced a valid floor-plane solution |
| `isMarkerCurrentlyVisible` | `Boolean` | Reflects live `detectedMarker != null` |
| `intrinsicsWarning` | `String?` | Non-null when `CameraIntrinsics.isEstimated` is true |
| `statusMessage` | `String` | Real-time guidance, error feedback, or solved summary |
| `isErrorStatus` | `Boolean` | Visual styling flag for warnings/errors |

**State Transitions (Calibration Session)**:
1. `Enter Recalibrate`: Halt navigation & zero motors (`[0, 0]`); snapshot `preEditCalibration`; initialize `markerSizeInputText` from saved marker size; if existing calibration is `ARUCO_AUTO`, pre-populate `candidateCalibration` and safe boundary handles so the operator can either tweak the safe boundary or re-capture fresh samples.
2. `MarkerSizeChanged(text)`: Validate numeric value in `[2.0, 100.0]`; if valid, update `parsedMarkerSizeCm` (and persist preference); if invalid, set `markerSizeError` and disable `"Auto-Calibrate"` / `"Add Sample"`.
3. `AutoCalibrateClicked` / `AddSampleClicked`:
   - Guard: `parsedMarkerSizeCm != null`, `samples.size < 3`, not already capturing.
   - Start `CalibrationSampleCollector` burst (`8` frames, `3.0 s` timeout).
   - On each `onVisionFrameProcessed`: feed `DetectedMarker?` + `nowMs` into collector.
   - On burst **Failure** (timeout / no marker / jitter > 4 px / marker too small / too close to existing sample): set `isCapturingBurst = false`, `isErrorStatus = true`, `statusMessage = <actionable reason>`, preserve existing `samples`.
   - On burst **Success**: append sample to `samples`, invoke `ArUcoFloorCalibrator.calibrateFloor(...)`, update `candidateCalibration` (preserving current `editingCornersPx` safe boundary), update `statusMessage` with sample count (`1/3`, `2/3`, `3/3`), quality tier, and estimated floor span.
4. `UpdateCalibrationHandle(index, newPointPx)`: Clamp to frame bounds and update `editingCornersPx`. If `candidateCalibration != null` and `editingCornersPx` is strictly convex, call `candidateCalibration.withUpdatedSafeBoundary(editingCornersPx)` — **never modifying `matrixH`**.
5. `ResetCalibrationClicked`: Stop any active capture burst, clear `samples = emptyList()`, clear `candidateCalibration = null`, reset `editingCornersPx` to default `15%..85%` inset corners, clear persisted calibration (while keeping `markerSizeCm`), stay in full-screen calibration mode.
6. `ConfirmCalibrationClicked`:
   - Guard 1: `candidateCalibration != null` (at least 1 valid ArUco sample captured, or existing valid `ARUCO_AUTO` calibration).
   - Guard 2: `HomographyMath.isStrictlyConvexQuad(editingCornersPx)` is true.
   - Persist via `CalibrationRepository.saveAutoCalibration(...)`, set `isFloorCalibrated = true`, exit full-screen mode, transition state machine `IDLE_UNSET -> READY_CALIBRATED` if BLE connected.
7. `Cancel (ToggleRecalibrateClicked while recalibrating)`: Stop any capture burst, restore `preEditCalibration`, exit full-screen mode.

---

### 7. `RobotPose` (Minimal Additive Update)

| Field | Type | Change |
| :--- | :--- | :--- |
| `isWithinSafeBoundary` | `Boolean?` | **New optional field** (default `null`). When non-null, `isWithinBounds` returns `isWithinSafeBoundary`; when `null`, falls back to `normalizedPosition.x in 0.0..1.0 && normalizedPosition.y in 0.0..1.0` (preserving backward compatibility for existing unit tests). |

---

### 8. `StoredCalibrationData` (Persistence Schema v2)

| Key (`SharedPreferences`) | Type | Description |
| :--- | :--- | :--- |
| `schema_version` | `Int` | `2` for ArUco Auto-Calibration (`< 2` indicates legacy v1 rectangle calibration) |
| `has_saved_calibration` | `Boolean` | Whether a confirmed v2 calibration is stored |
| `calibration_mode` | `String` | `"ARUCO_AUTO"` |
| `matrix_h_0` .. `matrix_h_8` | `Long` | IEEE-754 `Double.toRawBits()` for lossless `3×3` `matrixH` storage |
| `corner_0_x` .. `corner_3_y` | `Float` | 4 safe drive boundary corners in upright image pixels |
| `marker_size_cm` | `Float` | Configured marker physical side length (`2.0..100.0`, persisted independently across resets) |
| `sample_count` | `Int` | `1..3` |
| `reprojection_error_px` | `Float` | Mean pixel reprojection error |
| `quality` | `String` | `"HIGH"`, `"MEDIUM"`, or `"LOW"` |
| `calibrated_frame_width_px` | `Int` | Frame width at calibration time |
| `calibrated_frame_height_px` | `Int` | Frame height at calibration time |
| `floor_width_meters` | `Float` | Estimated safe drive boundary width in meters |
| `floor_height_meters` | `Float` | Estimated safe drive boundary height in meters |
