package com.example.robotjcontrolerfixedcamera_as.vision

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.os.SystemClock
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.robotjcontrolerfixedcamera_as.domain.model.DetectedCat
import com.example.robotjcontrolerfixedcamera_as.domain.model.Point2D
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * On-device instrumented tests verifying the bundled custom overhead-fine-tuned YOLO11n FP16
 * TFLite model (`cat_detector_yolo11n_fp16.tflite`) running synchronously on Google LiteRT
 * through [MlCatDetector] (`010 FR-012`, `SC-005`).
 */
@RunWith(AndroidJUnit4::class)
class YoloCatDetectorInstrumentedTest {

    @Test
    fun loadsBundledYoloModelAndRejectsNegativeOverheadScenesAndClosesCleanly() {
        val targetContext = InstrumentationRegistry.getInstrumentation().targetContext
        val testAssets = InstrumentationRegistry.getInstrumentation().context.assets

        val detector = MlCatDetector(
            appContext = targetContext,
            minConfidence = DetectedCat.MIN_CAT_CONFIDENCE
        )

        try {
            // 1. Negative overhead room fixture(s) from androidTest assets -> must return null
            val negativeFiles = testAssets.list(NEGATIVE_FIXTURE_DIR)?.sorted().orEmpty()
            assertTrue(
                "Expected at least one negative room image in androidTest/assets/$NEGATIVE_FIXTURE_DIR",
                negativeFiles.isNotEmpty()
            )
            for (fileName in negativeFiles) {
                val bitmap = testAssets.open("$NEGATIVE_FIXTURE_DIR/$fileName").use { stream ->
                    BitmapFactory.decodeStream(stream)
                }
                assertNotNull("Failed to decode negative fixture $fileName", bitmap)
                val decoded = bitmap!!
                try {
                    val argb = IntArray(decoded.width * decoded.height)
                    decoded.getPixels(argb, 0, decoded.width, 0, 0, decoded.width, decoded.height)
                    val startMs = SystemClock.elapsedRealtime()
                    val negResult = detector.detectCat(
                        lumaBytes = ByteArray(decoded.width * decoded.height),
                        width = decoded.width,
                        height = decoded.height,
                        timestampMs = 2_000L,
                        excludedMarkerCornersPx = null,
                        argbPixels = argb
                    )
                    val elapsedMs = SystemClock.elapsedRealtime() - startMs
                    Log.i(TAG, "Negative fixture $fileName inference took ${elapsedMs}ms -> $negResult")
                    assertNull(
                        "Expected null (no false positive) on negative fixture $fileName, got $negResult",
                        negResult
                    )
                } finally {
                    decoded.recycle()
                }
            }

            // 2. Synthetic negative scenes (matte floor, specular cabinet glare gradient, tiled floor) -> null
            val synthW = 448
            val synthH = 448
            val synthLuma = ByteArray(synthW * synthH)

            val matteFloor = IntArray(synthW * synthH) { Color.rgb(165, 132, 96) }
            assertNull(
                "Expected null on synthetic matte wood floor",
                detector.detectCat(synthLuma, synthW, synthH, 3_000L, null, matteFloor)
            )

            val glareGradient = IntArray(synthW * synthH) { idx ->
                val x = idx % synthW
                val v = (x * 255) / synthW
                Color.rgb(v, v, v)
            }
            assertNull(
                "Expected null on synthetic cabinet glare gradient",
                detector.detectCat(synthLuma, synthW, synthH, 3_200L, null, glareGradient)
            )

            val checkerTiles = IntArray(synthW * synthH) { idx ->
                val x = (idx % synthW) / 32
                val y = (idx / synthW) / 32
                if ((x + y) % 2 == 0) Color.rgb(220, 215, 205) else Color.rgb(120, 115, 110)
            }
            assertNull(
                "Expected null on synthetic tiled floor pattern",
                detector.detectCat(synthLuma, synthW, synthH, 3_400L, null, checkerTiles)
            )
        } finally {
            // 3. Deterministic, idempotent native interpreter teardown
            detector.close()
            detector.close()
        }

        // 4. Post-close call must safely return null
        val afterClose = detector.detectCat(
            lumaBytes = ByteArray(448 * 448),
            width = 448,
            height = 448,
            timestampMs = 4_000L,
            excludedMarkerCornersPx = null,
            argbPixels = IntArray(448 * 448)
        )
        assertNull("Expected null after detector.close()", afterClose)
    }

    @Test
    fun detectsPositiveOverheadCatFixturesAndEnforcesRobotChassisExclusion() {
        val targetContext = InstrumentationRegistry.getInstrumentation().targetContext
        val testAssets = InstrumentationRegistry.getInstrumentation().context.assets

        val detector = MlCatDetector(
            appContext = targetContext,
            minConfidence = DetectedCat.MIN_CAT_CONFIDENCE
        )

        try {
            val positiveFiles = testAssets.list(POSITIVE_FIXTURE_DIR)?.sorted().orEmpty()
            assertTrue(
                "Expected at least one positive overhead cat image in androidTest/assets/$POSITIVE_FIXTURE_DIR",
                positiveFiles.isNotEmpty()
            )

            for (fileName in positiveFiles) {
                val bitmap = testAssets.open("$POSITIVE_FIXTURE_DIR/$fileName").use { stream ->
                    BitmapFactory.decodeStream(stream)
                }
                assertNotNull("Failed to decode positive fixture $fileName", bitmap)
                val decoded = bitmap!!
                try {
                    val argb = IntArray(decoded.width * decoded.height)
                    decoded.getPixels(argb, 0, decoded.width, 0, 0, decoded.width, decoded.height)
                    val dummyLuma = ByteArray(decoded.width * decoded.height)

                    val startMs = SystemClock.elapsedRealtime()
                    val result = detector.detectCat(
                        lumaBytes = dummyLuma,
                        width = decoded.width,
                        height = decoded.height,
                        timestampMs = 1_000L,
                        excludedMarkerCornersPx = null,
                        argbPixels = argb
                    )
                    val elapsedMs = SystemClock.elapsedRealtime() - startMs
                    Log.i(TAG, "Positive fixture $fileName inference took ${elapsedMs}ms -> $result")

                    if (result == null) {
                        val diagDetector = MlCatDetector(appContext = targetContext, minConfidence = 0.01f)
                        val bestAny = try {
                            diagDetector.detectCat(
                                lumaBytes = dummyLuma,
                                width = decoded.width,
                                height = decoded.height,
                                timestampMs = 1_001L,
                                excludedMarkerCornersPx = null,
                                argbPixels = argb
                            )
                        } finally {
                            diagDetector.close()
                        }
                        assertNotNull(
                            "Expected cat detection (>= ${DetectedCat.MIN_CAT_CONFIDENCE}) on positive fixture $fileName; best score >= 0.01 was: $bestAny",
                            result
                        )
                    }
                    val cat = result!!
                    assertTrue(
                        "Expected confidence >= ${DetectedCat.MIN_CAT_CONFIDENCE}, got ${cat.confidence} on $fileName",
                        cat.confidence >= DetectedCat.MIN_CAT_CONFIDENCE
                    )
                    assertTrue("Expected positive box width on $fileName", cat.boundingBoxPx.widthPx >= 8.0)
                    assertTrue("Expected positive box height on $fileName", cat.boundingBoxPx.heightPx >= 8.0)
                } finally {
                    decoded.recycle()
                }
            }

            // Robot ArUco 1.5x chassis exclusion verification:
            // - For every positive fixture, placing the robot marker over the detected cat must
            //   suppress that candidate (returning either null for single-cat frames, or a
            //   distinct non-overlapping second cat for multi-cat frames per US2 Scenario 3).
            // - At least one single-cat fixture must return null once its cat is masked.
            var verifiedSingleCatSuppressionToNull = false
            for (fileName in positiveFiles) {
                val bitmap = testAssets.open("$POSITIVE_FIXTURE_DIR/$fileName").use { stream ->
                    BitmapFactory.decodeStream(stream)
                }!!
                try {
                    val argb = IntArray(bitmap.width * bitmap.height)
                    bitmap.getPixels(argb, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
                    val dummyLuma = ByteArray(bitmap.width * bitmap.height)

                    val baseline = detector.detectCat(
                        lumaBytes = dummyLuma,
                        width = bitmap.width,
                        height = bitmap.height,
                        timestampMs = 1_400L,
                        excludedMarkerCornersPx = null,
                        argbPixels = argb
                    )!!

                    val cx = (baseline.boundingBoxPx.left + baseline.boundingBoxPx.right) / 2.0
                    val cy = (baseline.boundingBoxPx.top + baseline.boundingBoxPx.bottom) / 2.0
                    val halfSpan = maxOf(baseline.boundingBoxPx.widthPx, baseline.boundingBoxPx.heightPx) / 2.0
                    val overlappingRobotMarker = listOf(
                        Point2D(cx - halfSpan, cy - halfSpan),
                        Point2D(cx + halfSpan, cy - halfSpan),
                        Point2D(cx + halfSpan, cy + halfSpan),
                        Point2D(cx - halfSpan, cy + halfSpan)
                    )

                    val excludedResult = detector.detectCat(
                        lumaBytes = dummyLuma,
                        width = bitmap.width,
                        height = bitmap.height,
                        timestampMs = 1_500L,
                        excludedMarkerCornersPx = overlappingRobotMarker,
                        argbPixels = argb
                    )
                    if (excludedResult == null) {
                        verifiedSingleCatSuppressionToNull = true
                    } else {
                        val excludedBox = detector.computeExcludedRobotChassisBox(
                            markerCornersPx = overlappingRobotMarker,
                            frameWidthPx = bitmap.width,
                            frameHeightPx = bitmap.height
                        )!!
                        assertTrue(
                            "Expected remaining detection on multi-cat fixture $fileName to not overlap excluded robot box",
                            !detector.overlaps(excludedResult.boundingBoxPx, excludedBox)
                        )
                    }
                } finally {
                    bitmap.recycle()
                }
            }
            assertTrue(
                "Expected at least one single-cat positive fixture to return null when masked by robot exclusion box",
                verifiedSingleCatSuppressionToNull
            )
        } finally {
            detector.close()
        }
    }

    companion object {
        private const val TAG = "YoloCatInstrumentedTest"
        private const val POSITIVE_FIXTURE_DIR = "cat_test_fixtures/positive"
        private const val NEGATIVE_FIXTURE_DIR = "cat_test_fixtures/negative"
    }
}
