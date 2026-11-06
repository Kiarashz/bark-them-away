# Quickstart & Validation Guide: Vision-Guided Robotics Controller

**Feature**: `001-vision-guided-robot-nav`
**Date**: 2026-11-06

## 1. Prerequisites & Environment

- **JDK**: Java 17+ (configured via Gradle toolchain / Android Studio Embedded JDK; compiles to Java 11 target bytecode).
- **Android SDK**: API Level 37 (`compileSdk = 37`, `minSdk = 24`).
- **Hardware (for field validation)**:
  - Android smartphone (API 29+ recommended for thermal listener support) mounted overhead overlooking a planar indoor floor area.
  - Apitor Robot J (differential drive) with a flat ArUco marker (`DICT_4X4_50`, ID `0`) mounted on top with top edge `[c0 -> c1]` aligned with forward travel.

## 2. Automated Verification Commands (Hardware-Decoupled Gate)

Per Constitution Principle V, all domain math, BLE packet formatting, PID control, and state machine transitions MUST pass JVM unit tests prior to hardware field runs:

```powershell
# Run the complete JVM unit test suite (Homography, ArUco Pose Math, PID Controller, BLE Serializer, State Machine)
.\gradlew.bat testDebugUnitTest

# Assemble the debug APK to verify resource linking, Compose compilation, and manifest permissions
.\gradlew.bat assembleDebug
```

**Expected Outcome**: `BUILD SUCCESSFUL` with 100% passing unit tests covering:
- `BlePacketSerializerTest` (header `0xAB, 0xCD`, signed two's complement motor speeds, XOR checksum).
- `HomographyMathTest` (4-point perspective matrix $H$ computation, forward/inverse coordinate projection, ground heading vector transformation, dynamic recalibration updates).
- `ArUcoPoseExtractorTest` (centroid extraction, top-edge heading angle $\theta_{\text{px}}$, EMA pose smoothing).
- `PidMotionControllerTest` (heading error $\Delta \theta$, cross-track error $e(t)$, pivot-in-place for $|\Delta \theta| > 90^\circ$, integral anti-windup $\pm 30\%$, approach deceleration ramp, differential PWM clamping `[-100, +100]`).
- `SystemStateMachineTest` (guard conditions, 300 ms optical loss $\to$ `TRACKING_LOST`, 3.0 s escalation $\to$ `EMERGENCY_STOP`, out-of-bounds stop, E-Stop $3\times$ zero burst).

## 3. Slice-by-Slice Field Validation Scenarios

1. **Slice 1 (P1) — BLE Connection, Manual Drive & E-Stop**:
   - Launch app, tap **Connect**, verify connection to Apitor Robot J completes within 10 s (`IDLE_UNSET`).
   - Use manual diagnostic sliders to test left/right motor actuation.
   - Tap the red **EMERGENCY STOP** button; verify robot halts immediately and UI locks into the E-Stop modal until reset.
2. **Slice 2 (P2) — Live Overhead Visual Tracking**:
   - Place the robot's ArUco tag in the camera view; verify the green bounding box, tag ID label, center dot, and forward heading arrow track the robot smoothly at $\ge 30\text{ FPS}$ on the HUD.
3. **Slice 3 (P3) — Interactive Floor Calibration & Recalibration**:
   - Tap **Recalibrate Floor**, drag the 4 corner handles $(p_0 \dots p_3)$ to the corners of a measured rectangular floor zone (e.g., $2.0\text{ m} \times 1.5\text{ m}$), and tap **Confirm Calibration**.
   - Restart the app and confirm the calibrated quad persists.
4. **Slice 4 (P4) — Autonomous Point-to-Point Navigation**:
   - Tap **Set Point A** and tap the robot's starting location; tap **Set Point B** and tap a destination $1.5\text{ m}$ away (`READY_CALIBRATED`).
   - Tap **START NAV** (`NAVIGATING`); verify the robot steers along the path vector, decelerates smoothly approaching Point B, and stops within $5\text{ cm}$ of Point B (`ARRIVED`).
5. **Slice 5 (P5) — Optical Watchdog & Boundary Protection**:
   - During `NAVIGATING`, cover the ArUco marker with a sheet of paper; verify the robot stops within $300\text{ ms}$ (`TRACKING_LOST`), automatically resumes if uncovered within $3.0\text{ s}$, and locks into `EMERGENCY_STOP` if covered for $> 3.0\text{ s}$.
