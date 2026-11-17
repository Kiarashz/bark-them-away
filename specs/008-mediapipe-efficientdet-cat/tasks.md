---

description: "Task list for High-Resolution Overhead Cat Detection & Reflection Glare Elimination"
---

# Tasks: High-Resolution Overhead Cat Detection & Reflection Glare Elimination

**Input**: Design documents from `/specs/008-mediapipe-efficientdet-cat/`

**Prerequisites**: `plan.md` (required), `spec.md` (required for user stories), `research.md`, `data-model.md`, `contracts/mediapipe-cat-detector-contract.md`, `quickstart.md`

**Tests**: Unit tests included per Constitution Principle V (Verification-First & Hardware-Decoupled Testability).

**Organization**: Tasks are grouped by user story (`US1`, `US2`, `US3`) to enable independent implementation and testing of each story.

## Format: `[ID] [P?] [Story] Description`

- **[P]**: Can run in parallel (different files, no dependencies)
- **[Story]**: Which user story this task belongs to (e.g., `US1`, `US2`, `US3`)
- Include exact file paths in descriptions

---

## Phase 1: Setup (MediaPipe Tasks Vision Dependency & Bundled `efficientdet_lite2.tflite` Asset)

**Purpose**: Add `com.google.mediapipe:tasks-vision` to the Gradle build and download the metadata-included `efficientdet_lite2.tflite` model into `app/src/main/assets/`

- [X] T001 [P] Add `mediapipeTasksVision = "0.10.21"` (`com.google.mediapipe:tasks-vision`) to `gradle/libs.versions.toml` and replace the legacy ML Kit object-detection / image-labeling dependencies in `app/build.gradle.kts`
- [X] T002 [P] Download the metadata-equipped `efficientdet_lite2.tflite` model (`https://storage.googleapis.com/mediapipe-models/object_detector/efficientdet_lite2/float16/latest/efficientdet_lite2.tflite`) into `app/src/main/assets/efficientdet_lite2.tflite`

---

## Phase 2: Foundational (Confidence Threshold & Full-Color `CatDetector` Contract)

**Purpose**: Update `DetectedCat.MIN_CAT_CONFIDENCE` to `0.60f` (`0.55f..0.60f` glare-rejection threshold) and extend `CatDetector` to accept optional upright `argbPixels: IntArray? = null` alongside `lumaBytes`

**⚠️ CRITICAL**: Must be complete before user story implementation begins

- [X] T003 [P] Update `DetectedCat.MIN_CAT_CONFIDENCE = 0.60f` in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/domain/model/DetectedCat.kt`
- [X] T004 [P] Extend `CatDetector.detectCat(...)` with optional `argbPixels: IntArray? = null` (default `null` for backward compatibility) in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/vision/CatDetector.kt`

**Checkpoint**: Foundational dependencies, bundled `.tflite` asset, and `CatDetector` contract ready

---

## Phase 3: User Story 1 - Elimination of Cabinet Glare and Reflection False Positives (Priority: P1) 🎯 MVP

**Goal**: Eliminate false cat detections on static cabinet glare, floor reflections, and non-cat household items by enforcing a strict `categoryAllowlist = listOf("cat")` (`categoryName == "cat"` only) and `scoreThreshold = 0.60f` (`0.55f..0.60f`), plus `1.5x` robot chassis exclusion masking (`FR-002`, `FR-003`, `FR-005`, `SC-001`, `SC-002`).

**Independent Test**: Run `MlCatDetectorTest` via `.\gradlew.bat testDebugUnitTest --no-daemon` to verify that any non-`"cat"` label (including previously accepted loose hypernyms like `"whiskers"` or `"carnivora"`, as well as `"chair"`, `"couch"`, `"tv"`, `"person"`, `"dog"`) and any `"cat"` candidate with confidence `< 0.60f` (e.g., `0.52f` glare hallucination) is deterministically rejected (`null`).

### Tests for User Story 1 ⚠️

> **NOTE: Write these tests FIRST, ensure they FAIL before implementation**

- [X] T005 [P] [US1] Update unit tests in `app/src/test/java/com/example/robotjcontrolerfixedcamera_as/vision/MlCatDetectorTest.kt` to verify strict `"cat"`-only category matching (rejecting `"whiskers"`, `"carnivora"`, `"chair"`, `"tv"`, etc.), strict `0.60f` score threshold enforcement (rejecting `< 0.60f` glare candidates such as `0.54f`), and `1.5x` robot ArUco chassis overlap exclusion

### Implementation for User Story 1

- [X] T006 [US1] Update `MlCatDetector` in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/vision/MlCatDetector.kt` to restrict `isSemanticCatLabel(label)` strictly to `"cat"` (`categoryName.equals("cat", ignoreCase = true)`), enforce `minConfidence = DetectedCat.MIN_CAT_CONFIDENCE` (`0.60f`), and resample `448x448` (`MODEL_INPUT_WIDTH = 448`, `MODEL_INPUT_HEIGHT = 448`) RGB buffers from either full-color `argbPixels` or grayscale `lumaBytes`

**Checkpoint**: User Story 1 (glare & non-cat false positive rejection) is complete and unit-tested

---

## Phase 4: User Story 2 - Reliable Top-Down Cat Detection via High-Resolution Bundled Model (Priority: P1)

**Goal**: Replace `MlKitOnDeviceCatInferenceEngine` with `MediaPipeOnDeviceCatInferenceEngine` backed by `com.google.mediapipe.tasks.vision.objectdetector.ObjectDetector` and `app/src/main/assets/efficientdet_lite2.tflite` using `RunningMode.LIVE_STREAM` (`detectAsync(mpImage, timestampMs)`) with `scoreThreshold = 0.60f` and `categoryAllowlist = listOf("cat")`, and feed upright full-color RGB frames from CameraX `YUV_420_888` `ImageProxy` in `CameraFrameAnalyzer` (`FR-001`, `FR-004`, `SC-003`).

**Independent Test**: Run `MlCatDetectorTest` via `.\gradlew.bat testDebugUnitTest --no-daemon` to verify full-color `argbPixels` and `448x448` resolution detection, clamping, and highest-confidence selection; build APK and verify top-down cat detection in both Manual and Auto modes.

### Tests for User Story 2 ⚠️

- [X] T007 [P] [US2] Add unit tests in `app/src/test/java/com/example/robotjcontrolerfixedcamera_as/vision/MlCatDetectorTest.kt` verifying full-color `argbPixels` RGB extraction into the `448x448` `EfficientDet-Lite2` input buffer and accurate top-down `DetectedCat` bounding-box & `groundContactPx` projection

### Implementation for User Story 2

- [X] T008 [US2] Implement `MediaPipeOnDeviceCatInferenceEngine` in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/vision/MlCatDetector.kt` using `com.google.mediapipe.tasks.vision.objectdetector.ObjectDetector`, `BaseOptions.builder().setModelAssetPath("efficientdet_lite2.tflite")`, `setCategoryAllowlist(listOf("cat"))`, `setScoreThreshold(minConfidence)` (`0.60f`), and `RunningMode.LIVE_STREAM` (`detectAsync(mpImage, timestampMs)`) with monotonic timestamp handling
- [X] T009 [US2] Update `CameraFrameAnalyzer` in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/vision/CameraFrameAnalyzer.kt` to extract `YUV_420_888` color planes on ~5 Hz cat detection ticks inside `try-finally { imageProxy.close() }`, convert and rotate to upright `argbPixels`, and pass `argbPixels` into `catDetector.detectCat(...)`

**Checkpoint**: User Stories 1 and 2 are complete — MediaPipe + EfficientDet-Lite2 runs on full-color upright CameraX frames with strict `"cat"` allowlist and `0.60f` threshold

---

## Phase 5: User Story 3 - Offline Self-Contained Bundled Model & Non-Blocking Camera Pipeline (Priority: P2)

**Goal**: Verify that `efficientdet_lite2.tflite` is packaged uncompressed inside the APK for 100% offline initialization, all native MediaPipe `ObjectDetector` resources close cleanly on disposal, and all Feature `007` unit tests (100% volume alert in both Manual & Auto modes + mode-gated robot movement) continue to pass (`FR-006`, `FR-007`, `SC-004`).

**Independent Test**: Run `.\gradlew.bat testDebugUnitTest assembleDebug --no-daemon` and verify all unit tests pass and `assets/efficientdet_lite2.tflite` is packaged in the APK.

### Implementation & Verification for User Story 3

- [X] T010 [P] [US3] Verify `MlCatDetector(appContext = context.applicationContext, minConfidence = DetectedCat.MIN_CAT_CONFIDENCE)` initialization and `DisposableEffect` cleanup in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/ui/ControllerScreen.kt`
- [X] T011 [P] [US3] Verify all unit tests in `app/src/test/java/com/example/robotjcontrolerfixedcamera_as/ui/ControllerViewModelCatAutoTargetTest.kt` and `app/src/test/java/com/example/robotjcontrolerfixedcamera_as/ui/ControllerViewModelRepellentSoundTest.kt` pass with `DetectedCat.MIN_CAT_CONFIDENCE = 0.60f`

**Checkpoint**: All 3 User Stories are complete and integrated

---

## Phase 6: Polish & Cross-Cutting Concerns

**Purpose**: Full JVM unit test suite execution and debug APK build verification

- [X] T012 Execute full JVM unit test suite (`.\gradlew.bat testDebugUnitTest --no-daemon`) and verify all tests pass in `app/src/test/java/com/example/robotjcontrolerfixedcamera_as/`
- [X] T013 Assemble debug APK (`.\gradlew.bat assembleDebug --no-daemon`) and verify `app/src/main/assets/efficientdet_lite2.tflite` is packaged cleanly per `specs/008-mediapipe-efficientdet-cat/quickstart.md`

---

## Dependencies & Execution Order

### Phase Dependencies

- **Setup (Phase 1: `T001`–`T002`)**: No dependencies — starts immediately (`T001` and `T002` run in parallel).
- **Foundational (Phase 2: `T003`–`T004`)**: Depends on Phase 1 — **BLOCKS** user stories (`T003` and `T004` run in parallel).
- **User Story 1 (Phase 3: `T005`–`T006`, P1 🎯 MVP)**: Depends on Phase 2 completion.
- **User Story 2 (Phase 4: `T007`–`T009`, P1)**: Depends on Phase 3 completion (`T009` in `CameraFrameAnalyzer.kt` can run in parallel with `T008` in `MlCatDetector.kt`).
- **User Story 3 (Phase 5: `T010`–`T011`, P2)**: Depends on Phase 4 completion.
- **Polish (Phase 6: `T012`–`T013`)**: Depends on Phases 1–5 completion.

### Parallel Opportunities

- **Setup Phase**: `T001` (`gradle/libs.versions.toml` & `app/build.gradle.kts`) and `T002` (downloading `app/src/main/assets/efficientdet_lite2.tflite`) touch independent files and can run in parallel.
- **Foundational Phase**: `T003` (`DetectedCat.kt`) and `T004` (`CatDetector.kt`) touch independent files and can run in parallel.
- **User Story 2**: `T007` (`MlCatDetectorTest.kt`), `T008` (`MlCatDetector.kt`), and `T009` (`CameraFrameAnalyzer.kt`) modify separate files.

---

## Parallel Example: Setup & Foundational Phases

```bash
# Phase 1 parallel execution:
Task T001: "Add com.google.mediapipe:tasks-vision to gradle/libs.versions.toml and app/build.gradle.kts"
Task T002: "Download efficientdet_lite2.tflite into app/src/main/assets/efficientdet_lite2.tflite"

# Phase 2 parallel execution:
Task T003: "Update DetectedCat.MIN_CAT_CONFIDENCE = 0.60f in app/src/main/java/com/example/robotjcontrolerfixedcamera_as/domain/model/DetectedCat.kt"
Task T004: "Extend CatDetector.detectCat with optional argbPixels in app/src/main/java/com/example/robotjcontrolerfixedcamera_as/vision/CatDetector.kt"
```

---

## Implementation Strategy

### MVP First (User Story 1 + User Story 2)

1. Complete Phase 1 (`T001`–`T002`) to add `com.google.mediapipe:tasks-vision` and download `efficientdet_lite2.tflite` into `app/src/main/assets/`.
2. Complete Phase 2 (`T003`–`T004`) to set the `0.60f` confidence threshold and full-color `CatDetector` signature.
3. Complete Phase 3 (`T005`–`T006`) and Phase 4 (`T007`–`T009`) to implement `MediaPipeOnDeviceCatInferenceEngine` with `detectAsync()`, `categoryAllowlist = listOf("cat")`, `scoreThreshold = 0.60f`, and full-color CameraX `YUV_420_888` extraction.
4. Validate with `.\gradlew.bat testDebugUnitTest assembleDebug --no-daemon` (`T010`–`T013`).
