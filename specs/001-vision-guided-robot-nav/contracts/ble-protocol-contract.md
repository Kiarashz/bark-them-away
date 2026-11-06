# Contract: Apitor Robot J BLE GATT Protocol

**Feature**: `001-vision-guided-robot-nav`
**Date**: 2026-11-06

## 1. Device Discovery & GATT Connection Contract

- **Advertisement Filter**:
  - Device Name Prefixes: `"Apitor"`, `"Robot J"`, `"RobotJ"` (case-insensitive) OR configured Service UUID.
- **Connection Timeout**: `10,000 ms` from `connectGatt()` invocation to service discovery completion (`onServicesDiscovered`).
- **Write Characteristic Properties**:
  - Must support `PROPERTY_WRITE_NO_RESPONSE` (preferred) or fallback to `PROPERTY_WRITE` with `WRITE_TYPE_NO_RESPONSE`.

## 2. Binary Motor Command Frame Layout (5 Bytes)

Every differential motor command sent over BLE GATT MUST conform to the following 5-byte binary frame:

| Byte Offset | Field Name | Type | Valid Range / Value | Description |
|---|---|---|---|---|
| `0` | `Header High` | `uint8` | `0xAB` | Fixed protocol magic byte 1 |
| `1` | `Header Low` | `uint8` | `0xCD` | Fixed protocol magic byte 2 |
| `2` | `Left Motor Speed` | `int8` | `-100 .. +100` (`0x9C .. 0x64`) | Signed two's complement PWM effort percentage for left drive wheel |
| `3` | `Right Motor Speed` | `int8` | `-100 .. +100` (`0x9C .. 0x64`) | Signed two's complement PWM effort percentage for right drive wheel |
| `4` | `Checksum` | `uint8` | `Byte[0] ^ Byte[1] ^ Byte[2] ^ Byte[3]` | Bitwise XOR checksum of bytes `0..3` |

### Reference Test Vectors

1. **Full Stop (`PWM_L = 0, PWM_R = 0`)**:
   - Payload: `[0xAB, 0xCD, 0x00, 0x00, 0x66]` (`0xAB ^ 0xCD ^ 0x00 ^ 0x00 = 0x66`)
2. **Forward Cruise (`PWM_L = +70, PWM_R = +70`)**:
   - `+70` = `0x46`
   - Payload: `[0xAB, 0xCD, 0x46, 0x46, 0x66]` (`0xAB ^ 0xCD ^ 0x46 ^ 0x46 = 0x66`)
3. **Pivot Left in Place (`PWM_L = -50, PWM_R = +50`)**:
   - `-50` in signed 8-bit two's complement = `0xCE`; `+50` = `0x32`
   - Checksum: `0xAB ^ 0xCD ^ 0xCE ^ 0x32 = 0x9A`
   - Payload: `[0xAB, 0xCD, 0xCE, 0x32, 0x9A]`

## 3. Rate Limiting, Conflation & Safety Stop Contract

- **Nominal Dispatch Rate**: Fixed 20 Hz control heartbeat (`50 ms` minimum interval between regular writes).
- **Single-Element Conflation (`NFR-REL-01`)**:
  - If a new `MotorCommand` arrives before the 50 ms throttle window elapses or while the BLE transport thread is busy, the previously queued unsent command MUST be overwritten immediately so only the freshest command is transmitted.
- **Emergency / Watchdog Stop Burst**:
  - Upon transition to `EMERGENCY_STOP`, the BLE writer MUST purge any pending command and transmit the Full Stop frame `[0xAB, 0xCD, 0x00, 0x00, 0x66]` **3 consecutive times** (spaced by 15 ms) to guarantee packet delivery over noisy RF links.
  - Upon transition to `TRACKING_LOST` or `ARRIVED`, the BLE writer MUST immediately transmit `[0xAB, 0xCD, 0x00, 0x00, 0x66]`.
