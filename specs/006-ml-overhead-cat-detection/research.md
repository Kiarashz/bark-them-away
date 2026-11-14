# Phase 0 Research: On-Device ML Cat Detection for Overhead Camera

**Feature**: `006-ml-overhead-cat-detection`  
**Date**: 2026-11-14  
**Spec**: [spec.md](spec.md)

## Research Decisions

### 1. On-Device ML Object Detection Engine & Bundled COCO Model
- **Decision**: Use **LiteRT / TensorFlow Lite (`org.tensorflow:tensorflow-lite:2.16.1`)** with a bundled 8-bit quantized **COCO SSD MobileNet V1** object detection model (`app/src/main/assets/ssd_mobilenet_v1.tflite`, `300x300x3` `UINT8` input tensor) wrapped inside a dedicated `MlCatDetector` implementation of `CatDetector` (and updating `OpenCvCatDetector` to delegate or be superseded by `MlCatDetector`).
- **Rationale**:
  - **Root Cause Fix for False Positives**: The existing `OpenCvCatDetector` used `Core.absdiff(blurredMat, meanMat)` with a `45x45` box filter, which is a pure luminance edge/contrast detector with zero semantic understanding—causing cabinet door frames, tile seams, furniture edges, and floor light reflections to trigger false `"CAT"` locks. A COCO-trained SSD MobileNet neural network classifies 80 semantic object categories (`person`, `chair`, `dining table`, `tv`, `cat`, `dog`, etc.) against a background class (`0`), inherently rejecting inanimate cabinet doors, floor seams, and reflections.
  - **Root Cause Fix for False Negatives**: The frontal-face Haar cascade (`haarcascade_frontalcatface_extended.xml`) only detects cats looking straight into the lens, while the heuristic shape filter rejected real cats due to motion blur and fur texture. COCO SSD MobileNet V1 is trained on thousands of real-world cat images across arbitrary postures (overhead, oblique, walking, sitting, curled up, side-profile) without requiring frontal facial features.
  - **Why Raw `tensorflow-lite` `Interpreter` Instead of `tensorflow-lite-task-vision` or ML Kit Base Model**:
    - Google ML Kit's default bundled base Object Detector only classifies 5 coarse categories (`FASHION_GOOD`, `FOOD`, `HOME_GOOD`, `PLACE`, `PLANT`) and does **not** include `"cat"` without attaching a custom COCO `.tflite` model anyway.
    - `org.tensorflow:tensorflow-lite-task-vision` has known native C++ symbol/protobuf conflicts with `org.opencv:opencv:4.10.0` on Android (`libtensorflowlite_task_vision_jni.so` vs `libopencv_java4.so`) and lacks 16 KB page alignment support on newer Android targets (`targetSdk = 37`).
    - Direct `org.tensorflow:tensorflow-lite` (`Interpreter`) has zero native symbol collisions with OpenCV, requires only a single lightweight dependency (~1.5 MB AAR + ~4 MB `.tflite` asset), runs 100% offline, and gives full deterministic control over input tensor population (`300x300x3` `ByteBuffer`) and the 4 standard TFLite SSD output tensors:
      - `outputLocations`: `FloatArray(1 x N x 4)` in normalized `[top, left, bottom, right]` coordinates
      - `outputClasses`: `FloatArray(1 x N)` (`0`-indexed COCO label index, where `15.0f` or `16.0f` 1-indexed maps to `"cat"` in `labelmap.txt`)
      - `outputScores`: `FloatArray(1 x N)` confidence in `[0.0f, 1.0f]`
      - `numDetections`: `FloatArray(1)`
- **Alternatives Considered**:
  - *Keep tuning `OpenCvCatDetector` threshold/circularity/extent parameters*: Rejected because no combination of luminance contrast and contour geometry can distinguish a dark rug/cabinet shadow from a curled-up cat without semantic visual features.
  - *Google ML Kit Default Object Detection API (`com.google.mlkit:object-detection`)*: Rejected unless backed by a custom COCO `.tflite` model (`com.google.mlkit:object-detection-custom`), because the default coarse classifier does not output a `"cat"` label. Using `org.tensorflow:tensorflow-lite` directly with the bundled COCO SSD MobileNet `.tflite` model avoids Google Play Services runtime dependencies and allows direct unit testing.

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
  - Inside the ML detector preprocessing step, bilinearly/area-downscale the upright `width x height` frame to the model's `300 x 300` input resolution and replicate each luminance byte $(Y, Y, Y)$ into the pre-allocated direct `ByteBuffer` (`1 * 300 * 300 * 3 = 270,000` bytes, `ByteOrder.nativeOrder()`).
  - Additionally, support optional UV chrominance planes (`uBytes`, `vBytes` or NV21/YUV420 conversion in `CameraFrameAnalyzer` via an overloaded default method on `CatDetector`) if available, while guaranteeing that grayscale `lumaBytes` alone works seamlessly because COCO SSD MobileNet relies primarily on spatial luminance gradients and fur/body morphology (and grayscale images are valid 3-channel $R=G=B=Y$ RGB inputs in COCO training augmentation).
- **Rationale**:
  - Keeps 100% backward compatibility with `CatDetector` contract and all existing `CameraFrameAnalyzer` / `ControllerViewModel` unit tests.
  - Reusing a single pre-allocated direct `ByteBuffer` (`270 KB`) inside the conflated single-flight cat detector coroutine avoids per-frame heap/Bitmap allocations and satisfies Constitution Principle I.
- **Alternatives Considered**:
  - *Allocating full-resolution `Bitmap` objects on every frame via `BitmapFactory` / `YuvImage`*: Rejected by Constitution Principle I ("without intermediate file I/O or full-frame `Bitmap` allocations").

---

### 3. Semantic Class Filtering, Confidence Thresholding, and Robot Chassis Exclusion
- **Decision**:
  - Bundle `coco_ssd_mobilenet_v1.tflite` (and `coco_labels.txt`) in `app/src/main/assets/` and configure `androidResources { noCompress += "tflite" }` in `app/build.gradle.kts` so `AssetManager.openFd()` can memory-map (`MappedByteBuffer`) the model with zero heap copy.
  - Separate pure post-processing logic (filtering raw model candidate boxes by class label `"cat"`, confidence threshold `>= minConfidence` (`0.45f`), bounding-box clamping `[0..width, 0..height]`, $1.5\times$ marker-span robot chassis exclusion zone overlap `< 15%`, and `maxByOrNull { it.confidence }`) into a hardware-decoupled helper/engine interface so deterministic JVM unit tests can verify all filtering, exclusion, clamping, and multi-cat ranking rules without requiring Android AssetManager or native JNI in unit tests.
- **Rationale**:
  - Satisfies Constitution Principle V ("Core domain logic MUST be decoupled from Android framework and physical hardware dependencies so that mathematical and state invariants are verifiable via automated unit tests prior to field runs").
  - Memory-mapping the `.tflite` file via `FileChannel.MapMode.READ_ONLY` keeps native memory footprint minimal and initializes in `< 30 ms`.
- **Alternatives Considered**:
  - *Hardcoding TFLite JNI calls directly inside non-testable private methods*: Rejected because unit tests on the JVM must be able to test candidate filtering, non-cat class rejection (e.g., `chair`, `dining table`, `person`, `dog`), robot exclusion overlap, and multi-cat confidence ranking deterministically.
