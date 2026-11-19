# Tasks: Apitor Robot J Bluetooth Keep-Alive via Periodic Random LED Color Changes

**Input**: Design documents from `/specs/009-ble-led-keepalive/`  
**Prerequisites**: [plan.md](plan.md), [spec.md](spec.md), [research.md](research.md), [data-model.md](data-model.md), [ble-led-keepalive-contract.md](contracts/ble-led-keepalive-contract.md), [quickstart.md](quickstart.md)

**Tests**: Included per Constitution Principle V (*Verification-First & Hardware-Decoupled Testability*) and Quality Gate #1 (BLE packet formatting, scheduler timing, and rate-limited queue priority tests MUST pass before live hardware actuation).

**Organization**: Tasks are grouped by user story to enable independent implementation and testing of each story.

## Format: `[ID] [P?] [Story] Description`

- **[P]**: Can run in parallel (different files, no dependencies on incomplete tasks)
- **[Story]**: Which user story this task belongs to (`[US1]`, `[US2]`, `[US3]`)
- Exact repository-relative file paths are included in every task description.

---

## Phase 1: Setup (Shared Infrastructure)

**Purpose**: Verify baseline project build and existing BLE unit tests before introducing keep-alive changes.

- [X] T001 Verify baseline BLE unit tests pass (`.\gradlew.bat :app:testDebugUnitTest --tests "com.example.robotjcontrolerfixedcamera_as.ble.*"`) across `app/src/test/java/com/example/robotjcontrolerfixedcamera_as/ble/BlePacketSerializerTest.kt` and `app/src/test/java/com/example/robotjcontrolerfixedcamera_as/ble/BleRateLimitedQueueTest.kt`

---

## Phase 2: Foundational (Blocking Prerequisites)

**Purpose**: Core domain model, verified Apitor Robot J 7-byte LED frame serializer, and backward-compatible BLE transport interface contract shared across all user stories.

**⚠️ CRITICAL**: No user story work can begin until this phase is complete.

- [X] T002 Create `LedColor` enum with exact Apitor protocol codes (`OFF=0x00`, `RED=0x01`, `ORANGE=0x02`, `YELLOW=0x03`, `GREEN=0x04`, `CYAN=0x05`, `BLUE=0x06`, `PURPLE=0x07`, `WHITE=0x0A`), `VISIBLE_COLORS: List<LedColor>` excluding `OFF`, and O(1) `pickNextRandomVisibleColor(previousColor: LedColor? = null, random: Random = Random.Default): LedColor` guaranteeing non-`OFF` and non-repeating consecutive selection in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/domain/model/LedColor.kt`
- [X] T003 [P] Add Apitor Robot J LED protocol constants (`APITOR_CMD_LED = 0x04`, `APITOR_LED_INDEX_ALL = 0x04`, `APITOR_LED_FRAME_LENGTH_BYTES = 7`) and `buildApitorLedFrame(color: LedColor, ledIndex: Byte = APITOR_LED_INDEX_ALL): ByteArray` returning `[0x55, 0xAA, 0x04, ledIndex, color.protocolCode, 0x00, 0x00]` in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/ble/BlePacketSerializer.kt` (depends on T002)
- [X] T004 [P] Add backward-compatible default no-op `fun enqueueLedCommand(color: LedColor) {}` to `BleTransportDriver` interface in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/ble/BleTransportDriver.kt` (depends on T002)
- [X] T005 Add deterministic unit tests for all 9 `LedColor` 7-byte reference vectors (`55 AA 04 04 <color> 00 00`), `BlePacketSerializer.isValidFrame(ledFrame) == false` separation from 5-byte motor frames, and `LedColor.pickNextRandomVisibleColor` excluding `OFF` with 0 back-to-back repeats across 1,000 seeded draws in `app/src/test/java/com/example/robotjcontrolerfixedcamera_as/ble/BlePacketSerializerTest.kt` (depends on T003)

**Checkpoint**: Foundation ready — `LedColor`, Apitor LED wire serialization, and `BleTransportDriver` contract are implemented and unit-tested. User story phases can proceed.

---

## Phase 3: User Story 1 - Automatic Keep-Alive LED Heartbeat While Connected and Idle (Priority: P1) 🎯 MVP

**Goal**: Automatically send a randomly chosen visible (non-off, non-repeating) Apitor Robot J onboard LED color command every 60 seconds while connected and idle (across both Manual Mode and Auto Mode), keeping the robot powered on and the Bluetooth link alive.

**Independent Test**: Simulate 30 consecutive virtual minutes (`1,800,000 ms`) in JVM unit tests and verify 30 LED ticks fire at exact 60,000 ms intervals with 0 `OFF` selections, 0 back-to-back duplicates, 0 motor frames, and resilient continuation after a transient callback failure; confirm live hardware LED changes every 60 s while idle.

### Tests for User Story 1 ⚠️

> **NOTE: Write these tests FIRST, ensure they FAIL before implementing T008–T010.**

- [X] T006 [P] [US1] Create virtual-time unit tests for `BleKeepAliveScheduler` verifying `DEFAULT_INTERVAL_MS = 60_000L`, `require(intervalMs > 0L)`, first tick at 60,000 ms, 30 consecutive ticks over 30 simulated minutes (`1,800,000 ms`) with 0 `OFF` selections and 0 back-to-back repeats, and graceful continuation after a transient exception in `onKeepAliveTick` in `app/src/test/java/com/example/robotjcontrolerfixedcamera_as/ble/BleKeepAliveSchedulerTest.kt`
- [X] T007 [P] [US1] Add unit test verifying `BleRateLimitedQueue.enqueueLedColor(color)` dispatches exact 7-byte Apitor LED frames (`55 AA 04 04 <color> 00 00`) immediately while idle without emitting any motor frames in `app/src/test/java/com/example/robotjcontrolerfixedcamera_as/ble/BleRateLimitedQueueTest.kt`

### Implementation for User Story 1

- [X] T008 [P] [US1] Implement hardware-decoupled `BleKeepAliveScheduler(scope, intervalMs = DEFAULT_INTERVAL_MS, random = Random.Default, onKeepAliveTick)` enforcing `require(intervalMs > 0L)`, `DEFAULT_INTERVAL_MS = 60_000L`, `isRunning`, `lastColor`, `start()`, `stop()`, non-repeating visible color selection via `LedColor.pickNextRandomVisibleColor`, and `runCatching` resilience on transient tick exceptions in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/ble/BleKeepAliveScheduler.kt`
- [X] T009 [P] [US1] Add isolated `ledChannel = Channel<LedColor>(Channel.CONFLATED)` and `enqueueLedColor(color: LedColor)` dispatching `BlePacketSerializer.buildApitorLedFrame(color)` via `packetSender` in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/ble/BleRateLimitedQueue.kt`
- [X] T010 [US1] Instantiate `BleKeepAliveScheduler` on `bleScope`, implement `override fun enqueueLedCommand(color: LedColor)` (guarded by `_connectionState.value.isConnected`), start `keepAliveScheduler.start()` upon post-auth GATT readiness (`isConnected = true`), and update `dispatchMotorPayloadToHardware` documentation/naming to reflect verbatim 7-byte LED frame dispatch in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/ble/AndroidBleGattDriver.kt` (depends on T008, T009)

**Checkpoint**: User Story 1 (MVP) is complete and independently testable — connected idle robots receive a random visible LED keep-alive command every 60 seconds with 0 motor commands.

---

## Phase 4: User Story 2 - Clean Keep-Alive Lifecycle Across Connect, Disconnect, and Reconnect (Priority: P2)

**Goal**: Strictly bind keep-alive execution to active post-auth Bluetooth connections so zero LED commands are emitted while disconnected/connecting, disconnect or link loss halts the scheduler immediately, and repeated reconnects always run at most one active 60-second schedule with no stale queued LED frames.

**Independent Test**: Run virtual-time unit tests covering 0 ticks before `start()`, immediate cancellation and `lastColor` reset on `stop()`, idempotent `start()` while running, 5 consecutive `start()`/`stop()` reconnect cycles yielding strictly 1 tick per 60,000 ms, and `BleRateLimitedQueue.stop()` draining queued LED frames; audit `AndroidBleGattDriver` disconnect/handshake guards.

### Tests for User Story 2 ⚠️

- [X] T011 [P] [US2] Add lifecycle unit tests verifying 0 ticks before `start()`, immediate halt and `lastColor == null` on `stop()`, idempotent `start()` while already running (no duplicate timers), and strictly 1 tick per 60,000 ms across 5 consecutive `start()`/`stop()` reconnect cycles in `app/src/test/java/com/example/robotjcontrolerfixedcamera_as/ble/BleKeepAliveSchedulerTest.kt`
- [X] T012 [P] [US2] Add unit test verifying `BleRateLimitedQueue.stop()` drains any pending queued `LedColor` so restarting the queue emits 0 stale LED frames in `app/src/test/java/com/example/robotjcontrolerfixedcamera_as/ble/BleRateLimitedQueueTest.kt`

### Implementation for User Story 2

- [X] T013 [P] [US2] Update `BleRateLimitedQueue.stop()` to drain both `commandChannel.tryReceive()` and `ledChannel.tryReceive()` before cancelling `consumerJob` in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/ble/BleRateLimitedQueue.kt`
- [X] T014 [US2] Guard post-handshake activation in `onServicesDiscovered` against mid-handshake disconnect/replacement (`if (userInitiatedDisconnect || activeGatt !== gatt || motorCharacteristic == null) return@launch`) and call `keepAliveScheduler.stop()` in `disconnect()`, `BluetoothProfile.STATE_DISCONNECTED`, and `closeGattInternal()` in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/ble/AndroidBleGattDriver.kt` (depends on T010)

**Checkpoint**: User Story 2 is complete and independently testable — keep-alive starts only on active post-auth links, stops immediately on any disconnect or app teardown, and never duplicates timers across reconnects.

---

## Phase 5: User Story 3 - Non-Interference With Navigation, Manual Driving, and Safety Controls (Priority: P2)

**Goal**: Guarantee that keep-alive LED frames never delay, overwrite, collide with, or preempt 20 Hz navigation motor commands or Emergency Stop 3× `[0, 0]` bursts, while still dispatching once-per-minute LED updates during continuous navigation and while halted in connected Emergency Stop.

**Independent Test**: Run `BleRateLimitedQueueTest` verifying motor-first ordering + LED non-starvation across continuous 20 Hz driving, immediate Emergency Stop preemption draining pending motor and LED slots with serialized 3× `[0, 0]` dispatch and 0 overlapping `packetSender` calls, and clean post-Emergency-Stop LED dispatch with 0 non-zero motor frames.

### Tests for User Story 3 ⚠️

- [X] T015 [US3] Add concurrency and priority unit tests verifying (a) motor commands always dispatch ahead of a waiting LED frame during continuous 20 Hz streaming while the pending LED frame still dispatches without starvation, (b) `triggerEmergencyStopBurst()` immediately drains pending motor and LED slots and sends 3× `[0, 0]` stop frames with 0 concurrent `packetSender` overlap, and (c) LED frames enqueued after Emergency Stop burst completes still dispatch cleanly without emitting motor movement frames in `app/src/test/java/com/example/robotjcontrolerfixedcamera_as/ble/BleRateLimitedQueueTest.kt`

### Implementation for User Story 3

- [X] T016 [US3] Implement `Mutex` write serialization (`writeMutex.withLock`), `@Volatile emergencyBurstActive` preemption guard, motor-biased `kotlinx.coroutines.selects.select` with single non-starving piggyback LED dispatch after motor writes, and Emergency Stop draining of both `commandChannel` and `ledChannel` in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/ble/BleRateLimitedQueue.kt` (depends on T013, T015)

**Checkpoint**: User Story 3 is complete and independently testable — Emergency Stop and real-time 20 Hz motor navigation always take strict priority with serialized single-in-flight GATT writes.

---

## Phase 6: Polish & Cross-Cutting Concerns

**Purpose**: Full-project regression verification, debug APK build check, and Constitution Quality Gate audit.

- [X] T017 Run full JVM unit test suite (`.\gradlew.bat :app:testDebugUnitTest`) to verify 100% pass rate across new BLE tests and all existing control, homography, vision, thermal, and `ControllerViewModel` test suites per `specs/009-ble-led-keepalive/quickstart.md`
- [X] T018 Run debug APK build (`.\gradlew.bat :app:assembleDebug`) and audit coroutine/GATT lifecycle cleanup in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/ble/AndroidBleGattDriver.kt`, `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/ble/BleKeepAliveScheduler.kt`, and `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/ble/BleRateLimitedQueue.kt` against Constitution Quality Gate #2

---

## Dependencies & Execution Order

### Phase Dependencies

- **Setup (Phase 1)**: No dependencies — can start immediately (`T001`).
- **Foundational (Phase 2)**: Depends on Setup (`T001`) — **BLOCKS** all user stories (`T002` → `T003`/`T004` → `T005`).
- **User Story 1 (Phase 3 — P1 MVP)**: Depends on Foundational (`Phase 2`). Delivers core 60-second random LED keep-alive while idle.
- **User Story 2 (Phase 4 — P2)**: Depends on Phase 3 (`T008`–`T010`) for `AndroidBleGattDriver` / `BleRateLimitedQueue` lifecycle hooks; `T011`–`T013` can be prepared immediately once Phase 3's scheduler and queue exist.
- **User Story 3 (Phase 5 — P2)**: Depends on `BleRateLimitedQueue` LED slot (`T009`, `T013`); upgrades queue arbitration to `Mutex` + motor-biased `select` + Emergency Stop preemption.
- **Polish (Phase 6)**: Depends on Phases 3, 4, and 5 completion (`T017`, `T018`).

### User Story Dependency Graph

```text
Phase 1 (Setup: T001)
   │
   ▼
Phase 2 (Foundational: T002 ──► [T003 || T004] ──► T005)
   │
   ▼
Phase 3 (US1 MVP: [T006 || T007] ──► [T008 || T009] ──► T010)
   │
   ├───────────────────────────────────┐
   ▼                                   ▼
Phase 4 (US2 Lifecycle:             Phase 5 (US3 Priority & Safety:
  [T011 || T012 || T013] ──► T014)    T015 ──► T016)
   │                                   │
   └───────────────┬───────────────────┘
                   ▼
         Phase 6 (Polish: T017 ──► T018)
```

### Parallel Opportunities

- **Phase 2**: `T003` (`BlePacketSerializer.kt`) and `T004` (`BleTransportDriver.kt`) touch separate files and can run in parallel right after `T002`.
- **Phase 3 (US1)**: `T006` (`BleKeepAliveSchedulerTest.kt`) and `T007` (`BleRateLimitedQueueTest.kt`) can run in parallel; `T008` (`BleKeepAliveScheduler.kt`) and `T009` (`BleRateLimitedQueue.kt`) can run in parallel.
- **Phase 4 (US2)**: `T011` (`BleKeepAliveSchedulerTest.kt`), `T012` (`BleRateLimitedQueueTest.kt`), and `T013` (`BleRateLimitedQueue.kt`) touch separate concerns/files (with `T012` before `T013` if practicing strict TDD on queue drain).
- **Phases 4 & 5**: `T014` (`AndroidBleGattDriver.kt`) and `T015`–`T016` (`BleRateLimitedQueueTest.kt` / `BleRateLimitedQueue.kt`) touch disjoint files once `T013` lands, allowing parallel completion.

---

## Parallel Example: User Story 1

```text
# 1. Write failing US1 unit tests in parallel:
T006 [P] [US1] BleKeepAliveSchedulerTest.kt (60s cadence, 30 virtual minutes, resilience)
T007 [P] [US1] BleRateLimitedQueueTest.kt (idle LED frame dispatch, 0 motor frames)

# 2. Implement US1 pure-Kotlin BLE modules in parallel:
T008 [P] [US1] BleKeepAliveScheduler.kt
T009 [P] [US1] BleRateLimitedQueue.kt (ledChannel + enqueueLedColor)

# 3. Wire into Android GATT driver:
T010 [US1] AndroidBleGattDriver.kt (scheduler wiring + post-auth start)
```

---

## Implementation Strategy

### MVP First (User Story 1 Only)

1. Complete Phase 1 (Setup) and Phase 2 (Foundational: `LedColor`, `BlePacketSerializer`, `BleTransportDriver`).
2. Complete Phase 3 (User Story 1: `BleKeepAliveScheduler`, idle `BleRateLimitedQueue` LED dispatch, `AndroidBleGattDriver` post-auth wiring).
3. **STOP and VALIDATE**: Run `:app:testDebugUnitTest --tests "*.ble.*"` to confirm 60-second random non-repeating LED keep-alive works cleanly across 30 virtual minutes.

### Incremental Delivery

1. **Setup + Foundational** → Verified Apitor LED wire format (`55 AA 04 04 <color> 00 00`) and visible non-repeating `LedColor` picker.
2. **Add US1 (MVP)** → Idle Apitor Robot J stays awake indefinitely with 1-minute random LED changes.
3. **Add US2 (Lifecycle)** → Race-free disconnect/link-loss/teardown cleanup and single-timer reconnect safety.
4. **Add US3 (Priority & Safety)** → `Mutex`-serialized GATT writes with motor-first priority, LED non-starvation during 20 Hz driving, and immediate Emergency Stop preemption.
5. **Polish & Hardware Quickstart** → Full unit test suite, debug APK build, and optional live 30-minute physical Robot J validation per [quickstart.md](quickstart.md).
