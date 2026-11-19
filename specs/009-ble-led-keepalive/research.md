# Phase 0 Research: Apitor Robot J Bluetooth LED Keep-Alive

**Feature**: `009-ble-led-keepalive`  
**Date**: 2026-11-18  
**Spec**: [spec.md](spec.md)

## Research Tasks & Findings

### 1. Apitor Robot J Physical BLE LED Protocol

- **Decision**: Use the verified Apitor Robot J 7-byte LED GATT command frame `55 AA 04 <index> <color> 00 00` dispatched over the existing Apitor write characteristic `0000f001-0000-1000-8000-00805f9b34fb` (service `0000f0ff-0000-1000-8000-00805f9b34fb`) with `<index> = 0x04` (all onboard LEDs) and `<color>` chosen from the 8 visible discrete Apitor color codes: `0x01` (Red), `0x02` (Orange), `0x03` (Yellow), `0x04` (Green), `0x05` (Cyan), `0x06` (Blue), `0x07` (Purple), and `0x0A` (White).
- **Rationale**:
  - Cross-verified against the reverse-engineered Apitor Kit Android app protocol (`kaxpur/apitor-ble` `docs/PROTOCOL.md`, Section 5.2), whose service UUID (`0xF0FF`), write/notify characteristics (`0xF001`/`0xF002`), Robot J authorization key (`Cn5AtgZLJvqr8cDz`), and motor frame layout (`55 AA 03 <port> <dir> <speed>`) match the existing working implementation in `AndroidBleGattDriver.kt` and `BlePacketSerializer.kt` byte-for-byte.
  - Index `0x04` is the official Apitor Kit "all LEDs" shortcut, updating all onboard LEDs in a single 7-byte GATT write (well within the 20-byte BLE chunk limit).
  - Excluding `0x00` (Off) from the random selection pool satisfies FR-002 (visible/lit colors only), and choosing from the 7 remaining colors other than the previous color satisfies FR-003 (no back-to-back duplicates) in O(1) without retry loops.
- **Alternatives considered**:
  - *Raw 24-bit RGB payloads*: Rejected — Apitor Robot J firmware does not accept arbitrary 3-byte RGB values; it maps discrete preset color indices (`0..7, 10`).
  - *Sending zero-speed motor STOP_ALL (`55 AA 03 10 00 00`) as keep-alive*: Rejected — does not fulfill the user's explicit requirement for random LED color changes and provides no visual confirmation on the robot.
  - *Sending individual LED index frames sequentially*: Rejected — doubles BLE GATT write traffic unnecessarily when index `0x04` addresses all LEDs in one atomic frame.

---

### 2. Concurrency, Thread Isolation, and Priority Arbitration on BLE GATT

- **Decision**: Run the 60-second `BleKeepAliveScheduler` on the existing single-threaded `BleTransportThread` (`bleScope`) inside `AndroidBleGattDriver`, and route LED frames through a dedicated conflated LED slot in `BleRateLimitedQueue` serialized with motor frames and Emergency Stop bursts via a `Mutex` and an emergency-burst preemption guard.
- **Rationale**:
  - Android's `BluetoothGatt` permits only one GATT characteristic write in flight at a time, and `AndroidBleGattDriver` tracks completion via a single `charWriteDeferred` reference. Issuing LED writes from an uncoordinated coroutine would collide with motor writes (`GATT_BUSY`) or overwrite `charWriteDeferred`.
  - Keeping a separate `Channel<LedColor>(Channel.CONFLATED)` alongside the existing `Channel<MotorCommand>(Channel.CONFLATED)` prevents an LED command from ever overwriting a motor command (and vice versa).
  - Using a motor-biased `select` (with single piggyback dispatch of a waiting LED frame right after a motor write when not in Emergency Stop) guarantees:
    1. Idle standby wakes immediately every 60 seconds and sends only the 7-byte LED frame (zero motor frames).
    2. Continuous 20 Hz navigation never drops or delays motor steering commands (motor always goes first) and also never starves the once-per-minute LED heartbeat (one 7-byte frame adds ~8–15 ms once every 60,000 ms, staying well inside the 50 ms motor tick and 80 ms end-to-end latency budget).
    3. `triggerEmergencyStopBurst()` immediately drains both motor and LED channels and holds highest priority under the write `Mutex` to emit 3× `STOP_ALL` without delay or interruption (Constitution Principle IV, FR-008).
  - Keeps Main/UI, Camera, Vision, and Control threads 100% isolated from keep-alive scheduling (Constitution Principle II).
- **Alternatives considered**:
  - *Scheduling keep-alive inside `ControllerViewModel` on `viewModelScope`*: Rejected — couples BLE transport liveness to UI ViewModel lifecycles, complicates reconnect synchronization if connection drops asynchronously inside `AndroidBleGattDriver`, and adds unnecessary cross-layer hops when `AndroidBleGattDriver` already owns the authoritative GATT connection state and `BleTransportThread`.
  - *Separate uncoordinated coroutine calling `writeCharacteristicPayload()` directly*: Rejected — creates a race condition on Android's single-in-flight GATT write lock and `charWriteDeferred`, risking dropped motor or Emergency Stop frames.
  - *Sending LED commands through the motor `Channel.CONFLATED`*: Rejected — an LED packet could overwrite a pending motor command or vice versa.

---

### 3. Connection Lifecycle Binding & Race-Free Cleanup

- **Decision**: Bind `BleKeepAliveScheduler.start()` strictly to post-handshake GATT readiness in `AndroidBleGattDriver.onServicesDiscovered` (only if not disconnected/superseded during the async handshake), and bind `BleKeepAliveScheduler.stop()` to `disconnect()`, `BluetoothProfile.STATE_DISCONNECTED`, and `closeGattInternal()`.
- **Rationale**:
  - Starting only after the `AUTH_FRAME_ROBOT_J` authorization handshake succeeds ensures the robot actually processes every keep-alive LED frame (Apitor Robot J ignores frames sent prior to auth).
  - Guarding the end of the async `onServicesDiscovered` handshake against `userInitiatedDisconnect || activeGatt !== gatt || motorCharacteristic == null` prevents a stale handshake coroutine from starting a keep-alive loop after a rapid disconnect/reconnect cycle (Edge Case: rapid connect/disconnect).
  - Making `BleKeepAliveScheduler.start()` idempotent (cancelling any stale job or skipping if already active) and `stop()` cancel-and-null guarantees at most one active timer across arbitrary reconnect sequences (FR-006, SC-004).
  - Because `MainActivity.onDestroy()` invokes `bleDriver.disconnect()`, app teardown automatically stops the keep-alive scheduler with zero leaked coroutines (Constitution Quality Gate #2, FR-005).
  - Because `BleKeepAliveScheduler` operates at the BLE transport layer and never invokes `SystemStateMachine` or `enqueueMotorCommand`, it automatically works in both Manual Mode and Auto Mode and during connected `EMERGENCY_STOP` without altering system state or actuating motors (FR-004, FR-007).
- **Alternatives considered**:
  - *Starting keep-alive upon `STATE_CONNECTED` before service discovery/auth*: Rejected — `motorCharacteristic` is null and auth has not completed yet.
  - *Stopping keep-alive on `Activity.onPause()`*: Considered, but `MainActivity.onPause()` intentionally preserves the BLE connection (only halting active navigation and repellent sound) so the operator can resume seamlessly without re-pairing. Keeping the timer bound to the active BLE connection matches FR-005 ("whenever the Bluetooth connection to the robot ends"), and `onDestroy()` / explicit disconnect / link loss stops it immediately.

---

### 4. Deterministic Unit Testing Strategy

- **Decision**: Keep `LedColor`, `BlePacketSerializer.buildApitorLedFrame()`, `BleKeepAliveScheduler`, and `BleRateLimitedQueue` 100% pure Kotlin (zero Android framework dependencies) and verify them via JVM unit tests using JUnit 4 and `kotlinx-coroutines-test` virtual time (`StandardTestDispatcher`, `advanceTimeBy`).
- **Rationale**:
  - Aligns with Constitution Principle V (Verification-First & Hardware-Decoupled Testability).
  - Virtual-time coroutine tests can simulate 30+ consecutive minutes (`30 * 60_000L` ms), 5+ reconnect cycles, continuous 20 Hz navigation across a 60-second boundary, transient send failures, and simultaneous Emergency Stop bursts in milliseconds with 100% determinism.
  - Adding `fun enqueueLedCommand(color: LedColor) {}` with a default no-op implementation on `BleTransportDriver` maintains full source compatibility with existing fake drivers in `ControllerViewModel*Test.kt`.
- **Alternatives considered**:
  - *Instrumented Android-only testing*: Rejected as primary verification because virtual-time 30-minute tests and hardware-free packet/priority assertions belong in fast deterministic JVM unit tests, supplemented by a live physical Robot J smoke test in `quickstart.md`.
