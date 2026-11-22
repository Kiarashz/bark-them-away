# Integrating the Fine-Tuned Model into `bark-them-away`

Once `src/evaluate_model.py` confirms that `models/cat_detector_yolo11n_fp16.tflite` beats the baseline `efficientdet_lite2.tflite` on your held-out test set, integrate it into `~/AndroidStudioProjects/bark-them-away/` in 4 small steps:

1. **Copy the TFLite model asset**:
   ```bash
   cp models/cat_detector_yolo11n_fp16.tflite \
     ~/AndroidStudioProjects/bark-them-away/app/src/main/assets/cat_detector_yolo11n_fp16.tflite
   ```
   *(Your `app/build.gradle.kts` already has `androidResources { noCompress += "tflite" }`.)*

2. **Add Google LiteRT (TFLite) to `gradle/libs.versions.toml` and `app/build.gradle.kts`**:
   ```toml
   # gradle/libs.versions.toml
   [versions]
   litert = "1.1.2"

   [libraries]
   litert = { group = "com.google.ai.edge.litert", name = "litert", version.ref = "litert" }
   ```
   ```kotlin
   // app/build.gradle.kts
   implementation(libs.litert)
   ```
   *(Once verified on device, you can optionally remove `mediapipe-tasks-vision` and `efficientdet_lite2.tflite` to shrink APK size by ~25 MB.)*

3. **Copy `YoloTfliteCatInferenceEngine.kt`** into `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/vision/` and swap the single factory call inside `MlCatDetector.getOrCreateEngine()`:
   ```kotlin
   val created = YoloTfliteCatInferenceEngine(
       context = ctx.applicationContext,
       minConfidence = minConfidence
   )
   ```
   `CameraFrameAnalyzer`, `MlCatDetector.MODEL_INPUT_WIDTH/HEIGHT (448)`, coordinate clamping, ArUco robot chassis exclusion, and existing JVM unit tests all remain untouched.

4. **Update confidence threshold (recommended based on held-out test sweep)**:
   On the 35-image independent-burst held-out test set, `cat_detector_yolo11n_fp16.tflite` achieved **96.2% image recall (25/26), 100% precision, and 0.0% false positive rate** at `score_threshold = 0.45f` (vs. 61.5% recall at `0.60f`). Consider updating `DetectedCat.MIN_CAT_CONFIDENCE` to `0.45f` (or `0.50f` for extra margin: 88.5% recall, 0.0% FPR) and verifying with an instrumented test on positive + negative room images.
