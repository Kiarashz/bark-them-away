package com.example.barkingdog

import android.graphics.Rect
import com.google.mlkit.vision.objects.DetectedObject
import com.google.mlkit.vision.objects.ObjectDetection
import com.google.mlkit.vision.objects.ObjectDetector
import com.google.mlkit.vision.objects.defaults.ObjectDetectorOptions

enum class SpatialZone {
    LEFT,
    CENTER,
    RIGHT
}

data class DetectedCat(
    val label: String = "Cat",
    val confidence: Float,
    val boundingBox: Rect,
    val frameWidth: Int,
    val frameHeight: Int,
    val xCenterRatio: Float,
    val zone: SpatialZone
)

object SpatialAnalyzer {
    const val TARGET_LABEL = "Cat"
    const val DEFAULT_CONFIDENCE_THRESHOLD = 0.70f

    fun createObjectDetector(): ObjectDetector {
        val options = ObjectDetectorOptions.Builder()
            .setDetectorMode(ObjectDetectorOptions.STREAM_MODE)
            .enableMultipleObjects()
            .enableClassification()
            .build()
        return ObjectDetection.getClient(options)
    }

    /**
     * Calculates horizontal centroid X ratio (0.0 .. 1.0) relative to frame width.
     * X_center = (x_min + x_max) / (2 * frameWidth)
     */
    fun calculateXCenterRatio(boundingBox: Rect, frameWidth: Int): Float {
        if (frameWidth <= 0) return 0.5f
        val xMin = boundingBox.left.toFloat()
        val xMax = boundingBox.right.toFloat()
        val centroidX = (xMin + xMax) / 2f
        return (centroidX / frameWidth.toFloat()).coerceIn(0.0f, 1.0f)
    }

    /**
     * Classifies horizontal centroid ratio into spatial alignment zones:
     * - LEFT: ratio < 0.40
     * - CENTER: 0.40 <= ratio <= 0.60
     * - RIGHT: ratio > 0.60
     */
    fun classifyZone(xCenterRatio: Float): SpatialZone {
        return when {
            xCenterRatio < 0.40f -> SpatialZone.LEFT
            xCenterRatio <= 0.60f -> SpatialZone.CENTER
            else -> SpatialZone.RIGHT
        }
    }

    /**
     * Filters candidate detection objects for label "Cat" with confidence >= threshold,
     * and maps to DetectedCat with centroid calculation and zone classification.
     */
    fun processDetectedObject(
        labels: List<Pair<String, Float>>,
        boundingBox: Rect,
        frameWidth: Int,
        frameHeight: Int,
        confidenceThreshold: Float = DEFAULT_CONFIDENCE_THRESHOLD
    ): DetectedCat? {
        val catLabel = labels.firstOrNull { (text, confidence) ->
            text.equals(TARGET_LABEL, ignoreCase = true) && confidence >= confidenceThreshold
        } ?: return null

        val xRatio = calculateXCenterRatio(boundingBox, frameWidth)
        val zone = classifyZone(xRatio)

        return DetectedCat(
            label = catLabel.first,
            confidence = catLabel.second,
            boundingBox = boundingBox,
            frameWidth = frameWidth,
            frameHeight = frameHeight,
            xCenterRatio = xRatio,
            zone = zone
        )
    }

    /**
     * Filters a list of ML Kit DetectedObjects for "Cat" detection with confidence >= threshold,
     * returning the highest-confidence cat detection or null if none found.
     */
    fun filterAndAnalyzeCat(
        detectedObjects: List<DetectedObject>,
        frameWidth: Int,
        frameHeight: Int,
        confidenceThreshold: Float = DEFAULT_CONFIDENCE_THRESHOLD
    ): DetectedCat? {
        return detectedObjects.mapNotNull { obj ->
            val labels = obj.labels.map { it.text to it.confidence }
            processDetectedObject(labels, obj.boundingBox, frameWidth, frameHeight, confidenceThreshold)
        }.maxByOrNull { it.confidence }
    }
}
