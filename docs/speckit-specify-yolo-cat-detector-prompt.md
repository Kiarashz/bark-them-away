# `speckit-specify` Prompt: Migrate Cat Detection to Fine-Tuned YOLO11n LiteRT Model

Copy and paste the prompt below into `speckit-specify`:

```text
Replace the on-device MediaPipe Tasks Vision + COCO pretrained EfficientDet-Lite2 cat detection backend (introduced in feature 008) with our custom overhead-fine-tuned YOLO11n FP16 TFLite model running synchronously on Google LiteRT (`com.google.ai.edge.litert:litert`).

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
- Verify `./gradlew testDebugUnitTest assembleDebug` succeeds cleanly with zero MediaPipe imports remaining in `app/src/`.
```
