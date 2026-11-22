# Feature Specification: High-Resolution Overhead Cat Detection & Reflection Glare Elimination

> [!NOTE]
> **Superseded**: This specification is superseded by [010-yolo-overhead-cat-detector](../010-yolo-overhead-cat-detector/spec.md), which replaces the MediaPipe Tasks Vision + COCO pretrained EfficientDet-Lite2 backend (`0.60` default threshold) with the custom overhead-fine-tuned YOLO11n FP16 TFLite model running synchronously on Google LiteRT (`0.45` default threshold). The historical specification below is preserved verbatim for traceability.

**Feature Branch**: `008-mediapipe-efficientdet-cat`

**Created**: 2026-11-16

**Status**: Superseded by [010-yolo-overhead-cat-detector](../010-yolo-overhead-cat-detector/spec.md)

**Input**: User description: "To reliably track your cat from this top-down angle and eliminate reflection false positives, replace the default ML Kit model with the following Android-compatible approache:

1. MediaPipe Tasks Vision + EfficientDet-Lite (Best Drop-In Replacement)
Google’s MediaPipe Object Detector (com.google.mediapipe:tasks-vision) is the modern successor to the older TFLite Task Library. It runs pre-trained COCO models (which include a dedicated cat class) directly on-device with GPU/NNAPI acceleration.

Model to use: EfficientDet-Lite2 (or Lite3 if your Android device has a modern NPU/GPU). Unlike ML Kit's generic mobile model, EfficientDet-Lite2 has significantly higher spatial resolution and handles small, top-down subjects much better without confusing static cabinet glare for animals.

Key setting: Filter strictly for categoryName == \"cat\" and set scoreThreshold = 0.55f (or 0.60f) to drop low-confidence glare hallucinations.

Recommended Next Step
If you want the fastest implementation in Kotlin without building custom tensor pre-processing:

Add com.google.mediapipe:tasks-vision to your build.gradle.kts.

Download the efficientdet_lite2.tflite (metadata-included) model from Google's MediaPipe/Kaggle model repository and drop it into app/src/main/assets/.

Pass your CameraX ImageProxy frames into ObjectDetector.detectAsync() with a 0.6f confidence threshold and category allowlist listOf(\"cat\")."

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Elimination of Cabinet Glare and Reflection False Positives (Priority: P1)

When the overhead camera monitors an indoor floor with shiny surfaces, cabinet reflections, or static floor glare, the system must not hallucinate a cat where none exists. By replacing the generic coarse detector with a higher-resolution object detection model restricted strictly to the `"cat"` category (`categoryName == "cat"`) and enforcing a strict confidence threshold (`0.60` / `0.55–0.60`), low-confidence glare and cabinet reflection artifacts are rejected so the repellent alarm does not trigger falsely and the robot does not chase reflections.

**Why this priority**: The generic coarse mobile object detector misclassified static cabinet glare and floor reflections as animals, causing unwanted false alarms and uncommanded robot movement in empty rooms.

**Independent Test**: Can be fully tested by pointing the overhead camera at a room with cabinet doors, shiny floor reflections, and household furniture with no cat present for 5 continuous minutes, and verifying that zero cat detections (`null`) and zero repellent sound triggers occur.

**Acceptance Scenarios**:

1. **Given** the camera is monitoring an empty room containing cabinet glare, floor reflections, and furniture edges, **When** frames are evaluated by the upgraded cat detector, **Then** any non-cat object or low-confidence candidate (`< 0.55` / `< 0.60`) is rejected and no cat alert or robot movement is triggered.
2. **Given** a non-cat object (such as a chair, cabinet, shoe, person, or shadow) is visible in the frame with high confidence for its own class, **When** the category allowlist filter (`"cat"` only) is applied, **Then** the non-cat object is ignored completely.
3. **Given** the robot itself (with its overhead marker and chassis) is inside the camera view, **When** cat detection evaluates the frame, **Then** any candidate overlapping the robot's chassis exclusion zone is ignored.

---

### User Story 2 - Reliable Top-Down Cat Detection via High-Resolution Bundled Model (Priority: P1)

When a real cat enters the overhead camera's field of view—even appearing relatively small from a ceiling/high-mounted top-down angle or curled up without a visible frontal face—the high-resolution bundled object detection model (`efficientdet_lite2.tflite`) reliably identifies the cat on-device, triggers the `100%`-volume random repellent sound (in both Manual and Auto modes), and in Auto Mode dispatches the robot toward the cat's floor coordinates.

**Why this priority**: Top-down subjects occupy a smaller pixel footprint and unusual aspect ratio compared to eye-level photos; a higher spatial resolution model is required to detect real cats reliably from an overhead angle while maintaining strict confidence filtering against glare.

**Independent Test**: Can be tested by presenting a cat (or overhead top-down cat test imagery) to the camera in both Manual and Auto modes, and verifying that the cat is detected with confidence $\ge 0.55\text{–}0.60$, highlighted on the overlay, and triggers the 100%-volume repellent sound (plus robot navigation in Auto Mode).

**Acceptance Scenarios**:

1. **Given** the overhead camera views a cat from a top-down or oblique angle, **When** the cat's detection score meets the configured threshold (`0.55–0.60`) for category `"cat"`, **Then** the system reports the detected cat's bounding box and projected floor coordinates, plays the 100%-volume random `.mp3` alert, and (if in Auto Mode) drives the robot toward the cat.
2. **Given** more than one `"cat"` detection meets the confidence threshold in the same frame, **When** the frame results are processed, **Then** the system selects the highest-confidence cat detection that does not overlap the robot's chassis exclusion zone.

---

### User Story 3 - Offline Self-Contained Bundled Model & Non-Blocking Camera Pipeline (Priority: P2)

The `efficientdet_lite2.tflite` model (with embedded metadata) is packaged directly inside the app's assets folder (`app/src/main/assets/efficientdet_lite2.tflite`) so cat detection works 100% offline on the device without downloading models at runtime, while preserving $\ge 15\text{ FPS}$ overall vision responsiveness and $< 80\text{ ms}$ robot marker tracking latency.

**Why this priority**: Bundling the model inside `assets/` guarantees deterministic offline startup and consistent detection behavior across runs without impacting real-time robot safety watchdogs.

**Independent Test**: Can be tested in Airplane Mode (offline) by launching the app and verifying that the bundled `efficientdet_lite2.tflite` model loads from `assets/`, processes camera frames without blocking 30 FPS ArUco marker tracking, and releases all native resources cleanly on pause/exit.

**Acceptance Scenarios**:

1. **Given** the device has no internet connection, **When** the app starts and initializes the cat detector from the bundled `efficientdet_lite2.tflite` asset, **Then** initialization succeeds offline and cat detection operates normally.
2. **Given** the robot marker tracking loop is running at 30 FPS alongside overhead cat detection, **When** cat detection evaluates frames at its throttled cadence ($\sim 5\text{ Hz}$), **Then** ArUco marker tracking and the 300 ms optical safety watchdog remain unblocked.

---

### Edge Cases

- **Static cabinet glare or floor specular reflections**: Any candidate detection with category other than `"cat"` or confidence score below the strict threshold (`0.55f`–`0.60f`) is dropped immediately.
- **Full-color vs. grayscale frame input**: Full-color camera frame data (or converted upright RGB frame data) is supplied to the detector when available so color/texture cues distinguish real cat fur from monochromatic floor glare, while preserving backward compatibility with grayscale luminance inputs for unit tests.
- **Cat near frame edge**: Bounding box coordinates are clamped to `[0..width, 0..height]` and the ground-contact anchor point is projected through the active $3 \times 3$ floor homography matrix $H$.
- **Robot chassis in frame**: Candidate detections overlapping the robot's expanded ArUco marker footprint by $\ge 15\%$ are suppressed so the robot never chases itself.
- **Native detector lifecycle cleanup**: Closing the screen or app deterministically closes the underlying native object detector instance without memory leaks.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: System MUST replace the previous generic ML Kit object detector with an on-device object detector powered by a bundled `efficientdet_lite2.tflite` model (with metadata) stored in `app/src/main/assets/efficientdet_lite2.tflite`.
- **FR-002**: System MUST configure the object detector with a strict category allowlist restricted exclusively to `listOf("cat")` (`categoryName == "cat"`), ignoring all other object categories.
- **FR-003**: System MUST enforce a strict confidence score threshold (`scoreThreshold` of `0.55f` to `0.60f`, defaulting to `0.60f` as specified for glare elimination) so low-confidence cabinet glare and reflection hallucinations are rejected.
- **FR-004**: System MUST pass upright camera frames (supporting full-color RGB frame extraction from CameraX `YUV_420_888` `ImageProxy` planes in addition to the existing `CatDetector` contract) into the detector so color and spatial features are preserved for top-down cat recognition.
- **FR-005**: System MUST preserve the existing `CatDetector` interface contract (`detectCat(...) -> DetectedCat?`), robot chassis exclusion masking ($\ge 15\%$ overlap with `excludedMarkerCornersPx` rejected), and bounding-box clamping (`[0..width, 0..height]`).
- **FR-006**: System MUST retain all mode and audio behaviors from Feature `007` (playing 100%-volume random `.mp3` alert with 15s holdover in both Manual and Auto modes on cat detection; moving the robot automatically toward the cat in Auto Mode and moving only on manual floor tap in Manual Mode).
- **FR-007**: System MUST run cat detection asynchronously off the UI and ArUco critical path and deterministically close `ImageProxy` and native detector resources inside `try-finally` / lifecycle disposal blocks.

### Key Entities

- **Bundled EfficientDet-Lite2 Model (`efficientdet_lite2.tflite`)**: The higher-resolution COCO-trained object detection model with embedded metadata packaged in `app/src/main/assets/efficientdet_lite2.tflite`.
- **Overhead Cat Detector**: The on-device vision component configured with `categoryAllowlist = listOf("cat")` and `scoreThreshold = 0.60f` (configurable `0.55f..0.60f`) that evaluates upright camera frames and emits a validated `DetectedCat?`.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: **Zero Glare/Reflection False Positives**: Over a `5-minute` continuous monitoring run in an empty room with cabinet glare, floor reflections, and furniture edges, the system produces `0` false cat detections (`100%` rejection of static glare hallucinations).
- **SC-002**: **Strict Category & Confidence Enforcement**: `100%` of reported `DetectedCat` instances have category `"cat"` and confidence score $\ge$ the configured threshold (`0.55–0.60`).
- **SC-003**: **Top-Down Cat Detection Accuracy**: Overhead/top-down cat subjects visible in the camera frame are detected with confidence meeting threshold in at least `85%` of evaluated cat frames without requiring a frontal cat face.
- **SC-004**: **Real-Time Pipeline Non-Interference**: Overall camera analysis maintains $\ge 15\text{ FPS}$ and robot ArUco control loop latency remains $< 80\text{ ms}$ with `0` unclosed `ImageProxy` leaks.

## Assumptions

- Although the user description includes concrete library/model names (`com.google.mediapipe:tasks-vision` and `efficientdet_lite2.tflite` with `scoreThreshold = 0.60f` / `0.55f` and `categoryAllowlist = listOf("cat")`), those explicit user-requested technical choices are preserved as authoritative inputs for the implementation plan.
- Providing upright RGB color pixels extracted from the CameraX `YUV_420_888` `ImageProxy` (rather than luminance-only grayscale) further helps `EfficientDet-Lite2` distinguish specular cabinet reflections from real cats while keeping the existing `CatDetector` unit-testable on the JVM.
