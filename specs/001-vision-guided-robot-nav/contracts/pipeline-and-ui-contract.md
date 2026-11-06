# Contract: Multi-Threaded Pipeline & UI Overlay Interfaces

**Feature**: `001-vision-guided-robot-nav`
**Date**: 2026-11-06

## 1. Concurrency & Thread Isolation Contract

| Context Name | Dispatcher / Executor | Upstream Input | Downstream Output | Budget / Rate |
|---|---|---|---|---|
| **Camera Context** | CameraX `SingleThreadExecutor` | Hardware Camera Sensor (`YUV_420_888`) | `ImageProxy` (Y-plane buffer) | $\ge 30\text{ FPS}$ ($\le 15\text{ ms}$ copy) |
| **Vision Context** | `Dispatchers.Default` | Y-plane luminance buffer | `StateFlow<DetectedMarker?>` | $\ge 30\text{ FPS}$ ($\le 25\text{ ms}$ detect) |
| **Control Context** | Fixed-rate 20 Hz Ticker (`Dispatchers.Default`) | `DetectedMarker?`, `HomographyCalibration`, `NavigationWaypoints` | `MotorCommand`, `TelemetrySnapshot` | $20\text{ Hz}$ ($\le 5\text{ ms}$ compute) |
| **BLE Context** | Dedicated Single-Thread I/O Dispatcher | Conflated `MotorCommand` channel | GATT `WRITE_TYPE_NO_RESPONSE` | $10\text{–}20\text{ Hz}$ ($\le 20\text{ ms}$ write) |
| **Main / UI Context**| `Dispatchers.Main` (Compose) | `StateFlow<TelemetrySnapshot>` | Operator Touch Intents (`ControllerIntent`) | $60\text{ Hz}$ VSYNC |

## 2. Internal Component Interfaces

```kotlin
interface MarkerDetector {
    fun detectMarker(
        lumaBytes: ByteArray,
        width: Int,
        height: Int,
        timestampMs: Long,
        roiPx: Rect? = null
    ): DetectedMarker?
}

interface HomographySolver {
    fun computeHomography(
        imageCornersPx: List<Point2D>,
        floorWidthMeters: Double,
        floorHeightMeters: Double
    ): HomographyCalibration

    fun imageToFloor(pointPx: Point2D, matrixH: DoubleArray): Point2D
    fun floorToImage(pointMeters: Point2D, inverseMatrixH: DoubleArray): Point2D
    fun transformHeading(centroidPx: Point2D, headingRadPx: Double, matrixH: DoubleArray): Double
}

interface BleTransportDriver {
    val connectionState: StateFlow<BleConnectionStatus>
    suspend fun startScanAndConnect(timeoutMs: Long = 10_000L): Boolean
    fun enqueueMotorCommand(command: MotorCommand)
    fun sendEmergencyStopBurst()
    fun disconnect()
}
```

## 3. Operator UI Intent Contract (`ControllerIntent`)

The Jetpack Compose UI layer communicates exclusively by dispatching strongly-typed intents to `ControllerViewModel`:

- `ConnectBleClicked` — Initiates BLE scan and GATT connection (`DISCONNECTED` $\to$ `CONNECTING`).
- `DisconnectBleClicked` — Closes GATT connection and halts motors.
- `ManualDriveChanged(leftPwm: Int, rightPwm: Int)` — Dispatches manual motor effort when in `IDLE_UNSET` or `READY_CALIBRATED` diagnostic mode.
- `ToggleRecalibrateClicked` — Pauses active navigation (if `NAVIGATING`), unlocks the 4 corner calibration handles on the camera overlay.
- `UpdateCalibrationHandle(index: Int, newPointPx: Point2D)` — Updates corner handle `0..3` position in real time during calibration.
- `ConfirmCalibrationClicked(floorWidthMeters: Double, floorHeightMeters: Double)` — Computes $H$, persists calibration, and locks handles.
- `ResetCalibrationClicked` — Resets 4 handles to default inset frame corners (`[0.15, 0.15]` to `[0.85, 0.85]`).
- `SetWaypointModeSelected(mode: WaypointSelectionMode)` — Arms screen tap to set `POINT_A` or `POINT_B`.
- `ScreenTappedForWaypoint(tapPointPx: Point2D)` — Projects tap point through $H$ into floor coordinates and assigns Point A or Point B (if within $[0, W] \times [0, H]$).
- `StartNavigationClicked` — Transitions `READY_CALIBRATED` $\to$ `NAVIGATING`.
- `PauseNavigationClicked` — Halts motors and transitions `NAVIGATING` $\to$ `READY_CALIBRATED`.
- `ResetNavigationClicked` — Clears active run accumulators and returns to `READY_CALIBRATED` / `IDLE_UNSET`.
- `EmergencyStopClicked` — **Immediate Priority Override**: Sends $3\times$ `[0, 0]` BLE burst and locks state in `EMERGENCY_STOP`.
- `AcknowledgeEmergencyStopClicked` — Releases `EMERGENCY_STOP` modal after operator confirmation.
