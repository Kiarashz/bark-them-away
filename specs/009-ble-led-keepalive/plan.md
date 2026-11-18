# Implementation Plan: Apitor Robot J Bluetooth Keep-Alive via Periodic Random LED Color Changes

**Branch**: `009-ble-led-keepalive` | **Date**: 2026-11-18 | **Spec**: [spec.md](spec.md)

**Input**: Feature specification from `/specs/009-ble-led-keepalive/spec.md`

## Summary

Prevent the Apitor Robot J from auto-powering off and dropping Bluetooth connectivity during idle monitoring periods by automatically sending an Apitor onboard LED color change frame (`55 AA 04 04 <color> 00 00`) every 60 seconds with a randomly selected visible color (excluding Off and avoiding back-to-back repeats). The keep-alive scheduler (`BleKeepAliveScheduler`) runs exclusively on the dedicated `BleTransportThread` (`bleScope`) inside `AndroidBleGattDriver`, binds cleanly to post-authorization BLE connection readiness and disconnect/teardown events, and dispatches LED frames through an isolated conflated LED slot in `BleRateLimitedQueue` serialized via a `Mutex` so motor commands and Emergency Stop 3× `[0, 0]` bursts always take strict priority without ever colliding on Android's single-in-flight GATT write channel.

## Technical Context

**Language/Version**: Kotlin (Java 11 bytecode target, Android Gradle Plugin / Android Studio project)  
**Primary Dependencies**: AndroidX Core/Lifecycle/Compose, `kotlinx-coroutines-core`, `kotlinx-coroutines-android`, Android BLE GATT APIs (`android.bluetooth.*`) — zero new external dependencies  
**Storage**: N/A (ephemeral in-memory keep-alive state and last-sent color per active BLE session)  
**Testing**: JUnit 4 (`junit`) + `kotlinx-coroutines-test` (`StandardTestDispatcher`, virtual-time `advanceTimeBy`) via `.\gradlew.bat :app:testDebugUnitTest`  
**Target Platform**: Android mobile (`minSdk = 24`, `targetSdk = 37`), communicating with physical Apitor Robot J BLE peripheral (`0000f0ff-...` / `0000f001-...`)  
**Project Type**: Native Android mobile application (single `:app` module)  
**Performance Goals**: 60,000 ms (±2 s) LED keep-alive cadence while connected; zero degradation to 20 Hz (50 ms) motor control cadence or < 80 ms end-to-end vision-to-BLE latency  
**Constraints**: Single-in-flight Android `BluetoothGatt` write serialization on `BleTransportThread`; Emergency Stop 3× `[0, 0]` bursts and motor commands strictly prioritized over keep-alive LED frames; leak-free coroutine cancellation on disconnect/teardown  
**Scale/Scope**: 1 new domain enum (`LedColor`), 1 new BLE scheduler class (`BleKeepAliveScheduler`), targeted extensions to `BlePacketSerializer`, `BleTransportDriver`, `BleRateLimitedQueue`, and `AndroidBleGattDriver`, plus deterministic JVM unit tests

## Constitution Check

*GATE: Evaluated before Phase 0 research and re-checked after Phase 1 design.*

| Principle / Gate | Pre-Design Status | Post-Design Status | Verification Notes |
|---|---|---|---|
| **I. Real-Time Vision & Control Latency (< 80 ms)** | PASS | PASS | Keep-alive runs once per 60,000 ms on `BleTransportThread`; never touches camera or OpenCV vision threads; single 7-byte `WRITE_TYPE_NO_RESPONSE` frame (~8–15 ms) stays well within the 50 ms motor tick and 80 ms latency budget. |
| **II. Multi-Threaded Isolation & Non-Blocking Concurrency** | PASS | PASS | `BleKeepAliveScheduler` and `BleRateLimitedQueue` execute exclusively on `bleScope` (`BleTransportThread`). A `Mutex` serializes all GATT writes (Emergency Stop, motor, LED) so no two GATT writes overlap and Main/Camera/Vision/Control threads are never blocked. |
| **III. Floor-Plane Homography & Metric-Space Control** | PASS | PASS | Unchanged; keep-alive does not touch homography projection, floor calibration, or waypoints. |
| **IV. Fail-Safe Hardware & Watchdog Guarantees (NON-NEGOTIABLE)** | PASS | PASS | LED frames use Apitor LED command `0x04` (never motor command `0x03`), never mutate `SystemStateMachine`, and are immediately drained/preempted by `triggerEmergencyStopBurst()` and optical watchdog halts. Disconnect immediately stops keep-alive. |
| **V. Verification-First & Hardware-Decoupled Testability** | PASS | PASS | `LedColor`, `BlePacketSerializer.buildApitorLedFrame()`, `BleKeepAliveScheduler`, and `BleRateLimitedQueue` are pure Kotlin decoupled from Android `BluetoothGatt`, enabling deterministic virtual-time JVM tests (30 simulated minutes, 5× reconnect cycles, E-Stop preemption) before physical robot runs. |
| **Quality Gate #2: Leak-Free Lifecycle Cleanup** | PASS | PASS | `keepAliveScheduler.stop()` executes on `disconnect()`, `STATE_DISCONNECTED`, `closeGattInternal()`, and `MainActivity.onDestroy()`; async handshake completion guards against mid-handshake disconnect before starting keep-alive. |

**Gate Evaluation**: ALL GATES PASS (0 violations; Complexity Tracking not required).

## Project Structure

### Documentation (this feature)

```text
specs/009-ble-led-keepalive/
├── spec.md                                 # Feature specification
├── plan.md                                 # This file (/speckit-plan output)
├── research.md                             # Phase 0 protocol & concurrency research
├── data-model.md                           # Phase 1 domain & state model
├── quickstart.md                           # Phase 1 validation & hardware test guide
├── checklists/
│   └── requirements.md                     # Spec quality checklist
└── contracts/
    └── ble-led-keepalive-contract.md       # Phase 1 Apitor LED wire & Kotlin contracts
```

### Source Code (repository root)

```text
app/src/main/java/com/example/robotjcontrolerfixedcamera_as/
├── domain/
│   └── model/
│       └── LedColor.kt                     # [NEW] Apitor Robot J discrete LED colors + non-repeating visible picker
└── ble/
    ├── BlePacketSerializer.kt              # [MODIFY] Add APITOR_CMD_LED, APITOR_LED_INDEX_ALL, buildApitorLedFrame()
    ├── BleTransportDriver.kt               # [MODIFY] Add default no-op enqueueLedCommand(color: LedColor)
    ├── BleRateLimitedQueue.kt              # [MODIFY] Add conflated ledChannel, writeMutex, motor-first select, E-Stop drain/preemption
    ├── BleKeepAliveScheduler.kt            # [NEW] Hardware-decoupled 60s periodic random-LED coroutine scheduler
    └── AndroidBleGattDriver.kt             # [MODIFY] Wire BleKeepAliveScheduler lifecycle, enqueueLedCommand(), handshake disconnect guard

app/src/test/java/com/example/robotjcontrolerfixedcamera_as/
└── ble/
    ├── BlePacketSerializerTest.kt          # [MODIFY] Add Apitor LED frame vector tests & LedColor visible/non-repeating tests
    ├── BleRateLimitedQueueTest.kt          # [MODIFY] Add idle LED dispatch, 20 Hz motor-first + non-starvation, E-Stop preemption, stop drain tests
    └── BleKeepAliveSchedulerTest.kt        # [NEW] Virtual-time 30-minute cadence, reconnect idempotency, stop cleanup, transient-failure resilience tests
```

**Structure Decision**: Single native Android `:app` module matching the existing layered package layout (`domain/model` for pure value types, `ble` for hardware-decoupled BLE protocol/scheduling and Android GATT driver). No UI, ViewModel, vision, or homography files require modification because keep-alive is automatic across both Manual and Auto modes and strictly decoupled from navigation state.

## Complexity Tracking

> No Constitution Check violations — no justification entries required.
