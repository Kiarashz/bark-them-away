package com.example.barkingdog

import android.graphics.Rect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SpatialAnalyzerTest {

    @Test
    fun testCatLabelFilteringAndConfidenceThreshold() {
        val rect = Rect(100, 100, 300, 300)
        val width = 1000
        val height = 1000

        // High confidence "Cat" -> Valid
        val catHighConf = SpatialAnalyzer.processDetectedObject(
            labels = listOf("Cat" to 0.85f),
            boundingBox = rect,
            frameWidth = width,
            frameHeight = height
        )
        assertNotNull(catHighConf)
        assertEquals("Cat", catHighConf?.label)
        assertEquals(0.85f, catHighConf?.confidence ?: 0f, 0.001f)

        // Case insensitive "cat" -> Valid
        val catLowercase = SpatialAnalyzer.processDetectedObject(
            labels = listOf("cat" to 0.75f),
            boundingBox = rect,
            frameWidth = width,
            frameHeight = height
        )
        assertNotNull(catLowercase)

        // Low confidence "Cat" (< 0.70) -> Null
        val catLowConf = SpatialAnalyzer.processDetectedObject(
            labels = listOf("Cat" to 0.69f),
            boundingBox = rect,
            frameWidth = width,
            frameHeight = height
        )
        assertNull(catLowConf)

        // Non-cat label ("Dog") -> Null
        val dogLabel = SpatialAnalyzer.processDetectedObject(
            labels = listOf("Dog" to 0.95f),
            boundingBox = rect,
            frameWidth = width,
            frameHeight = height
        )
        assertNull(dogLabel)
    }

    @Test
    fun testCentroidXRatioCalculation() {
        val frameWidth = 1000

        // Rect from 0 to 200 -> Centroid = 100 -> Ratio = 0.10
        val rectLeft = Rect(0, 0, 200, 200)
        val ratioLeft = SpatialAnalyzer.calculateXCenterRatio(rectLeft, frameWidth)
        assertEquals(0.10f, ratioLeft, 0.001f)

        // Rect from 400 to 600 -> Centroid = 500 -> Ratio = 0.50
        val rectCenter = Rect(400, 0, 600, 200)
        val ratioCenter = SpatialAnalyzer.calculateXCenterRatio(rectCenter, frameWidth)
        assertEquals(0.50f, ratioCenter, 0.001f)

        // Rect from 700 to 900 -> Centroid = 800 -> Ratio = 0.80
        val rectRight = Rect(700, 0, 900, 200)
        val ratioRight = SpatialAnalyzer.calculateXCenterRatio(rectRight, frameWidth)
        assertEquals(0.80f, ratioRight, 0.001f)
    }

    @Test
    fun testSpatialZoneClassification() {
        // Left zone (< 0.40)
        assertEquals(SpatialZone.LEFT, SpatialAnalyzer.classifyZone(0.00f))
        assertEquals(SpatialZone.LEFT, SpatialAnalyzer.classifyZone(0.20f))
        assertEquals(SpatialZone.LEFT, SpatialAnalyzer.classifyZone(0.39f))

        // Center zone (0.40 <= ratio <= 0.60)
        assertEquals(SpatialZone.CENTER, SpatialAnalyzer.classifyZone(0.40f))
        assertEquals(SpatialZone.CENTER, SpatialAnalyzer.classifyZone(0.50f))
        assertEquals(SpatialZone.CENTER, SpatialAnalyzer.classifyZone(0.60f))

        // Right zone (> 0.60)
        assertEquals(SpatialZone.RIGHT, SpatialAnalyzer.classifyZone(0.61f))
        assertEquals(SpatialZone.RIGHT, SpatialAnalyzer.classifyZone(0.80f))
        assertEquals(SpatialZone.RIGHT, SpatialAnalyzer.classifyZone(1.00f))
    }

    @Test
    fun testProcessDetectedObjectFullMapping() {
        val width = 1000
        val height = 1000

        // Object in left zone (0 to 200 -> centroid 100 -> ratio 0.10 -> LEFT)
        val leftCat = SpatialAnalyzer.processDetectedObject(
            labels = listOf("Cat" to 0.90f),
            boundingBox = Rect(0, 100, 200, 300),
            frameWidth = width,
            frameHeight = height
        )
        assertNotNull(leftCat)
        assertEquals(SpatialZone.LEFT, leftCat?.zone)

        // Object in center zone (400 to 600 -> centroid 500 -> ratio 0.50 -> CENTER)
        val centerCat = SpatialAnalyzer.processDetectedObject(
            labels = listOf("CAT" to 0.92f),
            boundingBox = Rect(400, 100, 600, 300),
            frameWidth = width,
            frameHeight = height
        )
        assertNotNull(centerCat)
        assertEquals(SpatialZone.CENTER, centerCat?.zone)

        // Object in right zone (700 to 900 -> centroid 800 -> ratio 0.80 -> RIGHT)
        val rightCat = SpatialAnalyzer.processDetectedObject(
            labels = listOf("cat" to 0.88f),
            boundingBox = Rect(700, 100, 900, 300),
            frameWidth = width,
            frameHeight = height
        )
        assertNotNull(rightCat)
        assertEquals(SpatialZone.RIGHT, rightCat?.zone)
    }

    @Test
    fun testIsCatLabelVariants() {
        org.junit.Assert.assertTrue(SpatialAnalyzer.isCatLabel("Cat"))
        org.junit.Assert.assertTrue(SpatialAnalyzer.isCatLabel("cat"))
        org.junit.Assert.assertTrue(SpatialAnalyzer.isCatLabel("feline"))
        org.junit.Assert.assertTrue(SpatialAnalyzer.isCatLabel("Kitten"))
        org.junit.Assert.assertTrue(SpatialAnalyzer.isCatLabel("Small to medium-sized cats"))
        org.junit.Assert.assertTrue(SpatialAnalyzer.isCatLabel("Domestic short-haired cat"))
        org.junit.Assert.assertTrue(SpatialAnalyzer.isCatLabel("Pet"))

        org.junit.Assert.assertFalse(SpatialAnalyzer.isCatLabel("Dog"))
        org.junit.Assert.assertFalse(SpatialAnalyzer.isCatLabel("Caterpillar"))
        org.junit.Assert.assertFalse(SpatialAnalyzer.isCatLabel("Location"))
    }

    @Test
    fun testProcessImageLabelsAndObjects() {
        val width = 1000
        val height = 1000

        // Picture of a cat labeled "Feline" or "Small to medium-sized cats" by ImageLabeler
        val catFromImageLabel = SpatialAnalyzer.processImageLabelsAndObjects(
            labels = listOf("Small to medium-sized cats" to 0.82f),
            detectedObjects = emptyList(),
            frameWidth = width,
            frameHeight = height
        )
        assertNotNull(catFromImageLabel)
        assertEquals("Cat", catFromImageLabel?.label)
        assertEquals(0.82f, catFromImageLabel?.confidence ?: 0f, 0.001f)
        assertEquals(SpatialZone.CENTER, catFromImageLabel?.zone)
    }
}
