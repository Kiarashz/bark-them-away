# Feature Specification: Unobstructed Calibration Handles & Fixed-Height Status Layout

**Feature Branch**: `fix/ui-issue`

**Created**: 2026-11-28

**Status**: Draft

**Input**: User description: "there is an issue with the UI when calibrating. the dialog box hides the b2, and b3 points so users can't tap and move them as they are hidden behind the dialog box. we need to fix this issue. moreover, the status text that appears at the bottom of the screen, changes the entire layout when the text is long. for example, when track is lost, the message spans in multiple lines and causes the camera view to shring and when this happens multipe times it feels the screen is jumping up and down and is not consistent. please fix that too."

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Unobstructed Access to All Calibration Corner Handles (`B0`–`B3`) (Priority: P1)

During floor calibration mode, an operator needs to see and freely drag all four boundary corner handles (`B0`, `B1`, `B2`, and `B3`)—including bottom handles `B2` and `B3`, which sit in the lower portion of the camera frame and may be dragged all the way to the bottom edge of the camera image. The calibration control panel MUST remain completely clear of the interactive camera viewport so it never covers, hides, or blocks touch gestures on `B2`, `B3`, or any part of the camera view.

**Why this priority**: When the calibration control panel floats over the bottom of the camera view, `B2` and `B3` sit directly behind it and cannot be seen, tapped, or dragged—preventing operators from setting the safe drive boundary along the floor closest to the camera.

**Independent Test**: Can be fully tested by opening floor calibration mode on a portrait device, verifying that `B0`, `B1`, `B2`, and `B3` are all completely visible with zero overlap from the calibration controls, dragging `B2` and `B3` down to the bottom edge of the camera image and back without hitting or being blocked by any control panel, and confirming calibration with zero visual drift back in normal view.

**Acceptance Scenarios**:

1. **Given** the operator opens floor calibration mode, **When** the calibration screen renders with default or previously saved handles, **Then** all four handles (`B0`, `B1`, `B2`, `B3`) are 100% visible and unobstructed by the calibration control panel.
2. **Given** floor calibration mode is active, **When** the operator taps and drags `B2` or `B3` anywhere inside the camera image—including along its bottom edge—**Then** the calibration controls never overlap the handle or intercept touch input.
3. **Given** floor calibration mode is active, **When** inspecting the calibration controls (marker size input, auto-calibration / add-sample action, calibration status feedback, reset, cancel, confirm), **Then** all controls remain readable and interactive without covering the camera frame or its metric floor grid.
4. **Given** the operator repositions `B0`–`B3` and confirms calibration, **When** the view transitions back to normal operating mode, **Then** the locked boundary polygon remains aligned with the exact same physical floor locations (`0%` coordinate drift).

---

### User Story 2 - Rock-Solid Fixed-Height Bottom Status Area with Zero Screen Jumping (Priority: P1)

In normal operating mode, the bottom status region of the control panel displays transient messages such as operational prompts, tracking-lost recovery countdowns, out-of-bounds faults, and navigation alerts. Regardless of whether no message is present, a short confirmation appears, or a long multi-sentence warning triggers repeatedly (for example, during repeated marker occlusion / tracking-lost events), the bottom status region MUST maintain a constant, reserved vertical footprint so the control panel height never changes and the live overhead camera preview above never shrinks, expands, or jumps up and down.

**Why this priority**: Dynamic banner additions and multi-line wrapping status messages change the control panel's vertical height every time tracking drops and recovers, making the entire camera view visibly jump up and down and degrading operator confidence and tap accuracy.

**Independent Test**: Can be fully tested by alternating repeatedly between idle/normal tracking (empty or short status) and active navigation faults (such as triggering tracking-lost countdowns and out-of-bounds alerts with long messages) and verifying that the live camera viewport height and overall control panel height exhibit `0%` change across every transition.

**Acceptance Scenarios**:

1. **Given** the main controller screen is in normal operating mode, **When** the bottom status text transitions from empty to a long multi-clause alert or tracking-lost message, **Then** the control panel height and live camera viewport height remain completely unchanged (`0%` layout shift).
2. **Given** the robot marker repeatedly drops out and re-acquires during navigation, **When** tracking-lost recovery messages and normal navigation status alternate multiple times in rapid succession, **Then** the camera viewport stays completely stationary with zero vertical jumping or reflow.
3. **Given** multiple status conditions occur simultaneously (such as a tracking-lost countdown or out-of-bounds fault alongside an operational status message), **When** the control panel updates, **Then** the single highest-priority safety status renders inside the fixed-height status region rather than stacking additional dynamic banners that grow the panel.

---

### User Story 3 - Clear Legibility & Preserved Safety Visibility Inside Fixed Bounds (Priority: P2)

Within both the non-overlapping calibration control dock and the fixed-height normal status region, critical operator feedback (tracking-lost countdowns, out-of-bounds warnings, auto-calibration errors, and connection prompts) must remain clearly readable and severity-colored while staying strictly bounded inside its allocated height.

**Why this priority**: Fixing layout stability must preserve operator situational awareness for safety-critical faults and calibration guidance without clipping essential warnings prematurely or hiding the Emergency Stop workflow.

**Independent Test**: Can be tested by triggering tracking-lost countdowns, out-of-bounds faults, and calibration burst errors, verifying clear severity color coding, readable bounded wording (with graceful end-truncation only if exceeding the reserved lines), and uninterrupted Emergency Stop access.

**Acceptance Scenarios**:

1. **Given** tracking is lost during navigation, **When** the fixed-height status region updates, **Then** the tracking-lost state and remaining recovery time are clearly readable with high-contrast warning styling inside the constant-height slot.
2. **Given** an unusually long status or error message exceeds the fixed slot's line capacity, **When** rendered on a compact portrait screen, **Then** the text truncates cleanly with an ellipsis instead of expanding the control panel or pushing the camera viewport.
3. **Given** an error or multi-line guidance message appears during floor calibration mode, **When** displayed inside the calibration control dock, **Then** it remains bounded to a consistent height so the unobstructed camera viewport stays steady.

---

### Edge Cases

- **`B2` and `B3` placed at the extreme bottom edge of the camera image**: Dragging `B2` or `B3` to the bottom border (`100%` of frame height) must remain visible and grabbable without colliding with the calibration control dock below.
- **On-screen keyboard opened during marker size editing**: Focusing the marker size field in calibration mode must not permanently obscure `B2`/`B3` after dismissing the keyboard, and standard portrait layout restores cleanly.
- **Simultaneous fault states in normal mode**: If out-of-bounds fault, tracking-lost countdown, and a general alert message are active together, the fixed-height status region must prioritize safety severity (Out-of-Bounds Fault > Tracking Lost countdown > general operational alert) inside the single reserved slot rather than stacking multiple rows.
- **Long device names or elevated system font scaling**: Across narrow compact portrait displays and larger system font sizes, both calibration controls and the normal status region must avoid shrinking or bouncing the camera pane during live operation.
- **Emergency Stop modal**: Triggering Emergency Stop continues displaying its centered blocking confirmation dialog over the screen without altering underlying panel height once reset.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: During floor calibration mode, the system MUST position the calibration control panel outside (below) the interactive live camera viewport so it never overlaps or covers any portion of the camera image or its four corner handles (`B0`, `B1`, `B2`, `B3`).
- **FR-002**: During floor calibration mode, all four corner handles (`B0`, `B1`, `B2`, `B3`)—including handles placed at or near the bottom edge of the camera image—MUST remain 100% visible, tappable, and draggable throughout calibration.
- **FR-003**: During floor calibration mode, status and error feedback inside the calibration control dock MUST remain bounded to a fixed line capacity with graceful end-truncation so changing calibration messages do not bounce or unpredictably shrink the calibration camera viewport.
- **FR-004**: In normal operating mode, the bottom status region of the control panel MUST maintain a fixed, constant vertical height whether displaying no message, a short notice, a long multi-clause alert, a tracking-lost countdown, or a boundary fault notice.
- **FR-005**: In normal operating mode, any status message exceeding the fixed status region's bounded line capacity MUST truncate cleanly with an ellipsis rather than wrapping onto extra lines, expanding the control panel, or shrinking/shifting the camera viewport above.
- **FR-006**: When multiple status conditions occur concurrently in normal operating mode (such as out-of-bounds boundary fault, tracking-lost recovery countdown, and general operational alert), the fixed-height status region MUST display the single highest-priority safety status with appropriate severity color styling inside the same reserved height rather than appending stacked dynamic rows.
- **FR-007**: Spatial coordinate mapping across calibration mode and normal operating mode MUST remain exact (`0%` drift) when entering calibration, dragging `B0`–`B3`, confirming calibration, and returning to normal split-screen view.
- **FR-008**: All existing robot control, safety, and vision behaviors—including Emergency Stop button and modal, `300 ms` optical watchdog halt, `3.0 s` E-Stop escalation, immediate out-of-bounds E-Stop, ArUco auto-calibration, cat detection, repellent sound alerts, and single-line thermal badge consistency—MUST remain unchanged.

### Key Entities

- **Unobstructed Calibration Viewport**: The dedicated, non-overlapping live camera area shown during floor calibration where `B0`–`B3` boundary handles, the metric verification grid, and sample markers are always fully visible and touch-interactive.
- **Calibration Control Dock**: The compact control section placed outside the calibration camera viewport containing marker size entry, auto-calibration/sample capture triggers, bounded status text, and reset/cancel/confirm actions.
- **Fixed-Height Status Region**: The constant-height bottom status slot in the normal control panel that renders prioritized safety faults, tracking-lost countdowns, and operational notices within bounded lines without altering control panel height.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: **Zero Handle Occlusion**: `100%` of calibration boundary handles (`B0`, `B1`, `B2`, `B3`)—including handles positioned at the bottom border of the camera image—have `0%` visual overlap and `0%` touch occlusion from the calibration controls on standard and compact portrait phones.
- **SC-002**: **Zero Camera Viewport Jumping**: Rapidly transitioning through empty status, long multi-clause alerts, tracking-lost countdowns, and boundary faults produces `0%` change in live camera viewport height and `0%` change in control panel height across repeated cycles.
- **SC-003**: **Stable Calibration Layout**: Switching between calibration guidance, burst capture progress, error warnings, and solved quality summaries produces `0%` handle overlap and keeps calibration viewport geometry consistent.
- **SC-004**: **Exact Boundary Alignment**: Corner handle coordinates adjusted in the unobstructed calibration viewport match the locked boundary coordinates in normal operating mode with `0%` coordinate drift.
- **SC-005**: **Zero Functional Regression**: `100%` of existing safety cutoffs, navigation behaviors, and automated verification checks continue passing cleanly.

## Assumptions

- **Portrait Split-Screen Structure**: Both calibration mode and normal operating mode run in portrait orientation with the live camera preview positioned above its corresponding control area.
- **Calibration Preview Size Trade-Off**: Placing the calibration control dock below (outside) the camera viewport keeps the calibration camera view significantly larger than normal mode (where telemetry cards, mode switches, manual drive sliders, and Emergency Stop button are hidden) while guaranteeing `B2` and `B3` are never hidden behind controls.
- **Single Prioritized Status Slot**: Consolidating tracking-lost countdown, out-of-bounds fault, and general operational alerts into one prioritized fixed-height status slot preserves full safety visibility while preventing dynamic multi-row height jumps.
