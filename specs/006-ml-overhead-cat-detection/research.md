# Phase 0 Research: On-Device ML Cat Detection for Overhead Camera

**Feature**: `006-ml-overhead-cat-detection`  
**Date**: 2026-11-14  
**Spec**: [spec.md](spec.md)

## Research Decisions

### 1. On-Device ML Object Detection Engine & Bundled Models
- **Decision**: Use **Google ML Kit Bundled On-Device Object Detection (`com.google.mlkit:object-detection:17.0.2`)** combined with **Bundled On-Device Image Labeling (`com.google.mlkit:image-labeling:17.0.9`)** inside a dedicated `MlCatDetector` implementation of `CatDetector` (and updating `OpenCvCatDetector` to delegate to `MlCatDetector`).
- **Rationale**:
  - **Root Cause Fix for False Positives**: The existing `OpenCvCatDetector` used `Core.absdiff(blurredMat, meanMat)` with a `45x45` box filter, which is a pure luminance edge/contrast detector with zero semantic understanding—causing cabinet door frames, tile seams, furniture edges, and floor light reflections to trigger false `"CAT"` locks. By pairing ML Kit's bundled TFLite object localizer (`localizer_with_validation.tflite`) with the bundled 400+ class Mobile ICA semantic classifier (`mobile_ica_8bit_with_metadata_tflite`), every localized candidate bounding box is verified for semantic cat identity (`"cat"`, `"cats"`, `"kitten"`, `"felidae"`, `"small to medium-sized cats"`), inherently rejecting inanimate cabinet doors, floor seams, furniture edges, and light reflections.
  - **Root Cause Fix for False Negatives**: The frontal-face Haar cascade (`haarcascade_frontalcatface_extended.xml`) only detects cats looking straight into the lens, while the heuristic shape filter rejected real cats due to motion blur and fur texture. The bundled ML Kit object localizer + Mobile ICA classifier is trained on real-world objects and animals across arbitrary postures (overhead, oblique, walking, sitting, curled up, side-profile) without requiring frontal facial features.
  - **100% Offline & Bundled Inside APK**: Both `object-detection:17.0.2` (`assets/mlkit_odt_localizer/localizer_with_validation.tflite`) and `image-labeling:17.0.9` (`assets/mlkit_label_default_model/mobile_ica_8bit_with_metadata_tflite`) package their quantized `.tflite` models and native `libmlkitcommonpipeline.so` directly inside the APK with zero Play Services download or internet dependency, and coexist cleanly alongside `libopencv_java4.so`.
- **Alternatives Considered**:
  - *Keep tuning `OpenCvCatDetector` threshold/circularity/extent parameters*: Rejected because no combination of luminance contrast and contour geometry can distinguish a dark rug/cabinet shadow from a curled-up cat without semantic visual features.
  - *ML Kit Object Detection Base Classifier alone without semantic `image-labeling`*: Rejected because ML Kit's default 5-category coarse classifier only outputs `FASHION_GOOD`, `FOOD`, `HOME_GOOD`, `PLACE`, `PLANT` and does not distinguish `"cat"` from household objects on its own; running the bundled 400+ class `image-labeling` model on localized object crops provides exact `"Cat"` / `"Felidae"` semantic verification.

---

### 2. Preserving `CatDetector` Contract While Supporting `300x300x3` RGB Input
- **Decision**:
  - Preserve the exact `CatDetector` functional interface signature required by the ticket and existing tests:
    ```kotlin
    fun interface CatDetector {
        fun detectCat(
            lumaBytes: ByteArray,
            width: Int,
            height: Int,
            timestampMs: Long,
            excludedMarkerCornersPx: List<Point2D>?
        ): DetectedCat?
    }
    ```
  - Inside `MlCatDetector`, resample the upright `width x height` frame to the detector's `300 x 300` input resolution into a pre-allocated direct `ByteBuffer` (`1 * 300 * 300 * 3 = 270,000` bytes, `ByteOrder.nativeOrder()`) and reuse a single `300x300` `Bitmap` buffer inside the inference engine so no full-frame `Bitmap` allocations occur on the camera/vision path.
- **Rationale**:
  - Keeps 100% backward compatibility with `CatDetector` contract and all existing `CameraFrameAnalyzer` / `ControllerViewModel` unit tests.
  - Reusing a single pre-allocated direct `ByteBuffer` (`270 KB`) inside the conflated single-flight cat detector coroutine avoids per-frame heap/Bitmap allocations and satisfies Constitution Principle I.

---

### 3. Hardware-Decoupled `CatInferenceEngine` for Deterministic JVM Unit Testing
- **Decision**:
  - Separate pure post-processing logic (filtering raw model candidate boxes by semantic `"cat"` label, confidence threshold `>= minConfidence` (`0.45f`), bounding-box clamping `[0..width, 0..height]`, $1.5\times$ marker-span robot chassis exclusion zone overlap `< 15%`, and `maxByOrNull { it.confidence }`) from the underlying neural network runtime via `CatInferenceEngine`.
- **Rationale**:
  - Satisfies Constitution Principle V ("Core domain logic MUST be decoupled from Android framework and physical hardware dependencies so that mathematical and state invariants are verifiable via automated unit tests prior to field runs").
