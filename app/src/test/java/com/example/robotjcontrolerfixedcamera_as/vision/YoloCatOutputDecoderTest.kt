package com.example.robotjcontrolerfixedcamera_as.vision

import com.example.robotjcontrolerfixedcamera_as.domain.model.DetectedCat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class YoloCatOutputDecoderTest {

    @Test
    fun `decodes channel-first 1x5xN normalized coordinates including small N and production 4116 anchors`() {
        // Small N = 3 anchors in [5, 3] layout:
        // Anchor 0: sub-threshold (0.44f < 0.45f) -> dropped
        // Anchor 1: valid cat at center (0.5, 0.4), w=0.2, h=0.3, score=0.82f -> [0.4, 0.25, 0.6, 0.55]
        // Anchor 2: boundary-clamped valid cat at (0.02, 0.98), w=0.10, h=0.10, score=0.45f -> [0.0, 0.93, 0.07, 1.0]
        val smallChannelsFirst = arrayOf(
            floatArrayOf(0.50f, 0.50f, 0.02f), // cx
            floatArrayOf(0.50f, 0.40f, 0.98f), // cy
            floatArrayOf(0.20f, 0.20f, 0.10f), // w
            floatArrayOf(0.20f, 0.30f, 0.10f), // h
            floatArrayOf(0.44f, 0.82f, 0.45f)  // score
        )

        val smallResults = YoloCatOutputDecoder.decode(
            output = smallChannelsFirst,
            modelWidth = 448,
            modelHeight = 448
        )

        assertEquals(2, smallResults.size)
        assertEquals("cat", smallResults[0].label)
        assertEquals(0.82f, smallResults[0].confidence, 1e-4f)
        assertEquals(0.40f, smallResults[0].normalizedLeft, 1e-4f)
        assertEquals(0.25f, smallResults[0].normalizedTop, 1e-4f)
        assertEquals(0.60f, smallResults[0].normalizedRight, 1e-4f)
        assertEquals(0.55f, smallResults[0].normalizedBottom, 1e-4f)

        assertEquals("cat", smallResults[1].label)
        assertEquals(0.45f, smallResults[1].confidence, 1e-4f)
        assertEquals(0.00f, smallResults[1].normalizedLeft, 1e-4f)
        assertEquals(0.93f, smallResults[1].normalizedTop, 1e-4f)
        assertEquals(0.07f, smallResults[1].normalizedRight, 1e-4f)
        assertEquals(1.00f, smallResults[1].normalizedBottom, 1e-4f)

        // Production YOLO11n shape [5, 4116]
        val prodTensor = Array(5) { FloatArray(4116) }
        prodTensor[0][2048] = 0.30f
        prodTensor[1][2048] = 0.60f
        prodTensor[2][2048] = 0.16f
        prodTensor[3][2048] = 0.20f
        prodTensor[4][2048] = 0.91f

        val prodResults = YoloCatOutputDecoder.decode(
            output = prodTensor,
            modelWidth = 448,
            modelHeight = 448
        )

        assertEquals(1, prodResults.size)
        assertEquals(0.91f, prodResults[0].confidence, 1e-4f)
        assertEquals(0.22f, prodResults[0].normalizedLeft, 1e-4f)
        assertEquals(0.50f, prodResults[0].normalizedTop, 1e-4f)
        assertEquals(0.38f, prodResults[0].normalizedRight, 1e-4f)
        assertEquals(0.70f, prodResults[0].normalizedBottom, 1e-4f)
    }

    @Test
    fun `decodes channel-last 1xNx5 layout identically to channel-first`() {
        val channelsLast = arrayOf(
            floatArrayOf(0.50f, 0.50f, 0.20f, 0.20f, 0.39f), // below 0.45f -> dropped
            floatArrayOf(0.50f, 0.40f, 0.20f, 0.30f, 0.87f), // kept
            floatArrayOf(0.80f, 0.70f, 0.10f, 0.12f, 0.52f)  // kept
        )

        val results = YoloCatOutputDecoder.decode(
            output = channelsLast,
            modelWidth = 448,
            modelHeight = 448
        )

        assertEquals(2, results.size)
        assertEquals(0.87f, results[0].confidence, 1e-4f)
        assertEquals(0.40f, results[0].normalizedLeft, 1e-4f)
        assertEquals(0.25f, results[0].normalizedTop, 1e-4f)
        assertEquals(0.60f, results[0].normalizedRight, 1e-4f)
        assertEquals(0.55f, results[0].normalizedBottom, 1e-4f)

        assertEquals(0.52f, results[1].confidence, 1e-4f)
        assertEquals(0.75f, results[1].normalizedLeft, 1e-4f)
        assertEquals(0.64f, results[1].normalizedTop, 1e-4f)
        assertEquals(0.85f, results[1].normalizedRight, 1e-4f)
        assertEquals(0.76f, results[1].normalizedBottom, 1e-4f)
    }

    @Test
    fun `auto-normalizes pixel-scaled 0 to 448 coordinates when max exceeds 1_5f`() {
        // Pixel-scaled center (224, 112), size (112, 89.6) on 448x448 -> normalized (0.5, 0.25, 0.25, 0.20)
        val pixelChannelsFirst = arrayOf(
            floatArrayOf(224.0f),
            floatArrayOf(112.0f),
            floatArrayOf(112.0f),
            floatArrayOf(89.6f),
            floatArrayOf(0.76f)
        )

        val results = YoloCatOutputDecoder.decode(
            output = pixelChannelsFirst,
            modelWidth = 448,
            modelHeight = 448
        )

        assertEquals(1, results.size)
        val cand = results[0]
        assertEquals("cat", cand.label)
        assertEquals(0.76f, cand.confidence, 1e-4f)
        assertEquals(0.375f, cand.normalizedLeft, 1e-4f)
        assertEquals(0.15f, cand.normalizedTop, 1e-4f)
        assertEquals(0.625f, cand.normalizedRight, 1e-4f)
        assertEquals(0.35f, cand.normalizedBottom, 1e-4f)
    }

    @Test
    fun `applies greedy NMS at 0_45f IoU keeping highest confidence, retaining distinct boxes, and capping at 5 results`() {
        // Box A (0.95) and Box B (0.88) overlap heavily (IoU ~0.68 >= 0.45) -> Box B suppressed
        // Box C (0.80) overlaps lightly with Box A (IoU < 0.45) -> retained
        // Plus 5 more disjoint boxes -> total 7 un-suppressed candidates, capped at MAX_DETECTION_RESULTS = 5
        val candidates = listOf(
            MlObjectCandidate("cat", 0.95f, 0.10f, 0.10f, 0.30f, 0.30f), // Box A (kept #1)
            MlObjectCandidate("cat", 0.88f, 0.12f, 0.12f, 0.31f, 0.31f), // Box B (IoU >= 0.45 with A -> suppressed)
            MlObjectCandidate("cat", 0.80f, 0.22f, 0.22f, 0.42f, 0.42f), // Box C (IoU ~0.09 < 0.45 -> kept #2)
            MlObjectCandidate("cat", 0.75f, 0.50f, 0.05f, 0.65f, 0.20f), // Disjoint #3
            MlObjectCandidate("cat", 0.70f, 0.50f, 0.25f, 0.65f, 0.40f), // Disjoint #4
            MlObjectCandidate("cat", 0.65f, 0.50f, 0.45f, 0.65f, 0.60f), // Disjoint #5
            MlObjectCandidate("cat", 0.60f, 0.50f, 0.65f, 0.65f, 0.80f), // Disjoint #6 (dropped by maxResults=5)
            MlObjectCandidate("cat", 0.55f, 0.75f, 0.75f, 0.90f, 0.90f)  // Disjoint #7 (dropped by maxResults=5)
        )

        assertTrue(YoloCatOutputDecoder.iou(candidates[0], candidates[1]) >= 0.45f)
        assertTrue(YoloCatOutputDecoder.iou(candidates[0], candidates[2]) < 0.45f)

        val kept = YoloCatOutputDecoder.applyNms(candidates)
        assertEquals(YoloCatOutputDecoder.MAX_DETECTION_RESULTS, kept.size)
        assertEquals(listOf(0.95f, 0.80f, 0.75f, 0.70f, 0.65f), kept.map { it.confidence })
    }

    @Test
    fun `filters degenerate, zero-area, out-of-bounds-collapsed, non-finite, and custom-threshold boxes`() {
        val tensor = arrayOf(
            floatArrayOf(0.50f, 0.50f, -0.50f, Float.NaN, 0.50f, 0.50f), // cx
            floatArrayOf(0.50f, 0.50f, 0.50f, 0.50f, Float.POSITIVE_INFINITY, 0.50f), // cy
            floatArrayOf(0.00f, -0.10f, 0.20f, 0.20f, 0.20f, 0.20f), // w (zero, negative, fully off-screen left)
            floatArrayOf(0.20f, 0.20f, 0.20f, 0.20f, 0.20f, 0.20f), // h
            floatArrayOf(0.90f, 0.90f, 0.90f, 0.90f, 0.90f, 0.62f)  // score
        )

        // Default 0.45f accepts only the last valid box (0.62f)
        assertEquals(0.45f, DetectedCat.MIN_CAT_CONFIDENCE, 1e-4f)
        val defaultKept = YoloCatOutputDecoder.decode(tensor, 448, 448)
        assertEquals(1, defaultKept.size)
        assertEquals(0.62f, defaultKept[0].confidence, 1e-4f)

        // Custom threshold 0.70f rejects the 0.62f box as well
        val strictKept = YoloCatOutputDecoder.decode(tensor, 448, 448, minConfidence = 0.70f)
        assertTrue(strictKept.isEmpty())
    }

    @Test
    fun `rejects malformed output shapes and handles 5x5 layout resolution safely`() {
        assertNull(YoloCatOutputDecoder.resolveChannelsFirst(4, 3))
        assertNull(YoloCatOutputDecoder.resolveChannelsFirst(0, 5))
        assertEquals(true, YoloCatOutputDecoder.resolveChannelsFirst(5, 5))
        assertEquals(false, YoloCatOutputDecoder.resolveChannelsFirst(5, 5, channelsFirstOverride = false))

        val tooSmall = Array(4) { FloatArray(3) }
        assertTrue(YoloCatOutputDecoder.decode(tooSmall, 448, 448).isEmpty())
        assertTrue(YoloCatOutputDecoder.decode(emptyArray(), 448, 448).isEmpty())
    }

    @Test
    fun `normalizes RGB uint8 bytes to 0_0f to 1_0f float32 accurately and guards invalid dimensions or buffers`() {
        val w = 2
        val h = 2
        val expectedBytes = w * h * 3
        val rgb = ByteBuffer.allocateDirect(expectedBytes).order(ByteOrder.nativeOrder())
        val rawValues = intArrayOf(
            0, 128, 255,
            64, 192, 10,
            255, 0, 127,
            1, 2, 3
        )
        rawValues.forEach { rgb.put(it.toByte()) }
        rgb.rewind()

        val bytesScratch = ByteArray(expectedBytes)
        val floatsScratch = FloatArray(expectedBytes)
        val destFloat = ByteBuffer.allocateDirect(expectedBytes * Float.SIZE_BYTES)
            .order(ByteOrder.nativeOrder())

        assertTrue(
            YoloCatOutputDecoder.normalizeRgbToFloat(
                rgbInputBuffer = rgb,
                inputWidth = w,
                inputHeight = h,
                modelWidth = w,
                modelHeight = h,
                reusableBytes = bytesScratch,
                reusableFloats = floatsScratch,
                destFloatBuffer = destFloat
            )
        )

        val fb = destFloat.asFloatBuffer()
        for (i in rawValues.indices) {
            assertEquals(rawValues[i] / 255.0f, fb.get(i), 1e-6f)
        }

        // Dimension mismatch -> false
        assertFalse(
            YoloCatOutputDecoder.normalizeRgbToFloat(
                rgbInputBuffer = rgb,
                inputWidth = 3,
                inputHeight = h,
                modelWidth = w,
                modelHeight = h,
                reusableBytes = bytesScratch,
                reusableFloats = floatsScratch,
                destFloatBuffer = destFloat
            )
        )

        // Short limit on buffer -> false
        rgb.limit(expectedBytes - 1)
        assertFalse(
            YoloCatOutputDecoder.normalizeRgbToFloat(
                rgbInputBuffer = rgb,
                inputWidth = w,
                inputHeight = h,
                modelWidth = w,
                modelHeight = h,
                reusableBytes = bytesScratch,
                reusableFloats = floatsScratch,
                destFloatBuffer = destFloat
            )
        )

        // Undersized capacity buffer -> false
        val tinyRgb = ByteBuffer.allocateDirect(3)
        assertFalse(
            YoloCatOutputDecoder.normalizeRgbToFloat(
                rgbInputBuffer = tinyRgb,
                inputWidth = w,
                inputHeight = h,
                modelWidth = w,
                modelHeight = h,
                reusableBytes = bytesScratch,
                reusableFloats = floatsScratch,
                destFloatBuffer = destFloat
            )
        )
    }
}
