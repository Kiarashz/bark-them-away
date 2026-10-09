# Technical Feature Specification: Cat Tracking & Return-to-Origin for Robot J

## 1. Executive Overview & System Goals

The **BarkingDog** Android application is designed to convert an Android smartphone—mounted directly onto an **Apitor Robot J** chassis—into an autonomous cat detection, tracking, and return-to-base robotic vehicle.

### Key Capabilities
1. **Heartbeat & Connection Alive Indicator**: Automatically issue a small rotation command every 60 seconds to maintain the BLE connection and provide visual proof that the system is active.
2. **Vision-Guided Detection & Steering**: Utilize CameraX and ML Kit Vision APIs to detect cats in real-time, compute target spatial orientation (left, center, right), and dynamically command differential motor steering toward the cat.
3. **5-Second Dynamic Cat Tracking**: Engage an active 5-second tracking window upon cat detection, dynamically adjusting movement toward the target while precisely logging every emitted motor command to a timeline journal.
4. **Autonomous Reverse Return-to-Origin**: Upon completion of the 5-second tracking window, systematically invert and play back the recorded command sequence in reverse order (LIFO), returning Robot J to its precise starting position.
5. **Safety & Real-Time Telemetry**: Display live camera preview with target bounding boxes, real-time status banners, manual override/emergency stop triggers, and BLE failsafe mechanisms.

---

## 2. Hardware Setup & Phone Mounting Parameters

- **Robot Platform**: Apitor Robot J (Dual/Triple DC Motor Controller with BLE interface).
- **Host Device**: Android Smartphone mounted firmly on top of the Robot J chassis facing forward.
- **Camera Orientation**: Rear primary camera facing the forward line-of-sight of the robot.
- **Motor Mapping**:
  - **Motor M1**: Left Drive Wheel / Track.
  - **Motor M2**: Right Drive Wheel / Track.
  - **Motor M3**: Auxiliary / Turret / Mechanism (Optional).
- **Communication Protocol**: Bluetooth Low Energy (BLE) using Apitor GATT Service (`0000f0ff-0000-1000-8000-00805f9b34fb`).

---

## 3. System Architecture & State Machine

The system operates as a finite state machine (FSM) managing camera inputs, ML detection pipelines, BLE motor command queues, and timeline recording.

```
                  +------------------------+
                  |      DISCONNECTED      |
                  +-----------+------------+
                              | BLE Connected
                              v
                  +------------------------+
   +------------> |    IDLE_MONITORING     | <----------------+
   |              +-----------+------------+                  |
   |                          |                               |
   | Heartbeat (60s)          | Cat Detected (Conf >= 0.70)   | Return
   | Triggered                v                               | Complete
   |              +------------------------+                  |
   +------------- |   CAT_FOLLOWING (5s)   |                  |
   | (Skip if     +-----------+------------+                  |
   | Tracking)                | 5s Window Elapsed             |
   |                          v                               |
   |              +------------------------+                  |
   +------------- |  RETURNING_TO_ORIGIN   | -----------------+
                  +------------------------+
```

### State Descriptions

| State | Trigger / Condition | Motor / System Action |
|---|---|---|
| `DISCONNECTED` | BLE scan in progress or connection dropped | Scanning / Auto-reconnect enabled |
| `IDLE_MONITORING` | Connected, waiting for cat detection | Camera analyzing frames; Heartbeat timer active (rotate 1/min) |
| `CAT_FOLLOWING` | ML Kit detects "Cat" with confidence ≥ 0.70 | 5-second timer starts; steer towards cat center; log commands |
| `RETURNING_TO_ORIGIN` | 5-second tracking window finishes | Invert command journal (LIFO); execute inverted movements |
| `EMERGENCY_STOP` | User taps stop or BLE error | Send `buildStopAllCommand()`; clear state queues |

---

## 4. Functional Requirement Specifications

### Feature 1: Connection Maintenance & Heartbeat Keep-Alive
- **REQ-1.1**: While in `IDLE_MONITORING` state, the app MUST run a periodic background timer scheduled for every 60 seconds (1 minute).
- **REQ-1.2**: Upon timer expiration, if no cat is currently detected, the app MUST execute a **Rotate Command** (e.g., differential motor rotation left or right for 500ms at speed 6).
- **REQ-1.3**: LED indicator MUST flash yellow/cyan during the heartbeat rotation.
- **REQ-1.4**: If the app transitions to `CAT_FOLLOWING` or `RETURNING_TO_ORIGIN`, the heartbeat timer MUST be paused/reset so it does not interfere with active tracking or navigation.

### Feature 2: Camera-Based Cat Detection & Spatial Positioning
- **REQ-2.1**: CameraX `ImageAnalysis` pipeline MUST stream frames to ML Kit Object Detection / Image Labeling.
- **REQ-2.2**: Detection results MUST be filtered for label `"Cat"` (case-insensitive) with a confidence threshold ≥ `0.70`.
- **REQ-2.3**: For each detected cat, calculate the horizontal centroid relative to the screen width ($X_{center} = \frac{x_{min} + x_{max}}{2 \cdot W_{frame}}$).
- **REQ-2.4**: Spatial alignment zones:
  - **Left Zone** ($X_{center} < 0.40$): Target is to the left -> Command Robot J to turn left.
  - **Center Zone** ($0.40 \le X_{center} \le 0.60$): Target is centered -> Command Robot J to move straight forward.
  - **Right Zone** ($X_{center} > 0.60$): Target is to the right -> Command Robot J to turn right.

### Feature 3: Cat Following & Steering Control (5-Second Window)
- **REQ-3.1**: Upon initial cat detection in `IDLE_MONITORING` state, transition to `CAT_FOLLOWING` state and start a strict 5.0-second tracking countdown.
- **REQ-3.2**: Continuously issue motor directional commands at fixed control intervals (e.g., every 250ms or on direction change) based on spatial alignment zones.
- **REQ-3.3**: Set LED color to **RED** during active tracking.
- **REQ-3.4**: Record every issued movement command into a `CommandJournal` containing motor port, direction, left motor speed, right motor speed, and execution duration in milliseconds.
- **REQ-3.5**: Exactly when the 5.0-second tracking window elapses, immediately halt active steering and transition to `RETURNING_TO_ORIGIN`.

### Feature 4: Movement Command Journaling & Reverse Return-to-Origin Engine
- **REQ-4.1**: `CommandJournal` MUST store sequential movement logs structured as:
  ```kotlin
  data class MotorCommandLog(
      val leftMotorDir: Byte,
      val leftMotorSpeed: Int,
      val rightMotorDir: Byte,
      val rightMotorSpeed: Int,
      val durationMs: Long,
      val timestamp: Long
  )
  ```
- **REQ-4.2**: The Return-to-Origin engine MUST compute the inverted sequence:
  - Iterate through recorded `MotorCommandLog` entries in reverse order (Last In, First Out).
  - Reverse movement directions:
    - `FORWARD` (0x01) -> `BACKWARD` (0x02)
    - `BACKWARD` (0x02) -> `FORWARD` (0x01)
    - Turn Left (M1 Back, M2 Fwd) -> Turn Left Reverse (M1 Fwd, M2 Back) / Inverted Steering
  - Keep duration `durationMs` identical to recorded duration.
- **REQ-4.3**: Set LED color to **GREEN** during return navigation.
- **REQ-4.4**: Sequentially execute the inverted command list back to origin.
- **REQ-4.5**: Once all inverted commands finish, issue `buildStopAllCommand()`, clear the `CommandJournal`, reset LED to OFF/Idle, and transition back to `IDLE_MONITORING`.

### Feature 5: User Interface & Telemetry Overlay
- **REQ-5.1**: Live Camera Preview filling the screen background.
- **REQ-5.2**: Bounding Box Overlay rendered over detected objects with class label and confidence percentage.
- **REQ-5.3**: Top Status Banner showing:
  - BLE Connection Status (`CONNECTED`, `SCANNING`, `DISCONNECTED`).
  - Active FSM State (`IDLE (Heartbeat in 42s)`, `TRACKING CAT (3.2s left)`, `RETURNING TO ORIGIN (2/5 steps)`).
- **REQ-5.4**: Floating Emergency Stop Button available at all times to instantly halt motors and reset FSM state.

### Feature 6: Safety, Error Handling & Failsafes
- **REQ-6.1**: **BLE Disconnect Safety**: If BLE connection drops at any point, immediately clear active command queues and stop all motors.
- **REQ-6.2**: **Screen Keep-Alive**: Maintain `FLAG_KEEP_SCREEN_ON` during active operation.
- **REQ-6.3**: **Permission Management**: Gracefully handle Camera, Bluetooth Scan, Bluetooth Connect, and Location permissions with clear user dialog prompts.

---

## 5. Technical Data Models & Protocol Schemas

### Apitor BLE Command Frames

```
Header: 0x55 0xAA
Type:   0x03 (Motor Command) | 0x04 (LED Command)
Data:   [Motor/Port], [Direction], [Speed]
```

#### Motor Direction Constants
- `STOP` = `0x00`
- `FORWARD` = `0x01`
- `BACKWARD` = `0x02`

#### Steering Command Mapping
- **Move Forward**: M1 (Left) = `FORWARD`, M2 (Right) = `FORWARD`
- **Move Backward**: M1 (Left) = `BACKWARD`, M2 (Right) = `BACKWARD`
- **Turn Left**: M1 (Left) = `BACKWARD`, M2 (Right) = `FORWARD` (or M1 `STOP`, M2 `FORWARD`)
- **Turn Right**: M1 (Left) = `FORWARD`, M2 (Right) = `BACKWARD` (or M1 `FORWARD`, M2 `STOP`)

---

## 6. Verification & Test Criteria

1. **Heartbeat Test**: Verify that in idle state, Robot J performs a brief rotation every 60 seconds without dropping BLE connection.
2. **Cat Detection Test**: Place a cat image / toy in front of the camera and verify ML Kit detects "Cat" with ≥ 70% confidence and triggers tracking.
3. **5-Second Tracking Window Test**: Verify motors drive for exactly 5.0 seconds and stop promptly.
4. **Command Recording Test**: Verify the journal correctly captures all motor states and precise durations.
5. **Return-to-Origin Inversion Test**: Verify Robot J executes the inverted LIFO sequence and returns near its starting position.
6. **Safety Test**: Tapping "Emergency Stop" or turning off Robot J power mid-movement halts execution immediately without crashing.
