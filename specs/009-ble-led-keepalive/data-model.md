# Data Model: Apitor Robot J Bluetooth LED Keep-Alive

**Feature**: `009-ble-led-keepalive`  
**Date**: 2026-11-18  
**Spec**: [spec.md](spec.md)

## Entities & Value Objects

### 1. `LedColor` (Domain Model)

**Package**: `com.example.robotjcontrolerfixedcamera_as.domain.model`  
**Kind**: `enum class`

Represents the discrete onboard LED color presets supported by the Apitor Robot J BLE protocol (`0x55 0xAA 0x04 <index> <color> 0x00 0x00`).

| Constant | `protocolCode` (`Byte`) | Visible (Lit)? | Eligible for Keep-Alive? |
|---|---:|:---:|:---:|
| `OFF` | `0x00` | No | No |
| `RED` | `0x01` | Yes | Yes |
| `ORANGE` | `0x02` | Yes | Yes |
| `YELLOW` | `0x03` | Yes | Yes |
| `GREEN` | `0x04` | Yes | Yes |
| `CYAN` | `0x05` | Yes | Yes |
| `BLUE` | `0x06` | Yes | Yes |
| `PURPLE` | `0x07` | Yes | Yes |
| `WHITE` | `0x0A` | Yes | Yes |

**Companion Properties & Operations**:
- `VISIBLE_COLORS: List<LedColor>` — Immutable ordered list of the 8 lit colors (`entries.filter { it != OFF }`).
- `pickNextRandomVisibleColor(previousColor: LedColor? = null, random: Random = Random.Default): LedColor`:
  - **Validation / Invariants**:
    - Never returns `LedColor.OFF` (FR-002).
    - When `previousColor != null`, selects uniformly from `VISIBLE_COLORS.filter { it != previousColor }` (7 candidates), guaranteeing `result != previousColor` (FR-003).
    - When `previousColor == null`, selects uniformly from all 8 `VISIBLE_COLORS`.
    - Completes in $O(1)$ time with deterministic behavior when seeded `Random` is supplied.

---

### 2. Apitor LED BLE Frame (Serialized Wire Payload)

**Owner**: `BlePacketSerializer` (`com.example.robotjcontrolerfixedcamera_as.ble`)  
**Kind**: 7-byte `ByteArray`

| Byte Index | Constant / Field | Value | Description |
|---:|---|---:|---|
| 0 | `APITOR_MAGIC_0` | `0x55` | Apitor frame sync header byte 0 |
| 1 | `APITOR_MAGIC_1` | `0xAA` | Apitor frame sync header byte 1 |
| 2 | `APITOR_CMD_LED` | `0x04` | LED control command identifier (distinct from `0x03` motor command) |
| 3 | `ledIndex` | `0x04` (`APITOR_LED_INDEX_ALL`) | Target LED selector (`0x04` = all onboard LEDs) |
| 4 | `color.protocolCode` | `0x00..0x07, 0x0A` | Discrete Apitor color preset code |
| 5 | padding 0 | `0x00` | Required trailing zero byte |
| 6 | padding 1 | `0x00` | Required trailing zero byte |

**Validation / Invariants**:
- Exact length: `APITOR_LED_FRAME_LENGTH_BYTES == 7`.
- Never matches `BlePacketSerializer.isValidFrame(frame)` (which validates 5-byte `0xAB 0xCD` motor frames), ensuring `AndroidBleGattDriver` dispatches it verbatim to `UUID_WRITE` without ever interpreting it as a motor command (FR-007).
- Example reference vector: `buildApitorLedFrame(LedColor.BLUE)` → `[0x55, 0xAA, 0x04, 0x04, 0x06, 0x00, 0x00]`.

---

### 3. `BleKeepAliveScheduler` (BLE Transport State Holder)

**Package**: `com.example.robotjcontrolerfixedcamera_as.ble`  
**Kind**: Stateful coroutine scheduler (hardware-decoupled)

| Field / State | Type | Initial Value | Description |
|---|---|---|---|
| `intervalMs` | `Long` | `60_000L` | Period between consecutive keep-alive LED commands (FR-001). Must be `> 0L`. |
| `keepAliveJob` | `Job?` | `null` | Handle to the single active periodic coroutine; `null` when stopped. |
| `lastSentColor` | `LedColor?` | `null` | Most recently dispatched visible color, used to prevent back-to-back repeats (FR-003). |
| `isRunning` | `Boolean` (derived) | `false` | `keepAliveJob?.isActive == true`. |

**Lifecycle State Transitions**:

```text
          start() [post-auth GATT ready]
[STOPPED] ──────────────────────────────► [RUNNING]
    ▲                                         │  ▲
    │  stop() [disconnect / link loss /       │  │ every 60,000 ms:
    │          closeGatt / app destroy]       │  │ 1. pickNextRandomVisibleColor(lastSentColor)
    └─────────────────────────────────────────┘  │ 2. lastSentColor = nextColor
                                                 │ 3. runCatching { onKeepAliveTick(nextColor) }
                                                 └── (resilient to transient send failure)
```

**Invariants**:
- Calling `start()` while already `RUNNING` is a no-op (guarantees at most 1 active coroutine job; FR-006).
- Calling `stop()` cancels `keepAliveJob`, clears `keepAliveJob = null`, and resets `lastSentColor = null` immediately (FR-005).
- First keep-alive tick fires at `t = intervalMs` (60,000 ms) after `start()`, and every `intervalMs` thereafter.
- Any exception thrown by `onKeepAliveTick` is caught and swallowed/logged so the loop continues scheduling subsequent 60-second ticks (FR-009).

---

### 4. `BleRateLimitedQueue` Prioritized Command Slots

**Package**: `com.example.robotjcontrolerfixedcamera_as.ble`

Extends the existing conflated motor queue with an isolated auxiliary LED slot and mutual-exclusion write serialization:

| Slot / Synchronization | Type | Capacity / Policy | Priority |
|---|---|---|---|
| Emergency Stop Burst | Immediate preemptive launch + `emergencyBurstActive` flag | 3× `MotorCommand.stop()`, drains both channels | **1 (Highest)** |
| `commandChannel` | `Channel<MotorCommand>` | `Channel.CONFLATED` (overwrite stale motor output) | **2** |
| `ledChannel` | `Channel<LedColor>` | `Channel.CONFLATED` (overwrite stale LED color; never collides with motor slot) | **3 (Lowest)** |
| `writeMutex` | `Mutex` | Serializes all `packetSender` calls on `BleTransportThread` | Enforces single in-flight GATT write |

**Relationships**:
- `AndroidBleGattDriver` owns one `BleRateLimitedQueue` and one `BleKeepAliveScheduler` sharing `bleScope` (`BleTransportThread`).
- `BleKeepAliveScheduler` invokes `enqueueLedCommand(color)` → `BleRateLimitedQueue.enqueueLedColor(color)` → `BlePacketSerializer.buildApitorLedFrame(color)` → `AndroidBleGattDriver.dispatchPayloadToHardware(frame)` → `BluetoothGatt` `UUID_WRITE`.
- `SystemStateMachine`, `NavigationWaypoints`, and `TelemetrySnapshot.lastMotorCommand` are intentionally NOT modified by keep-alive ticks (FR-007).
