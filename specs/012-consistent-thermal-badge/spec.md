# Feature Specification: Consistent Thermal Status Layout

**Feature Branch**: `fix/ui-issue`

**Created**: 2026-11-28

**Status**: Draft

**Input**: User description: "the text showing \"Thermal: OK\" does not look to have a good layout and when it is changed to not be OK, the text is conveted to vertical layout which pushes the camera footage pane up and in small size. it changes the screen layout. we want to change the thermal text to be consistent."

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Stable Screen Layout & Camera Viewport Across Thermal Changes (Priority: P1)

When an operator monitors the room or controls the robot in the normal split-screen view, the device may heat up and transition from normal thermal operation to a thermally mitigated (throttled) state—and later cool back down to normal. Regardless of thermal status changes or long system state names, the control panel height MUST remain constant so the live overhead camera footage pane above it never shrinks, shifts upward, or changes aspect/size.

**Why this priority**: In the current layout, a long non-OK thermal message wraps vertically into multiple narrow lines inside the status area, expanding the control panel upward and shrinking the overhead camera view where the operator watches the robot and floor.

**Independent Test**: Can be fully tested by displaying the main controller screen in normal thermal status, switching the device thermal state to severe/throttled and back to normal across every system state (including `READY_CALIBRATED`, `TRACKING_LOST`, and `EMERGENCY_STOP`), and verifying that the camera viewport bounds and control panel height remain identical.

**Acceptance Scenarios**:

1. **Given** the operator is viewing the live camera feed above the control panel in normal thermal status, **When** the device transitions to a thermally throttled state, **Then** the control panel height and live camera viewport size remain completely unchanged (`0%` camera pane shrinkage).
2. **Given** the device is in a thermally throttled state alongside a long system state label (such as `READY_CALIBRATED` or `EMERGENCY_STOP`), **When** the status header renders, **Then** the thermal indicator stays on a single horizontal line without wrapping vertically or pushing neighboring labels or buttons out of alignment.
3. **Given** the device cools back down from throttled to normal thermal status, **When** the thermal status updates, **Then** the screen layout remains completely stationary with zero flicker or vertical reflow.

---

### User Story 2 - Consistent, Readable Single-Line Thermal Indicator Formatting (Priority: P1)

Instead of pairing `"Thermal: OK"` with an inconsistently long multi-word throttling string that breaks into narrow vertical text next to the state label, the thermal indicator uses a uniform, concise single-line `"Thermal: <Status>"` format placed in a clean, well-proportioned slot in the status header so it looks balanced and consistent in every state.

**Why this priority**: Even when thermal status is `"OK"`, squeezing the badge beside long system state names creates cramped, uneven visual alignment; giving the thermal indicator consistent wording and clean horizontal placement solves both visual polish and layout stability together.

**Independent Test**: Can be fully tested by inspecting the status header in both normal (`"Thermal: OK"`) and throttled (`"Thermal: Throttled"`) states on standard and compact portrait phone screens, verifying single-line rendering, clean alignment with the system state, Bluetooth status, and action buttons (`Recalibrate Floor`, `Connect BLE` / `Disconnect`), and zero text clipping or overlap.

**Acceptance Scenarios**:

1. **Given** normal thermal operation, **When** inspecting the control panel status header, **Then** the thermal indicator displays `"Thermal: OK"` cleanly on a single horizontal line without crowding the system state label or header buttons.
2. **Given** thermally mitigated operation, **When** inspecting the control panel status header, **Then** the thermal indicator displays `"Thermal: Throttled"` cleanly on a single horizontal line in the exact same header slot with distinct warning color emphasis.
3. **Given** a compact portrait phone display or elevated system font scaling, **When** both normal and throttled thermal states are displayed alongside long Bluetooth device names or system states, **Then** no label stacks vertically letter-by-letter or overlaps adjacent controls.

---

### User Story 3 - Unchanged Thermal Protection & Clear Throttling Awareness (Priority: P2)

While simplifying and stabilizing the thermal badge layout, operators still need immediate visual awareness when thermal mitigation is active, and all underlying heat-protection behaviors (reducing vision load to protect the device when hot) must continue operating identically.

**Why this priority**: Layout stability must not hide critical thermal warning feedback or weaken existing thermal safety protections.

**Independent Test**: Can be fully tested by triggering severe thermal status and verifying both clear visual color/text contrast on the thermal indicator and unchanged activation of thermal vision mitigation.

**Acceptance Scenarios**:

1. **Given** the device enters severe thermal status, **When** the operator glances at the control panel, **Then** the thermal indicator shifts to high-contrast warning colors and `"Thermal: Throttled"` wording while background thermal vision mitigation engages normally.
2. **Given** thermal status returns below the severe threshold, **When** the status updates, **Then** the thermal indicator restores its normal calm styling (`"Thermal: OK"`) and full vision processing resumes as before.

---

### Edge Cases

- **Longest state name + connected device name + throttled status**: When `READY_CALIBRATED` or `EMERGENCY_STOP` is active on a compact portrait screen width with a connected robot name, the thermal indicator and neighboring action buttons (`Recalibrate Floor`, `Disconnect`) must remain cleanly aligned without vertical character wrapping.
- **Elevated accessibility font scaling**: Under larger system font sizes, the thermal indicator must stay single-line and keep the header balanced without distorting the camera viewport height.
- **Rapid thermal status oscillation**: Repeated transitions between normal and throttled thermal levels must cause zero vertical layout jitter or camera preview resizing.
- **Full-screen floor calibration transition**: Entering full-screen floor calibration hides the control panel as designed; exiting calibration restores the consistent thermal indicator layout cleanly.
- **Safety modals and active alerts**: Emergency Stop dialogs, tracking-lost banners, and out-of-bounds alerts continue functioning identically without layout conflict.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: System MUST render the thermal status indicator strictly on a single horizontal line across all thermal states, preventing multi-line or vertical wrapping.
- **FR-002**: System MUST use a consistent, concise label format across thermal states (`"Thermal: OK"` during normal operation and `"Thermal: Throttled"` when thermal mitigation is active) with distinct visual warning styling when throttled.
- **FR-003**: System MUST place the thermal status indicator in a clean, dedicated visual slot within the control panel status header so it never crowds, clips, or forces vertical wrapping of the system state label, Bluetooth status label, or header action buttons (`Recalibrate Floor`, `Connect BLE` / `Disconnect`).
- **FR-004**: Transitioning between normal and throttled thermal states MUST NOT change the vertical height of the control panel or shrink, shift, or reflow the live camera viewport above it.
- **FR-005**: System MUST maintain clean alignment and legibility of the thermal status indicator and header controls on compact portrait phone screens without text overlap or button crowding.
- **FR-006**: System MUST preserve all existing automatic thermal monitoring and performance mitigation behaviors unchanged.
- **FR-007**: System MUST preserve all existing control panel controls, telemetry readouts, targeting mode switches, and safety banners with zero functional regression.

### Key Entities

- **Thermal Status Indicator**: The concise single-line visual status badge communicating normal operation (`"Thermal: OK"`) or active thermal mitigation (`"Thermal: Throttled"`) with matching normal and warning visual emphasis.
- **Status Header Region**: The upper section of the control panel presenting system state, Bluetooth connection status, thermal status indicator, and primary session action buttons within a consistent height footprint.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: **Zero Camera Viewport Shrinkage**: Transitioning between normal and throttled thermal states produces `0%` change in live camera preview height and `0%` change in overall control panel height.
- **SC-002**: **100% Single-Line Rendering**: The thermal status indicator remains strictly `1` horizontal line (`0` vertical wraps) across all `8` system states (`DISCONNECTED`, `CONNECTING`, `IDLE_UNSET`, `READY_CALIBRATED`, `NAVIGATING`, `TRACKING_LOST`, `ARRIVED`, `EMERGENCY_STOP`) and all thermal states.
- **SC-003**: **Clean Portrait Alignment**: `0` instances of overlapping text, clipped buttons, or vertical letter stacking occur in the status header on standard and compact portrait smartphone displays.
- **SC-004**: **Consistent At-a-Glance Readability**: Operators immediately distinguish normal vs. throttled thermal states via consistent `"Thermal: <Status>"` phrasing and clear normal-vs-warning color contrast without expanding panel height.
- **SC-005**: **Zero Functional Regression**: `100%` of existing thermal management and control panel automated verification checks continue passing cleanly.

## Assumptions

- **Portrait Split-Screen Monitoring Layout**: The primary operating screen keeps the overhead camera preview above the control panel in portrait orientation.
- **Concise Throttled Label**: Detailed internal mitigation metrics (such as reduced capture resolution, frame rate cap, or region-of-interest cropping) do not need to be spelled out inline inside the compact thermal badge; `"Thermal: Throttled"` with warning styling clearly communicates active mitigation while keeping layout geometry identical to `"Thermal: OK"`.
