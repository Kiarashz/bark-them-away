# Feature Specification: On-Device ML Cat Detection for Overhead Camera

**Feature Branch**: `006-ml-overhead-cat-detection`

**Created**: 2026-11-14

**Status**: Draft

**Input**: User description: "# Engineering Ticket: Implement On-Device ML Cat Detection for Overhead Camera

## Objective
Replace the heuristic contrast/contour-based `OpenCvCatDetector` in the Android vision pipeline with a robust, on-device Machine Learning (ML) object detection engine (using Google ML Kit Object Detection or LiteRT / TensorFlow Lite with a COCO-trained model). The new detector must accurately identify real cats—whether moving or stationary—viewed from an overhead/top-down perspective, while ignoring non-cat static objects (cabinet doors, furniture edges, tile seams, and floor light reflections).

---

## Context & Architecture
- **Current Issues in Production**:
  1. **False Positives**: `OpenCvCatDetector` relies on a naive local luminance contrast filter (`absdiff` with a 45x45 box filter), which falsely triggers on high-contrast static floor items, cabinet door frames, and light reflections.
  2. **False Negatives**: Real moving or stationary cats are NOT detected. The frontal-face Haar cascade (`haarcascade_frontalcatface_extended.xml`) requires a cat face looking directly into the camera lens, which fails under overhead camera angles. Additionally, motion blur and fur texture cause the contrast heuristic's strict shape rules (extent/circularity) to reject real cats.
- **Contract Interface**: `com.example.robotjcontrolerfixedcamera_as.vision.CatDetector`
  ```kotlin
  fun interface CatDetector {
      fun detectCat(
          lumaBytes: ByteArray,
          width: Int,
          height: Int,
          timestampMs: Long,
          excludedMarkerCornersPx: List<Point2D>?
      ): DetectedCat?
  }"

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Accurate Overhead Detection of Stationary and Moving Cats (Priority: P1)

When the operator switches the app into **Auto (Cat-Detection) Mode**, the overhead camera vision pipeline accurately identifies real cats on the floor—whether the cat is walking across the room, sitting, or curled up stationary, and regardless of whether the cat's face is looking into the camera lens. Upon detecting the cat, the system highlights the cat on the live camera overlay, plays the repellent audio deterrent, and sets **Point B** to the cat's floor position so the robot can navigate toward it.

**Why this priority**: The existing contrast and frontal-face detector fails to recognize real cats from an overhead camera perspective (`False Negatives`). Accurately detecting real moving and stationary cats from a top-down/oblique angle is the core requirement for the automated cat-deterrent system to function in the real world.

**Independent Test**: Can be fully tested by launching the app, switching to **Auto (Cat-Detection) Mode**, and placing a real cat (or clear overhead/oblique test footage/photos of stationary and walking cats in various orientations) within the camera view, verifying that a `"CAT"` bounding box is rendered and **Point B** / repellent audio is triggered.

**Acceptance Scenarios**:

1. **Given** the app is in **Auto (Cat-Detection) Mode** viewing the floor from an overhead/oblique camera angle, **When** a stationary cat is sitting, crouching, or lying in the camera view without facing the camera lens directly, **Then** the detector identifies the cat with a bounding box and confidence score meeting the detection threshold and triggers cat-detection actions.
2. **Given** the app is in **Auto (Cat-Detection) Mode** viewing the floor from an overhead/oblique camera angle, **When** a cat walks across the monitored area (introducing natural motion and varied body orientations), **Then** the detector continuously identifies the cat across consecutive detection cycles and updates its ground-contact position on the floor.
3. **Given** multiple cats are simultaneously visible in the camera frame, **When** the detector evaluates the frame, **Then** the system selects and reports the single highest-confidence cat detection.

---

### User Story 2 - Rejection of Static Background Objects and Floor Artifacts (Priority: P2)

When the app is left running in **Auto (Cat-Detection) Mode** monitoring an empty room with typical household visual contrast—such as cabinet doors, furniture edges, rugs, floor tile seams, and sunlight or lamp reflections—the system does not falsely classify these non-cat background items as cats. As a result, the repellent alarm does not sound unnecessarily and the robot is not dispatched to false targets.

**Why this priority**: In production, high-contrast floor edges, cabinet door frames, and reflections triggered constant false alarms (`False Positives`). Eliminating false positives on household fixtures and floor textures is essential so the operator can leave **Auto Mode** armed unattended without phantom triggers.

**Independent Test**: Can be tested by switching the app to **Auto (Cat-Detection) Mode** aimed at a room containing cabinet doors, furniture edges, floor tile seams, and bright light reflections with no cat present for 5 minutes, and verifying that zero false cat detections occur.

**Acceptance Scenarios**:

1. **Given** the app is in **Auto (Cat-Detection) Mode** and no cat is present in the camera view, **When** the camera views high-contrast static household features (cabinet doors, furniture edges, dark/light floor transitions, tile seams, and light reflections), **Then** the detector returns no cat detection (`null`) and neither **Point B** nor repellent sound is triggered.
2. **Given** the app is in **Auto (Cat-Detection) Mode** and non-cat objects or people move through the camera view, **When** the detector evaluates those objects, **Then** objects that are not classified as a cat (or fall below the minimum cat confidence threshold) are ignored.
3. **Given** the robot itself (with its overhead tracking marker and chassis) is inside the camera view, **When** the cat detector processes the frame, **Then** the region occupied by the robot's marker and chassis is excluded so the robot is never misclassified as a cat.

---

### User Story 3 - Seamless Offline On-Device Operation Within Real-Time Vision Budget (Priority: P3)

The upgraded cat detector runs entirely on-device using a bundled object detection model without requiring internet connectivity, and plugs seamlessly into the existing vision pipeline contract without degrading the 30 FPS robot marker tracking or the closed-loop navigation responsiveness.

**Why this priority**: Maintaining offline self-containment and preserving low-latency marker tracking guarantees that replacing the detection engine does not break real-time robot control or safety watchdogs.

**Independent Test**: Can be tested in Airplane Mode (offline) with **Auto Mode** active while the robot is navigating, verifying that cat detection runs asynchronously at its target cadence ($\sim 5\text{ Hz}$) while overall vision frame rate stays $\ge 15\text{ FPS}$ and robot control latency remains within safety bounds.

**Acceptance Scenarios**:

1. **Given** the device has no internet or network connection, **When** the operator enables **Auto (Cat-Detection) Mode**, **Then** the on-device detector initializes from bundled local model assets and detects cats normally.
2. **Given** **Auto (Cat-Detection) Mode** is active while the robot is simultaneously tracked via its overhead marker, **When** cat detection executes on incoming camera frames, **Then** robot marker tracking continues uninterrupted without triggering false optical-loss safety stops.

---

### Edge Cases

- **Cat partially occluded or at frame boundary**: When a cat is partially entering or leaving the edge of the camera frame, any detected bounding box is safely clamped to the valid image dimensions (`[0..width, 0..height]`) before computing its ground-contact point.
- **Robot adjacent to or approaching the cat**: As the robot drives close to the cat, the robot exclusion zone only masks detections whose bounding box significantly overlaps the robot's chassis footprint around its marker corners, allowing the cat to remain detectable nearby without allowing the robot itself to be detected as a cat.
- **Invalid, empty, or corrupted frame inputs**: If a zero-dimension frame, undersized byte buffer, or uninitialized detector state is encountered, the detector safely returns `null` without crashing or leaking native/unmanaged memory resources.
- **Low-confidence or ambiguous animal/object shapes**: Candidate detections whose cat class confidence is below the minimum confidence threshold are discarded to favor precision over false alarms on ambiguous shadows or clutter.
- **App lifecycle and resource cleanup**: All native or hardware-accelerated model resources allocated by the detector are safely managed and do not leak memory across long monitoring sessions.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: System MUST replace the heuristic contrast/contour and frontal-face Haar cascade logic with an on-device Machine Learning object detection engine capable of recognizing the `"cat"` object category from overhead and oblique camera angles.
- **FR-002**: System MUST preserve compatibility with the existing `CatDetector` contract (`detectCat(lumaBytes, width, height, timestampMs, excludedMarkerCornersPx): DetectedCat?`) so downstream consumers (camera frame analyzer, view model, floor homography projection, UI overlay, and repellent audio player) continue to operate without breaking changes.
- **FR-003**: System MUST bundle all required ML model assets inside the application package so that cat detection operates 100% offline on the device without network calls.
- **FR-004**: System MUST detect both stationary and moving cats in overhead/oblique camera frames regardless of whether the cat's frontal face is visible to the camera lens.
- **FR-005**: System MUST filter model predictions strictly to the `"cat"` semantic class (rejecting background, furniture, people, and non-cat household objects) and require a minimum detection confidence threshold (`>= 0.45` default or configurable threshold) before reporting a `DetectedCat`.
- **FR-006**: System MUST NOT trigger cat detections on static high-contrast non-cat floor features such as cabinet doors, furniture edges, floor tile seams, or light reflections.
- **FR-007**: System MUST exclude any candidate detection whose bounding box significantly overlaps ($\ge 15\%$ overlap ratio) the expanded exclusion zone around the robot's detected marker (`excludedMarkerCornersPx`) so the robot chassis is never misidentified as a cat.
- **FR-008**: When multiple valid cat detections are present in the same frame after confidence filtering and robot-exclusion masking, the system MUST return the single `DetectedCat` with the highest confidence score.
- **FR-009**: For any reported `DetectedCat`, the system MUST clamp bounding-box pixel coordinates to `[0..width, 0..height]` and provide a valid `groundContactPx` point in upright image coordinates suitable for floor homography projection.
- **FR-010**: System MUST execute cat inference asynchronously off the UI thread and without blocking the real-time robot marker tracking pipeline, releasing any temporary image buffers or native resources deterministically inside `try-finally` blocks.

### Key Entities

- **CatDetector**: The vision pipeline interface (`detectCat(...) -> DetectedCat?`) responsible for inspecting an upright camera frame and returning the highest-confidence cat detection while excluding the robot's own footprint.
- **On-Device ML Cat Detection Engine**: The bundled machine learning object detector that evaluates upright camera frames for semantic `"cat"` instances, producing bounding boxes, class labels, and confidence scores `[0.0, 1.0]`.
- **DetectedCat**: The domain model representing a validated cat sighting, containing the clamped upright pixel bounding box (`CatBoundingBoxPx`), ground contact point (`groundContactPx`), detection confidence (`0.0..1.0`), frame dimensions, timestamp, and optional projected floor coordinates (`floorPositionMeters`).
- **Robot Chassis Exclusion Zone**: The expanded bounding box derived from `excludedMarkerCornersPx` ($1.5\times$ marker span margin) used to suppress false detections on the robot body itself.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: **Zero False Positives on Static Room Scenes**: When monitoring a cat-free indoor floor scene containing cabinet doors, furniture edges, tile seams, and floor light reflections for `5 continuous minutes` in **Auto Mode**, the system produces `0` false cat detections.
- **SC-002**: **Overhead Cat Recall**: When a real cat (or representative overhead/oblique cat test images/videos showing stationary and moving cats in non-frontal poses) is clearly visible inside the camera frame, the detector identifies the cat in at least `85%` of evaluated cat frames.
- **SC-003**: **Inference Latency & Frame Rate Preservation**: Each on-device cat detection pass completes within `150 ms` on the target Android device while maintaining overall vision pipeline responsiveness at $\ge 15\text{ FPS}$ and preserving the `300 ms` optical watchdog safety guarantee.
- **SC-004**: **100% Offline & Robot Self-Exclusion Reliability**: The detector functions with `100%` availability without internet access and produces `0` self-detections on the robot's ArUco marker and chassis when `excludedMarkerCornersPx` is provided.

## Assumptions

- Thebundled on-device ML object detection model is pre-trained on a general object dataset that includes the `"cat"` class (such as COCO class `15` / `"cat"` in a quantized MobileNet SSD or EfficientDet-Lite TFLite model) and is stored in the app's `assets/` directory.
- Because `CatDetector.detectCat(...)` receives 8-bit upright luminance bytes (`lumaBytes: ByteArray`) by contract, the ML detector converts the single-channel grayscale frame into a 3-channel RGB/BGR tensor or `Bitmap` expected by standard pre-trained vision models (or optionally accepts full-color input if extended with a default-compatible overload) without breaking existing callers or tests.
- The existing asynchronous ~5 Hz (`200 ms` interval) conflated execution cadence in `CameraFrameAnalyzer` is retained so ML inference never stalls 30 FPS ArUco marker tracking.
