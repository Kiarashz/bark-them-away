# Interface & Wire Protocol Contract: BLE LED Keep-Alive

**Feature**: `009-ble-led-keepalive`  
**Date**: 2026-11-18  
**Spec**: [spec.md](../spec.md)

## 1. Apitor Robot J BLE GATT Wire Contract

- **GATT Service UUID**: `0000f0ff-0000-1000-8000-00805f9b34fb` (`0xF0FF`)
- **Write Characteristic UUID**: `0000f001-0000-1000-8000-00805f9b34fb` (`0xF001`)
- **Write Type**: `WRITE_TYPE_NO_RESPONSE` when supported by characteristic properties (fallback `WRITE_TYPE_DEFAULT`).
- **Precondition**: Apitor Robot J authorization handshake (`55 AA 11 20 "Cn5AtgZLJvqr8cDz"`) MUST have completed before any LED keep-alive frame is scheduled or transmitted.

### LED Command Frame Format

```text
Offset:  0     1     2     3       4       5     6
Bytes:  0x55  0xAA  0x04  <idx>  <color>  0x00  0x00
```

| Field | Offset | Required Value | Notes |
|---|---:|---|---|
| Sync Header | 0..1 | `0x55, 0xAA` | Apitor protocol preamble |
| Command ID | 2 | `0x04` | LED control (motor control uses `0x03`) |
| LED Index | 3 | `0x04` | All onboard LEDs |
| Color Code | 4 | `{0x01, 0x02, 0x03, 0x04, 0x05, 0x06, 0x07, 0x0A}` | Visible colors only for keep-alive (`0x00` = Off excluded) |
| Padding | 5..6 | `0x00, 0x00` | Fixed trailing padding |

### Reference Test Vectors

| Color | Expected 7-Byte Hex Payload |
|---|---|
| `LedColor.OFF` (manual/reference only, never keep-alive) | `55 AA 04 04 00 00 00` |
| `LedColor.RED` | `55 AA 04 04 01 00 00` |
| `LedColor.ORANGE` | `55 AA 04 04 02 00 00` |
| `LedColor.YELLOW` | `55 AA 04 04 03 00 00` |
| `LedColor.GREEN` | `55 AA 04 04 04 00 00` |
| `LedColor.CYAN` | `55 AA 04 04 05 00 00` |
| `LedColor.BLUE` | `55 AA 04 04 06 00 00` |
| `LedColor.PURPLE` | `55 AA 04 04 07 00 00` |
| `LedColor.WHITE` | `55 AA 04 04 0A 00 00` |

---

## 2. Internal Kotlin Contracts

### `BleTransportDriver` (`com.example.robotjcontrolerfixedcamera_as.ble`)

Existing contract preserved with one backward-compatible addition:

```kotlin
interface BleTransportDriver {
    val connectionState: StateFlow<BleConnectionStatus>
    suspend fun startScanAndConnect(timeoutMs: Long = 10_000L): Boolean
    fun enqueueMotorCommand(command: MotorCommand)
    fun enqueueLedCommand(color: LedColor) {}
    fun sendEmergencyStopBurst()
    fun disconnect()
}
```

**Behavioral Guarantees**:
- `enqueueLedCommand(color)`:
  - When `connectionState.value.isConnected == false`: MUST be a no-op (FR-005).
  - When `connectionState.value.isConnected == true`: enqueues `color` into the rate-limited BLE writer's isolated LED slot without modifying motor commands or system state (FR-007).
- Automatic Keep-Alive Lifecycle (in `AndroidBleGattDriver`):
  - Starts `BleKeepAliveScheduler` automatically upon successful post-auth GATT readiness (`isConnected = true`) (FR-004).
  - Stops `BleKeepAliveScheduler` immediately on `disconnect()`, `BluetoothProfile.STATE_DISCONNECTED`, and `closeGattInternal()` (FR-005).
  - Guarantees at most 1 active scheduler across arbitrary reconnect sequences (FR-006).

### `BlePacketSerializer` (`com.example.robotjcontrolerfixedcamera_as.ble`)

Added serialization API:

```kotlin
const val APITOR_CMD_LED: Byte = 0x04
const val APITOR_LED_INDEX_ALL: Byte = 0x04
const val APITOR_LED_FRAME_LENGTH_BYTES: Int = 7

fun buildApitorLedFrame(
    color: LedColor,
    ledIndex: Byte = APITOR_LED_INDEX_ALL
): ByteArray
```

### `BleRateLimitedQueue` (`com.example.robotjcontrolerfixedcamera_as.ble`)

Added enqueue API:

```kotlin
fun enqueueLedColor(color: LedColor)
```

**Priority & Serialization Guarantees**:
1. **Emergency Stop (`triggerEmergencyStopBurst`)**: Immediately drains pending motor and LED slots, sets emergency burst active, and dispatches 3× `MotorCommand.stop()` under `writeMutex` with `emergencyBurstSpacingMs` spacing. No LED frame may execute before or during the burst (FR-008).
2. **Motor Command (`enqueue`)**: Always selected ahead of a waiting LED frame in the consumer loop.
3. **LED Command (`enqueueLedColor`)**:
   - While idle (no pending motor command): dispatches immediately on wake and enforces `minIntervalMs`.
   - During continuous motor streaming (e.g., 20 Hz navigation): piggybacks cleanly right after the current motor write (under `writeMutex`, when `!emergencyBurstActive`) so motor commands are never dropped or delayed and the once-per-minute LED heartbeat is never starved.
4. **Stop (`stop`)**: Drains both motor and LED channels and cancels the consumer coroutine.

### `BleKeepAliveScheduler` (`com.example.robotjcontrolerfixedcamera_as.ble`)

```kotlin
class BleKeepAliveScheduler(
    private val scope: CoroutineScope,
    private val intervalMs: Long = DEFAULT_INTERVAL_MS, // 60_000L
    private val random: Random = Random.Default,
    private val onKeepAliveTick: (LedColor) -> Unit
) {
    val isRunning: Boolean
    val lastColor: LedColor?
    fun start()
    fun stop()

    companion object {
        const val DEFAULT_INTERVAL_MS: Long = 60_000L
    }
}
```

**Behavioral Guarantees**:
- `intervalMs > 0L` enforced via `require`.
- First tick occurs after `intervalMs` (60,000 ms); subsequent ticks occur every `intervalMs` while active.
- Every tick selects a color via `LedColor.pickNextRandomVisibleColor(previousColor = lastColor, random = random)`.
- Transient exceptions in `onKeepAliveTick` are caught so future 60-second ticks continue uninterrupted (FR-009).
- `start()` is idempotent while running; `stop()` cancels the coroutine immediately and clears `lastColor`.
