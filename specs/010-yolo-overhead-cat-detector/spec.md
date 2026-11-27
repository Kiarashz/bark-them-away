# Feature Specification: Custom Fine-Tuned Overhead Cat Detector

**Feature Branch**: `feature/switch-tflite-model`

**Created**: 2026-11-22

**Status**: Draft

**Input**: User description: "Replace the on-device MediaPipe Tasks Vision + COCO pretrained EfficientDet-Lite2 cat detection backend (introduced in feature 008) with our custom overhead-fine-tuned YOLO11n FP16 TFLite model running synchronously on Google LiteRT (`com.google.ai.edge.litert:litert`).

Context & Provided Artifacts:
- Fine-tuned model asset already placed at `app/src/main/assets/cat_detector_yolo11n_fp16.tflite` (5.07 MB, input `[1, 448, 448, 3]` float32 RGB normalized to `[0.0, 1.0]`, single-class `"cat"` output `[1, 5, 4116]` float32 `[cx, cy, w, h, score]`).
- Reference integration guide and Kotlin inference engine are in `docs/android_integration/INTEGRATION.md` and `docs/android_integration/YoloTfliteCatInferenceEngine.kt`.
- Held-out overhead room evaluation showed recall improving from 7.7% to 96.2% (25/26 cats detected, 100% precision, 0.0% false positive rate on empty/human frames) at confidence threshold `0.45`, with ~2.8x faster CPU inference (~59 ms vs ~164 ms) and 56% smaller model size.

Functional Requirements:
1. Inference Engine Swap:
   - Replace `MediaPipeOnDeviceCatInferenceEngine` inside `MlCatDetector.kt` with a synchronous LiteRT-backed `YoloTfliteCatInferenceEngine` implementing the existing `CatInferenceEngine` interface, consuming `MlCatDetector`'s `448x448x3` RGB `ByteBuffer` directly (eliminating intermediate `Bitmap` allocation and `CountDownLatch`/`LIVE_STREAM` async overhead).
   - Decode the YOLO single-class `"cat"` output tensor (`[1, 5, N]` or `[1, N, 5]`, handling normalized or pixel coordinates) with confidence filtering and greedy NMS (`iouThreshold = 0.45f`, `maxResults = 5`), emitting normalized `MlObjectCandidate` boxes with `label = "cat"`.
   - Preserve all downstream `MlCatDetector` behavior unchanged: `CameraFrameAnalyzer` upright full-color ~5 Hz frame path, coordinate clamping, minimum box size check, and `1.5x` robot ArUco chassis exclusion masking.
2. Confidence Threshold Update:
   - Lower the default `DetectedCat.MIN_CAT_CONFIDENCE` from `0.60f` to `0.45f` (with configurable threshold still supported) to match the fine-tuned model's validated operating point (zero false alarms on negative room/human frames).
3. Dependency & Legacy Asset Cleanup:
   - Add Google LiteRT (`com.google.ai.edge.litert:litert`) in `gradle/libs.versions.toml` and `app/build.gradle.kts` (keeping `androidResources { noCompress += "tflite" }`).
   - Remove the obsolete `com.google.mediapipe:tasks-vision` dependency and unused legacy assets (`app/src/main/assets/efficientdet_lite2.tflite`, `coco_labels.txt`, and `haarcascade_frontalcatface_extended.xml` if unreferenced anywhere in the codebase).
4. Documentation Alignment:
   - Audit and update active project documentation and markdown files (including `docs/spec.md`, `docs/user-instruction.md`, `.specify/memory/constitution.md`, and any KDoc comments in `MlCatDetector.kt` / `CameraFrameAnalyzer.kt`) that still describe ML Kit, MediaPipe Tasks Vision, EfficientDet-Lite2, or the old `0.60f` threshold as the current cat detection architecture. Mark historical spec `specs/008-mediapipe-efficientdet-cat/` as superseded by this feature rather than rewriting its history.
   - Remove temporary handoff copies under `docs/android_integration/` once integrated if appropriate, or keep only updated architecture docs.

Verification & Acceptance Criteria:
- Add deterministic JVM unit tests covering YOLO output tensor decoding (both `[1, 5, N]` and `[1, N, 5]` layouts, normalized vs pixel coordinates, threshold filtering, greedy NMS suppression, and `MlCatDetector` integration with ArUco robot exclusion).
- Add/update an Android instrumented test loading `cat_detector_yolo11n_fp16.tflite` via `MlCatDetector` against overhead positive (cat) and negative (no-cat) test images, asserting high-confidence detection on cat images and `null` on negative images.
- Verify `./gradlew testDebugUnitTest assembleDebug` succeeds cleanly with zero MediaPipe imports remaining in `app/src/`."

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Reliable Top-Down Cat Detection with Zero Empty-Room False Alarms (Priority: P1)

When an overhead room camera monitors an indoor floor, the previous general-purpose object detector misses most real overhead cats because top-down views look very different from eye-level photographs. By replacing that general-purpose detector with our custom overhead-fine-tuned single-class cat detector and adjusting the default confidence threshold from `0.60` to `0.45`, the system reliably detects cats entering the camera's field of view from above while continuing to reject empty floors, cabinet reflections, household furniture, and people with zero false alarms.

**Why this priority**: Detecting real cats from a top-down overhead camera without false alarms is the core user value of the entire application; jumping from under 10% recall to over 95% recall directly fixes the primary real-world failure mode.

**Independent Test**: Can be fully tested by evaluating the bundled custom cat detector on a set of overhead positive room images containing a cat and negative room images containing an empty room or people, verifying that cats are detected at or above the `0.45` confidence threshold and negative scenes return no detection.

**Acceptance Scenarios**:

1. **Given** the overhead camera monitors an indoor room where a cat is present in top-down view, **When** a camera frame is analyzed with the default `0.45` confidence threshold, **Then** the detector identifies the cat with a valid normalized bounding box, triggers the repellent audio alert (in both Manual and Auto modes), and in Auto Mode dispatches the robot toward the cat's floor position.
2. **Given** the overhead camera monitors an empty room containing cabinet glare, shiny floor reflections, furniture, or a person with no cat present, **When** camera frames are analyzed with the default `0.45` confidence threshold, **Then** the detector reports no cat detection and neither the repellent alert nor autonomous robot dispatch is triggered.
3. **Given** an operator or automated test supplies a custom confidence threshold other than the `0.45` default, **When** a frame is evaluated, **Then** only cat candidates meeting or exceeding that configured threshold are accepted.

---

### User Story 2 - Fast Synchronous On-Device Detection Preserving Real-Time Robot Safety (Priority: P1)

During active room monitoring and autonomous robot pursuit, cat detection must run quickly and deterministically off the robot-tracking critical path without creating intermediate image copies or waiting on asynchronous callback synchronization. All existing downstream detection safeguards—upright full-color ~5 Hz frame sampling, frame-boundary box clamping, minimum target size filtering, and `1.5x` robot chassis exclusion—must continue working identically so the robot tracks its own marker reliably and never mistakes itself for a cat.

**Why this priority**: Real-time overhead robot navigation requires uninterrupted marker tracking and deterministic safety watchdogs; faster synchronous inference with lower memory churn keeps the vision pipeline smooth and prevents self-chasing regressions.

**Independent Test**: Can be fully tested through deterministic automated tests that feed synthetic multi-box predictions and robot-marker exclusion regions into the detector, confirming correct box decoding, duplicate-box suppression, boundary clamping, minimum-size filtering, and robot chassis exclusion, combined with live camera monitoring confirming uninterrupted robot tracking.

**Acceptance Scenarios**:

1. **Given** the detector receives a `448 x 448` upright full-color frame directly from the camera analysis pipeline, **When** inference executes synchronously on-device, **Then** it processes the pixel input directly without extra image-copy allocations or asynchronous callback stalls, completing substantially faster than the retired detector.
2. **Given** the custom model produces multiple overlapping candidate boxes around the same cat, **When** candidate post-processing runs, **Then** duplicate overlapping boxes (intersection-over-union at or above `45%`) are suppressed in favor of the highest-confidence box, retaining at most `5` distinct candidates per frame.
3. **Given** a candidate cat detection overlaps the robot's `1.5x` expanded marker chassis exclusion zone, **When** downstream filtering runs, **Then** that candidate is rejected so the robot never targets itself, while any valid non-overlapping cat candidate in the same frame is still reported.
4. **Given** the vision pipeline runs live alongside 30 FPS robot marker tracking, **When** cat detection runs at its ~5 Hz cadence, **Then** robot marker tracking, `< 80 ms` end-to-end control responsiveness, and the `300 ms` optical safety watchdog remain unblocked.

---

### User Story 3 - Smaller Self-Contained Offline App Package Without Legacy Backends (Priority: P2)

The application must ship cleanly as an offline, self-contained package containing only the active custom cat detection model and its runtime, with the retired third-party detection framework and obsolete legacy model, label, and cascade assets completely removed.

**Why this priority**: Keeping unused detection libraries and multi-megabyte legacy models bloats the application package, increases maintenance confusion, and risks accidental dead-code drift.

**Independent Test**: Can be fully tested by inspecting the packaged application assets and source tree, building the application cleanly, running the automated test suite, and verifying offline startup in Airplane Mode with zero references to the retired detection backend.

**Acceptance Scenarios**:

1. **Given** the application is installed on a device with no network connectivity, **When** the user opens the application and starts monitoring, **Then** the bundled custom cat detection model loads directly from uncompressed application assets and runs fully offline.
2. **Given** the project is built after legacy cleanup, **When** the application source tree and asset bundle are inspected, **Then** the retired detection framework dependency and unused legacy detection assets are absent, zero source references to the retired backend remain, and all unit tests and the debug build succeed cleanly.

---

### User Story 4 - Aligned Project Documentation & Clear Feature Supersession (Priority: P3)

Active project specifications, user instructions, governance documentation, and inline detector documentation must accurately reflect the custom fine-tuned overhead cat detector and its `0.45` default confidence threshold rather than describing obsolete earlier detection backends, while preserving historical feature specifications intact with an explicit supersession notice.

**Why this priority**: Accurate documentation prevents future contributors and operators from tuning the wrong thresholds or misunderstanding which detection architecture is active, while keeping historical decision trails intact.

**Independent Test**: Can be fully tested by auditing active project documentation and the prior feature specification to confirm zero contradictory references to retired backends as the current architecture, a clear supersession banner on the retired feature spec, and cleanup of temporary integration handoff copies.

**Acceptance Scenarios**:

1. **Given** a contributor or stakeholder reads active project documentation or inline detector documentation, **When** they look up how overhead cat detection works or what default confidence threshold is used, **Then** all active documents consistently describe the custom overhead-fine-tuned cat detector, synchronous on-device execution, and the `0.45` default threshold.
2. **Given** a contributor reviews the previous cat detection feature specification (`008`), **When** they open that document, **Then** its historical record remains preserved and it is explicitly marked as superseded by this feature.
3. **Given** the custom inference engine and documentation updates have been integrated into the repository, **When** temporary integration handoff files are checked, **Then** redundant handoff copies are removed so only active, authoritative documentation remains.

---

### Edge Cases

- **Output orientation variations**: The custom model's raw prediction output may be laid out either channel-first (`[1, 5, N]`) or channel-last (`[1, N, 5]`); decoding must handle both layouts identically without silent corruption.
- **Normalized vs. pixel-scaled box coordinates**: Depending on model export settings, raw box centers and dimensions may be emitted in normalized `[0, 1]` coordinates or in `[0, 448]` pixel coordinates; decoding must detect pixel-scaled outputs and normalize them consistently to `[0, 1]` before clamping.
- **Degenerate or out-of-bounds bounding boxes**: Candidate boxes extending past frame boundaries must be clamped to `[0, 1]` normalized coordinates (and `[0..width, 0..height]` frame pixels downstream), and any zero-area, inverted, or below-minimum-size box must be discarded safely.
- **Input dimension or buffer size mismatch**: If an input frame does not match the model's expected `448 x 448` RGB dimensions or lacks sufficient pixel data, inference must safely return no detections rather than crashing.
- **Multiple cats or dense anchor cluster**: When many raw anchors score above the `0.45` threshold around one or more cats, greedy overlap suppression (`45%` IoU threshold) collapses duplicates around each cat, caps returned candidates at `5`, and downstream selection picks the highest-confidence valid candidate outside the robot exclusion zone.
- **Legacy cascade asset reference check**: Before deleting the legacy frontal-cat cascade asset, the codebase must be checked to ensure no remaining component references it; if unreferenced, it must be removed cleanly.
- **Lifecycle teardown**: Closing the detector when leaving the monitoring screen or exiting the app must deterministically release the underlying model runtime resources without throwing unhandled exceptions or leaking native memory.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: System MUST replace the previous general-purpose on-device cat detection engine with a synchronous on-device inference engine powered by the bundled custom overhead-fine-tuned single-class `"cat"` detection model accepting `448 x 448` full-color RGB inputs normalized to `[0.0, 1.0]`.
- **FR-002**: System MUST feed the preprocessed `448 x 448` full-color frame data directly into the inference engine synchronously, eliminating intermediate full-image copy allocations and asynchronous callback synchronization overhead.
- **FR-003**: System MUST decode single-class `"cat"` output predictions across both `[1, 5, N]` (channel-first) and `[1, N, 5]` (channel-last) layouts and automatically normalize both `[0, 1]` normalized and pixel-scaled `[cx, cy, w, h]` coordinates into clamped `[0, 1]` bounding boxes labeled `"cat"`.
- **FR-004**: System MUST filter decoded candidates against the configured confidence threshold and apply greedy non-maximum suppression with an overlap threshold of `45%` (`0.45` IoU) and a maximum of `5` retained candidates per frame, discarding any degenerate (zero-width or zero-height) boxes.
- **FR-005**: System MUST lower the default cat detection confidence threshold from `0.60` to `0.45` while continuing to allow callers and tests to supply a custom threshold.
- **FR-006**: System MUST preserve all existing downstream cat detection and application behaviors unchanged, including upright full-color ~5 Hz frame sampling, bounding-box clamping to frame boundaries, minimum detection box size enforcement, `1.5x` robot marker chassis exclusion masking, repellent audio alert behavior in Manual and Auto modes, and automatic robot dispatch in Auto Mode.
- **FR-007**: System MUST bundle the custom model asset in uncompressed form for direct offline loading on-device and deterministically release runtime resources when the detector is closed.
- **FR-008**: System MUST remove the retired general-purpose object detection dependency and all source references to it, and MUST remove unused legacy detection assets (the retired general-purpose model asset, unused class-label list, and legacy frontal-cat cascade asset if verified unreferenced across the repository).
- **FR-009**: System MUST update all active project documentation (including main product specification, user instructions, constitution where applicable, and inline detector/analyzer documentation) that still describe retired detection backends or the old `0.60` threshold so they reflect the custom overhead-fine-tuned detector and `0.45` default threshold.
- **FR-010**: System MUST mark the prior overhead cat detection specification (`008`) as superseded by this feature without rewriting its historical sections, and MUST remove redundant temporary integration handoff copies once their contents are integrated into the project.
- **FR-011**: System MUST include deterministic unit tests verifying output decoding across both `[1, 5, N]` and `[1, N, 5]` layouts, normalized and pixel-scaled coordinates, confidence threshold filtering, greedy overlap suppression (`0.45` IoU, max `5` results), malformed/mismatched input safety, and end-to-end detector integration with robot chassis exclusion masking.
- **FR-012**: System MUST include an automated on-device verification test that loads the bundled custom model through the cat detector and evaluates real overhead positive (cat) and negative (no-cat) images, confirming cat detection on positive images and no detection on negative images.

### Key Entities

- **Custom Overhead Cat Detection Model**: An offline, single-class (`"cat"`), ~5 MB neural network model fine-tuned specifically for overhead room camera views, accepting `448 x 448` RGB normalized inputs and producing candidate `[cx, cy, w, h, score]` predictions.
- **Synchronous Cat Inference Engine**: The on-device runtime adapter that loads the bundled model from uncompressed application assets, converts incoming `448 x 448` RGB bytes into normalized inputs, executes inference synchronously, decodes and deduplicates `"cat"` candidates, and releases native resources on close.
- **Decoded Cat Candidate**: A normalized detection candidate produced by the inference engine carrying label `"cat"`, confidence score in `[0.0, 1.0]`, and clamped normalized bounding box coordinates `[top, left, bottom, right]`.
- **Validated Detected Cat**: The final single cat detection selected for the frame after confidence filtering (`>= 0.45` by default), frame-coordinate clamping, minimum box-size validation, and `1.5x` robot chassis exclusion filtering.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: **Overhead Cat Detection Recall**: On held-out overhead room test imagery containing a cat, the detector achieves at least `90%` recall (validated baseline: `96.2%`, 25/26 cat frames) at the default `0.45` confidence threshold—a dramatic improvement over the retired detector's `7.7%` overhead recall.
- **SC-002**: **Zero Empty-Room & Human False Alarms**: On held-out negative overhead room imagery (empty rooms, cabinet glare, floor reflections, and human presence without a cat), the detector achieves `0.0%` false positive rate (`100%` precision) at the default `0.45` confidence threshold.
- **SC-003**: **Faster On-Device Inference Latency**: On-device CPU inference time per cat-detection frame is reduced by at least `50%` compared to the retired detector (validated baseline: ~59 ms vs. ~164 ms, ~2.8x faster), while keeping end-to-end robot tracking and control latency under `80 ms` and maintaining uninterrupted 30 FPS robot marker tracking.
- **SC-004**: **Reduced Bundled Model Footprint**: The bundled cat detection model asset footprint is reduced by at least `50%` compared to the retired model (from ~11.6 MB down to ~5.1 MB), with `0` unused legacy detection assets or retired detection framework dependencies remaining in the application.
- **SC-005**: **Automated Verification Pass Rate**: `100%` of deterministic unit tests (covering both output layouts, coordinate normalization, threshold filtering, greedy overlap suppression, and robot exclusion) and on-device positive/negative model verification tests pass cleanly, and the application builds cleanly with `0` remaining references to the retired detection backend in application source code.
- **SC-006**: **Documentation Consistency**: `100%` of active project documentation files consistently document the custom overhead-fine-tuned cat detector and `0.45` default confidence threshold, with the superseded specification (`008`) explicitly marked as superseded and temporary integration handoff copies removed.

## Assumptions

- **Authoritative Technical Inputs from User Request**: While this specification describes user-facing outcomes and system behavior in technology-agnostic terms, the concrete model asset, on-device inference runtime, retired dependency, legacy asset paths, reference integration artifacts, and verification commands supplied in the `Input` section above are authoritative inputs for the subsequent planning phase.
- **Handoff Directory Cleanup**: Because active project documentation will be updated as the single source of truth once integration completes, the temporary integration handoff folder will be removed as part of this feature rather than kept as a duplicate copy.
- **Constitution Alignment**: The project constitution is reviewed during documentation alignment; if it contains no stale cat-detector backend references, no unnecessary amendment is forced, while all active documentation files that still describe retired detection backends or the previous `0.60` default threshold are updated.
- **Model Asset Availability**: The fine-tuned overhead cat detection model file is already present in the repository's application assets and validated on held-out room data; model training, dataset curation, and quantization are out of scope for this feature.
- **Existing Downstream Features Preserved**: All camera calibration, floor homography projection, robot marker tracking, `300 ms` optical watchdog, `100%`-volume repellent audio playback (Feature `007`), and Bluetooth keep-alive (Feature `009`) behaviors remain unchanged outside the swapped cat detection backend and lowered default confidence threshold.
