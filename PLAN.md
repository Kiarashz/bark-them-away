
# Implementation & Testing Plan: Cat Tracking & Return-to-Origin for Robot J

This document serves as the master execution plan for building and testing the **BarkingDog** autonomous cat tracking application on **Apitor Robot J**. 

---

## Agent Workflow Guidelines

- **Builder Agent Role**: Implement code components according to task acceptance criteria, ensure code compiles, and mark tasks as in-progress (`- [/]`) or completed (`- [x]`).
- **Tester Agent Role**: Execute unit tests, UI tests, or simulation scripts for completed tasks, verify acceptance criteria against `SPEC.md`, and log results in test reports.

---

## Epic 1: BLE Protocol & Motor Control Foundation

### Task 1.1: Differential Motor Command Protocol Extensions
- **Status**: `- [x]`
- **Target File(s)**: [`ApitorProtocol.kt`](file:///C:/Users/kiara/AndroidStudioProjects/BarkingDog/app/src/main/java/com/example/barkingdog/ApitorProtocol.kt)
- **Description**: Extend `ApitorProtocol` to support explicit independent dual-motor control (M1 for Left track, M2 for Right track) and steering builders.
- **Builder Instructions**:
  - Add helper functions to generate simultaneous dual-motor command frames or sequential left/right motor drive frames.
  - Define explicit direction constants for differential turns: `MOVE_FORWARD`, `MOVE_BACKWARD`, `TURN_LEFT`, `TURN_RIGHT`, `ROTATE_IN_PLACE`.
- **Tester Instructions**:
  - Add unit test [`ApitorProtocolTest.kt`](file:///C:/Users/kiara/AndroidStudioProjects/BarkingDog/app/src/test/java/com/example/barkingdog/ApitorProtocolTest.kt) verifying byte frame alignment and command construction for M1 and M2.

### Task 1.2: BLE Manager Steering & Safety API
- **Status**: `- [x]`
- **Target File(s)**: [`ApitorBleManager.kt`](file:///C:/Users/kiara/AndroidStudioProjects/BarkingDog/app/src/main/java/com/example/barkingdog/ApitorBleManager.kt)
- **Description**: Implement steering abstraction methods (`driveForward`, `turnLeft`, `turnRight`, `rotatePulse`, `emergencyStop`) in `ApitorBleManager`.
- **Builder Instructions**:
  - Add thread-safe methods to send motor steering commands.
  - Implement `emergencyStop()` to immediately dispatch `buildStopAllCommand()` and turn off LEDs.
- **Tester Instructions**:
  - Unit test `ApitorBleManager` command queuing and status state updates.

---

## Epic 2: Connection Maintenance & Heartbeat Keep-Alive

### Task 2.1: Heartbeat Manager & Periodic Timer
- **Status**: `- [x]`
- **Target File(s)**: `HeartbeatManager.kt`
- **Description**: Create a standalone or ViewModel-attached heartbeat controller that manages a 60-second periodic timer in `IDLE_MONITORING` state.
- **Builder Instructions**:
  - Implement Kotlin Coroutines `Ticker` / `Flow` running every 60 seconds.
  - Provide `startHeartbeat()`, `pauseHeartbeat()`, and `resetTimer()` methods.
- **Tester Instructions**:
  - Write unit tests in `HeartbeatManagerTest.kt` using test dispatchers to verify timer triggers and pause/resume lifecycle.

### Task 2.2: Heartbeat Rotation Action & LED Pulse
- **Status**: `- [x]`
- **Target File(s)**: `HeartbeatManager.kt`, [`ApitorBleManager.kt`](file:///C:/Users/kiara/AndroidStudioProjects/BarkingDog/app/src/main/java/com/example/barkingdog/ApitorBleManager.kt)
- **Description**: Connect heartbeat expiration to execute a 500ms rotation pulse on Robot J with Yellow LED indication.
- **Builder Instructions**:
  - On 60s trigger, dispatch LED Yellow (`0x02` or `0x03`) and `rotatePulse(durationMs = 500L)`.
  - Ensure heartbeat action skips automatically if active tracking or returning is underway.
- **Tester Instructions**:
  - Verify rotation execution is called on schedule and yields control back to idle monitoring.

---

## Epic 3: Spatial Detection & Camera Vision Pipeline

### Task 3.1: ML Kit Bounding Box Analyzer Integration
- **Status**: `- [x]`
- **Target File(s)**: `SpatialAnalyzer.kt`, [`MainActivity.kt`](file:///C:/Users/kiara/AndroidStudioProjects/BarkingDog/app/src/main/java/com/example/barkingdog/MainActivity.kt)
- **Description**: Upgrade camera image processing from basic label detection to object detection with bounding box coordinates.
- **Builder Instructions**:
  - Configure `com.google.mlkit:object-detection` or `ImageLabeling` with detection bounds.
  - Filter detected objects for target label `"Cat"` with confidence threshold $\ge 0.70$.
- **Tester Instructions**:
  - Unit test `SpatialAnalyzer` filtering with mock detection objects and confidence levels.

### Task 3.2: Centroid Calculation & Spatial Alignment Mapping
- **Status**: `- [x]`
- **Target File(s)**: `SpatialAnalyzer.kt`
- **Description**: Calculate object centroid X ratio ($X_{center}$) relative to frame width and map to spatial zones.
- **Builder Instructions**:
  - Compute $X_{center} = \frac{x_{min} + x_{max}}{2 \cdot W_{frame}}$.
  - Classify into `Zone.LEFT` ($X < 0.40$), `Zone.CENTER` ($0.40 \le X \le 0.60$), or `Zone.RIGHT` ($X > 0.60$).
- **Tester Instructions**:
  - Add unit tests verifying zone classification for various bounding box coordinates.

### Task 3.3: UI Bounding Box Overlay & Visual Target Lock
- **Status**: `- [x]`
- **Target File(s)**: `CameraOverlay.kt`
- **Description**: Render bounding box canvas over camera preview showing cat location and alignment zone indicator.
- **Builder Instructions**:
  - Draw bounding box rectangle around detected cat on Compose `Canvas`.
  - Display label `"Cat (XX%)"` and spatial indicator arrow (⬅️, ⬆️, ➡️).
- **Tester Instructions**:
  - Verify Canvas overlay correctly maps coordinate space to screen dimensions.

---

## Epic 4: 5-Second Cat Tracking & Command Journaling Engine

### Task 4.1: Command Journal Data Structure
- **Status**: `- [x]`
- **Target File(s)**: `CommandJournal.kt`
- **Description**: Implement data class and journal log manager to store recorded movements.
- **Builder Instructions**:
  - Define `MotorCommandLog(leftMotorDir, leftMotorSpeed, rightMotorDir, rightMotorSpeed, durationMs, timestamp)`.
  - Provide thread-safe `record(entry)`, `getJournal()`, `clear()`, and `getInvertedJournal()` methods.
- **Tester Instructions**:
  - Unit test `CommandJournalTest.kt` verifying correct recording and LIFO inverted retrieval.

### Task 4.2: 5-Second Active Tracking FSM State
- **Status**: `- [x]`
- **Target File(s)**: `CatTrackerEngine.kt`
- **Description**: Build state machine controller managing the 5.0-second tracking window and steering updates.
- **Builder Instructions**:
  - Trigger 5.0-second countdown when cat is detected in IDLE state.
  - Adjust steering direction every 200-300ms based on spatial zone (`Zone.LEFT` -> Turn Left, `Zone.CENTER` -> Forward, `Zone.RIGHT` -> Turn Right).
  - Log each active command segment into `CommandJournal`.
  - Automatically transition to `RETURNING_TO_ORIGIN` state at 5.0s mark.
- **Tester Instructions**:
  - Unit test tracking state duration, zone-to-steering mapping, and journal logging accuracy.

---

## Epic 5: Autonomous Reverse Return-to-Origin Execution

### Task 5.1: Inverted Command Sequence Generator
- **Status**: `- [x]`
- **Target File(s)**: `CommandJournal.kt`, `ReturnToOriginEngine.kt`
- **Description**: Implement command inversion logic for LIFO playback.
- **Builder Instructions**:
  - Convert `FORWARD` $\rightarrow$ `BACKWARD`, `BACKWARD` $\rightarrow$ `FORWARD`.
  - Convert differential turns (e.g. Left Turn $\rightarrow$ Right Turn or Inverted Left Turn).
  - Preserve exact duration `durationMs` for each segment.
- **Tester Instructions**:
  - Unit test `InversionLogicTest.kt` confirming exact mathematical inverse of arbitrary drive sequences.

### Task 5.2: Sequential Inverted Playback Engine
- **Status**: `- [x]`
- **Target File(s)**: `ReturnToOriginEngine.kt`
- **Description**: Sequentially execute inverted command log entries on Robot J.
- **Builder Instructions**:
  - Iterate through inverted journal entries, setting LED indicator to **GREEN**.
  - Execute each entry for its logged `durationMs` duration using coroutine delays.
  - Upon completion, dispatch `stopMovementAndLights()`, clear journal, and transition back to `IDLE_MONITORING`.
- **Tester Instructions**:
  - Simulation test for return execution sequence, ensuring motors stop after last step.

---

## Epic 6: Telemetry UI, FSM Orchestration & Safety Failsafes

### Task 6.1: Main FSM ViewModel Integration
- **Status**: `- [x]`
- **Target File(s)**: `RobotFsmViewModel.kt`, [`MainActivity.kt`](file:///C:/Users/kiara/AndroidStudioProjects/BarkingDog/app/src/main/java/com/example/barkingdog/MainActivity.kt)
- **Description**: Unify BLE connection, camera analysis, heartbeat timer, tracking engine, and return engine in a single ViewModel.
- **Builder Instructions**:
  - Expose `uiState` flow containing FSM state (`IDLE`, `TRACKING`, `RETURNING`, `ERROR`), connection status, timer countdowns, and active journal size.
- **Tester Instructions**:
  - ViewModel unit test verifying full lifecycle state transitions (`IDLE` $\rightarrow$ `TRACKING` $\rightarrow$ `RETURNING` $\rightarrow$ `IDLE`).

### Task 6.2: Status Telemetry Overlay & Emergency Stop Control
- **Status**: `- [x]`
- **Target File(s)**: `RobotDashboardOverlay.kt`, [`MainActivity.kt`](file:///C:/Users/kiara/AndroidStudioProjects/BarkingDog/app/src/main/java/com/example/barkingdog/MainActivity.kt)
- **Description**: Add real-time top telemetry banner and floating emergency stop button.
- **Builder Instructions**:
  - Top Banner: Shows BLE status, FSM State, remaining tracking/heartbeat seconds, and return step counter.
  - Floating Emergency Stop Button: Tapping immediately halts motors, clears queues, and resets state.
- **Tester Instructions**:
  - Verify Compose UI renders status indicators correctly and Emergency Stop button cancels active coroutines instantly.

---

## Progress Summary

| Epic | Total Tasks | Completed | In Progress | Remaining |
|---|---|---|---|---|
| 1. BLE Protocol & Foundation | 2 | 2 | 0 | 0 |
| 2. Connection Maintenance (Heartbeat) | 2 | 2 | 0 | 0 |
| 3. Vision & Spatial Pipeline | 3 | 3 | 0 | 0 |
| 4. 5s Tracking & Journaling | 2 | 2 | 0 | 0 |
| 5. Return-to-Origin Engine | 2 | 2 | 0 | 0 |
| 6. UI, Telemetry & Safety | 2 | 2 | 0 | 0 |
| **Total** | **13** | **13** | **0** | **0** |
