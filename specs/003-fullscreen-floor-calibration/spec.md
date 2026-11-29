# Feature Specification: Full-Screen Camera View for Floor Calibration

**Feature Branch**: `003-fullscreen-floor-calibration`

**Created**: 2026-11-07

**Status**: Draft

**Input**: User description: "we want to make calibration easier for users. currently, when "Recalibrate Floor" is tapped, all the controls below the camera footage are still there and missalligned so the actual camera view becomes small. when recalibrate is tapped, the entire screen should be camera view with the rectangle and points that user can move to set the boundries again. this makes it easier to check the markers on the floor on a bigger screen."

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Full-Screen Camera View During Floor Recalibration (Priority: P1)

When an operator taps **"Recalibrate Floor"**, the bottom control panel (telemetry readouts, manual drive sliders, connection controls, and status rows) disappears and the live overhead camera feed expands to occupy the entire screen. Over the full-screen camera view, the calibration boundary quad and its 4 draggable corner handles are displayed so the operator can clearly see physical markers on the floor on a larger screen and accurately drag the corner points to set the floor boundaries.

**Why this priority**: In the standard split layout, the lower control panel consumes a large portion of the display and causes button misalignment when calibration buttons appear, shrinking the camera viewport and making it difficult to see floor markers and position the 4 corner points accurately.

**Independent Test**: Can be fully tested by launching the app, tapping `"Recalibrate Floor"`, and verifying that the lower control panel hides, the live camera view expands to fill the entire screen, and all 4 corner handles can be dragged across the enlarged camera view to align with floor markers.

**Acceptance Scenarios**:

1. **Given** the operator is on the main controller screen in normal mode (with the camera view above and the control panel below), **When** the operator taps `"Recalibrate Floor"`, **Then** the bottom control panel is hidden and the live camera view expands to fill the entire screen with the calibration boundary quad and 4 draggable corner handles overlaid.
2. **Given** the application is in full-screen floor recalibration mode, **When** the operator drags any of the 4 corner handles (`TL`, `TR`, `BR`, `BL`), **Then** the corner handle and connected boundary lines move smoothly across the full-screen camera view to match the operator's touch position.
3. **Given** the application is in full-screen floor recalibration mode, **When** the operator views the physical floor markers through the camera feed, **Then** the camera feed is displayed at maximum available screen size without being compressed or obscured by telemetry panels or manual drive sliders.

---

### User Story 2 - Completing or Resetting Calibration and Returning to Normal View (Priority: P2)

While in full-screen floor recalibration mode, the operator has compact, properly aligned floating controls on the screen to confirm the new boundary (`"Confirm Quad"`) or reset the corners to default bounds (`"Reset"`). When the operator confirms the calibration, the updated floor boundaries are saved and applied, and the interface smoothly restores the standard layout with the control panel below the camera view.

**Why this priority**: Operators need a clean, unobstructed way to save or reset their boundary adjustments from the full-screen view and return to normal robot operation without misaligned or overflowing toolbar buttons.

**Independent Test**: Can be tested by entering `"Recalibrate Floor"`, dragging a corner handle, tapping `"Reset"` to verify default corner restoration, dragging a corner handle again, and tapping `"Confirm Quad"` to verify that the app exits full-screen calibration mode, restores the bottom control panel, and preserves the newly calibrated boundary.

**Acceptance Scenarios**:

1. **Given** the operator is in full-screen floor recalibration mode, **When** inspecting the on-screen calibration controls, **Then** compact, well-aligned action buttons for confirming (`"Confirm Quad"`) and resetting (`"Reset"`) the calibration are clearly visible and accessible without shrinking the full-screen camera viewport.
2. **Given** the operator has adjusted the 4 corner handles in full-screen recalibration mode, **When** the operator taps `"Confirm Quad"`, **Then** the system saves the new floor boundary calibration, exits full-screen recalibration mode, and restores the normal layout with the bottom control panel visible.
3. **Given** the operator is in full-screen floor recalibration mode and has moved one or more corner handles, **When** the operator taps `"Reset"`, **Then** the 4 corner handles immediately snap back to their default frame positions while remaining in full-screen recalibration mode for further adjustment or confirmation.

---

### User Story 3 - Consistent Boundary Alignment Across Full-Screen and Normal Views (Priority: P3)

When the operator positions the 4 corner points over specific physical floor landmarks in full-screen recalibration mode and confirms the calibration, the resulting boundary quad rendered in the normal (smaller) camera viewport aligns with those exact same physical floor landmarks.

**Why this priority**: Expanding the camera view to full screen changes the viewport dimensions on the display; the calibrated points must remain anchored to the exact same camera image locations so calibration performed in full-screen mode is spatially accurate during normal navigation.

**Independent Test**: Can be tested by entering `"Recalibrate Floor"`, aligning the 4 corner handles precisely onto 4 physical markers on the floor in full-screen view, tapping `"Confirm Quad"`, and verifying that the locked calibration quad in the normal view still sits directly on top of those same 4 physical floor markers.

**Acceptance Scenarios**:

1. **Given** the operator aligns the 4 corner handles with 4 physical landmarks on the floor during full-screen recalibration mode, **When** the operator taps `"Confirm Quad"` and the camera view resizes back to the normal layout, **Then** the 4 corners of the locked calibration boundary remain visually aligned with those exact same 4 physical landmarks in the camera feed.
2. **Given** an existing saved floor calibration, **When** the operator taps `"Recalibrate Floor"` to enter full-screen mode, **Then** the 4 draggable corner handles initially appear at the exact same physical floor locations as the previously locked calibration quad.

---

### Edge Cases

- **Entering recalibration while the robot is actively moving**: Tapping `"Recalibrate Floor"` immediately halts autonomous navigation and zeroes motor outputs before switching to the full-screen calibration view, ensuring the robot cannot drive while the operator is adjusting boundaries.
- **Degenerate or self-intersecting quad in full-screen mode**: If the operator drags the corners into a self-intersecting (bowtie), concave, or too-small shape and taps `"Confirm Quad"`, the system rejects the invalid shape, keeps full-screen recalibration mode active, and displays a clear alert message explaining that the 4 corners must form a valid convex rectangle/quadrilateral.
- **Tapping non-handle areas of the screen during full-screen calibration**: Touching or tapping inside the camera view away from the 4 corner handles during recalibration mode does not set a navigation destination (**Point B**) or cause any robot motion.
- **Emergency stop accessibility**: Because entering `"Recalibrate Floor"` immediately commands zero motor effort (`[0, 0]`) and halts active navigation, the robot is stationary throughout calibration; if an emergency stop state is triggered prior to or during operation, the emergency stop modal remains prioritized.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: When the user taps `"Recalibrate Floor"`, the system MUST hide the lower telemetry and control panel and expand the live camera viewport to fill the entire screen.
- **FR-002**: While in full-screen recalibration mode, the system MUST render the calibration boundary quad and the 4 draggable corner handles (`TL`, `TR`, `BR`, `BL`) directly over the full-screen camera view.
- **FR-003**: While in full-screen recalibration mode, the system MUST display compact, properly aligned floating controls over the camera view allowing the user to confirm the calibration (`"Confirm Quad"`) or reset the corners to default positions (`"Reset"`).
- **FR-004**: In normal (non-recalibrating) mode, the control panel row containing `"Recalibrate Floor"` and the BLE connection button MUST remain properly aligned without crowding or wrapping caused by calibration action buttons.
- **FR-005**: The system MUST map corner handle positions consistently between the camera image coordinate space and the on-screen viewport so that corner positions set in the full-screen camera view correspond to the exact same physical floor locations when viewed in the normal split-screen camera viewport.
- **FR-006**: When the user taps `"Confirm Quad"` with a valid convex quadrilateral, the system MUST persist the calibrated floor corners, exit full-screen recalibration mode, and restore the normal layout with the lower control panel visible.
- **FR-007**: When the user taps `"Confirm Quad"` with an invalid (concave, self-intersecting, or below minimum area) quadrilateral, the system MUST remain in full-screen recalibration mode and display a visible alert message on screen explaining the validation error.
- **FR-008**: Entering `"Recalibrate Floor"` mode MUST immediately halt any active robot navigation and command zero motor output while the user is calibrating the floor boundaries.

### Key Entities

- **Calibration Boundary Quad**: The 4-corner polygon (`TL`, `TR`, `BR`, `BL`) representing the physical rectangular navigable floor area in camera image space, rendered as an interactive draggable overlay in full-screen recalibration mode and as a locked boundary overlay in normal mode.
- **Recalibration Mode State**: The active UI state indicating whether the screen is in full-screen boundary editing mode (`isRecalibrating = true`) or standard split-screen navigation and telemetry mode (`isRecalibrating = false`).

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: Activating `"Recalibrate Floor"` increases the visible camera preview area to 100% of the application screen area (eliminating the lower control panel during calibration).
- **SC-002**: 100% of calibration actions (`"Confirm Quad"` and `"Reset"`) are accessible via aligned overlay controls in full-screen mode with zero text clipping, button wrapping, or layout misalignment.
- **SC-003**: Corner positions set on physical floor markers in full-screen calibration mode maintain 100% visual alignment (zero coordinate drift) with those same floor markers after confirming and returning to the normal split-screen view.
- **SC-004**: Tapping `"Recalibrate Floor"` transitions to full-screen view and zeroes motor outputs in under 100 ms.

## Assumptions

- The camera preview maintains its native sensor aspect ratio (centered on the full screen without artificial stretching) so physical floor proportions remain undistorted while utilizing the full screen height/width.
- Confirming calibration (`"Confirm Quad"`) continues to use the configured physical floor dimensions (`2.0 m × 1.5 m` default) and persists the calibrated quad across app restarts as established in earlier specifications. *(Superseded in `specs/011-aruco-floor-autocalibration/`: metric floor calibration is now solved automatically via stationary ArUco `solvePnP` while the 4 draggable handles define a decoupled convex safe drive boundary.)*
- Because entering floor recalibration immediately halts autonomous navigation and zeroes motor outputs, hiding the manual drive sliders and telemetry rows during calibration does not compromise operational safety.
