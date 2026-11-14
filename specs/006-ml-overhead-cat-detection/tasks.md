---

description: "Task list for On-Device ML Cat Detection for Overhead Camera"
---

# Tasks: On-Device ML Cat Detection for Overhead Camera

**Input**: Design documents from `/specs/006-ml-overhead-cat-detection/`

**Prerequisites**: `plan.md` (required), `spec.md` (required for user stories), `research.md`, `data-model.md`, `contracts/ml-cat-detector-contract.md`, `quickstart.md`

**Tests**: Unit tests included per Constitution Principle V (Verification-First & Hardware-Decoupled Testability).

**Organization**: Tasks are grouped by user story (`US1`, `US2`, `US3`) to enable independent implementation and testing of each story.

## Format: `[ID] [P?] [Story] Description`

- **[P]**: Can run in parallel (different files, no dependencies)
- **[Story]**: Which user story this task belongs to (e.g., `US1`, `US2`, `US3`)
- Include exact file paths in descriptions

---

## Phase 1: Setup (Dependencies & Bundled COCO Model Assets)

**Purpose**: Configure LiteRT / TensorFlow Lite dependencies and package the quantized COCO SSD MobileNet V1 `.tflite` model and label map into `app/src/main/assets/`

- [ ] T001 Add `tensorflowLite = "2.16.1"` version and `tensorflow-lite = { group = "org.tensorflow", name = "tensorflow-lite", version.ref = "tensorflowLite" }` library entry in `gradle/libs.versions.toml`, and add `implementation(libs.tensorflow.lite)` plus `androidResources { noCompress += "tflite" }` in `app/build.gradle.kts`
- [ ] T002 [P] Bundle the quantized 8-bit COCO SSD MobileNet V1 model (`300x300x3` `UINT8` input tensor) at `app/src/main/assets/coco_ssd_mobilenet_v1.tflite` and the 90-class COCO label map (mapping class index `16` / `0`-indexed `15` to `"cat"`) at `app/src/main/assets/coco_labels.txt`

---

## Phase 2: Foundational (ML Inference Contract & Candidate Model)

**Purpose**: Create the hardware-decoupled `MlObjectCandidate` model and `CatInferenceEngine` functional interface that underpin all user stories

**⚠️ CRITICAL**: No user story work can begin until this phase is complete

- [ ] T003 Define `MlObjectCandidate` (`label: String`, `confidence: Float` in `[0.0f, 1.0f]`, `normalizedTop: Float`, `normalizedLeft: Float`, `normalizedBottom: Float`, `normalizedRight: Float` in `[0.0, 1.0]`) and the `CatInferenceEngine` functional interface (`runInference(rgbInputBuffer: ByteBuffer, inputWidth: Int, inputHeight: Int): List<MlObjectCandidate>`) in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/vision/MlCatDetector.kt`

**Checkpoint**: Foundation ready — user story implementation can now begin

---

## Phase 3: User Story 1 - Accurate Overhead Detection of Stationary and Moving Cats (Priority: P1) 🎯 MVP

**Goal**: Accurately detect stationary and moving cats from an overhead/oblique camera perspective using the bundled COCO SSD MobileNet V1 TFLite model without requiring frontal facial features, clamping bounding boxes to `[0.0..frameWidthPx, 0.0..frameHeightPx]`, computing `groundContactPx` (`x = (left + right) / 2.0, y = bottom * 0.9 + top * 0.1`), and returning the highest-confidence `DetectedCat` when multiple cats are visible.

**Independent Test**: Run `MlCatDetectorTest` via `.\gradlew.bat testDebugUnitTest` to verify overhead stationary/moving cat detection, coordinate projection and clamping, and multi-cat highest-confidence selection; verify in Auto Mode on device that a cat in the overhead camera view is highlighted with a `"CAT"` bounding box and triggers Point B / repellent audio.

### Tests for User Story 1 ⚠️

> **NOTE: Write these tests FIRST, ensure they FAIL before implementation**

- [ ] T004 [P] [US1] Write unit tests in `app/src/test/java/com/example/robotjcontrolerfixedcamera_as/vision/MlCatDetectorTest.kt` verifying that `MlCatDetector` detects stationary and moving `"cat"` candidates with `confidence >= 0.45f` (`DetectedCat.MIN_CAT_CONFIDENCE`), scales normalized `[normalizedTop, normalizedLeft, normalizedBottom, normalizedRight]` coordinates to `[0.0..frameWidthPx, 0.0..frameHeightPx]` (`right > left`, `bottom > top`), computes `groundContactPx` at `x = (left + right) / 2.0, y = bottom * 0.9 + top * 0.1`, and selects the single highest-confidence `DetectedCat` when multiple cats are visible

### Implementation for User Story 1

- [ ] T005 [US1] Implement `MlCatDetector` (implementing `CatDetector`) with reusable direct `ByteBuffer` (`300 * 300 * 3` bytes, `ByteOrder.nativeOrder()`) luminance-to-RGB resampling, TFLite `Interpreter` asset memory-mapping (`coco_ssd_mobilenet_v1.tflite` + `coco_labels.txt`), `"cat"` candidate scaling/clamping (`CatBoundingBoxPx.clamped` in `[0.0..frameWidthPx, 0.0..frameHeightPx]`), and highest-confidence selection (`maxByOrNull { it.confidence }`) in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/vision/MlCatDetector.kt`

**Checkpoint**: User Story 1 (MVP) is complete and independently testable

---

## Phase 4: User Story 2 - Rejection of Static Background Objects and Floor Artifacts (Priority: P2)

**Goal**: Eliminate false positives on static household objects (cabinet doors, furniture edges, tile seams, light reflections) and non-cat classes, and exclude the robot's own ArUco marker and chassis footprint (`excludedMarkerCornersPx` expanded by $1.5\times$ marker span, rejecting candidates with $\ge 15\%$ overlap).

**Independent Test**: Run `MlCatDetectorTest` via `.\gradlew.bat testDebugUnitTest` to verify non-cat class rejection (`"chair"`, `"dining table"`, `"couch"`, `"tv"`, `"person"`, `"dog"`), low-confidence rejection (`< 0.45f`), and robot chassis exclusion masking (`excludedMarkerCornersPx`); run the app in Auto Mode aimed at a cat-free room with cabinet doors, tile seams, and floor reflections and verify zero false cat detections.

### Tests for User Story 2 ⚠️

- [ ] T006 [P] [US2] Add unit tests in `app/src/test/java/com/example/robotjcontrolerfixedcamera_as/vision/MlCatDetectorTest.kt` verifying that non-cat COCO classes (`"chair"`, `"dining table"`, `"couch"`, `"tv"`, `"refrigerator"`, `"person"`, `"dog"`), background noise, and `"cat"` candidates below `minConfidence` (`0.45f`) return `null`, and that candidate boxes overlapping the $1.5\times$ expanded robot chassis exclusion zone around `excludedMarkerCornersPx` (`interArea / minBoxArea >= 0.15`) are rejected while nearby non-overlapping cats are still detected

### Implementation for User Story 2

- [ ] T007 [US2] Enforce strict semantic `"cat"` label filtering, `minConfidence` (`0.45f`) thresholding, degenerate box rejection (`widthPx < 8.0 || heightPx < 8.0`), and $1.5\times$ marker-span robot chassis exclusion zone filtering (`interArea / minBoxArea >= 0.15` against `excludedMarkerCornersPx`) in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/vision/MlCatDetector.kt`
- [ ] T008 [US2] Replace the legacy `absdiff` 45x45 box filter contrast heuristic and `haarcascade_frontalcatface_extended.xml` cascade logic in `OpenCvCatDetector` by delegating `detectCat(...)` to `MlCatDetector` in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/vision/OpenCvCatDetector.kt`

**Checkpoint**: User Stories 1 and 2 are complete and independently verified

---

## Phase 5: User Story 3 - Seamless Offline On-Device Operation Within Real-Time Vision Budget (Priority: P3)

**Goal**: Wire `MlCatDetector` into the live `ControllerScreen` / `CameraFrameAnalyzer` vision pipeline with deterministic lifecycle cleanup (`close()` on disposal) and graceful safety guards for invalid/corrupted frames so offline inference runs at ~5 Hz without degrading 30 FPS ArUco marker tracking.

**Independent Test**: Run unit tests in `MlCatDetectorTest` for invalid/undersized frame buffers and `close()` lifecycle safety, and verify `ControllerScreen` binds `MlCatDetector` cleanly and disposes native TFLite resources when the composable leaves composition.

### Tests for User Story 3 ⚠️

- [ ] T009 [P] [US3] Add unit tests in `app/src/test/java/com/example/robotjcontrolerfixedcamera_as/vision/MlCatDetectorTest.kt` verifying safe `null` return on invalid/empty frame dimensions (`width <= 0`, `height <= 0`, `lumaBytes.size < width * height`), exception resilience during inference, and idempotent `close()` cleanup

### Implementation for User Story 3

- [ ] T010 [US3] Wire `MlCatDetector(appContext = context.applicationContext)` into `CameraFrameAnalyzer` and invoke `mlCatDetector.close()` inside `DisposableEffect` cleanup in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/ui/ControllerScreen.kt`

**Checkpoint**: All 3 User Stories are complete and integrated

---

## Phase 6: Polish & Cross-Cutting Concerns

**Purpose**: Remove obsolete frontal-face Haar cascade asset if unused, run full JVM unit test suite, and verify debug APK packaging

- [ ] T011 Execute full JVM unit test suite (`.\gradlew.bat testDebugUnitTest --no-daemon`) and verify `MlCatDetectorTest`, `ControllerViewModelCatAutoTargetTest`, and `ControllerViewModelRepellentSoundTest` all pass in `app/src/test/java/com/example/robotjcontrolerfixedcamera_as/`
- [ ] T012 Assemble debug APK (`.\gradlew.bat assembleDebug --no-daemon`) and verify all validation scenarios in `specs/006-ml-overhead-cat-detection/quickstart.md`

---

## Dependencies & Execution Order

### Phase Dependencies

- **Setup (Phase 1: `T001`–`T002`)**: No dependencies — starts immediately (`T001` and `T002` touch different files and can run in parallel).
- **Foundational (Phase 2: `T003`)**: Depends on Phase 1 completion — **BLOCKS** all user stories.
- **User Story 1 (Phase 3: `T004`–`T005`, P1 🎯 MVP)**: Depends on Phase 2 (`T003`).
- **User Story 2 (Phase 4: `T006`–`T008`, P2)**: Depends on Phase 3 (`T005`).
- **User Story 3 (Phase 5: `T009`–`T010`, P3)**: Depends on Phase 4 (`T007`–`T008`).
- **Polish (Phase 6: `T011`–`T012`)**: Depends on Phases 1–5 completion.

### User Story Dependencies

- **User Story 1 (P1)**: Starts immediately after Phase 2 (`T003`) — delivers core overhead ML cat detection (`MlCatDetector`).
- **User Story 2 (P2)**: Builds on `MlCatDetector` (`US1`) to enforce strict non-cat background rejection, robot ArUco chassis exclusion, and replacement of legacy heuristic logic in `OpenCvCatDetector`.
- **User Story 3 (P3)**: Integrates `MlCatDetector` lifecycle management into `ControllerScreen` and verifies offline resilience and resource cleanup.

### Parallel Opportunities

- `T001` (`gradle/libs.versions.toml` & `app/build.gradle.kts`) and `T002` (`app/src/main/assets/coco_ssd_mobilenet_v1.tflite` & `coco_labels.txt`) can run in parallel.
- Test authoring tasks `T004`, `T006`, and `T009` in `MlCatDetectorTest.kt` can be authored together before or alongside `MlCatDetector.kt` implementation.
- `T008` (`OpenCvCatDetector.kt`) and `T010` (`ControllerScreen.kt`) touch separate files and can run in parallel once `MlCatDetector` (`T005`, `T007`) is complete.

---

## Parallel Example: Setup & Integration Tasks

```bash
# Phase 1 Setup in parallel:
Task T001: "Add tensorflow-lite dependency and noCompress tflite rule in gradle/libs.versions.toml and app/build.gradle.kts"
Task T002: "Bundle coco_ssd_mobilenet_v1.tflite and coco_labels.txt in app/src/main/assets/"

# After MlCatDetector implementation (T005, T007), wire callers in parallel:
Task T008: "Delegate OpenCvCatDetector to MlCatDetector in app/src/main/java/com/example/robotjcontrolerfixedcamera_as/vision/OpenCvCatDetector.kt"
Task T010: "Wire MlCatDetector and DisposableEffect cleanup in app/src/main/java/com/example/robotjcontrolerfixedcamera_as/ui/ControllerScreen.kt"
```

---

## Implementation Strategy

### MVP First (User Story 1 Only)

1. Complete Phase 1: Setup (`T001`–`T002`)
2. Complete Phase 2: Foundational (`T003`)
3. Complete Phase 3: User Story 1 (`T004`–`T005`)
4. **STOP and VALIDATE**: Run `MlCatDetectorTest` (`.\gradlew.bat testDebugUnitTest`) to verify overhead cat detection and bounding-box projection

### Incremental Delivery

1. Complete Setup + Foundational (`T001`–`T003`) → TFLite runtime and bundled COCO SSD MobileNet asset ready
2. Add User Story 1 (`T004`–`T005`) → Overhead stationary/moving cat detection works (MVP!)
3. Add User Story 2 (`T006`–`T008`) → Static room false positives eliminated and robot chassis excluded; `OpenCvCatDetector` upgraded
4. Add User Story 3 (`T009`–`T010`) + Polish (`T011`–`T012`) → Wired into `ControllerScreen` with deterministic native resource cleanup and full APK verification
