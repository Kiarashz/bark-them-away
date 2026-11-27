# Feature Specification: ArUco Automatic Floor Calibration

**Feature Branch**: `011-aruco-floor-autocalibration`

**Created**: 2026-11-27

**Status**: Draft

**Input**: User description: "let's replace floor-rectangle calibration with ArUco solvePnP auto-calibration as mentinoned above."

## User Scenarios & Testing *(mandatory)*

### User Story 1 - One-Tap Automatic Floor Calibration Using the ArUco Marker (Priority: P1)

An operator mounts the phone overhead in a stationary position overlooking the room (including at the default ultra-wide field of view) and places the robot—or a single flat printed ArUco marker of known physical size—on the floor inside the camera preview. Instead of taping or measuring a physical `2.0 m × 1.5 m` rectangle on the floor and manually aligning four corners to it, the operator opens full-screen floor calibration, confirms the printed marker's physical side length (for example, `10.0 cm`), and taps **"Auto-Calibrate"**. The system automatically detects the marker over a brief stability window, computes the floor plane and real-world metric scale while the phone stays completely stationary, overlays a perspective-aligned metric grid (e.g., `0.5 m` squares) across the live floor view so the operator can immediately verify flat, true-to-scale alignment, and activates the calibration when confirmed.

**Why this priority**: Eliminating the need to physically measure, mark, and align a perfect floor rectangle removes the single highest setup friction point of the application while making metric navigation distances and headings genuinely accurate to real-world room dimensions.

**Independent Test**: Can be fully tested by mounting the camera stationary overhead, placing an ArUco marker of known physical side length on the floor without any floor tape or rectangle markings, running `"Auto-Calibrate"`, confirming the projected metric grid visually aligns with floor tiles/edges, and verifying that moving the robot a measured real-world distance (such as `1.0 m`) reports that distance accurately in the telemetry display.

**Acceptance Scenarios**:

1. **Given** the phone is mounted stationary overhead and a valid ArUco marker of known physical side length is clearly visible on the floor, **When** the operator opens floor calibration, confirms the marker size, and taps `"Auto-Calibrate"`, **Then** the system automatically determines the floor plane and real-world metric scale within a few seconds without requiring any phone movement or physical floor rectangle markings.
2. **Given** automatic floor calibration succeeds, **When** the preview updates in full-screen calibration mode, **Then** the system renders a perspective-correct real-world metric reference grid overlaid on the floor and displays the estimated floor dimensions covered by the drive zone so the operator can visually verify calibration quality before confirming.
3. **Given** the operator confirms a completed automatic floor calibration, **When** the operator taps a destination point inside the calibrated drive zone or activates autonomous cat pursuit, **Then** the robot computes its real-world floor position, heading, and arrival tolerance (`5 cm`) using the automatically calibrated metric floor transform and navigates accurately toward the target.
4. **Given** the operator taps `"Auto-Calibrate"` when no ArUco marker is visible in the camera preview (or the marker is occluded/blurred), **When** the capture window elapses without stable detections, **Then** the system stays in calibration mode, preserves any prior saved calibration until overwritten, and displays a clear actionable message instructing the operator to place the marker flat and unobstructed inside the camera view.

---

### User Story 2 - Decoupled Freeform Safe Drive Boundary (Keep-In Zone) (Priority: P2)

After automatic floor calibration establishes the real-world metric floor plane, the operator still needs to prevent the robot from driving into walls, cabinets, table legs, or off-camera areas. While in full-screen calibration mode, the operator sees a default inset safe drive boundary over the camera view and can freely drag its four corner handles to fence off obstacles—without needing the boundary to form a physical rectangle or match any fixed floor dimensions, and without altering or distorting the metric floor scale or heading accuracy.

**Why this priority**: Decoupling metric floor measurement (automated via the ArUco marker) from the safe navigation boundary (simple visual keep-in fence) preserves all existing safety guarantees—out-of-bounds emergency stops, tap-to-drive containment, and cat-target containment—while eliminating the geometric restriction that the boundary must be a measured rectangle.

**Independent Test**: Can be fully tested by completing automatic floor calibration, dragging one or more safe drive boundary corners inward into an irregular convex quadrilateral around room obstacles, confirming calibration, and verifying that (a) reported metric distances between two floor spots remain unchanged, (b) taps and cat detections outside the fenced boundary are rejected, and (c) the robot triggers an immediate out-of-bounds emergency stop if it crosses outside the fenced boundary.

**Acceptance Scenarios**:

1. **Given** automatic floor calibration has locked the floor plane, **When** the operator drags any of the four safe drive boundary handles in full-screen calibration mode to exclude furniture or walls, **Then** the boundary polygon updates smoothly while the underlying metric floor grid and real-world scale remain completely unchanged.
2. **Given** a confirmed automatic calibration with a customized irregular convex safe drive boundary, **When** the operator taps inside the boundary in normal mode, **Then** the destination waypoint is accepted and projected into real-world floor coordinates; **When** the operator taps outside the boundary, **Then** the tap is rejected with a clear out-of-bounds warning.
3. **Given** the robot is actively navigating inside a confirmed safe drive boundary, **When** the robot's tracked floor position crosses outside that boundary, **Then** the safety watchdog immediately transitions to Emergency Stop and halts the motors.
4. **Given** the operator drags the safe drive boundary handles into a concave, self-intersecting, or collapsed shape and attempts to confirm, **When** validation runs, **Then** the system rejects the invalid boundary shape, remains in calibration mode, and shows a clear warning explaining that the safe drive boundary must be a valid convex area.

---

### User Story 3 - Optional Multi-Spot Calibration Refinement (Priority: P2)

When the overhead camera is mounted high on a ceiling or at a steep oblique angle where a single small ArUco marker occupies only a small portion of the camera frame, single-spot floor tilt estimates can carry slight perspective error at the far edges of the room. While still in calibration mode after the first auto-calibration capture, the operator can optionally reposition the robot (or marker) to one or two additional spots across the room and tap **"Add Sample"** to refine the floor plane across the wider floor area before confirming.

**Why this priority**: Single-tap capture makes everyday setup effortless, while optional multi-spot refinement gives operators a built-in way to achieve high metric accuracy across wide rooms and steep ultra-wide camera angles—still with zero physical tape or floor measurements.

**Independent Test**: Can be fully tested by capturing an initial auto-calibration sample at one floor location, verifying that `"Confirm"` is already enabled, then moving the marker to two additional spaced-out floor spots and tapping `"Add Sample"` at each, verifying that sample count increments (`1/3`, `2/3`, `3/3`), the projected metric floor grid updates cleanly, and confirming persists the refined calibration.

**Acceptance Scenarios**:

1. **Given** the operator has captured `1` valid auto-calibration sample in calibration mode, **When** inspecting the calibration controls, **Then** the operator can either tap `"Confirm"` immediately or move the marker to a new floor position and tap `"Add Sample"` to refine accuracy.
2. **Given** the operator captures `2` or `3` samples at distinct floor positions, **When** each additional sample is accepted, **Then** the system recomputes the unified floor plane using all captured positions, updates the metric floor grid overlay, and displays the current sample count and calibration quality indicator.
3. **Given** the operator taps `"Add Sample"` without moving the marker noticeably from an already-captured spot, **When** the sample is evaluated, **Then** the system informs the operator to move the marker to a different floor location before capturing another sample (without discarding previously captured samples).

---

### User Story 4 - Persistence, On-Demand Recalibration, Safety Halt, and Documentation Alignment (Priority: P3)

Confirmed automatic floor calibrations—including the metric floor transform, configured marker side length, and safe drive boundary—persist automatically across application restarts. Whenever the overhead camera mount is bumped or relocated, tapping **"Recalibrate Floor"** immediately halts any active robot navigation, opens the full-screen auto-calibration view, and allows the operator to re-run auto-calibration or reset calibration cleanly. Active product specifications and user setup instructions are updated to describe the new ArUco automatic calibration flow instead of measuring a physical floor rectangle.

**Why this priority**: Real-world home use requires frictionless persistence across launches, safe interruption of live motion if the camera shifts, and accurate setup guidance so operators do not waste time taping rectangles onto their floors.

**Independent Test**: Can be fully tested by completing auto-calibration, restarting the application to verify restoration of the metric transform, marker size, and safe drive boundary; initiating `"Recalibrate Floor"` while navigating to confirm immediate motor halt (`< 100 ms`); tapping `"Reset"` to clear samples and restore default safe boundary bounds; and reviewing active documentation for alignment.

**Acceptance Scenarios**:

1. **Given** the operator has confirmed an automatic floor calibration with a custom marker size (e.g., `8.5 cm`) and adjusted safe drive boundary, **When** the application is closed and relaunched, **Then** the saved metric floor transform, marker size setting, and safe drive boundary are automatically restored and ready for navigation without recalibrating.
2. **Given** the robot is actively navigating and the operator taps `"Recalibrate Floor"`, **When** full-screen calibration mode opens, **Then** autonomous navigation stops immediately and zero motor effort is commanded before any calibration interaction begins.
3. **Given** the operator is in calibration mode and taps `"Reset"`, **When** reset completes, **Then** captured calibration samples are cleared and the safe drive boundary handles return to default inset positions while keeping the operator in full-screen calibration mode.
4. **Given** a device upgrades from an older app version that stored a legacy 4-corner physical-rectangle calibration, **When** the application starts, **Then** the system handles the legacy data safely without crashing and clearly prompts or allows the operator to run ArUco auto-calibration.

---

### Edge Cases

- **Invalid or out-of-range marker size input**: If the operator enters a zero, negative, non-numeric, or implausibly small/large physical marker side length (outside `2.0 cm` to `100.0 cm`), the system rejects the invalid value with a clear inline message and disables `"Auto-Calibrate"` until a valid size is provided.
- **Marker moved or bumped during stability capture**: If the robot/marker moves significantly during the brief multi-frame capture burst, the system rejects the unstable burst and prompts the operator to keep the marker stationary during capture.
- **Extreme marker tilt or perspective ambiguity**: If a single-spot capture produces a physically implausible floor plane (such as an inverted plane, near-edge-on grazing angle, or poor geometric alignment consistency exceeding the acceptable tolerance), the system flags low calibration quality, warns the operator, and recommends capturing from a clearer spot or adding a second/third sample.
- **Camera optical properties unavailable on a device**: If a device does not report calibrated optical properties for the active camera lens, the system falls back gracefully to a camera-geometry estimate and warns the operator that precision may be reduced (suggesting multi-spot refinement) rather than failing or crashing.
- **Marker mounted on top of the robot vs. placed directly on the floor**: Because the robot's ArUco marker sits flat on the top surface of the chassis parallel to the floor, auto-calibrating directly from the marker mounted on the robot calibrates the exact plane in which the robot's marker moves—eliminating robot-tracking height parallax during navigation. If the operator instead places a flat paper marker directly on the floor, navigation still works with minor height parallax; documentation clarifies that calibrating with the marker mounted on the robot is recommended.
- **Viewport aspect-ratio consistency across full-screen and split-screen views**: Metric grid lines, detected marker overlays, and safe drive boundary handles set in full-screen calibration mode must map identically to the same physical floor locations when returning to the normal split-screen camera viewport.
- **Camera orientation / ultra-wide zoom changes during calibration**: Calibration must remain aligned with the active upright camera frame at the active zoom setting (`0.5x` ultra-wide when supported); if the active camera resolution changes, stored pixel-space coordinates remain properly scaled or prompt recalibration cleanly.
- **No navigation before valid calibration**: If the operator resets or clears calibration and exits without confirming a valid calibration, autonomous navigation remains blocked until a valid floor calibration is confirmed.
- **Emergency stop priority**: Emergency stop controls and motor-halt safety guarantees remain enforced throughout any transition into or out of calibration mode.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: System MUST replace manual physical-rectangle floor calibration (`2.0 m × 1.5 m` corner matching) with automatic ArUco-marker-based floor-plane calibration that computes real-world metric floor coordinates and heading transforms while the overhead camera remains stationary (including in `0.5x` ultra-wide view).
- **FR-002**: System MUST allow the operator to configure and persist the physical side length of the printed ArUco marker in centimeters (default `10.0 cm`, accepted range `2.0 cm` to `100.0 cm`) directly within the full-screen calibration interface before running `"Auto-Calibrate"`.
- **FR-003**: When the operator taps `"Auto-Calibrate"`, the system MUST capture multiple consecutive stationary ArUco marker detections (completing within 3 seconds when stationary), verify stability and geometric validity, and automatically compute the floor-plane metric transform mapping camera image points and robot marker headings into real-world meters without requiring any physical rectangle on the floor.
- **FR-004**: System MUST display real-time capture guidance and status feedback during calibration, including whether the ArUco marker is currently detected, stability capture progress, actionable error messages when detection or stability fails, and a calibration quality indicator once solved.
- **FR-005**: Once automatic floor calibration succeeds, the system MUST overlay a perspective-aligned real-world metric reference grid at `0.5 m` intervals onto the full-screen camera view so the operator can visually inspect floor alignment and scale before confirming.
- **FR-006**: System MUST support optional multi-spot calibration refinement allowing the operator to either confirm immediately after `1` valid capture or capture up to `3` spatially distinct marker positions on the floor to refine floor-plane tilt accuracy before confirming.
- **FR-007**: System MUST decouple the safe drive boundary (keep-in zone) from metric floor calibration: the four draggable boundary handles in full-screen calibration mode MUST define only the allowed convex navigation area (used for tap-to-drive validation, autonomous cat-target containment, and out-of-bounds emergency stop protection) without altering real-world metric floor coordinates, scale, or robot heading.
- **FR-008**: System MUST validate that the safe drive boundary forms a strictly convex, non-degenerate polygon above the minimum usable area before allowing confirmation, and reject invalid boundaries with a visible explanation while keeping calibration mode open.
- **FR-009**: System MUST persist the confirmed automatic floor calibration (metric floor transform, configured marker physical side length, and safe drive boundary coordinates) across application restarts and restore it cleanly on startup.
- **FR-010**: Entering `"Recalibrate Floor"` mode MUST immediately halt any active autonomous navigation and command zero motor output (`[0, 0]`) before expanding to the full-screen calibration view, and tapping `"Reset"` MUST clear pending calibration samples and restore default safe boundary handles while keeping motors halted.
- **FR-011**: System MUST map all calibration overlays (metric grid, safe drive boundary handles, and locked boundary polygon) consistently between full-screen calibration mode and the normal split-screen camera viewport with zero visual drift.
- **FR-012**: System MUST handle upgrades from legacy saved floor-rectangle calibrations gracefully without crashing, clearing or migrating incompatible legacy calibration data cleanly and prompting the operator to run automatic ArUco calibration before starting autonomous navigation.
- **FR-013**: System MUST preserve all real-time navigation, cat detection, repellent sound, robot connection keep-alive, and safety watchdog behaviors (`< 80 ms` end-to-end control latency, `300 ms` optical watchdog, `3.0 s` escalation, and immediate out-of-bounds emergency stop) using the auto-calibrated metric floor transform and safe drive boundary.
- **FR-014**: Active project documentation (including the main system specification and user calibration instructions) MUST be updated to reflect the ArUco automatic floor calibration workflow and remove instructions telling operators to measure or mark a physical rectangle on the floor.

### Key Entities

- **ArUco Calibration Sample**: A verified stationary observation of the printed ArUco marker on the floor during calibration, capturing its averaged image corner positions, marker identifier, physical side length (in meters), and stability/quality metrics.
- **Auto-Calibrated Floor Plane**: The solved real-world metric mapping between 2D camera image space and the 2D physical floor plane (in meters), produced from one or more ArUco calibration samples and active camera optical properties, along with calibration metadata (sample count, alignment quality score, configured marker size, and camera frame resolution).
- **Safe Drive Boundary (Keep-In Zone)**: The user-adjustable convex 4-corner polygon in image/floor space defining where the robot is permitted to operate, used to validate manual tap destinations, filter autonomous cat targets, and enforce out-of-bounds emergency stops independently of metric floor scale.
- **Calibration Session State**: The transient workflow state active during full-screen recalibration, tracking the entered marker physical side length, collected calibration samples (`0..3`), stability capture progress, candidate metric floor transform, editable safe drive boundary handles, and validation/error feedback.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: **Zero Physical Floor Setup**: Operators complete full metric floor calibration using only the robot's existing ArUco marker (or a single flat printed marker) with `0` physical tape markings, floor rectangles, or room-dimension measurements required.
- **SC-002**: **Fast Calibration Setup Time**: `90%` of first-time operators complete automatic floor calibration (from tapping `"Recalibrate Floor"` to confirming calibration) in under `30 seconds` for single-spot capture and under `60 seconds` for 3-spot refined capture.
- **SC-003**: **Metric Distance Accuracy**: After automatic floor calibration on a stationary overhead camera, measured robot travel distances across a `1.0 m` physical floor span match true physical distance within `±8%` (and within `±5%` after 3-spot refinement).
- **SC-004**: **Unchanged Real-Time Navigation & Safety Performance**: Autonomous navigation maintains existing end-to-end control responsiveness (`< 80 ms`), `300 ms` optical loss cutoff, `< 100 ms` motor halt upon entering recalibration, and `100%` out-of-bounds emergency stop enforcement when crossing the decoupled safe drive boundary.
- **SC-005**: **Boundary-Scale Independence**: Adjusting the safe drive boundary handles into any valid irregular convex shape produces `0%` change (`< 1 mm` drift) in reported real-world metric distances between fixed floor points.
- **SC-006**: **Persistence & Viewport Consistency**: `100%` of confirmed automatic floor calibrations (metric transform, marker size, and safe drive boundary) restore identically across app restarts and maintain zero visual drift between full-screen calibration and normal split-screen views.

## Assumptions

- **Single Known Marker Size**: Operators know the physical outer black-square side length of the printed ArUco marker mounted on the robot (typically measured once with a ruler, defaulting to `10.0 cm`), and the marker is printed accurately as a flat square without warping.
- **Stationary Overhead Camera During Operation**: The Android device remains stationary in its overhead mount during both calibration and autonomous navigation; if the mount is physically moved later, the operator initiates `"Recalibrate Floor"` to re-solve the floor plane.
- **Planar Indoor Floor**: The navigable operating zone is a flat horizontal indoor floor surface (e.g., kitchen or living-room floor); ramps or multi-level surfaces are out of scope.
- **Robot Marker Plane Alignment**: Auto-calibrating with the ArUco marker mounted flat on top of the robot calibrates the exact plane in which the robot's marker moves during tracking, which is the recommended default workflow. Minor vertical parallax between the robot's marker height and a cat's paws on the floor is acceptable for cat-chasing deterrence (or can be optionally compensated in a future enhancement).
- **Full-Screen Calibration UX Preserved**: This feature builds directly on the full-screen calibration viewport experience introduced in `003-fullscreen-floor-calibration`, replacing its physical-rectangle floor-mapping assumption (`2.0 m × 1.5 m`) with automatic ArUco floor calibration while keeping full-screen visibility and compact floating controls.
- **Existing Hardware & Offline Operation**: Calibration runs 100% offline on-device using the existing overhead camera and ArUco marker detection pipeline with no network connectivity or external calibration hardware required.
