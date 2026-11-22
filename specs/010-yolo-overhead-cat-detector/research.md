# Phase 0 Research: Custom Fine-Tuned Overhead Cat Detector

**Feature**: `010-yolo-overhead-cat-detector` (`feature/switch-tflite-model`)  
**Date**: 2026-11-22  
**Spec**: [spec.md](spec.md)

## Research Tasks & Findings

### 1. Google LiteRT (`com.google.ai.edge.litert:litert`) Dependency & Interpreter API

- **Decision**: Add `com.google.ai.edge.litert:litert:1.4.0` in `gradle/libs.versions.toml` and `app/build.gradle.kts`, remove `com.google.mediapipe:tasks-vision`, keep `androidResources { noCompress += "tflite" }`, and run synchronous 4-thread CPU inference via `org.tensorflow.lite.Interpreter` loaded from a memory-mapped asset (`AssetFileDescriptor` → `FileChannel.map(READ_ONLY)`).
- **Rationale**:
  - Google LiteRT (`com.google.ai.edge.litert:litert`) is the official drop-in successor to TensorFlow Lite and preserves the `org.tensorflow.lite.Interpreter` API used by the verified reference implementation (`docs/android_integration/YoloTfliteCatInferenceEngine.kt`).
  - Version `1.4.0` satisfies Android 15+/16 KB native page-size alignment requirements while remaining compatible with the app's `minSdk = 24` and `targetSdk = 37` (the reference `INTEGRATION.md` validated `1.1.2`; `1.4.0` is source- and binary-compatible for `org.tensorflow.lite.Interpreter` and future-proofs modern Android devices).
  - Keeping `noCompress += "tflite"` allows zero-copy memory mapping via `context.assets.openFd("cat_detector_yolo11n_fp16.tflite")` without extracting the 5.07 MB model to temporary disk storage.
  - Removing `com.google.mediapipe:tasks-vision` and `efficientdet_lite2.tflite` (11.58 MB) eliminates both the heavy MediaPipe native `.so` bundle and the retired model asset, shrinking APK size by ~25 MB and reducing the bundled model footprint by 56.2% (from 12,138,859 bytes down to 5,315,920 bytes, exceeding SC-004).
- **Alternatives considered**:
  - *Keeping MediaPipe Tasks Vision with a custom TFLite model*: Rejected — MediaPipe's `ObjectDetector` requires TFLite Task Metadata + SSD-style anchor post-processing tensors, whereas YOLO11n exports a raw `[1, 5, 4116]` detection head without MediaPipe metadata, and MediaPipe's `LIVE_STREAM` mode forced unnecessary `Bitmap` copies and `CountDownLatch` blocking.
  - *LiteRT GPU delegate (`litert-gpu`)*: Rejected for this feature — CPU 4-thread inference already runs in ~59 ms (~2.8x faster than EfficientDet-Lite2's ~164 ms) at a ~5 Hz (200 ms) cat detection cadence, avoids GPU delegate initialization/compat quirks across Android GPUs, and keeps APK size minimal. Can be added later if needed.
  - *Legacy `org.tensorflow:tensorflow-lite`*: Rejected — deprecated in favor of Google LiteRT (`com.google.ai.edge.litert:litert`).

---

### 2. Synchronous Direct-Buffer Inference & Pure-Kotlin Tensor Codec Design

- **Decision**: Decompose inference into two focused classes under `vision/`:
  1. `YoloCatOutputDecoder` (pure Kotlin, zero `android.*` or `org.tensorflow.*` imports): handles `RGB uint8 ByteBuffer → float32 [0.0, 1.0]` normalization via a precomputed 256-entry lookup table (`U8_TO_UNIT_FLOAT`), output layout detection (`[1, 5, N]` vs `[1, N, 5]`), normalized vs. pixel-scaled `[cx, cy, w, h]` auto-normalization, `[0f, 1f]` clamping, degenerate box filtering, confidence thresholding, and greedy NMS (`iouThreshold = 0.45f`, `maxResults = 5`).
  2. `YoloTfliteCatInferenceEngine` (`internal class` implementing `CatInferenceEngine`): loads `cat_detector_yolo11n_fp16.tflite` into a `MappedByteBuffer`, owns the LiteRT `Interpreter` (4 threads) and preallocated reusable I/O buffers (`inputFloatBuffer`, `reusableInputBytes`, `reusableInputFloats`, `outputArray`), runs `interpreter.run(inputFloatBuffer, outputArray)` synchronously, delegates decoding to `YoloCatOutputDecoder`, and deterministically closes `interpreter` in `close()`.
- **Rationale**:
  - **Constitution Principle V (Hardware-Decoupled Testability)**: Putting decoding/NMS/normalization in pure-Kotlin `YoloCatOutputDecoder` enables fast, deterministic JVM unit tests covering every edge case (`[1, 5, N]`, `[1, N, 5]`, small synthetic anchor counts like `N = 3`, pixel-scaled coordinates, NMS overlap boundaries, `maxResults = 5` cap, degenerate boxes, undersized/mismatched buffers) without Robolectric or native LiteRT `.so` libraries on Windows/Linux CI hosts.
  - **Fixing subtle edge cases from the reference sketch**:
    - *Layout detection for small `N`*: The reference sketch used `dim1 < dim2 && dim1 >= 5`, which misclassifies a small unit-test `[1, 5, 3]` tensor as channel-last. Using explicit 5-channel matching (`dim1 == 5 && dim2 != 5` → channel-first; `dim2 == 5 && dim1 != 5` → channel-last; `dim1 == 5 && dim2 == 5` → channel-first; otherwise `dim1 < dim2 && dim1 >= 5` with guard `max(dim1, dim2) >= 5`) works identically on production `[1, 5, 4116]` AND any synthetic test tensor `[1, 5, N]` or `[1, N, 5]`.
    - *Buffer length check*: Checking both `rgbInputBuffer.capacity() < expectedBytes` and `rgbInputBuffer.limit() < expectedBytes` (after `rewind()`, `remaining() < expectedBytes`) prevents `BufferUnderflowException` on sliced or short-limited buffers.
    - *Default confidence*: The reference sketch defaulted `minConfidence = 0.60f`; production `YoloTfliteCatInferenceEngine` MUST default to `DetectedCat.MIN_CAT_CONFIDENCE` (`0.45f`) and MUST NOT apply the old MediaPipe `coerceIn(0.55f, 0.90f)` clamp.
  - **Constitution Principle I (Latency & Zero Churn)**: Bulk `rgbInputBuffer.get(reusableInputBytes, 0, expectedBytes)` + LUT lookup into `reusableInputFloats` + bulk `inputFloatBufferView.put(reusableInputFloats)` eliminates 602,112 single-byte `ByteBuffer` JNI/bounds calls and divisions per frame with zero per-frame allocations.
- **Alternatives considered**:
  - *Keeping all decoding private inside `YoloTfliteCatInferenceEngine`*: Rejected — forces Robolectric or instrumented-only testing for tensor decoding math, violating Constitution Principle V and FR-011.
  - *Changing `CameraFrameAnalyzer` to output float32 directly*: Rejected — `MlCatDetector` already owns the reusable `448x448x3` RGB `ByteBuffer` and `CatInferenceEngine` contract; keeping `CameraFrameAnalyzer` and `CatDetector` signatures untouched satisfies FR-006 with zero churn outside the vision ML engine.

---

### 3. Default Confidence Threshold Update (`0.60f` → `0.45f`)

- **Decision**: Update `DetectedCat.MIN_CAT_CONFIDENCE` from `0.60f` to `0.45f` and keep `minConfidence: Float = DetectedCat.MIN_CAT_CONFIDENCE` configurable on `MlCatDetector`, `OpenCvCatDetector`, and `YoloTfliteCatInferenceEngine` (validating `minConfidence in 0.0f..1.0f` or clamping softly to `0.0f..1.0f`, never raising the floor to `0.55f`).
- **Rationale**:
  - Held-out evaluation on 35 independent-burst overhead room images established `0.45f` as the optimal operating point: **96.2% image recall (25/26)**, **100% precision**, and **0.0% false positive rate** on empty-room/glare/human frames (compared to 61.5% recall at `0.60f` for YOLO11n and 7.7% recall for EfficientDet-Lite2).
  - Existing downstream tests (`ControllerViewModelCatAutoTargetTest`, `ControllerViewModelRepellentSoundTest`) construct synthetic `DetectedCat` objects with confidence `0.82f..0.90f` and remain 100% unaffected. Only `MlCatDetectorTest` asserts `DetectedCat.MIN_CAT_CONFIDENCE == 0.60f` and tests a `0.54f` sub-threshold candidate — both will be updated to `0.45f` (with sub-threshold candidate e.g. `0.44f` rejected and `0.45f`/`0.54f` accepted, plus an explicit custom-threshold test verifying e.g. `minConfidence = 0.70f` per US1 Scenario 3 / FR-005).
- **Alternatives considered**:
  - *Keeping `0.60f` or choosing `0.50f`*: Rejected — spec FR-005 and SC-001 explicitly mandate lowering the default from `0.60` to `0.45` to capture the validated 96.2% recall while preserving 0.0% FPR.

---

### 4. Legacy Asset, Source, and Documentation Audit

- **Decision**:
  - **Delete legacy assets** (all audited with 0 runtime references in the codebase):
    - `app/src/main/assets/efficientdet_lite2.tflite` (12,138,859 bytes)
    - `app/src/main/assets/coco_labels.txt` (756 bytes)
    - `app/src/main/assets/haarcascade_frontalcatface_extended.xml` (946 bytes — only referenced in a KDoc comment in `OpenCvCatDetector.kt`)
  - **Delete redundant temporary handoff folder**:
    - `docs/android_integration/INTEGRATION.md`
    - `docs/android_integration/YoloTfliteCatInferenceEngine.kt`
  - **Update active documentation & code KDocs**:
    - `docs/spec.md`: Add/align overhead cat detection architecture section documenting `cat_detector_yolo11n_fp16.tflite` (LiteRT synchronous `448x448` RGB, single-class `"cat"`, `0.45` default confidence threshold, greedy NMS `0.45` IoU / max 5, ~5 Hz off-critical-path execution, `1.5x` robot chassis exclusion).
    - `docs/user-instruction.md`: Add concise Overhead Cat Detection & Manual/Auto Mode section documenting the offline custom overhead cat detector and `0.45` threshold.
    - `.specify/memory/constitution.md`: Audited in full (lines 1–71) — contains zero references to ML Kit, MediaPipe, EfficientDet-Lite2, or `0.60f`; per `spec.md` Assumptions, leave unmodified (no spurious amendment).
    - `MlCatDetector.kt`, `CameraFrameAnalyzer.kt`, `OpenCvCatDetector.kt`: Remove all MediaPipe / EfficientDet-Lite2 / `0.60f` / Haar-cascade KDocs, log strings, and `EFFICIENTDET_LITE2_MODEL_ASSET` constant.
  - **Mark historical spec `008` as superseded**:
    - Update `specs/008-mediapipe-efficientdet-cat/spec.md` header (`**Status**: Superseded by [010-yolo-overhead-cat-detector](../010-yolo-overhead-cat-detector/spec.md)`) and add a top GitHub `[!NOTE]` supersession banner without rewriting its historical user stories or requirements (FR-010).
- **Alternatives considered**:
  - *Deleting `OpenCvCatDetector.kt`*: Rejected for now — `CameraFrameAnalyzer`'s default parameter references `OpenCvCatDetector()`, and `OpenCvCatDetector` is already a thin delegating wrapper around `MlCatDetector` with zero legacy OpenCV/Haar code; cleaning its KDoc preserves backward compatibility while eliminating stale references.

---

### 5. Android Instrumented Test Fixture Strategy (`FR-012` / `SC-005`)

- **Decision**: Add `app/src/androidTest/java/com/example/robotjcontrolerfixedcamera_as/vision/YoloCatDetectorInstrumentedTest.kt` that instantiates real `MlCatDetector(appContext = targetContext)` backed by bundled `cat_detector_yolo11n_fp16.tflite` and verifies:
  1. **Model asset loading & lifecycle**: Confirms `cat_detector_yolo11n_fp16.tflite` opens cleanly from app assets, executes synchronous inference without exception, and releases resources idempotently on `close()`.
  2. **Negative (no-cat) overhead room verification**: Evaluates synthetic negative room patterns (empty matte floor, bright cabinet-glare gradient, tiled floor checkerboard) AND every image under `app/src/androidTest/assets/cat_test_fixtures/negative/`, asserting `detectCat(...) == null` at default `0.45f` confidence.
  3. **Positive (overhead cat) verification**: Loads overhead cat image(s) from `app/src/androidTest/assets/cat_test_fixtures/positive/` (decoded via Android `BitmapFactory` into upright `argbPixels` matching `CameraFrameAnalyzer`'s production input path), asserts `result != null`, `result.confidence >= DetectedCat.MIN_CAT_CONFIDENCE`, and valid clamped pixel bounding box.
  4. **Robot chassis exclusion on real inference**: Re-runs a positive overhead cat image with `excludedMarkerCornersPx` placed over the detected cat's box and asserts `detectCat(...) == null`.
- **Rationale**:
  - Storing test images in `app/src/androidTest/assets/` guarantees they are bundled ONLY inside the `androidTest` APK and NEVER inflate the production app APK (protecting US3 / SC-004).
  - Running `BitmapFactory` → `IntArray` (`argbPixels`) → `MlCatDetector.detectCat(...)` exercises the exact production preprocessing (`populateResampledRgbBufferFromArgb` → `YoloTfliteCatInferenceEngine` → `YoloCatOutputDecoder` → clamping & exclusion) end-to-end on real Android LiteRT native libraries.
  - Note: Repository currently has no overhead cat photos committed under `app/src/androidTest/assets/`; during implementation, representative held-out positive (overhead cat) and negative (empty room) JPEG/PNG fixture(s) must be placed in `app/src/androidTest/assets/cat_test_fixtures/{positive,negative}/` so the positive assertion executes cleanly on a connected Android device/emulator.
- **Alternatives considered**:
  - *Bundling test images in `app/src/main/assets/`*: Rejected — bloats production APK and violates US3 ("no unused assets").
  - *Synthetic drawn cat shapes for positive test*: Rejected — YOLO11n FP16 is fine-tuned on photographic overhead cat appearances; synthetic cartoons would produce brittle false negatives rather than testing real model accuracy.
