# UI & Vision Contract: Automatic Cat Detection & Mode-Switched Point B Targeting

**Feature**: `004-cat-detection-auto-target`  
**Date**: 2026-11-07

## 1. `ControllerIntent` Additions (`ui/ControllerIntent.kt`)

```kotlin
data class TargetingModeChanged(val mode: PointBTargetingMode) : ControllerIntent
```

- Dispatched when the operator toggles the **Manual / Auto (Cat)** switch in `TelemetryHudPanel`.
- Also note: `ConnectBleClicked` automatically resets `targetingMode` to `PointBTargetingMode.MANUAL` (`FR-002`).

---

## 2. `TelemetryHudPanel` Mode Switch Contract (`ui/TelemetryHudPanel.kt`)

- Displays a dedicated **Point B Targeting Mode** bar containing:
  - Mode label & status badge:
    - When `MANUAL`: `"Point B Mode: MANUAL (Tap Floor)"`
    - When `AUTO_CAT_DETECTION`: `"Point B Mode: AUTO (Cat Detection)"` + live cat detection status (`"Cat Locked"` vs `"Scanning for Cat..."`).
  - Material3 `Switch` (`checked = telemetry.targetingMode == PointBTargetingMode.AUTO_CAT_DETECTION`, `onCheckedChange = { enabled -> onIntent(ControllerIntent.TargetingModeChanged(if (enabled) AUTO_CAT_DETECTION else MANUAL)) }`).

---

## 3. `CameraOverlayCanvas` Cat Visualization Contract (`ui/CameraOverlayCanvas.kt`)

- When `telemetry.targetingMode == PointBTargetingMode.AUTO_CAT_DETECTION` and `detectedCat != null`:
  - Draws a high-contrast magenta/orange bounding box (`#FF6D00` / `#EA80FC`) around `detectedCat.boundingBoxPx`.
  - Draws the ground-contact anchor point at `detectedCat.groundContactPx`.
  - Renders a label above the bounding box: `"CAT %.0f%% • (%.2fm, %.2fm)".format(confidence * 100f, floorX, floorY)`.
- Continues rendering the red **Point B** target reticle (with $0.10\text{ m}$ arrival tolerance ring) and the trajectory line from implied **Point A** / robot centroid to **Point B**.

---

## 4. `CatDetector` Vision Contract (`vision/CatDetector.kt`)

```kotlin
fun interface CatDetector {
    fun detectCat(
        argbPixels: IntArray,
        width: Int,
        height: Int,
        timestampMs: Long,
        excludedMarkerCornersPx: List<Point2D>?
    ): DetectedCat?
}
```

- Runs asynchronously on `Dispatchers.Default` at up to 5 Hz (`minCatDetectionIntervalMs = 200L`) **only when `targetingMode == PointBTargetingMode.AUTO_CAT_DETECTION`**.
- Never blocks the 30 FPS Y-plane ArUco marker detector coroutine.
