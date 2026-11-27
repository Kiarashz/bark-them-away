package com.example.robotjcontrolerfixedcamera_as.vision

import com.example.robotjcontrolerfixedcamera_as.domain.model.DetectedCat
import com.example.robotjcontrolerfixedcamera_as.domain.model.Point2D
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MlCatDetectorTest {

    private val frameWidth = 960
    private val frameHeight = 1280
    private val validLumaBytes = ByteArray(frameWidth * frameHeight) { 128.toByte() }
    private val validArgbPixels = IntArray(frameWidth * frameHeight) {
        (0xFF shl 24) or (200 shl 16) or (140 shl 8) or 80
    }

    @Test
    fun `US1 - strictly accepts only categoryName == cat and enforces 0_45f default confidence threshold`() {
        assertEquals(0.45f, DetectedCat.MIN_CAT_CONFIDENCE, 1e-4f)
        assertTrue(MlCatDetector.isSemanticCatLabel("cat"))
        assertTrue(MlCatDetector.isSemanticCatLabel("CAT"))
        assertTrue(MlCatDetector.isSemanticCatLabel("  cat  "))

        // Non-cat labels must remain strictly rejected
        assertFalse(MlCatDetector.isSemanticCatLabel("whiskers"))
        assertFalse(MlCatDetector.isSemanticCatLabel("carnivora"))
        assertFalse(MlCatDetector.isSemanticCatLabel("felidae"))
        assertFalse(MlCatDetector.isSemanticCatLabel("small to medium-sized cats"))
        assertFalse(MlCatDetector.isSemanticCatLabel("chair"))
        assertFalse(MlCatDetector.isSemanticCatLabel("couch"))
        assertFalse(MlCatDetector.isSemanticCatLabel("tv"))
        assertFalse(MlCatDetector.isSemanticCatLabel("person"))
        assertFalse(MlCatDetector.isSemanticCatLabel("dog"))

        val fakeEngine = CatInferenceEngine { _, _, _ ->
            listOf(
                MlObjectCandidate(
                    label = "chair",
                    confidence = 0.96f,
                    normalizedTop = 0.10f,
                    normalizedLeft = 0.10f,
                    normalizedBottom = 0.40f,
                    normalizedRight = 0.40f
                ),
                MlObjectCandidate(
                    label = "person",
                    confidence = 0.92f,
                    normalizedTop = 0.20f,
                    normalizedLeft = 0.20f,
                    normalizedBottom = 0.50f,
                    normalizedRight = 0.50f
                ),
                // Sub-threshold candidate (< 0.45f, e.g. 0.44f) -> MUST BE REJECTED
                MlObjectCandidate(
                    label = "cat",
                    confidence = 0.44f,
                    normalizedTop = 0.40f,
                    normalizedLeft = 0.40f,
                    normalizedBottom = 0.60f,
                    normalizedRight = 0.60f
                )
            )
        }

        val detector = MlCatDetector(
            minConfidence = DetectedCat.MIN_CAT_CONFIDENCE,
            inferenceEngine = fakeEngine
        )

        val result = detector.detectCat(
            lumaBytes = validLumaBytes,
            width = frameWidth,
            height = frameHeight,
            timestampMs = 4000L,
            excludedMarkerCornersPx = null,
            argbPixels = validArgbPixels
        )

        assertNull(result)
    }

    @Test
    fun `US1 - accepts 0_45f to 0_59f overhead cat detections at default threshold and respects custom minConfidence overrides`() {
        val midConfidenceEngine = CatInferenceEngine { _, _, _ ->
            listOf(
                MlObjectCandidate(
                    label = "cat",
                    confidence = 0.54f,
                    normalizedTop = 0.30f,
                    normalizedLeft = 0.30f,
                    normalizedBottom = 0.50f,
                    normalizedRight = 0.50f
                )
            )
        }

        // Default 0.45f accepts 0.54f overhead cat
        val defaultDetector = MlCatDetector(inferenceEngine = midConfidenceEngine)
        val accepted = defaultDetector.detectCat(
            lumaBytes = validLumaBytes,
            width = frameWidth,
            height = frameHeight,
            timestampMs = 4100L,
            excludedMarkerCornersPx = null,
            argbPixels = validArgbPixels
        )
        assertNotNull(accepted)
        assertEquals(0.54f, accepted!!.confidence, 1e-4f)

        // Custom higher threshold 0.70f rejects 0.54f
        val strictDetector = MlCatDetector(
            minConfidence = 0.70f,
            inferenceEngine = midConfidenceEngine
        )
        assertNull(
            strictDetector.detectCat(
                lumaBytes = validLumaBytes,
                width = frameWidth,
                height = frameHeight,
                timestampMs = 4200L,
                excludedMarkerCornersPx = null,
                argbPixels = validArgbPixels
            )
        )

        // Custom higher threshold 0.70f accepts 0.78f
        val highConfEngine = CatInferenceEngine { _, _, _ ->
            listOf(
                MlObjectCandidate(
                    label = "cat",
                    confidence = 0.78f,
                    normalizedTop = 0.30f,
                    normalizedLeft = 0.30f,
                    normalizedBottom = 0.50f,
                    normalizedRight = 0.50f
                )
            )
        }
        val highStrictDetector = MlCatDetector(
            minConfidence = 0.70f,
            inferenceEngine = highConfEngine
        )
        val highAccepted = highStrictDetector.detectCat(
            lumaBytes = validLumaBytes,
            width = frameWidth,
            height = frameHeight,
            timestampMs = 4300L,
            excludedMarkerCornersPx = null,
            argbPixels = validArgbPixels
        )
        assertNotNull(highAccepted)
        assertEquals(0.78f, highAccepted!!.confidence, 1e-4f)
    }

    @Test
    fun `US2 - detects top-down cats from full-color argbPixels at 448x448 YOLO11n resolution and computes clamped boundingBoxPx and groundContactPx`() {
        var observedInputW = 0
        var observedInputH = 0
        var observedFirstR = 0
        var observedFirstG = 0
        var observedFirstB = 0

        val fakeEngine = CatInferenceEngine { rgbBuffer, inputW, inputH ->
            observedInputW = inputW
            observedInputH = inputH
            rgbBuffer.rewind()
            observedFirstR = rgbBuffer.get().toInt() and 0xFF
            observedFirstG = rgbBuffer.get().toInt() and 0xFF
            observedFirstB = rgbBuffer.get().toInt() and 0xFF
            listOf(
                MlObjectCandidate(
                    label = "cat",
                    confidence = 0.84f,
                    normalizedTop = 0.25f,
                    normalizedLeft = 0.40f,
                    normalizedBottom = 0.45f,
                    normalizedRight = 0.60f
                )
            )
        }

        val detector = MlCatDetector(
            minConfidence = DetectedCat.MIN_CAT_CONFIDENCE,
            inferenceEngine = fakeEngine
        )

        val result = detector.detectCat(
            lumaBytes = validLumaBytes,
            width = frameWidth,
            height = frameHeight,
            timestampMs = 2500L,
            excludedMarkerCornersPx = null,
            argbPixels = validArgbPixels
        )

        assertEquals(448, observedInputW)
        assertEquals(448, observedInputH)
        assertEquals(200, observedFirstR)
        assertEquals(140, observedFirstG)
        assertEquals(80, observedFirstB)

        assertNotNull(result)
        val cat = result!!
        assertEquals(0.84f, cat.confidence, 1e-4f)
        assertEquals(2500L, cat.timestampMs)
        assertEquals(frameWidth, cat.frameWidthPx)
        assertEquals(frameHeight, cat.frameHeightPx)

        // Expected pixel box: left = 0.40 * 960 = 384, right = 0.60 * 960 = 576
        // top = 0.25 * 1280 = 320, bottom = 0.45 * 1280 = 576
        assertEquals(384.0, cat.boundingBoxPx.left, 1e-3)
        assertEquals(320.0, cat.boundingBoxPx.top, 1e-3)
        assertEquals(576.0, cat.boundingBoxPx.right, 1e-3)
        assertEquals(576.0, cat.boundingBoxPx.bottom, 1e-3)

        // Ground contact point: x = (384 + 576)/2 = 480, y = 576 * 0.9 + 320 * 0.1 = 550.4
        assertEquals(480.0, cat.groundContactPx.x, 1e-3)
        assertEquals(550.4, cat.groundContactPx.y, 1e-3)
    }

    @Test
    fun `US2 - clamps out-of-frame normalized bounding boxes, rejects sub-8px boxes, and selects highest confidence cat`() {
        val fakeEngine = CatInferenceEngine { _, _, _ ->
            listOf(
                // Tiny 4x4 px box (< 8.0 px minimum) -> must be rejected even with 0.99 confidence
                MlObjectCandidate(
                    label = "cat",
                    confidence = 0.99f,
                    normalizedTop = 0.50f,
                    normalizedLeft = 0.50f,
                    normalizedBottom = 0.50f + (4f / frameHeight),
                    normalizedRight = 0.50f + (4f / frameWidth)
                ),
                MlObjectCandidate(
                    label = "cat",
                    confidence = 0.65f,
                    normalizedTop = 0.10f,
                    normalizedLeft = 0.10f,
                    normalizedBottom = 0.30f,
                    normalizedRight = 0.30f
                ),
                MlObjectCandidate(
                    label = "CAT",
                    confidence = 0.92f,
                    normalizedTop = -0.05f,
                    normalizedLeft = 0.70f,
                    normalizedBottom = 0.25f,
                    normalizedRight = 1.08f
                )
            )
        }

        val detector = MlCatDetector(
            minConfidence = DetectedCat.MIN_CAT_CONFIDENCE,
            inferenceEngine = fakeEngine
        )

        val result = detector.detectCat(
            lumaBytes = validLumaBytes,
            width = frameWidth,
            height = frameHeight,
            timestampMs = 3000L,
            excludedMarkerCornersPx = null
        )

        assertNotNull(result)
        val cat = result!!
        assertEquals(0.92f, cat.confidence, 1e-4f)
        // Clamped to [0..960, 0..1280]
        assertEquals(672.0, cat.boundingBoxPx.left, 1e-3)
        assertEquals(0.0, cat.boundingBoxPx.top, 1e-3)
        assertEquals(960.0, cat.boundingBoxPx.right, 1e-3)
        assertEquals(320.0, cat.boundingBoxPx.bottom, 1e-3)
    }

    @Test
    fun `US2 - integrates YoloCatOutputDecoder NMS with MlCatDetector and 1_5x robot ArUco chassis exclusion`() {
        // Robot ArUco marker centered at (200, 200) with 40x40 px span -> [180..220, 180..220]
        // 1.5x margin = 60 px -> excluded robot chassis box is [120..280, 120..280]
        val robotMarkerCorners = listOf(
            Point2D(180.0, 180.0),
            Point2D(220.0, 180.0),
            Point2D(220.0, 220.0),
            Point2D(180.0, 220.0)
        )

        // Raw YOLO [5, 4] channel-first tensor with:
        // Anchor 0: high-score false candidate on robot chassis (cx=206/960, cy=192/1280, w=124/960, h=128/1280)
        // Anchor 1 & 2: two overlapping anchors around real cat at [500..680, 600..820] (0.76 vs 0.68 -> NMS keeps 0.76)
        // Anchor 3: sub-threshold noise (0.41)
        val rawYoloTensor = arrayOf(
            floatArrayOf(206f / frameWidth, 590f / frameWidth, 596f / frameWidth, 0.50f),
            floatArrayOf(192f / frameHeight, 710f / frameHeight, 715f / frameHeight, 0.50f),
            floatArrayOf(124f / frameWidth, 180f / frameWidth, 176f / frameWidth, 0.20f),
            floatArrayOf(128f / frameHeight, 220f / frameHeight, 214f / frameHeight, 0.20f),
            floatArrayOf(0.95f, 0.76f, 0.68f, 0.41f)
        )

        val decoderBackedEngine = CatInferenceEngine { _, inputW, inputH ->
            YoloCatOutputDecoder.decode(
                output = rawYoloTensor,
                modelWidth = inputW,
                modelHeight = inputH,
                minConfidence = DetectedCat.MIN_CAT_CONFIDENCE
            )
        }

        val detector = MlCatDetector(
            minConfidence = DetectedCat.MIN_CAT_CONFIDENCE,
            inferenceEngine = decoderBackedEngine
        )

        val result = detector.detectCat(
            lumaBytes = validLumaBytes,
            width = frameWidth,
            height = frameHeight,
            timestampMs = 5000L,
            excludedMarkerCornersPx = robotMarkerCorners,
            argbPixels = validArgbPixels
        )

        assertNotNull(result)
        val cat = result!!
        // Must reject the 0.95 robot-overlapping candidate, collapse duplicate anchors via NMS, and pick the 0.76 real cat
        assertEquals(0.76f, cat.confidence, 1e-4f)
        assertEquals(500.0, cat.boundingBoxPx.left, 1.5)
        assertEquals(600.0, cat.boundingBoxPx.top, 1.5)
        assertEquals(680.0, cat.boundingBoxPx.right, 1.5)
        assertEquals(820.0, cat.boundingBoxPx.bottom, 1.5)
    }

    @Test
    fun `US2 - safely returns null on invalid frame dimensions, undersized byte buffer, inference errors, or after close`() {
        var inferenceCalls = 0
        var closeCalls = 0
        val fakeEngine = object : CatInferenceEngine {
            override fun runInference(
                rgbInputBuffer: java.nio.ByteBuffer,
                inputWidth: Int,
                inputHeight: Int
            ): List<MlObjectCandidate> {
                inferenceCalls++
                throw IllegalStateException("Simulated native inference failure")
            }

            override fun close() {
                closeCalls++
            }
        }

        val detector = MlCatDetector(
            minConfidence = DetectedCat.MIN_CAT_CONFIDENCE,
            inferenceEngine = fakeEngine
        )

        // 1. Invalid width / height -> returns null without invoking inference
        assertNull(detector.detectCat(validLumaBytes, 0, frameHeight, 100L, null))
        assertNull(detector.detectCat(validLumaBytes, frameWidth, -1, 100L, null))
        // 2. Undersized lumaBytes buffer -> returns null without invoking inference
        assertNull(detector.detectCat(ByteArray(100), frameWidth, frameHeight, 100L, null))
        assertEquals(0, inferenceCalls)

        // 3. Exception thrown inside inferenceEngine -> caught and returns null safely
        assertNull(detector.detectCat(validLumaBytes, frameWidth, frameHeight, 100L, null))
        assertEquals(1, inferenceCalls)

        // 4. Idempotent close() and post-close no-op safety
        detector.close()
        detector.close()
        assertEquals(1, closeCalls)
        assertNull(detector.detectCat(validLumaBytes, frameWidth, frameHeight, 200L, null))
        assertEquals(1, inferenceCalls)
    }
}
