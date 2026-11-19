# Quickstart Validation Guide: Apitor Robot J Bluetooth LED Keep-Alive

**Feature**: `009-ble-led-keepalive`  
**Date**: 2026-11-18  
**Spec**: [spec.md](spec.md) | **Data Model**: [data-model.md](data-model.md) | **Contract**: [ble-led-keepalive-contract.md](contracts/ble-led-keepalive-contract.md)

## Prerequisites

- Android Studio / JDK 11+ with Gradle wrapper (`.\gradlew.bat`) available at repository root.
- For hardware field validation (Steps 3–5):
  - Android device (API 24+) with Bluetooth and Location/Nearby Devices permissions granted.
  - Physical Apitor Robot J powered on with fresh/charged batteries.

---

## 1. Automated JVM Unit Tests (Hardware-Free Verification)

Run the BLE and full unit test suite to verify packet serialization, random non-repeating visible color selection, 60-second virtual-time keep-alive cadence (including 30+ simulated minutes and 5× reconnect cycles), motor/Emergency Stop priority arbitration, and regression safety across the app:

```powershell
.\gradlew.bat :app:testDebugUnitTest
```

### Expected Outcomes
- `BlePacketSerializerTest`:
  - All 9 `LedColor` values serialize to exact 7-byte `55 AA 04 04 <color> 00 00` vectors defined in [ble-led-keepalive-contract.md](contracts/ble-led-keepalive-contract.md).
  - `LedColor.pickNextRandomVisibleColor` never returns `LedColor.OFF` and never repeats the immediately preceding color across 1,000 consecutive draws.
  - LED frames are never classified as 5-byte motor frames (`isValidFrame == false`).
- `BleKeepAliveSchedulerTest`:
  - Emits 0 ticks when never started or after `stop()`.
  - Emits exactly 30 ticks across 30 virtual minutes (`1,800,000 ms`) at 60,000 ms intervals with 0 `OFF` selections and 0 back-to-back duplicates.
  - Survives 5 consecutive `start()`/`stop()` reconnect cycles with strictly 1 tick per 60,000 ms while running and 0 ticks while stopped.
  - Continues scheduling subsequent 60-second ticks after a simulated transient failure in the send callback.
- `BleRateLimitedQueueTest`:
  - Dispatches LED frames while idle without emitting any motor frames.
  - Prioritizes motor commands ahead of LED commands during 20 Hz navigation while still dispatching a pending once-per-minute LED frame without starvation or write overlap.
  - Drains pending LED and motor commands immediately upon `triggerEmergencyStopBurst()` and transmits 3× `[0, 0]` stop frames uninterrupted.
- All existing ViewModel, vision, homography, and control unit tests pass with 0 regressions.

---

## 2. Debug APK Build Verification

```powershell
.\gradlew.bat :app:assembleDebug
```

### Expected Outcome
- Build succeeds with 0 compilation or lint errors.

---

## 3. Live Hardware Validation: 30-Minute Idle Standby (US1 / SC-001, SC-002, SC-003)

1. Install and launch the debug APK on the Android phone and power on the Apitor Robot J.
2. Tap **Connect BLE** and confirm the status transitions to connected (Manual Mode by default).
3. Leave the robot stationary on the floor with no taps and no cat in view for **at least 30 minutes** (or observe the first 5+ minutes for rapid smoke testing, plus an extended 30-minute soak).
4. Optional log verification via `adb logcat -s AndroidBleGattDriver`:
   - Observe `Dispatched Apitor frame (1/1): [55 AA 04 04 XX 00 00] sent=true` logged every ~60 seconds (`XX` in `{01, 02, 03, 04, 05, 06, 07, 0A}`).

### Expected Outcomes
- Every 60 seconds (±2 s), the Apitor Robot J's onboard LED visibly switches to a different lit color (never off, never repeating the same color back-to-back).
- The robot's wheels remain completely stationary across every keep-alive tick.
- The Apitor Robot J does NOT auto-power-off and the Bluetooth connection remains active for the full standby duration.
- Repeat briefly in **Auto Mode** (with no cat in view) to confirm identical 1-minute keep-alive behavior.

---

## 4. Live Hardware Validation: Disconnect & Reconnect Cycles (US2 / SC-004)

1. While connected and observing 1-minute LED changes, tap **Disconnect**.
2. Wait > 60 seconds and verify in `logcat` that **0** `55 AA 04 ...` frames are logged while disconnected.
3. Repeat Connect → wait for 1 LED change → Disconnect **5 times**.
4. Leave connected after the 5th reconnect and observe for 2+ minutes.

### Expected Outcomes
- Strictly **1** LED color change occurs per 60-second interval after repeated reconnects (no duplicate/overlapping flashes).
- Physically switching off the robot mid-session transitions the app to Disconnected and immediately stops keep-alive frame dispatch.

---

## 5. Live Hardware Validation: Navigation & Emergency Stop Priority (US3 / SC-003, SC-005)

1. After leaving the robot idle for several minutes (past multiple LED changes), tap a destination inside the calibrated floor quad in Manual Mode.
2. Verify the robot immediately begins driving smoothly without needing to reconnect.
3. While driving (ideally near a 60-second LED boundary), tap **Emergency Stop**.
4. Wait 60+ seconds while still locked in Emergency Stop.

### Expected Outcomes
- Emergency Stop halts the wheels immediately with zero hesitation or dropped stop bursts.
- While locked in Emergency Stop and still connected, the 60-second LED keep-alive keeps the robot awake with zero wheel motion and without leaving the Emergency Stop state until manually reset.
