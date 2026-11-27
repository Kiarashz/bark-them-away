# Tasks: Custom Fine-Tuned Overhead Cat Detector

**Input**: Design documents from `/specs/010-yolo-overhead-cat-detector/`
**Prerequisites**: [plan.md](plan.md) (required), [spec.md](spec.md) (required for user stories), [research.md](research.md), [data-model.md](data-model.md), [contracts/yolo-cat-detector-contract.md](contracts/yolo-cat-detector-contract.md), [quickstart.md](quickstart.md)

**Tests**: Explicitly requested in [spec.md](spec.md) (`FR-011`, `FR-012`, `SC-005`) and [constitution.md](../../.specify/memory/constitution.md) (Principle V). Deterministic JVM unit tests and an on-device Android instrumented test are included in their respective user story phases.

**Organization**: Tasks are grouped by user story (`US1`–`US4`) in priority order to enable independent implementation, verification, and incremental delivery.

## Format: `[ID] [P?] [Story] Description`

- **[P]**: Can run in parallel (different files, no dependencies on incomplete tasks in the same phase)
- **[Story]**: Which user story this task belongs to (`[US1]`, `[US2]`, `[US3]`, `[US4]`)
- Exact repository-relative file paths are included in every task description

## Path Conventions

- Single Android `:app` module under `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/`
- JVM unit tests under `app/src/test/java/com/example/robotjcontrolerfixedcamera_as/`
- Android instrumented tests & test-only fixtures under `app/src/androidTest/`
- Build configuration in `gradle/libs.versions.toml` and `app/build.gradle.kts`

---

## Phase 1: Setup (Shared Infrastructure & Dependencies)

**Purpose**: Ensure the bundled custom YOLO11n model asset is configured uncompressed and Google LiteRT (`com.google.ai.edge.litert:litert`) is wired into Gradle before implementing the new inference engine.

- [X] T001 Verify bundled model asset exists at `app/src/main/assets/cat_detector_yolo11n_fp16.tflite` (`5,315,920` bytes / ~5.07 MB) and confirm `androidResources { noCompress += "tflite" }` is preserved in `app/build.gradle.kts`
- [X] T002 Add Google LiteRT dependency (`litert = "1.4.0"`, `litert = { group = "com.google.ai.edge.litert", name = "litert", version.ref = "litert" }`) in `gradle/libs.versions.toml` and add `implementation(libs.litert)` in `app/build.gradle.kts`

---

## Phase 2: Foundational (Blocking Prerequisites)

**Purpose**: Core domain threshold update and pure-Kotlin YOLO tensor codec required by all user stories.

**⚠️ CRITICAL**: Complete Phase 2 before beginning User Story phases.

- [X] T003 Update `DetectedCat.MIN_CAT_CONFIDENCE` from `0.60f` to `0.45f` in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/domain/model/DetectedCat.kt` while preserving existing `frameWidthPx > 0 && frameHeightPx > 0`, `confidence in 0.0f..1.0f`, and clamped `CatBoundingBoxPx` validation invariants
- [X] T004 [P] Implement pure-Kotlin `YoloCatOutputDecoder` (zero `android.*` or `org.tensorflow.*` imports) in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/vision/YoloCatOutputDecoder.kt` with `DEFAULT_NMS_IOU_THRESHOLD = 0.45f`, `MAX_DETECTION_RESULTS = 5`, `PIXEL_COORD_THRESHOLD = 1.5f`, 256-entry `U8_TO_UNIT_FLOAT` LUT (`i / 255.0f`), `normalizeRgbToFloat(...)` validating `modelWidth > 0`, `modelHeight > 0`, `inputWidth == modelWidth`, `inputHeight == modelHeight`, `rgbInputBuffer.capacity() >= expectedBytes`, and `rgbInputBuffer.limit() >= expectedBytes` (`expectedBytes = modelWidth * modelHeight * 3`), channel-first/channel-last resolution (`[5, N]` vs `[N, 5]` including small `N < 5`, returning empty when `max(dim1, dim2) < 5`), `decode(...)` rejecting non-finite values and `score < minConfidence`, auto-normalizing pixel-scaled boxes when `max(max(cx, cy), max(bw, bh)) > 1.5f`, clamping corners to `[0f, 1f]`, discarding degenerate boxes (`right <= left || bottom <= top`), labeling every candidate `MlCatDetector.CAT_CATEGORY_NAME` (`"cat"`), and greedy `applyNms(...)`/`iou(...)` sorted descending by `confidence` and capped at `maxResults = 5`

**Checkpoint**: Foundation ready — `DetectedCat.MIN_CAT_CONFIDENCE == 0.45f` and pure-Kotlin `YoloCatOutputDecoder` are in place.

---

## Phase 3: User Story 1 - Reliable Top-Down Cat Detection with Zero Empty-Room False Alarms (Priority: P1) 🎯 MVP

**Goal**: Replace `MediaPipeOnDeviceCatInferenceEngine` inside `MlCatDetector` with synchronous LiteRT-backed `YoloTfliteCatInferenceEngine` loading `cat_detector_yolo11n_fp16.tflite` at the `0.45f` default confidence threshold (while supporting custom thresholds) so overhead cats are detected reliably with zero empty-room false alarms.

**Independent Test**: Run `MlCatDetectorTest` on the JVM confirming `0.45f` default threshold enforcement, sub-threshold rejection, and custom threshold overrides, and run `YoloCatDetectorInstrumentedTest` on an Android device/emulator loading `cat_detector_yolo11n_fp16.tflite` against overhead positive (cat) and negative (empty room/glare) images asserting detection `>= 0.45f` on positives and `null` on negatives.

### Tests for User Story 1 ⚠️

> **NOTE: Write/update these tests FIRST and confirm expected failure before completing implementation.**

- [X] T005 [P] [US1] Update `MlCatDetectorTest` in `app/src/test/java/com/example/robotjcontrolerfixedcamera_as/vision/MlCatDetectorTest.kt` to assert `DetectedCat.MIN_CAT_CONFIDENCE == 0.45f`, verify non-`"cat"` labels and sub-threshold `"cat"` candidates (`< 0.45f`, e.g. `0.44f`) are rejected, verify overhead `"cat"` candidates at `0.45f`–`0.59f` and `>= 0.60f` are accepted under the default threshold, and add a test confirming custom `minConfidence` (e.g., `0.70f`) rejects `0.62f` and accepts `0.78f`
- [ ] T006 [P] [US1] Add representative overhead positive (cat) and negative (no-cat room) test fixture image(s) under `app/src/androidTest/assets/cat_test_fixtures/positive/` and `app/src/androidTest/assets/cat_test_fixtures/negative/` (test APK only) and create `YoloCatDetectorInstrumentedTest` in `app/src/androidTest/java/com/example/robotjcontrolerfixedcamera_as/vision/YoloCatDetectorInstrumentedTest.kt` loading `cat_detector_yolo11n_fp16.tflite` via `MlCatDetector(appContext = targetContext)` to assert non-null detection (`confidence >= DetectedCat.MIN_CAT_CONFIDENCE`, valid clamped bounding box) on positive cat images, `null` on negative room images and synthetic glare/empty-floor frames, `null` when robot ArUco exclusion overlaps the detected cat, and clean idempotent `close()`

### Implementation for User Story 1

- [X] T007 [US1] Create synchronous LiteRT `YoloTfliteCatInferenceEngine` implementing `CatInferenceEngine` in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/vision/YoloTfliteCatInferenceEngine.kt` with `DEFAULT_YOLO_MODEL_ASSET = "cat_detector_yolo11n_fp16.tflite"`, `DEFAULT_NUM_THREADS = 4`, `minConfidence: Float = DetectedCat.MIN_CAT_CONFIDENCE` (no `0.55f` floor clamp), `nmsIouThreshold: Float = YoloCatOutputDecoder.DEFAULT_NMS_IOU_THRESHOLD`, read-only `AssetFileDescriptor` → `FileChannel.map(READ_ONLY)` model loading, `org.tensorflow.lite.Interpreter` (`setNumThreads(numThreads)`), preallocated reusable `reusableInputBytes`, `reusableInputFloats`, direct native-order `inputFloatBuffer`, and `outputArray`, synchronous `interpreter.run(inputFloatBuffer, outputArray)` delegating preprocessing/decoding to `YoloCatOutputDecoder`, and `AtomicBoolean`-guarded idempotent `close()` calling `interpreter.close()` safely
- [X] T008 [US1] Update `MlCatDetector` in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/vision/MlCatDetector.kt` to replace `MediaPipeOnDeviceCatInferenceEngine` with `YoloTfliteCatInferenceEngine(context = ctx.applicationContext, minConfidence = minConfidence)`, replace `EFFICIENTDET_LITE2_MODEL_ASSET` with `YOLO_CAT_MODEL_ASSET = YoloTfliteCatInferenceEngine.DEFAULT_YOLO_MODEL_ASSET`, remove all `com.google.mediapipe.*`, `Bitmap`, `Color`, `RectF`, `CountDownLatch`, `TimeUnit`, `AtomicLong`, and `AtomicReference` imports and dead code, and update initialization/detection `Log.e` messages while keeping `MODEL_INPUT_WIDTH = 448`, `MODEL_INPUT_HEIGHT = 448`, `CAT_CATEGORY_NAME = "cat"`, `MIN_BOX_DIMENSION_PX = 8.0`, `ROBOT_EXCLUSION_MARGIN_MULTIPLIER = 1.5`, `MIN_EXCLUSION_OVERLAP_RATIO = 0.15`, and `isSemanticCatLabel` unchanged

**Checkpoint**: User Story 1 (MVP) is functional — `MlCatDetector` runs synchronously on LiteRT YOLO11n FP16 at `0.45f` default confidence.

---

## Phase 4: User Story 2 - Fast Synchronous On-Device Detection Preserving Real-Time Robot Safety (Priority: P1)

**Goal**: Verify full YOLO tensor decoding edge cases (`[1, 5, N]`, `[1, N, 5]`, normalized vs. pixel coordinates, greedy NMS at `0.45f` IoU capped at 5 results, malformed/mismatched buffer safety) and guarantee zero-copy direct-buffer synchronous execution with intact `1.5x` robot ArUco chassis exclusion and unblocked 30 FPS ArUco / `< 80 ms` control latency.

**Independent Test**: Run `YoloCatOutputDecoderTest` and `MlCatDetectorTest` on the JVM verifying every tensor layout, NMS overlap boundary, malformed input guard, clamping rule, minimum-size rule, and `1.5x` robot exclusion scenario, and confirm zero `Bitmap` allocations or async callback latches in the cat inference path.

### Tests for User Story 2 ⚠️

- [X] T009 [P] [US2] Create pure-JVM unit test suite `YoloCatOutputDecoderTest` in `app/src/test/java/com/example/robotjcontrolerfixedcamera_as/vision/YoloCatOutputDecoderTest.kt` covering `[1, 5, N]` (small `N = 3` and production `N = 4116`) and `[1, N, 5]` layouts, normalized `[0, 1]` vs. pixel-scaled `[0, 448]` coordinates (`max > 1.5f`), `[0f, 1f]` corner clamping, degenerate (`right <= left || bottom <= top`) and non-finite (`NaN`/`Infinity`) box filtering, threshold filtering (`0.45f` default and custom), greedy NMS (`iou >= 0.45f` suppressed, `iou < 0.45f` kept, highest confidence kept, capped at `MAX_DETECTION_RESULTS = 5`), `normalizeRgbToFloat` LUT values (`0 -> 0f`, `255 -> 1f`, mid-range RGB order) and invalid dimension/capacity/limit guards returning `false`, and malformed short output shapes (`< 5` channels) returning `emptyList()`
- [X] T010 [P] [US2] Expand `MlCatDetectorTest` in `app/src/test/java/com/example/robotjcontrolerfixedcamera_as/vision/MlCatDetectorTest.kt` with decoder-integrated tests combining `YoloCatOutputDecoder.decode(...)` with `MlCatDetector` to verify direct `448x448x3` RGB passthrough, sub-`8.0 px` minimum box rejection, frame-boundary clamping, dense overlapping anchor collapse via NMS, `1.5x` robot ArUco chassis exclusion selecting a valid non-overlapping cat, and post-`close()` `null` safety

### Implementation & Safety Hardening for User Story 2

- [X] T011 [US2] Audit `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/vision/MlCatDetector.kt`, `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/vision/YoloTfliteCatInferenceEngine.kt`, and `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/vision/CameraFrameAnalyzer.kt` to ensure zero intermediate `Bitmap` allocations in cat inference, `try-finally` deterministic `imageProxy.close()`, conflated ~5 Hz `isCatProcessing` isolation off the 30 FPS ArUco path, and safe no-op returns after `close()`

**Checkpoint**: User Stories 1 and 2 pass all deterministic JVM decoding, NMS, and safety-exclusion unit tests.

---

## Phase 5: User Story 3 - Smaller Self-Contained Offline App Package Without Legacy Backends (Priority: P2)

**Goal**: Remove the retired `com.google.mediapipe:tasks-vision` dependency and all unused legacy model, label, and cascade assets so the offline app package ships strictly with the custom 5.07 MB YOLO11n model and LiteRT runtime.

**Independent Test**: Verify `gradle/libs.versions.toml` and `app/build.gradle.kts` contain zero MediaPipe dependencies, inspect `app/src/main/assets/` confirming only `cat_detector_yolo11n_fp16.tflite` (plus `repellent_sounds/`), confirm zero `mediapipe`/`efficientdet` matches in `app/src/`, and run `.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug` cleanly.

- [X] T012 [P] [US3] Remove `mediapipeTasksVision` and `mediapipe-tasks-vision` from `gradle/libs.versions.toml` and remove `implementation(libs.mediapipe.tasks.vision)` from `app/build.gradle.kts`
- [X] T013 [P] [US3] Delete unused legacy detection assets `app/src/main/assets/efficientdet_lite2.tflite`, `app/src/main/assets/coco_labels.txt`, and `app/src/main/assets/haarcascade_frontalcatface_extended.xml` (verified unreferenced across codebase)
- [X] T014 [US3] Verify zero remaining `mediapipe` / `EfficientDet` / `efficientdet` imports or asset references in `app/src/` and run `.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug` confirming `app/build/outputs/apk/debug/app-debug.apk` bundles `assets/cat_detector_yolo11n_fp16.tflite` uncompressed and excludes all deleted legacy assets

**Checkpoint**: Production APK is lean, self-contained, 100% offline, and free of MediaPipe and legacy model assets.

---

## Phase 6: User Story 4 - Aligned Project Documentation & Clear Feature Supersession (Priority: P3)

**Goal**: Update all active project documentation and inline KDocs to reflect the custom YOLO11n FP16 LiteRT cat detector and `0.45f` default threshold, mark `specs/008-mediapipe-efficientdet-cat/` as superseded while preserving its history, and remove temporary integration handoff copies.

**Independent Test**: Audit active docs (`docs/spec.md`, `docs/user-instruction.md`), inline KDocs (`MlCatDetector.kt`, `CameraFrameAnalyzer.kt`, `OpenCvCatDetector.kt`), `specs/008-mediapipe-efficientdet-cat/spec.md`, and `docs/android_integration/` to confirm consistent YOLO11n LiteRT + `0.45` documentation, clear supersession notice on `008`, and absence of redundant handoff copies.

- [X] T015 [P] [US4] Update KDoc comments in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/vision/MlCatDetector.kt`, `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/vision/CameraFrameAnalyzer.kt`, and `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/vision/OpenCvCatDetector.kt` to document the custom YOLO11n FP16 LiteRT cat detector (`cat_detector_yolo11n_fp16.tflite`) and `0.45f` default threshold with no stale MediaPipe/EfficientDet-Lite2/ML Kit/Haar-cascade descriptions as current architecture
- [X] T016 [P] [US4] Update `docs/spec.md` to document the active overhead cat detection pipeline (`cat_detector_yolo11n_fp16.tflite` on synchronous Google LiteRT, `448x448` upright RGB input at ~5 Hz off the ArUco critical path, single-class `"cat"`, `0.45` default confidence threshold, greedy NMS `0.45` IoU / max 5, and `1.5x` robot chassis exclusion)
- [X] T017 [P] [US4] Update `docs/user-instruction.md` to add a concise Overhead Cat Detection section describing the bundled offline custom overhead cat detector, `0.45` default confidence threshold, and Manual vs. Auto Mode response
- [X] T018 [P] [US4] Add a top supersession banner and update the `**Status**` header in `specs/008-mediapipe-efficientdet-cat/spec.md` pointing to `specs/010-yolo-overhead-cat-detector/spec.md` without rewriting its historical user stories, requirements, or success criteria
- [X] T019 [P] [US4] Remove redundant temporary handoff files `docs/android_integration/INTEGRATION.md` and `docs/android_integration/YoloTfliteCatInferenceEngine.kt` (and empty `docs/android_integration/` directory)

**Checkpoint**: All active documentation, inline KDocs, and historical supersession notices are consistent and handoff duplicates are removed.

---

## Phase 7: Polish & Cross-Cutting Concerns

**Purpose**: Final constitution alignment check, repo-wide stale reference audit, and full `quickstart.md` verification pass.

- [X] T020 Audit `.specify/memory/constitution.md` (confirming 0 stale cat-detector references require amendment) and scan `app/src/`, `docs/`, and `gradle/` for any remaining stale references to `mediapipe`, `efficientdet`, `ML Kit`, `coco_labels`, `haarcascade`, or `0.60f` cat detection thresholds
- [ ] T021 Execute end-to-end verification from `specs/010-yolo-overhead-cat-detector/quickstart.md`: run `.\gradlew.bat :app:testDebugUnitTest` and `.\gradlew.bat :app:assembleDebug` (plus `.\gradlew.bat :app:connectedDebugAndroidTest` if an Android device/emulator is connected) and confirm all tests pass cleanly

---

## Dependencies & Execution Order

### Phase Dependencies

- **Phase 1 (Setup)**: No dependencies — start immediately (`T001` → `T002`).
- **Phase 2 (Foundational)**: Depends on Phase 1 (`T003`, `T004` can run in parallel). **BLOCKS** all user stories.
- **Phase 3 (US1 - P1 MVP)**: Depends on Phase 2 (`T005`, `T006` parallel; `T007` → `T008`).
- **Phase 4 (US2 - P1)**: Depends on Phase 2 and `T007`/`T008` for full engine audit (`T009`, `T010` parallel; then `T011`).
- **Phase 5 (US3 - P2)**: Depends on `T008` (MediaPipe imports removed from `MlCatDetector.kt`) before removing `mediapipe-tasks-vision` in `T012` (`T012`, `T013` parallel; then `T014`).
- **Phase 6 (US4 - P3)**: Depends on `T007`/`T008` (so `docs/android_integration/` is safely integrated before `T019` deletes it); `T015`–`T019` can all run in parallel.
- **Phase 7 (Polish)**: Depends on Phases 3–6 (`T020` → `T021`).

### User Story Dependencies

- **US1 (P1)**: Depends on Phase 2 only — delivers the core MVP (synchronous LiteRT YOLO11n FP16 detector at `0.45f`).
- **US2 (P1)**: Independent pure-Kotlin decoder tests (`T009`) can start immediately after Phase 2; integration audit (`T010`–`T011`) completes once `T008` lands.
- **US3 (P2)**: Depends on `T008` removing MediaPipe source imports so `T012` removes the Gradle dependency without breaking compilation.
- **US4 (P3)**: Depends on `T007`/`T008` integrating the reference engine before removing `docs/android_integration/`; independent of US3 asset deletion.

### Parallel Opportunities

- **Phase 2**: `T003` (`DetectedCat.kt`) and `T004` (`YoloCatOutputDecoder.kt`) touch separate files and run in parallel.
- **Phase 3 (US1)**: `T005` (`MlCatDetectorTest.kt`) and `T006` (`YoloCatDetectorInstrumentedTest.kt` + test fixtures) run in parallel.
- **Phase 4 (US2)**: `T009` (`YoloCatOutputDecoderTest.kt`) and `T010` (`MlCatDetectorTest.kt`) run in parallel.
- **Phase 5 (US3)**: `T012` (Gradle files) and `T013` (delete 3 legacy assets) run in parallel.
- **Phase 6 (US4)**: All 5 tasks (`T015`, `T016`, `T017`, `T018`, `T019`) touch disjoint files and run in parallel.

---

## Parallel Example: User Story 4

```text
# Execute all US4 documentation & cleanup updates in parallel:
T015: Update KDocs in vision/MlCatDetector.kt, CameraFrameAnalyzer.kt, OpenCvCatDetector.kt
T016: Update docs/spec.md with active YOLO11n FP16 LiteRT cat detection architecture
T017: Update docs/user-instruction.md with offline overhead cat detection usage
T018: Mark specs/008-mediapipe-efficientdet-cat/spec.md as superseded
T019: Delete temporary handoff folder docs/android_integration/
```

---

## Implementation Strategy

### MVP First (User Story 1)

1. Complete **Phase 1 (Setup)** (`T001`–`T002`) — wire Google LiteRT dependency and confirm uncompressed asset.
2. Complete **Phase 2 (Foundational)** (`T003`–`T004`) — lower default threshold to `0.45f` and implement pure-Kotlin `YoloCatOutputDecoder`.
3. Complete **Phase 3 (US1)** (`T005`–`T008`) — implement `YoloTfliteCatInferenceEngine`, swap `MlCatDetector`, and verify with JVM & instrumented tests.
4. **STOP and VALIDATE**: Run `.\gradlew.bat :app:testDebugUnitTest` to confirm US1 passes independently.

### Incremental Delivery

1. **Setup + Foundational** (`T001`–`T004`) → Pure-Kotlin decoder & `0.45f` threshold ready.
2. **US1 (P1 MVP)** (`T005`–`T008`) → Custom YOLO11n FP16 LiteRT detector active on-device.
3. **US2 (P1 Safety & Decoding)** (`T009`–`T011`) → Full `[1,5,N]`/`[1,N,5]`, NMS, buffer-guard, and robot-exclusion test coverage verified.
4. **US3 (P2 Package Cleanup)** (`T012`–`T014`) → MediaPipe dependency and 3 legacy assets removed; debug APK verified lean and offline.
5. **US4 (P3 Docs & Supersession)** (`T015`–`T019`) → Active docs/KDocs aligned, `008` marked superseded, `docs/android_integration/` removed.
6. **Polish** (`T020`–`T021`) → Final audit and full `quickstart.md` test/build pass.
