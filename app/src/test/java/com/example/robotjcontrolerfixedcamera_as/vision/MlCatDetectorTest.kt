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
    fun `US1 - strictly accepts only categoryName == cat and enforces 0_60f confidence threshold to eliminate glare hallucinations`() {
        assertEquals(0.60f, DetectedCat.MIN_CAT_CONFIDENCE, 1e-4f)
        assertTrue(MlCatDetector.isSemanticCatLabel("cat"))
        assertTrue(MlCatDetector.isSemanticCatLabel("CAT"))
        assertTrue(MlCatDetector.isSemanticCatLabel("  cat  "))

        // Previously allowed broad hypernyms and non-cat COCO classes must now be strictly rejected!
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
                    label = "whiskers",
                    confidence = 0.88f,
                    normalizedTop = 0.20f,
                    normalizedLeft = 0.20f,
                    normalizedBottom = 0.50f,
                    normalizedRight = 0.50f
                ),
                MlObjectCandidate(
                    label = "carnivora",
                    confidence = 0.85f,
                    normalizedTop = 0.30f,
                    normalizedLeft = 0.30f,
                    normalizedBottom = 0.60f,
                    normalizedRight = 0.60f
                ),
                // Sub-threshold cabinet glare hallucination (< 0.60f, e.g. 0.54f) -> MUST BE REJECTED!
                MlObjectCandidate(
                    label = "cat",
                    confidence = 0.54f,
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
    fun `US2 - detects top-down cats from full-color argbPixels at 448x448 EfficientDet-Lite2 resolution and computes clamped boundingBoxPx and groundContactPx`() {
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
    fun `US2 - clamps out-of-frame normalized bounding boxes and selects highest confidence cat when multiple cats are visible`() {
        val fakeEngine = CatInferenceEngine { _, _, _ ->
            listOf(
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
    fun `US1 - excludes candidate boxes overlapping the 1_5x expanded robot ArUco marker chassis footprint while detecting nearby real cats`() {
        // Robot ArUco marker centered at (200, 200) with 40x40 px span -> [180..220, 180..220]
        // 1.5x margin = 60 px -> excluded robot chassis box is [120..280, 120..280]
        val robotMarkerCorners = listOf(
            Point2D(180.0, 180.0),
            Point2D(220.0, 180.0),
            Point2D(220.0, 220.0),
            Point2D(180.0, 220.0)
        )

        val fakeEngine = CatInferenceEngine { _, _, _ ->
            listOf(
                // False cat candidate directly over the robot chassis [144..268, 128..256] (high confidence 0.95)
                MlObjectCandidate(
                    label = "cat",
                    confidence = 0.95f,
                    normalizedTop = 128f / frameHeight,
                    normalizedLeft = 144f / frameWidth,
                    normalizedBottom = 256f / frameHeight,
                    normalizedRight = 268f / frameWidth
                ),
                // Real cat standing away from the robot at [500..680, 600..820] (confidence 0.76)
                MlObjectCandidate(
                    label = "cat",
                    confidence = 0.76f,
                    normalizedTop = 600f / frameHeight,
                    normalizedLeft = 500f / frameWidth,
                    normalizedBottom = 820f / frameHeight,
                    normalizedRight = 680f / frameWidth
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
            timestampMs = 5000L,
            excludedMarkerCornersPx = robotMarkerCorners
        )

        assertNotNull(result)
        val cat = result!!
        // Must have rejected the 0.95 robot-overlapping candidate and selected the 0.76 real cat
        assertEquals(0.76f, cat.confidence, 1e-4f)
        assertEquals(500.0, cat.boundingBoxPx.left, 1.0)
        assertEquals(600.0, cat.boundingBoxPx.top, 1.0)
        assertEquals(680.0, cat.boundingBoxPx.right, 1.0)
        assertEquals(820.0, cat.boundingBoxPx.bottom, 1.0)
    }

    @Test
    fun `US3 - safely returns null on invalid frame dimensions, undersized byte buffer, inference errors, or after close`() {
        var inferenceCalls = 0
        val fakeEngine = CatInferenceEngine { _, _, _ ->
            inferenceCalls++
            throw IllegalStateException("Simulated native inference failure")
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

        // 4. Idempotent close()
        detector.close()
        detector.close()
        assertTrue(true)
    }
}
