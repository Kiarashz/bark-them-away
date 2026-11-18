# Feature Specification: Apitor Robot J Bluetooth Keep-Alive via Periodic Random LED Color Changes

**Feature Branch**: `009-ble-led-keepalive`

**Created**: 2026-11-18

**Status**: Draft

**Input**: User description: "bluetooth connection to the apitor robot j drops after a no-activity period as te robot turns off. to keep it alive, the app should command the robot to change the led color every minute to some random color."

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Automatic Keep-Alive LED Heartbeat While Connected and Idle (Priority: P1)

When an operator connects the app to the Apitor Robot J and leaves the robot stationary on standby (for example, while monitoring a room for cats in Manual Mode or Auto Mode without recent movement commands), the app automatically sends an LED color change command every 60 seconds (1 minute) with a newly chosen random visible color. Each periodic LED command resets the robot's onboard inactivity timer so the robot remains powered on and the Bluetooth connection stays alive without requiring any physical or manual intervention from the operator.

**Why this priority**: Preventing unexpected robot auto-shutdown and Bluetooth disconnection during idle monitoring periods is the core problem this feature solves. Without it, unattended monitoring stops working whenever no movement occurs for several minutes.

**Independent Test**: Can be fully tested by connecting the app to the Apitor Robot J, leaving the robot completely stationary with no manual taps or cat detections for a duration longer than the robot's normal auto-power-off timeout (e.g., 15 minutes), and verifying that the robot's onboard LED changes to a different random visible color once every minute and the Bluetooth connection never drops.

**Acceptance Scenarios**:

1. **Given** the app is connected via Bluetooth to the Apitor Robot J and the robot is idle (not moving), **When** 60 seconds elapse, **Then** the app automatically sends a command to change the robot's onboard LED to a randomly selected visible color, and the robot remains powered on and connected.
2. **Given** the app remains connected to an idle Apitor Robot J over multiple consecutive minutes, **When** each 60-second interval elapses, **Then** the app sends a new random visible LED color that differs from the immediately preceding keep-alive color, keeping the robot awake and connected across the entire standby session.
3. **Given** the app is connected to the Apitor Robot J in either Manual Mode or Auto Mode, **When** no movement commands are issued during standby, **Then** the periodic 1-minute random LED color keep-alive runs automatically in both modes without requiring any extra user action to enable it.

---

### User Story 2 - Clean Keep-Alive Lifecycle Across Connect, Disconnect, and Reconnect (Priority: P2)

The keep-alive schedule follows the Bluetooth connection lifecycle automatically. It starts as soon as a Bluetooth connection to the Apitor Robot J is established, stops immediately if the user disconnects or the Bluetooth link drops unexpectedly, and restarts cleanly as a single 1-minute schedule when the user reconnects—never accumulating duplicate timers or attempting to send LED commands while disconnected.

**Why this priority**: Proper lifecycle management prevents wasted device battery, error storms while disconnected, and accelerated/duplicated LED flashes after repeated reconnects.

**Independent Test**: Can be fully tested by connecting, waiting for at least one keep-alive LED change, disconnecting and confirming no keep-alive commands are sent while disconnected, then reconnecting multiple times and verifying that the LED still changes strictly once per 60-second interval.

**Acceptance Scenarios**:

1. **Given** the app is not connected to the robot, **When** time passes while disconnected or while scanning/connecting, **Then** the app does not issue keep-alive LED commands.
2. **Given** the app is connected and the 1-minute keep-alive is active, **When** the user taps Disconnect or the robot unexpectedly powers off / loses Bluetooth connection, **Then** the app immediately stops the keep-alive schedule and does not emit further LED commands until a new connection is established.
3. **Given** the app previously disconnected from the robot and then reconnects (once or repeatedly), **When** the new connection becomes active, **Then** exactly one 1-minute keep-alive schedule runs, producing one LED color change per minute (not multiple overlapping changes).

---

### User Story 3 - Non-Interference With Navigation, Manual Driving, and Safety Controls (Priority: P2)

Periodic keep-alive LED commands never interfere with robot movement, real-time steering responsiveness, or emergency safety halts. Sending an LED color change never activates or alters the robot's wheel motors, never delays or drops active navigation or Emergency Stop commands, and keeps the robot responsive when a movement target arrives right after a long idle period.

**Why this priority**: The robot operates in an indoor environment under closed-loop camera control with strict safety guarantees; a background keep-alive heartbeat must never degrade steering precision, delay an Emergency Stop, or cause unintended wheel motion.

**Independent Test**: Can be fully tested by (a) verifying the robot remains completely stationary across multiple keep-alive LED changes while idle, (b) triggering active navigation and an Emergency Stop across a 60-second boundary to confirm steering and stopping respond without hesitation, and (c) triggering a movement target after an extended idle period to verify the robot responds immediately.

**Acceptance Scenarios**:

1. **Given** the robot is connected and stationary (idle, arrived, or halted by Emergency Stop), **When** a 1-minute keep-alive LED color change is sent, **Then** the robot's wheels remain completely stationary and its operational state does not change.
2. **Given** the robot is actively navigating toward a destination when a 60-second keep-alive interval occurs, **When** the keep-alive LED color command is dispatched, **Then** active navigation continues smoothly without dropping, stalling, or overriding steering commands.
3. **Given** the user triggers an Emergency Stop at or near the moment a keep-alive LED command is scheduled, **When** Emergency Stop executes, **Then** motor-halt commands always take immediate priority and are never delayed or preempted by an LED keep-alive command.

---

### Edge Cases

- **App backgrounded or closed**: When the app is closed or exits its active connected session and tears down the Bluetooth connection, the keep-alive schedule stops immediately so no orphaned background activity continues.
- **Transient command transmission failure**: If a single keep-alive LED command fails to transmit while the Bluetooth connection is still reported as active, the app handles the failure gracefully without crashing or entering an error state, and attempts the next scheduled keep-alive at the following 60-second interval.
- **Robot battery physically depleted or switched off**: If the robot powers off due to an empty battery or physical power switch, the Bluetooth disconnect event halts the keep-alive schedule cleanly and the app transitions to its normal disconnected state.
- **Repeated random color selection**: If the random color generator selects the same color as the previous keep-alive tick, the system selects a different visible color so every minute produces an observable change and confirms active communication.
- **Off/dark color avoidance**: The random color selection avoids selecting "off" (all color channels zero / unlit) so the keep-alive command reliably turns on/changes the LED as a clear visual heartbeat.
- **Rapid connect/disconnect cycles**: Rapidly connecting, cancelling, disconnecting, and reconnecting never leaves stale scheduled tasks running concurrently.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: While an active Bluetooth connection to the Apitor Robot J is established, the system MUST automatically send an onboard LED color change command to the robot every 60 seconds (1 minute).
- **FR-002**: Each keep-alive LED command MUST choose a random visible (lit, non-off) color supported by the Apitor Robot J's onboard LEDs.
- **FR-003**: Consecutive keep-alive LED commands MUST NOT repeat the exact same color back-to-back, ensuring each 1-minute heartbeat produces a visible LED color change.
- **FR-004**: The keep-alive mechanism MUST start automatically when the Bluetooth connection to the Apitor Robot J becomes active, without requiring manual activation by the user, and MUST operate regardless of whether the app is in Manual Mode or Auto Mode.
- **FR-005**: The keep-alive mechanism MUST stop immediately whenever the Bluetooth connection to the robot ends (whether via user-initiated disconnect, unexpected link loss, or app teardown) and MUST NOT send LED commands while disconnected or still connecting.
- **FR-006**: Reconnecting to the robot MUST result in at most one active keep-alive schedule at any time, preventing duplicate or overlapping LED commands.
- **FR-007**: Keep-alive LED commands MUST NOT command, enable, or alter wheel motor movement, and MUST NOT alter the robot's operational state (such as leaving Emergency Stop, Arrived, or Idle states).
- **FR-008**: Motor safety commands (such as Emergency Stop and loss-of-tracking motor halts) and active navigation commands MUST always take priority over keep-alive LED commands so keep-alive traffic never delays or preempts motor control.
- **FR-009**: If sending an individual keep-alive LED command fails transiently while still connected, the system MUST fail gracefully without crashing or dropping the user's session, and continue attempting subsequent scheduled keep-alive ticks until disconnected.

### Key Entities

- **Keep-Alive Heartbeat Schedule**: Represents the single active periodic 60-second timer bound to an active robot Bluetooth session; starts on connection, stops on disconnection, and tracks the most recently transmitted LED color to avoid back-to-back duplicates.
- **LED Color Command**: Represents a visible color assignment directed to the Apitor Robot J's onboard LED lighting (distinct from motor propulsion commands), carrying a randomly selected visible color value that resets the robot's onboard inactivity timer.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: When connected and left idle with no movement commands, the Apitor Robot J remains powered on and maintains an uninterrupted Bluetooth connection for at least 30 consecutive minutes (well beyond the robot's unassisted auto-power-off timeout), assuming sufficient robot battery charge.
- **SC-002**: While connected, the robot's onboard LED visibly changes to a new random color once every 60 seconds (within ±2 seconds timing accuracy) with 0 consecutive back-to-back duplicate colors and 0 unlit ("off") selections.
- **SC-003**: Across 100% of keep-alive LED transmissions while the robot is stationary (Idle, Ready, Arrived, or Emergency Stop), the robot exhibits 0 instances of unintended wheel motion or unintended operational state changes.
- **SC-004**: After 5 consecutive disconnect-and-reconnect cycles, exactly 1 keep-alive LED color change occurs per 60-second interval while connected, and 0 keep-alive commands are attempted while disconnected.
- **SC-005**: Active navigation responsiveness and Emergency Stop halt execution remain unaffected by keep-alive scheduling, with 0 dropped Emergency Stop commands and no measurable degradation in steering latency during 60-second heartbeat intervals.

## Assumptions

- Sending an onboard LED color command to the Apitor Robot J resets the robot firmware's auto-power-off inactivity timer in the same way as other active Bluetooth commands, and the robot's inactivity timeout is strictly longer than 60 seconds.
- Keep-alive is always enabled automatically whenever the app is connected to the robot; no separate user-facing toggle or interval configuration UI is required in this version.
- The color change applies uniformly to the robot's onboard programmable RGB LED(s) using the robot's supported color capabilities.
- During Emergency Stop while the Bluetooth link remains connected, keeping the Bluetooth connection alive via LED color changes (while strictly maintaining zero motor output and remaining locked in Emergency Stop until manually reset) is desirable so the operator does not need to physically power-cycle the robot after clearing Emergency Stop.
- The first keep-alive LED command is sent 60 seconds after the Bluetooth connection is established, and every 60 seconds thereafter, since establishing the connection itself counts as fresh activity.
